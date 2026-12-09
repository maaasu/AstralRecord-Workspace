package dev.astralrecord.server.feature.mob;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.util.Set;

/** The ground circle is a separate skill and cooldown, not part of a projectile. */
record MobGroveSkill(double activationRange, long cooldownTicks, long castTicks, double radius, double damageRatio) {
    static final String ID = "mob_eriva_starhorn_grove_circle";
    private static final Set<String> PARAMETERS = Set.of("radius", "damageRatio");

    static MobGroveSkill from(JsonObject combat) {
        if (!(combat.get("skills") instanceof JsonArray skills)) return null;
        for (var value : skills) {
            if (!(value instanceof JsonObject binding) || !(binding.get("id") instanceof JsonPrimitive id)
                    || !id.isString() || !ID.equals(id.getAsString())) continue;
            var raw = binding.get("params");
            var params = raw instanceof JsonObject p ? p : new JsonObject();
            if ((raw != null && !raw.isJsonNull() && !(raw instanceof JsonObject))
                    || !PARAMETERS.containsAll(params.keySet())) return null;
            try {
                double range = number(binding, "activationRange", 9).doubleValue();
                long cooldown = number(binding, "cooldownTicks", 100).longValueExact();
                long cast = number(binding, "castTimeTicks", 20).longValueExact();
                double radius = number(params, "radius", 2.5).doubleValue();
                double ratio = number(params, "damageRatio", .8).doubleValue();
                return Double.isFinite(range) && range > 0 && cooldown >= 0 && cast >= 0
                        && radius >= .5 && radius <= 5 && ratio >= .01 && ratio <= 2
                        ? new MobGroveSkill(range, cooldown, cast, radius, ratio) : null;
            } catch (RuntimeException invalid) { return null; }
        }
        return null;
    }

    private static BigDecimal number(JsonObject row, String key, double fallback) {
        var raw = row.get(key);
        if (raw == null || raw.isJsonNull()) return BigDecimal.valueOf(fallback);
        if (!(raw instanceof JsonPrimitive p) || !p.isNumber()) throw new IllegalArgumentException(key);
        return p.getAsBigDecimal();
    }
}
