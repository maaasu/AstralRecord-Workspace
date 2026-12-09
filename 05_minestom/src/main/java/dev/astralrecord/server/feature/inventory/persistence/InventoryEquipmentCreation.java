package dev.astralrecord.server.feature.inventory.persistence;

import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.array;
import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.text;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Paper と同じ初期値と抽選で、所持行と一緒に保存する装備個体を作る。 */
public final class InventoryEquipmentCreation {
    private InventoryEquipmentCreation() {}

    public static JsonObject create(JsonObject model, UUID id, UUID account, String createdAt) throws IOException {
        if (!(model.get("equipment") instanceof JsonObject equipment))
            throw new IOException("装備の定義を確認できません");
        try {
            var random = ThreadLocalRandom.current();
            int durability = equipment.get("durability") instanceof JsonObject definition
                    ? Math.max(0, Objects.requireNonNullElse(InventoryStore.integer(definition, "max"), 0)) : 0;
            int runeSlots = 0;
            if (equipment.get("rune") instanceof JsonObject definition) {
                var maxSlots = definition.get("maxSlots");
                String range = maxSlots instanceof JsonObject values ? text(values, "random") : text(definition, "maxSlots");
                runeSlots = Math.max(0, integerRange(range, random));
            }
            var rollValues = new JsonArray();
            for (var element : array(equipment, "stats")) {
                if (!(element instanceof JsonObject stat)) continue;
                String status = text(stat, "status");
                if (status == null || status.isBlank()) continue;
                Bounds bounds = bounds(stat);
                if (bounds == null) continue;
                var roll = new JsonObject();
                roll.addProperty("statRollId", UUID.randomUUID().toString());
                roll.addProperty("status", status.strip());
                if (stat.get("random") instanceof JsonObject offsets) {
                    String sampled = discreteRoll(bounds.min(), offsets, random);
                    roll.addProperty("min", sampled);
                    roll.addProperty("max", sampled);
                } else {
                    roll.addProperty("min", numericRange(bounds.min(), random));
                    roll.addProperty("max", numericRange(bounds.max(), random));
                }
                roll.addProperty("sortOrder", rollValues.size());
                rollValues.add(roll);
            }
            var instance = new JsonObject();
            instance.addProperty("equipmentInstanceId", id.toString());
            instance.addProperty("accountId", account.toString());
            instance.addProperty("itemId", text(model, "id"));
            instance.addProperty("enhanceLevel", 0);
            instance.addProperty("runeMaxSlots", runeSlots);
            instance.addProperty("transcendenceRank", 0);
            instance.addProperty("durabilityMax", durability);
            instance.addProperty("durabilityValue", durability);
            instance.addProperty("isProtected", false);
            instance.addProperty("createdAt", createdAt);
            instance.add("statRolls", rollValues);
            instance.add("enchants", new JsonArray());
            instance.add("runes", new JsonArray());
            instance.add("nexusOrigins", new JsonArray());
            instance.add("nexusRegisteredBooks", new JsonArray());
            return instance;
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new IOException("装備の初期値を確定できません", invalid);
        }
    }

    private record Bounds(String min, String max) {}

    private static Bounds bounds(JsonObject stat) {
        var value = stat.get("value");
        String min = null;
        String max = null;
        if (value instanceof JsonObject obj) {
            min = text(obj, "min");
            max = text(obj, "max");
        } else if (value != null && value.isJsonPrimitive()) {
            String[] parts = endpoints(value.getAsString());
            min = parts[0];
            max = parts[parts.length - 1];
        }
        if (min == null || min.isBlank()) min = text(stat, "min");
        if (max == null || max.isBlank()) max = text(stat, "max");
        if (min == null || min.isBlank()) min = max;
        if (max == null || max.isBlank()) max = min;
        return min == null || min.isBlank() ? null : new Bounds(min, max);
    }

    private static String discreteRoll(String base, JsonObject offsets, ThreadLocalRandom random) {
        var minimum = new BigDecimal(text(offsets, "offsetMin"));
        var maximum = new BigDecimal(text(offsets, "offsetMax"));
        var step = new BigDecimal(text(offsets, "step"));
        double zeroChance = Double.parseDouble(Objects.requireNonNullElse(text(offsets, "zeroChance"), "0"));
        if (zeroChance > 0 && random.nextDouble() < zeroChance) return "0";
        long candidates = Math.addExact(maximum.subtract(minimum).divide(step).longValueExact(), 1);
        return plain(new BigDecimal(base).add(minimum).add(step.multiply(BigDecimal.valueOf(random.nextLong(candidates)))));
    }

    private static int integerRange(String value, ThreadLocalRandom random) {
        String[] parts = endpoints(Objects.requireNonNullElse(value, "0"));
        int first = Integer.parseInt(parts[0]);
        if (parts.length == 1) return first;
        int second = Integer.parseInt(parts[1]);
        return (int) random.nextLong(Math.min(first, second), (long) Math.max(first, second) + 1);
    }

    private static String numericRange(String value, ThreadLocalRandom random) {
        String[] parts = endpoints(value);
        if (parts.length == 1) return plain(new BigDecimal(parts[0]));
        try {
            return Integer.toString(integerRange(value, random));
        } catch (NumberFormatException decimalBounds) {
            var first = new BigDecimal(parts[0]);
            var second = new BigDecimal(parts[1]);
            var minimum = first.min(second);
            var width = first.max(second).subtract(minimum);
            return plain(minimum.add(width.multiply(BigDecimal.valueOf(random.nextDouble())))
                    .setScale(4, RoundingMode.HALF_UP));
        }
    }

    private static String[] endpoints(String value) {
        return value.strip().split("\\s*[~～]\\s*", 2);
    }

    private static String plain(BigDecimal number) { return number.stripTrailingZeros().toPlainString(); }
}
