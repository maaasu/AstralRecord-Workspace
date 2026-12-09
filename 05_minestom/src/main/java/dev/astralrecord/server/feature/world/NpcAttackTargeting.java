package dev.astralrecord.server.feature.world;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;

public final class NpcAttackTargeting {
    private static final double REACH = 3.0;
    private static final double ASSIST = 0.75;
    private static final BoundingBox POINT = new BoundingBox(0, 0, 0);

    private NpcAttackTargeting() {}

    public static Entity find(Player player, Pos eye, Predicate<Entity> npc) {
        Instance instance = player.getInstance();
        if (instance == null || !instance.isChunkLoaded(eye)) return null;

        Vec direction = eye.direction();
        List<Entity> candidates = new ArrayList<>();
        instance.getEntityTracker().nearbyEntitiesByChunkRange(eye, 1, EntityTracker.Target.ENTITIES,
                entity -> {
                    if (entity != player && entity.getInstance() == instance && !entity.isRemoved()
                            && entity.getEntityType() != EntityType.BLOCK_DISPLAY && !entity.isInvisible()
                            && entity.getViewers().contains(player) && npc.test(entity)) candidates.add(entity);
                });
        if (candidates.isEmpty()) return null;

        Entity closest = null;
        double best = unobstructedDistance(instance, eye, direction.mul(REACH));
        for (Entity entity : candidates) {
            BoundingBox bounds = entity.getBoundingBox();
            double padding = ASSIST;
            if (entity.getEntityMeta() instanceof InteractionMeta meta) {
                bounds = new BoundingBox(meta.getWidth(), meta.getHeight(), meta.getWidth());
                padding = 0;
            }
            Vec base = entity.getPosition().asVec();
            Vec min = base.add(bounds.relativeStart());
            Vec max = base.add(bounds.relativeEnd());
            double distance = entryDistance(eye, direction, min.sub(padding), max.add(padding), best);
            if (!Double.isFinite(distance) || (closest != null && distance == best
                    && entity.getEntityId() >= closest.getEntityId())) continue;

            if (padding > 0) {
                // 補助判定が壁の手前にはみ出していても、実体は壁の奥に隠れていることがある。
                Pos point = eye.add(direction.mul(distance));
                Vec towardBox = new Vec(Math.clamp(point.x(), min.x(), max.x()),
                        Math.clamp(point.y(), min.y(), max.y()),
                        Math.clamp(point.z(), min.z(), max.z())).sub(eye);
                if (unobstructedDistance(instance, eye, towardBox) < towardBox.length() - 1.0e-6) continue;
            }
            closest = entity;
            best = distance;
        }
        return closest;
    }

    private static double unobstructedDistance(Instance instance, Pos origin, Vec step) {
        var trace = CollisionUtils.handlePhysics(instance, instance.getChunkAt(origin), POINT,
                origin, step, null, true);
        return trace.hasCollision() ? origin.distance(trace.newPosition()) : step.length();
    }

    private static double entryDistance(Pos eye, Vec direction, Vec min, Vec max, double reach) {
        double[] origins = {eye.x(), eye.y(), eye.z()};
        double[] steps = {direction.x(), direction.y(), direction.z()};
        double[] low = {min.x(), min.y(), min.z()};
        double[] high = {max.x(), max.y(), max.z()};
        double near = 0;
        double far = reach;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(steps[axis]) < 1.0e-12) {
                if (origins[axis] < low[axis] || origins[axis] > high[axis]) return Double.POSITIVE_INFINITY;
                continue;
            }
            double first = (low[axis] - origins[axis]) / steps[axis];
            double last = (high[axis] - origins[axis]) / steps[axis];
            near = Math.max(near, Math.min(first, last));
            far = Math.min(far, Math.max(first, last));
            if (near > far) return Double.POSITIVE_INFINITY;
        }
        return near;
    }
}
