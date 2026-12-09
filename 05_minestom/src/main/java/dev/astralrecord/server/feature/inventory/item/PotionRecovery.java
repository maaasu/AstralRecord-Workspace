package dev.astralrecord.server.feature.inventory.item;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.DoubleSupplier;

/** 回復系消耗品のマスター入力を解釈する。バフやアカウント特典は別の処理に委ねる。 */
public record PotionRecovery(long waitTicks, long cooldownTicks, int consumeAmount, List<Effect> effects) {
    public enum Pool {
        HP("HP"), MP("MP"), ENERGY("ENG");
        private final String label;
        Pool(String label) { this.label = label; }
        public String label() { return label; }
    }
    public record Effect(Pool pool, double value, boolean percent, double rate) {
        public double amount(double max) {
            return percent ? Math.max(0, max) * value : value;
        }
    }

    public PotionRecovery {
        effects = List.copyOf(effects);
    }

    /** 未対応の効果を落として消費しない。全効果を扱える場合のみ使用計画を返す。 */
    public static PotionRecovery from(JsonObject item) throws IOException {
        if (item == null || !"CONSUMABLE".equals(key(item, "category"))
                || !(item.get("consumable") instanceof JsonObject consumable)
                || !consumable.has("effects") || !consumable.get("effects").isJsonArray()) throw invalid();
        var effects = new ArrayList<Effect>();
        for (var e : consumable.getAsJsonArray("effects")) {
            if (!(e instanceof JsonObject row) || !"RECOVER".equals(key(row, "type"))) throw invalid();
            var pool = switch (key(row, "status")) {
                case "HP", "HEALTH", "MAX_HEALTH" -> Pool.HP;
                case "MP", "MANA", "MAX_MANA" -> Pool.MP;
                case "EN", "ENG", "ENERGY", "MAX_ENERGY" -> Pool.ENERGY;
                default -> throw invalid();
            };
            double value = number(row, "value", 0);
            double rate = number(row, "rate", 100);
            if (value <= 0) throw invalid();
            boolean percent = row.get("isPercent") instanceof JsonPrimitive flag && flag.isBoolean()
                    && flag.getAsBoolean();
            effects.add(new Effect(pool, value, percent, rate));
        }
        if (effects.isEmpty()) throw invalid();
        var onUse = consumable.get("onUse") instanceof JsonObject use ? use : null;
        long wait = Math.max(1, integer(onUse, "useTimeTicks", 40));
        long cooldown = Math.max(0, integer(onUse, "cooldownTicks", 40));
        long amount = Math.max(1, integer(onUse, "amount", 1));
        if (amount > Integer.MAX_VALUE) throw invalid();
        return new PotionRecovery(wait, cooldown, (int) amount, effects);
    }

    /** Paper と同じく効果ごとに1回だけ選び、すべて外れたらアイテムを消費しない。 */
    public List<Effect> select(DoubleSupplier roll) {
        return effects.stream().filter(e -> e.rate() >= 100 || e.rate() > 0 && roll.getAsDouble() < e.rate()).toList();
    }

    public static boolean matches(Entry entry, PotionRecovery plan) {
        return entry != null && "HOTBAR".equals(entry.container()) && entry.instanceId() == null
                && (entry.instanceType() == null || entry.instanceType().isBlank())
                && "consumable".equalsIgnoreCase(entry.category()) && entry.quantity() >= plan.consumeAmount();
    }

    public static View consume(View before, Entry expected, PotionRecovery plan) throws IOException {
        if (!matches(expected, plan) || !Objects.equals(before.row(expected.id()), expected))
            throw new IOException("使用するポーションが変わりました");
        return InventoryStore.discard(before, Map.of(expected.id(), (long) plan.consumeAmount()));
    }

    private static long integer(JsonObject row, String name, long fallback) throws IOException {
        if (row == null || !row.has(name)) return fallback;
        if (!(row.get(name) instanceof JsonPrimitive field) || !field.isNumber()) throw invalid();
        try {
            return field.getAsBigDecimal().longValueExact();
        } catch (ArithmeticException | NumberFormatException invalidNumber) {
            throw invalid();
        }
    }

    private static double number(JsonObject row, String name, double fallback) throws IOException {
        if (!row.has(name)) return fallback;
        if (!(row.get(name) instanceof JsonPrimitive field) || !field.isNumber()) throw invalid();
        double number = field.getAsDouble();
        if (!Double.isFinite(number)) throw invalid();
        return number;
    }

    private static String key(JsonObject row, String name) {
        return row.get(name) instanceof JsonPrimitive field && field.isString()
                ? field.getAsString().strip().toUpperCase(Locale.ROOT) : "";
    }

    private static IOException invalid() {
        return new IOException("この消耗品の回復効果は使用できません");
    }
}
