package dev.astralrecord.server.feature.inventory.orb;

import static dev.astralrecord.server.feature.inventory.orb.OrbRules.bool;
import static dev.astralrecord.server.feature.inventory.orb.OrbRules.effectiveMax;
import static dev.astralrecord.server.feature.inventory.orb.OrbRules.number;
import static dev.astralrecord.server.feature.inventory.orb.OrbRules.object;
import static dev.astralrecord.server.feature.inventory.orb.OrbRules.objects;
import static dev.astralrecord.server.feature.inventory.orb.OrbRules.text;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;

/** 既存の固定枠・重複判定を保ったまま、エンチャントの候補と結果を計算する。 */
public final class OrbEnchantments {
    private OrbEnchantments() {}

    private record Effect(JsonObject data, BigDecimal min, BigDecimal max, int weight) {
        String id() { return text(data, "effectId"); }

        boolean sameKind(JsonObject row) {
            return text(data, "status").equalsIgnoreCase(text(row, "status"))
                    && text(data, "type").equalsIgnoreCase(text(row, "type"));
        }

        boolean sameEffect(JsonObject row) {
            String id = text(row, "effectId");
            if (this.id().equalsIgnoreCase(id)) return true;
            if (!id.toLowerCase(Locale.ROOT).startsWith("legacy_") || !sameKind(row)) return false;
            var value = row.get("value");
            return value != null && value.isJsonPrimitive()
                    && value.getAsBigDecimal().compareTo(min) >= 0 && value.getAsBigDecimal().compareTo(max) <= 0;
        }

        double roll(RandomGenerator random) {
            double lower = min.doubleValue(), upper = max.doubleValue();
            return lower == upper ? lower : random.nextDouble(lower, Math.nextUp(upper));
        }
    }

    private record TargetOptions(JsonObject current, List<Effect> allowed) {}

    static Function<RandomGenerator, JsonArray> plan(String operation, OrbRules.Target target, JsonObject master) {
        if (object(target.equipment(), "enchant") == null) return null;
        String equipmentType = equipmentType(text(target.equipment(), "slot"));
        if (equipmentType.isEmpty()) return null;
        var existing = objects(target.instance(), "enchants");
        var unlocked = existing.stream().filter(row -> !bool(row, "isLocked")).toList();
        if ("REMOVE_RANDOM".equals(operation) || "LOCK_FIRST".equals(operation)) {
            if (unlocked.isEmpty()) return null;
            return random -> {
                var changed = new ArrayList<>(existing);
                if ("LOCK_FIRST".equals(operation)) {
                    var first = unlocked.stream().min(Comparator.comparingInt(row -> number(row, "slotIndex"))).orElseThrow();
                    var locked = first.deepCopy();
                    locked.addProperty("isLocked", true);
                    changed.set(changed.indexOf(first), locked);
                } else changed.remove(unlocked.get(random.nextInt(unlocked.size())));
                return sorted(changed);
            };
        }
        List<Effect> effects = effects(master, equipmentType);
        if (effects.isEmpty()) return null;
        String masterId = text(master, "id");
        if ("REROLL_VALUE_RANDOM".equals(operation)) return reroll(existing, unlocked, effects, masterId);
        int max = effectiveMax(target, "enchant", "maxSlots", "overridesEnchantMaxSlots");
        if (max <= 0) return null;
        if ("OVERWRITE_RANDOM".equals(operation)) return overwrite(existing, unlocked, effects, max, masterId);
        return fill(operation, existing, effects, max, masterId);
    }

    private static String equipmentType(String slot) {
        return switch (slot) {
            case "WEAPON", "SUBWEAPON" -> "WEAPON";
            case "HEAD", "CHEST", "LEGS", "FEET" -> "ARMOR";
            case "ACCESSORY" -> "ACCESSORY";
            default -> "";
        };
    }

    public static JsonObject presetEffect(JsonObject equipment, JsonObject master, String effectId, BigDecimal value, int slot) {
        var effect = effects(master, equipmentType(text(equipment, "slot"))).stream()
                .filter(candidate -> candidate.id().equalsIgnoreCase(effectId) && candidate.min().compareTo(value) <= 0
                        && candidate.max().compareTo(value) >= 0)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("エンチャントの対象または値が不正です"));
        return row(effect, slot, text(master, "id"), value);
    }

    private static Function<RandomGenerator, JsonArray> reroll(
            List<JsonObject> existing, List<JsonObject> unlocked, List<Effect> effects, String masterId) {
        if (unlocked.isEmpty()) return null;
        var viable = unlocked.stream().map(row -> new TargetOptions(row, effects.stream()
                .filter(effect -> effect.sameKind(row) && effect.id().equalsIgnoreCase(text(row, "effectId")))
                .toList())).toList();
        if (viable.stream().anyMatch(target -> target.allowed().isEmpty())) return null;
        return random -> {
            var target = viable.get(random.nextInt(viable.size()));
            var updated = target.current().deepCopy();
            updated.addProperty("enchantMasterId", masterId);
            updated.addProperty("value", target.allowed().getFirst().roll(random));
            var changed = new ArrayList<>(existing);
            changed.set(changed.indexOf(target.current()), updated);
            return sorted(changed);
        };
    }

    private static Function<RandomGenerator, JsonArray> overwrite(List<JsonObject> existing,
            List<JsonObject> unlocked, List<Effect> effects, int max, String masterId) {
        if (existing.stream().noneMatch(row -> {
            int slot = number(row, "slotIndex");
            return slot >= 0 && slot < max;
        })) return null;
        var viable = unlocked.stream().map(row -> new TargetOptions(row, effects.stream()
                .filter(effect -> existing.stream().noneMatch(other -> other != row && effect.sameEffect(other)))
                .toList())).filter(target -> !target.allowed().isEmpty()).toList();
        if (viable.isEmpty()) return null;
        return random -> {
            var target = viable.get(random.nextInt(viable.size()));
            var effect = takeWeighted(new ArrayList<>(target.allowed()), random);
            var changed = new ArrayList<>(existing);
            changed.set(changed.indexOf(target.current()),
                    row(effect, number(target.current(), "slotIndex"), masterId, random));
            return sorted(changed);
        };
    }

    private static Function<RandomGenerator, JsonArray> fill(
            String operation, List<JsonObject> existing, List<Effect> effects, int max, String masterId) {
        if (!"FILL_ONE_EMPTY".equals(operation) && !"FILL_ALL_EMPTY".equals(operation)) return null;
        var slots = existing.stream().map(row -> number(row, "slotIndex")).toList();
        int[] empty = IntStream.range(0, max).filter(slot -> !slots.contains(slot))
                .limit("FILL_ONE_EMPTY".equals(operation) ? 1 : max).toArray();
        var allowed = effects.stream().filter(effect -> existing.stream().noneMatch(effect::sameEffect)).toList();
        if (empty.length == 0 || allowed.size() < empty.length) return null;
        return random -> {
            var changed = new ArrayList<>(existing);
            var candidates = new ArrayList<>(allowed);
            for (int slot : empty) changed.add(row(takeWeighted(candidates, random), slot, masterId, random));
            return sorted(changed);
        };
    }

    private static List<Effect> effects(JsonObject master, String equipmentType) {
        var definitions = objects(master, "targets").stream()
                .filter(row -> equipmentType.equalsIgnoreCase(text(row, "equipmentType"))).findFirst().orElse(null);
        var result = new LinkedHashMap<String, Effect>();
        for (var data : objects(definitions, "entries")) {
            String id = text(data, "effectId").trim().toLowerCase(Locale.ROOT);
            int weight = number(data, "weight");
            if (id.isEmpty() || text(data, "status").isBlank() || text(data, "type").isBlank() || weight <= 0)
                continue;
            var range = text(data, "value").split("~", 2);
            try {
                var start = new BigDecimal(range[0].trim());
                var end = new BigDecimal(range[range.length - 1].trim());
                if (Double.isFinite(start.doubleValue()) && Double.isFinite(end.doubleValue()))
                    result.putIfAbsent(id, new Effect(data, start.min(end), start.max(end), weight));
            } catch (NumberFormatException invalid) {
                // 数値を解決できない候補には支払いを発生させない。
            }
        }
        return List.copyOf(result.values());
    }

    private static Effect takeWeighted(List<Effect> candidates, RandomGenerator random) {
        long total = candidates.stream().mapToLong(Effect::weight).sum();
        long roll = random.nextLong(total);
        int index = 0;
        while (roll >= candidates.get(index).weight()) roll -= candidates.get(index++).weight();
        return candidates.remove(index);
    }

    private static JsonObject row(Effect effect, int slot, String masterId, RandomGenerator random) {
        return row(effect, slot, masterId, effect.roll(random));
    }

    private static JsonObject row(Effect effect, int slot, String masterId, Number value) {
        var row = new JsonObject();
        row.addProperty("enchantId", UUID.randomUUID().toString());
        row.addProperty("slotIndex", slot);
        row.addProperty("enchantMasterId", masterId);
        row.addProperty("effectId", effect.id());
        row.addProperty("status", text(effect.data(), "status"));
        row.addProperty("type", text(effect.data(), "type"));
        row.addProperty("value", value);
        row.addProperty("isLocked", false);
        return row;
    }

    private static JsonArray sorted(List<JsonObject> rows) {
        var result = new JsonArray();
        rows.stream().sorted(Comparator.comparingInt(row -> number(row, "slotIndex"))).forEach(result::add);
        return result;
    }
}
