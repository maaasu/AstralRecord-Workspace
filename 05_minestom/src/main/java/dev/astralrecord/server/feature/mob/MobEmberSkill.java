package dev.astralrecord.server.feature.mob;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Set;

/** Master binding for the Savanna Witch's homing spell. */
record MobEmberSkill(double activationRange, long cooldownTicks, long castTicks, double damageRatio,
                     double speed, double hitRadius, double steering,
                     long frozenTicks, double frozenChance, long burningTicks, double burningChance) {
    private static final String ID = "mob_savanna_witch_ember_bolt";
    private static final Set<String> PARAMETERS = Set.of("damageRatio", "projectileSpeed", "projectileHitRadius",
            "homingStrength", "frozenDurationTicks", "frozenChance", "burningDurationTicks", "burningChance");

    static MobEmberSkill from(JsonObject combat) {
        if (!(combat.get("skills") instanceof JsonArray skills)) return null;
        for (var value : skills) {
            if (!(value instanceof JsonObject binding) || !(binding.get("id") instanceof JsonPrimitive id)
                    || !id.isString() || !ID.equals(id.getAsString())) continue;
            var raw = binding.get("params");
            var params = raw instanceof JsonObject p ? p : new JsonObject();
            if (raw != null && !raw.isJsonNull() && !(raw instanceof JsonObject)
                    || !PARAMETERS.containsAll(params.keySet())) return null;
            try {
                double range = bounded(binding, "activationRange", 16, Double.MIN_VALUE, Double.MAX_VALUE);
                long cooldown = ticks(binding, "cooldownTicks", 48);
                long cast = ticks(binding, "castTimeTicks", 12);
                double ratio = bounded(params, "damageRatio", .75, Double.MIN_VALUE, Double.MAX_VALUE);
                double speed = bounded(params, "projectileSpeed", .85, Double.MIN_VALUE, Double.MAX_VALUE);
                double radius = bounded(params, "projectileHitRadius", .25, 0, Double.MAX_VALUE);
                double steering = bounded(params, "homingStrength", .12, 0, 1);
                long frozen = Math.round(bounded(params, "frozenDurationTicks", 20, Double.MIN_VALUE, Long.MAX_VALUE));
                long burning = Math.round(bounded(params, "burningDurationTicks", 60, Double.MIN_VALUE, Long.MAX_VALUE));
                return new MobEmberSkill(range, cooldown, cast, ratio, speed, radius, steering,
                        frozen, bounded(params, "frozenChance", 18, 0, 100),
                        burning, bounded(params, "burningChance", 24, 0, 100));
            } catch (RuntimeException invalid) { return null; }
        }
        return null;
    }

    private static java.math.BigDecimal number(JsonObject row, String key, double fallback) {
        var raw = row.get(key);
        if (raw == null || raw.isJsonNull()) return java.math.BigDecimal.valueOf(fallback);
        if (!(raw instanceof JsonPrimitive p) || !p.isNumber()) throw new IllegalArgumentException(key);
        return p.getAsBigDecimal();
    }

    private static double bounded(JsonObject row, String key, double fallback, double min, double max) {
        double value = number(row, key, fallback).doubleValue();
        if (!Double.isFinite(value) || value < min || value > max) throw new IllegalArgumentException(key);
        return value;
    }

    private static long ticks(JsonObject row, String key, long fallback) {
        long value = number(row, key, fallback).longValueExact();
        if (value < 0) throw new IllegalArgumentException(key);
        return value;
    }
}
