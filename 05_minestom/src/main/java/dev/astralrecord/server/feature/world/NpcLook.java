package dev.astralrecord.server.feature.world;

import com.google.gson.JsonElement;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.EntityTracker;

final class NpcLook {
    private static final int RANGE = 8;

    private NpcLook() {}

    static boolean stationary(JsonElement behavior) {
        if (behavior == null || !behavior.isJsonPrimitive() || !behavior.getAsJsonPrimitive().isString())
            return true;
        return switch (behavior.getAsString().strip().toUpperCase(java.util.Locale.ROOT)) {
            case "WANDER", "PATROL" -> false;
            default -> true;
        };
    }

    static Pos aim(Pos from, double eyeHeight, Point target) {
        var eye = from.add(0, eyeHeight, 0);
        if (target.distanceSquared(eye) < 1e-6) return from;
        return from.withDirection(target.asVec().sub(eye));
    }

    static void update(LivingEntity npc, Predicate<Player> gameplay) {
        var instance = npc.getInstance();
        if (instance == null || npc.isRemoved() || instance.getPlayers().isEmpty() || npc.getViewers().isEmpty()) return;
        var origin = npc.getPosition();
        Player[] closest = {null};
        double[] best = {RANGE * RANGE};
        instance.getEntityTracker().nearbyEntities(origin, RANGE, EntityTracker.Target.PLAYERS, candidate -> {
            if (candidate.getInstance() != instance || !candidate.isOnline() || candidate.isDead()) return;
            var distance = origin.distanceSquared(candidate.getPosition());
            if (distance > best[0] || distance == best[0] && closest[0] != null
                    && candidate.getEntityId() >= closest[0].getEntityId()) return;
            if (!npc.getViewers().contains(candidate) || !gameplay.test(candidate)) return;
            if (!npc.hasLineOfSight(candidate)) return;
            closest[0] = candidate;
            best[0] = distance;
        });
        var target = closest[0];
        if (target == null || target.getInstance() != instance) return;
        var facing = aim(origin, npc.getEyeHeight(), target.getPosition().add(0, target.getEyeHeight(), 0));
        if (Math.abs(Math.IEEEremainder(facing.yaw() - origin.yaw(), 360)) > 1f
                || Math.abs(Math.IEEEremainder(facing.yaw() - npc.getHeadRotation(), 360)) > 1f
                || Math.abs(facing.pitch() - origin.pitch()) > 1f) {
            npc.setView(facing.yaw(), facing.pitch());
        }
    }
}
