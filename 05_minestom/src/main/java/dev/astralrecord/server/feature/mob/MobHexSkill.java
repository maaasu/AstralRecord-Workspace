package dev.astralrecord.server.feature.mob;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/** Timing for the Paper witch spell. Projectile constants are owned by the shared flight implementation. */
record MobHexSkill(double activationRange, long cooldownTicks, long castTicks) {
    private static final String ID = "mob_witch_forest_hex_bolt";

    static MobHexSkill from(JsonObject combat) {
        if (!(combat.get("skills") instanceof com.google.gson.JsonArray skills)) return null;
        for (var value : skills) {
            if (!(value instanceof JsonObject binding) || !(binding.get("id") instanceof JsonPrimitive id)
                    || !id.isString() || !ID.equals(id.getAsString())) continue;
            var params = binding.get("params");
            if (params != null && !params.isJsonNull() && (!(params instanceof JsonObject p) || p.size() != 0)) return null;
            try {
                var range = numeric(binding, "activationRange", 14).doubleValue();
                var cooldown = numeric(binding, "cooldownTicks", 48).longValueExact();
                var cast = numeric(binding, "castTimeTicks", 20).longValueExact();
                return Double.isFinite(range) && range > 0 && cooldown >= 0 && cast >= 0
                        ? new MobHexSkill(range, cooldown, cast) : null;
            } catch (RuntimeException invalid) { return null; }
        }
        return null;
    }

    private static java.math.BigDecimal numeric(JsonObject row, String name, int fallback) {
        var raw = row.get(name);
        if (raw == null || raw.isJsonNull()) return java.math.BigDecimal.valueOf(fallback);
        if (!(raw instanceof JsonPrimitive value) || !value.isNumber())
            throw new IllegalArgumentException("Invalid witch skill timing: " + name);
        return value.getAsBigDecimal();
    }
}
