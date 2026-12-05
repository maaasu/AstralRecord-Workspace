package dev.astralrecord.dev2.feature.skill.effect;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

final class SkillMovement {
    private static final double SEARCH_STEP = 0.25;
    private static final double EPSILON = 1.0e-8;
    private static final double[] BODY_HORIZONTAL = {-0.3, 0, 0.3};
    private static final double[] BODY_HEIGHT = {0.1, 0.9, 1.7};
    private static final int[] Y_STEPS = {0, 1, -1};
    private static final Tag<Boolean> RECENT_KNOCKBACK = Tag.Transient("astralrecord.skill.recent_knockback");

    private SkillMovement() {}

    static Vec backstep(SkillEffects.Cast cast, double range) {
        return move(cast, range, true);
    }

    static Vec dash(SkillEffects.Cast cast, double range) {
        return move(cast, range, false);
    }

    static Vec backstepVelocity(SkillEffects.Cast cast, double speed) {
        Player player = cast.player();
        if (!cast.present() || Boolean.TRUE.equals(player.getTag(SkillEffects.MOVEMENT_BLOCKED))) return null;
        Vec velocity = player.getPosition().withPitch(0).direction().mul(-speed);
        player.setVelocity(velocity.mul(20));
        return velocity;
    }

    static void applyMobVelocity(SkillEffects.Cast cast, LivingEntity target, Vec velocity) {
        Instance world = cast.instance();
        if (!cast.present() || !cast.targeting().canHit(world, target)
                || Boolean.TRUE.equals(target.getTag(RECENT_KNOCKBACK)) || velocity.lengthSquared() <= 1.0e-12) return;
        var stats = target.getTag(SkillEffects.TARGET_STATS);
        double resistance = stats == null ? 0 : SkillDamage.value(stats, "KNOCKBACK_RESISTANCE", 0);
        double multiplier = 1 - Math.clamp(resistance, 0, 100) / 100;
        if (multiplier <= 0) return;
        target.setTag(RECENT_KNOCKBACK, true);
        target.setVelocity(target.getVelocity().add(velocity.mul(20 * multiplier)));
        world.scheduler().scheduleTask(() -> target.removeTag(RECENT_KNOCKBACK),
                TaskSchedule.tick(4), TaskSchedule.stop());
    }

    private static Vec move(SkillEffects.Cast cast, double range, boolean backwards) {
        Player player = cast.player();
        if (Boolean.TRUE.equals(player.getTag(SkillEffects.MOVEMENT_BLOCKED))) return null;
        Pos start = player.getPosition();
        Vec direction = start.withPitch(0).direction();
        if (backwards) direction = direction.neg();
        Pos destination = destination(cast.instance(), start, direction, range);
        if (destination == null || !cast.present()) return null;
        var teleport = player.teleport(destination);
        if (teleport.isCompletedExceptionally() || player.getPosition().distanceSquared(start) <= EPSILON) return null;
        return player.getPosition().asVec();
    }

    private static Pos destination(Instance instance, Pos start, Vec direction, double maxDistance) {
        double clear = 0;
        for (double distance = Math.min(SEARCH_STEP, maxDistance); distance <= maxDistance + EPSILON;
             distance = Math.min(maxDistance, distance + SEARCH_STEP)) {
            if (!bodyClear(instance, start.add(direction.mul(distance)))) break;
            clear = distance;
            if (distance >= maxDistance) break;
        }
        for (double distance = clear; distance >= SEARCH_STEP; distance -= SEARCH_STEP) {
            Pos horizontal = start.add(direction.mul(distance));
            for (int dy : Y_STEPS) {
                Pos candidate = horizontal.add(0, dy, 0);
                Pos floor = candidate.add(0, -1, 0);
                if (instance.isChunkLoaded(floor) && collides(instance, floor) && bodyClear(instance, candidate)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private static boolean bodyClear(Instance instance, Pos position) {
        if (!instance.getWorldBorder().inBounds(position)) return false;
        for (double x : BODY_HORIZONTAL) {
            for (double z : BODY_HORIZONTAL) {
                for (double y : BODY_HEIGHT) {
                    Pos sample = position.add(x, y, z);
                    if (!instance.isChunkLoaded(sample) || collides(instance, sample)) return false;
                }
            }
        }
        return true;
    }

    private static boolean collides(Instance instance, Pos point) {
        var shape = instance.getBlock(point).collisionShape();
        return !shape.relativeStart().samePoint(shape.relativeEnd());
    }
}
