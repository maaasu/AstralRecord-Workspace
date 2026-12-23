package dev.astralrecord.server.feature.player.status;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** 取得済みの装備個体とマスターから、最大HPに関係する寄与だけを求める。 */
record EquipmentHealth(UUID instanceId, boolean subweapon, boolean disablesSubweapon, Bonus bonus, String setId) {
    private static final JsonArray EMPTY = new JsonArray();
    private static final Set<String> HEALTH_STATS = Set.of("MAX_HEALTH", "VITALITY");

    static EquipmentHealth resolve(JsonObject instance, Requirements requirements, Function<String, JsonObject> itemMaster) {
        UUID id = instanceId(instance);
        JsonObject equipment = definition(instance, itemMaster);
        if (id == null || equipment == null) return null;

        JsonArray statusRequirements = array(equipment, "requiredStatuses");
        boolean allowed = requirements.allows(equipment, statusRequirements);
        String slot = text(equipment, "slot").strip();
        // Paperは能力値条件のある両手武器だけ、補助装備の抑止にも装備条件の判定を使う。
        boolean disablesSubweapon = "WEAPON".equalsIgnoreCase(slot)
                && "TWO".equalsIgnoreCase(text(equipment, "handType").strip())
                && (statusRequirements.isEmpty() || allowed);
        boolean contributes = allowed && durable(instance);
        Map<String, Range> contributions = contributes
                ? collectBonus(instance, equipment, itemMaster, HEALTH_STATS) : Map.of();
        return new EquipmentHealth(id, "SUBWEAPON".equalsIgnoreCase(slot) || "OFF_HAND".equalsIgnoreCase(slot), disablesSubweapon,
                new Bonus(contributions.getOrDefault("MAX_HEALTH", Range.ZERO),
                        contributions.getOrDefault("VITALITY", Range.ZERO)),
                contributes ? text(equipment, "setId").strip() : "");
    }

    static UUID instanceId(JsonObject instance) {
        try {
            return UUID.fromString(text(instance, "equipmentInstanceId"));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static JsonObject definition(JsonObject instance, Function<String, JsonObject> itemMaster) {
        String itemId = text(instance, "itemId");
        return itemId.isBlank() ? null : object(itemMaster.apply(itemId), "equipment");
    }

    static boolean durable(JsonObject instance) {
        return integer(instance, "durabilityMax", 0) <= 0 || integer(instance, "durabilityValue", 0) > 0;
    }

    record Requirements(int level, String classId, int classLevel, double primaryBase, Map<String, Double> classBonuses) {
        private static final Set<String> PRIMARY = Set.of("STRENGTH", "DEXTERITY", "INTELLIGENCE", "VITALITY", "AGILITY", "LUCK");

        boolean allows(JsonObject equipment) {
            return allows(equipment, array(equipment, "requiredStatuses"));
        }

        boolean allows(JsonObject equipment, JsonArray statuses) {
            if (level < integer(equipment, "requiredLevel", 0)) return false;
            JsonArray classes = array(equipment, "requiredClasses");
            if (!classes.isEmpty() && !matchesClass(classes)) return false;
            for (JsonElement entry : statuses) {
                if (!(entry instanceof JsonObject condition)) return false;
                String status = statusName(text(condition, "status"));
                Double minimum = number(text(condition, "value"));
                if (!PRIMARY.contains(status) || minimum == null
                        || primaryBase + classBonuses.getOrDefault(status, 0d) < minimum) return false;
            }
            return true;
        }

        private boolean matchesClass(JsonArray classes) {
            for (JsonElement entry : classes) {
                if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()
                        && classId.equalsIgnoreCase(entry.getAsString())) return true;
                if (entry instanceof JsonObject condition) {
                    String required = text(condition, "classId");
                    if (required.isEmpty()) required = text(condition, "class");
                    if (classId.equalsIgnoreCase(required) && classLevel >= Math.max(1, integer(condition, "level", 1))) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    static Map<String, Range> collectBonus(JsonObject instance, JsonObject equipment, Function<String, JsonObject> itemMaster,
                                           Set<String> supported) {
        JsonArray definitions = array(equipment, "stats");
        var enhancements = enhancements(equipment, integer(instance, "enhanceLevel", 0), supported);
        var optionalMultipliers = takeOptionalMultipliers(definitions, enhancements);
        var totals = new HashMap<String, Amounts>();
        for (JsonElement element : array(instance, "statRolls")) {
            if (!(element instanceof JsonObject roll)) continue;
            String status = text(roll, "status");
            String stat = statusName(status);
            if (!supported.contains(stat)) continue;

            JsonObject definition = findDefinition(definitions, status, integer(roll, "sortOrder", 0));
            Range range = new Range(rollBound(roll, "min"), rollBound(roll, "max"));
            Range multiplier = optionalMultipliers.get(stat);
            if (multiplier != null && optionalFlat(definition)) range = range.multiply(multiplier);
            totals.computeIfAbsent(stat, ignored -> new Amounts()).add(isScalar(definition), range);
        }
        if (supported.contains("FISHING_LEVEL") && !totals.containsKey("FISHING_LEVEL")) {
            // Paper は旧個体にレベルの roll がない場合だけ、マスターのレベルを補う。
            for (var raw : definitions) {
                if (!(raw instanceof JsonObject definition)
                        || !"FISHING_LEVEL".equals(statusName(text(definition, "status")))) continue;
                Range range = definitionRange(definition);
                if (range != null)
                    totals.computeIfAbsent("FISHING_LEVEL", ignored -> new Amounts()).add(isScalar(definition), range);
            }
        }
        enhancements.forEach((stat, amount) -> {
            Amounts total = totals.computeIfAbsent(stat, ignored -> new Amounts());
            if (amount.flat != null) total.add(false, amount.flat);
            if (amount.scalar != null) total.add(true, amount.scalar);
        });
        for (JsonElement element : array(instance, "enchants")) {
            if (!(element instanceof JsonObject enchant)) continue;
            String stat = statusName(text(enchant, "status"));
            if (!supported.contains(stat)) continue;
            Double value = number(text(enchant, "value"));
            double amount = value == null ? 0d : value;
            totals.computeIfAbsent(stat, ignored -> new Amounts()).add(isScalar(enchant), new Range(amount, amount));
        }
        for (JsonElement element : array(instance, "runes")) {
            if (!(element instanceof JsonObject attached)) continue;
            String runeId = text(attached, "itemId");
            if (runeId.isBlank()) continue;
            JsonObject rune = object(itemMaster.apply(runeId), "rune");
            for (JsonElement entry : array(rune, "stats")) {
                if (!(entry instanceof JsonObject definition)) continue;
                String stat = statusName(text(definition, "status"));
                Range range = definitionRange(definition);
                if (supported.contains(stat) && range != null) {
                    totals.computeIfAbsent(stat, ignored -> new Amounts()).add(isScalar(definition), range);
                }
            }
        }
        var resolved = new HashMap<String, Range>();
        totals.forEach((stat, amount) -> resolved.put(stat, resolve(amount)));
        return resolved;
    }

    private static Map<String, Amounts> enhancements(JsonObject equipment, int enhanceLevel, Set<String> supported) {
        var result = new HashMap<String, Amounts>();
        if (enhanceLevel <= 0) return result;
        for (JsonElement element : array(object(equipment, "enhance"), "levels")) {
            if (!(element instanceof JsonObject level) || integer(level, "level", Integer.MAX_VALUE) > enhanceLevel) continue;
            for (JsonElement entry : array(level, "statIncrease")) {
                if (!(entry instanceof JsonObject increase)) continue;
                String stat = statusName(text(increase, "status"));
                if (!supported.contains(stat)) continue;
                Range amount = definitionRange(increase);
                result.computeIfAbsent(stat, ignored -> new Amounts())
                        .addEnhancement(isScalar(increase), amount == null ? Range.ZERO : amount);
            }
        }
        return result;
    }

    private static Map<String, Range> takeOptionalMultipliers(JsonArray definitions, Map<String, Amounts> enhancements) {
        var multipliers = new HashMap<String, Range>();
        for (JsonElement element : definitions) {
            if (!(element instanceof JsonObject definition) || !optionalFlat(definition)) continue;
            String stat = statusName(text(definition, "status"));
            Amounts amount = enhancements.get(stat);
            if (amount == null || amount.scalar == null) continue;
            multipliers.put(stat, amount.scalar);
            amount.scalar = null;
        }
        return multipliers;
    }

    private static JsonObject findDefinition(JsonArray definitions, String status, int sortOrder) {
        if (0 <= sortOrder && sortOrder < definitions.size() && definitions.get(sortOrder) instanceof JsonObject definition
                && status.strip().equalsIgnoreCase(text(definition, "status").strip())) return definition;
        for (JsonElement element : definitions) {
            if (element instanceof JsonObject definition && status.strip().equalsIgnoreCase(text(definition, "status").strip())) return definition;
        }
        return null;
    }

    private static boolean optionalFlat(JsonObject definition) {
        Double zeroChance = number(text(object(definition, "random"), "zeroChance"));
        return !isScalar(definition) && zeroChance != null && zeroChance > 0;
    }

    private static boolean isScalar(JsonObject definition) {
        return "SCALAR".equalsIgnoreCase(text(definition, "type").strip());
    }

    private static Range definitionRange(JsonObject definition) {
        String[] values = text(definition, "value").split("~", 2);
        Double first = number(values[0]);
        if (first == null) return null;
        Double second = values.length == 2 ? number(values[1]) : first;
        return new Range(first, second == null ? first : second);
    }

    private static double rollBound(JsonObject roll, String key) {
        Double value = number(text(roll, key).split("~", 2)[0]);
        return value == null ? 0d : value;
    }

    private static Double number(String value) {
        if (value.isBlank()) return null;
        try {
            double parsed = Double.parseDouble(value.strip());
            return Double.isFinite(parsed) ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static int integer(JsonObject object, String key, int fallback) {
        String value = text(object, key);
        try {
            return value.isEmpty() ? fallback : Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    static String text(JsonObject object, String key) {
        return object != null && object.get(key) instanceof JsonPrimitive value ? value.getAsString() : "";
    }

    private static JsonObject object(JsonObject parent, String key) {
        return parent != null && parent.get(key) instanceof JsonObject child ? child : null;
    }

    private static JsonArray array(JsonObject parent, String key) {
        return parent != null && parent.get(key) instanceof JsonArray child ? child : EMPTY;
    }

    private static String statusName(String raw) {
        return raw.strip().replace(' ', '_').replace('-', '_').toUpperCase(Locale.ROOT);
    }

    record Bonus(Range health, Range vitality) {
        static final Bonus ZERO = new Bonus(Range.ZERO, Range.ZERO);

        Bonus plus(Bonus other) {
            return new Bonus(health.plus(other.health), vitality.plus(other.vitality));
        }
    }

    record Range(double min, double max) {
        static final Range ZERO = new Range(0d, 0d);

        Range plus(Range other) {
            return new Range(min + other.min, max + other.max);
        }

        Range ordered() {
            return new Range(Math.min(min, max), Math.max(min, max));
        }

        Range multiply(Range other) {
            double a = min * other.min, b = min * other.max;
            double c = max * other.min, d = max * other.max;
            return new Range(Math.min(Math.min(a, b), Math.min(c, d)), Math.max(Math.max(a, b), Math.max(c, d)));
        }

        double average() {
            return (min + max) / 2d;
        }
    }

    private static Range resolve(Amounts amount) {
        if (amount == null || amount.flat == null) return Range.ZERO;
        return amount.scalar == null ? amount.flat : amount.flat.multiply(amount.scalar);
    }

    private static final class Amounts {
        private Range flat;
        private Range scalar;

        void add(boolean isScalar, Range value) {
            Range ordered = value.ordered();
            if (isScalar) scalar = ordered;
            else flat = flat == null ? ordered : flat.plus(ordered);
        }

        void addEnhancement(boolean isScalar, Range value) {
            if (isScalar) scalar = scalar == null ? value : scalar.plus(value);
            else flat = flat == null ? value : flat.plus(value);
        }
    }
}
