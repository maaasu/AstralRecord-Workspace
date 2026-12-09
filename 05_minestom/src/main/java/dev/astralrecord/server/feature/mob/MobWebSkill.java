package dev.astralrecord.server.feature.mob;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Set;

record MobWebSkill(double activationRange, long cooldownTicks, long castTicks,
                   double damageRatio, double projectileSpeed, double hitRadius, double weaknessChance, long weaknessTicks) {
    private static final String ID = "mob_forest_spider_web_shot";
    private static final Set<String> PARAMETERS = Set.of("damageRatio", "projectileSpeed", "projectileHitRadius", "weaknessChance", "weaknessDurationTicks");

    static MobWebSkill from(JsonObject combat) {
        if (!combat.has("skills") || !combat.get("skills").isJsonArray()) return null;
        for (var raw : combat.getAsJsonArray("skills")) {
            if (!(raw instanceof JsonObject binding) || !(binding.get("id") instanceof JsonPrimitive id)
                    || !id.isString() || !ID.equals(id.getAsString())) continue;
            var params = binding.get("params") instanceof JsonObject values ? values : new JsonObject();
            if (!PARAMETERS.containsAll(params.keySet())) return null;
            double range = number(binding, "activationRange", 9), ratio = number(params, "damageRatio", .75);
            double speed = number(params, "projectileSpeed", .90), radius = number(params, "projectileHitRadius", .25);
            long cooldown = ticks(binding, "cooldownTicks", 40), cast = ticks(binding, "castTimeTicks", 10);
            double chance = number(params, "weaknessChance", 25);
            double duration = number(params, "weaknessDurationTicks", 100);
            return range > 0 && ratio > 0 && speed > 0 && radius >= 0 && cooldown >= 0 && cast >= 0 && radius <= 2 && chance >= 0 && chance <= 100 && duration >= 1 && duration <= 600
                    ? new MobWebSkill(range, cooldown, cast, ratio, speed, radius, chance, Math.round(duration)) : null;
        }
        return null;
    }

    private static double number(JsonObject source, String key, double fallback) {
        if (!source.has(key) || source.get(key).isJsonNull()) return fallback;
        if (!(source.get(key) instanceof JsonPrimitive value) || !value.isNumber()) return Double.NaN;
        double result = value.getAsDouble();
        return Double.isFinite(result) ? result : Double.NaN;
    }

    private static long ticks(JsonObject source, String key, long fallback) {
        if (!source.has(key) || source.get(key).isJsonNull()) return fallback;
        if (!(source.get(key) instanceof JsonPrimitive value) || !value.isNumber()) return -1;
        try { return value.getAsBigDecimal().longValueExact(); }
        catch (ArithmeticException | NumberFormatException invalid) { return -1; }
    }
}
