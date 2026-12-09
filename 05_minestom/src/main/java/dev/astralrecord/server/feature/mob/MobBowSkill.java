package dev.astralrecord.server.feature.mob;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Set;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;

record MobBowSkill(double activationRange, long cooldownTicks, long castTicks,
                   double damageRatio, double projectileSpeed, double hitRadius) {
    private static final String ID = "mob_skeleton_bow_shot";
    private static final Set<String> PARAMETERS = Set.of("damageRatio", "projectileSpeed", "projectileHitRadius");

    static MobBowSkill from(JsonObject combat) {
        if (!combat.has("skills") || !combat.get("skills").isJsonArray()) return null;
        for (var raw : combat.getAsJsonArray("skills")) {
            if (!(raw instanceof JsonObject binding) || !(binding.get("id") instanceof JsonPrimitive id)
                    || !id.isString() || !ID.equals(id.getAsString())) continue;
            var params = binding.get("params") instanceof JsonObject values ? values : new JsonObject();
            if (!PARAMETERS.containsAll(params.keySet())) return null;
            double range = number(binding, "activationRange", 16), ratio = number(params, "damageRatio", .85);
            double speed = number(params, "projectileSpeed", 1.25), radius = number(params, "projectileHitRadius", .20);
            long cooldown = ticks(binding, "cooldownTicks", 36), cast = ticks(binding, "castTimeTicks", 12);
            return range > 0 && ratio > 0 && speed > 0 && radius >= 0 && cooldown >= 0 && cast >= 0
                    ? new MobBowSkill(range, cooldown, cast, ratio, speed, radius) : null;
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

    static double entry(Vec origin, Vec delta, LivingEntity target, double radius) {
        var base = target.getPosition();
        var box = target.getBoundingBox();
        return entry(origin, delta,
                base.asVec().add(box.minX() - radius, box.minY() - radius, box.minZ() - radius),
                base.asVec().add(box.maxX() + radius, box.maxY() + radius, box.maxZ() + radius));
    }

    /** 矢が1tickに進む区間と当たり判定の最初の交点。0-1の距離割合を返す。 */
    static double entry(Vec origin, Vec delta, Vec min, Vec max) {
        double near = 0d, far = 1d;
        for (int axis = 0; axis < 3; axis++) {
            double start = axis == 0 ? origin.x() : axis == 1 ? origin.y() : origin.z();
            double step = axis == 0 ? delta.x() : axis == 1 ? delta.y() : delta.z();
            double lo = axis == 0 ? min.x() : axis == 1 ? min.y() : min.z();
            double hi = axis == 0 ? max.x() : axis == 1 ? max.y() : max.z();
            if (Math.abs(step) < 1e-8) {
                if (start < lo || start > hi) return Double.POSITIVE_INFINITY;
                continue;
            }
            double a = (lo - start) / step, b = (hi - start) / step;
            near = Math.max(near, Math.min(a, b));
            far = Math.min(far, Math.max(a, b));
            if (near > far) return Double.POSITIVE_INFINITY;
        }
        return near;
    }
}
