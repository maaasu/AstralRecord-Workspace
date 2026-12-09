package dev.astralrecord.server.feature.challenge.boss.morgras;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

public record MorgrasSlamBinding(double activationRange, long cooldownTicks) {
    public static final String SKILL = "mob_moss_zombie_moss_slam";

    public static MorgrasSlamBinding from(JsonObject master) {
        return from(master, SKILL, MorgrasSlamGeometry.RADIUS, MorgrasSlamTrack.COOLDOWN);
    }

    public static MorgrasSlamBinding rootLane(JsonObject master) {
        return from(master, "mob_moss_zombie_root_lane", MorgrasRootLaneGeometry.LENGTH, MorgrasRootLaneGeometry.COOLDOWN);
    }

    public static MorgrasSlamBinding briarRing(JsonObject master) {
        var kind = MorgrasRingGeometry.Kind.BRIAR;
        return from(master, "mob_moss_zombie_briar_ring", kind.outer, kind.cooldown);
    }

    public static MorgrasSlamBinding mossQuake(JsonObject master) {
        var kind = MorgrasRingGeometry.Kind.QUAKE;
        return from(master, "mob_moss_zombie_moss_quake", kind.outer, kind.cooldown);
    }

    public static MorgrasSlamBinding sporePool(JsonObject master) {
        return from(master, "mob_moss_zombie_spore_pool", MorgrasSporeGeometry.ACTIVATION_RANGE, MorgrasSporeGeometry.COOLDOWN);
    }

    private static MorgrasSlamBinding from(JsonObject master, String skill, double baseRange, long baseCooldown) {
        if (!(master.get("ai") instanceof JsonObject ai)
                || !(ai.get("combat") instanceof JsonObject combat)
                || !combat.has("skills") || !combat.get("skills").isJsonArray()) return null;
        for (var entry : combat.getAsJsonArray("skills")) {
            if (!(entry instanceof JsonObject binding) || !(binding.get("id") instanceof JsonPrimitive key)
                    || !key.isString() || !skill.equals(key.getAsString())) continue;
            var params = binding.get("params");
            if (params != null && !params.isJsonNull()
                    && (!(params instanceof JsonObject values) || !values.isEmpty())) return null;
            double range = readNumber(binding, "activationRange", baseRange);
            long cooldown = readTicks(binding, "cooldownTicks", baseCooldown);
            long cast = readTicks(binding, "castTimeTicks", 0);
            // Nonzero outer cast timing is intentionally not accepted before the shared mob-cast lifecycle supports it.
            return range > 0 && range <= 64 && cooldown >= 0 && cast == 0
                    ? new MorgrasSlamBinding(range, cooldown) : null;
        }
        return null;
    }

    private static double readNumber(JsonObject source, String key, double fallback) {
        var value = source.get(key);
        if (value == null || value.isJsonNull()) return fallback;
        return value instanceof JsonPrimitive number && number.isNumber() ? number.getAsDouble() : Double.NaN;
    }

    private static long readTicks(JsonObject source, String key, long fallback) {
        var value = source.get(key);
        if (value == null || value.isJsonNull()) return fallback;
        if (!(value instanceof JsonPrimitive number) || !number.isNumber()) return -1;
        try {
            int result = number.getAsBigDecimal().intValueExact();
            return result;
        } catch (NumberFormatException | ArithmeticException invalid) {
            return -1;
        }
    }
}
