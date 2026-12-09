package dev.astralrecord.server.feature.skill.effect.legacy;

import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicTerrain;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 空中から視線へ移動し、キャラクター全体の通過経路と着地面を確認する。 */
public final class MageBlinkEffects {
    private static final double STEP = 0.25;
    private static final double EPSILON = 1.0e-6;
    private static final int[] Y_OFFSETS = {0, 1, -1};

    private MageBlinkEffects() {}

    public static boolean blink(SkillEffects.Cast cast) {
        if (!cast.present() || cast.forward().y() < -0.9
                || cast.hasCondition(cast.player(), SkillConditions.Type.FROZEN)
                || Boolean.TRUE.equals(cast.player().getTag(SkillEffects.MOVEMENT_BLOCKED))) return false;
        Player player = cast.player();
        Pos start = player.getPosition();
        Vec eye = cast.eye();
        Vec forward = cast.forward();
        double distance = Math.min(10, cast.positive("maxDistance", 10));
        double path = loadedDistance(player, cast.instance(), start, forward, distance);
        if (path < STEP) return false;
        path = clipBody(player, cast.instance(), start, forward.mul(path), path);
        Pos destination;
        if (forward.y() > 0.99) {
            destination = start.add(forward.mul(path));
        } else {
            var wall = SkillTargeting.blockHit(cast.instance(), eye, forward.mul(path));
            if (wall != null) path = Math.min(path, Math.max(0, eye.distance(wall.position()) - 0.05));
            destination = floorDestination(cast, start, path);
        }
        if (destination == null || destination.distanceSquared(start) <= EPSILON) return false;
        if (!cast.instance().getWorldBorder().inBounds(destination, player.getBoundingBox())) return false;
        var teleport = player.teleport(destination);
        if (teleport.isCompletedExceptionally() || player.getPosition().distanceSquared(start) <= EPSILON) return false;
        Vec from = start.asVec().add(0, 0.8, 0);
        Vec to = destination.asVec().add(0, 0.8, 0);
        SkillVisuals.ring(cast.instance(), from, 0.75, 18, Particle.PORTAL);
        SkillVisuals.ring(cast.instance(), to, 0.75, 18, Particle.END_ROD);
        cast.sound(from, "entity.enderman.teleport", 0.65f, 1.25f);
        cast.sound(to, "entity.enderman.teleport", 0.75f, 1.5f);
        return true;
    }

    private static Pos floorDestination(SkillEffects.Cast cast, Pos start, double path) {
        for (double distance = path; distance >= STEP; distance -= STEP) {
            Pos point = start.add(cast.forward().mul(distance));
            for (int dy : Y_OFFSETS) {
                Pos candidate = point.add(0, dy, 0);
                if (!cast.instance().isChunkLoaded(candidate)) continue;
                Vec floor = candidate.asVec().withY(candidate.blockY() - 1);
                if (!MagicTerrain.blocks(cast.instance(), floor)) continue;
                Vec aboveFloor = floor.add(0, 1.6, 0);
                var surface = SkillTargeting.blockHit(cast.instance(), aboveFloor, new Vec(0, -1.65, 0));
                if (surface == null || surface.position().y() > floor.y() + 1.5) continue;
                Pos destination = candidate.withY(surface.position().y());
                if (clearPath(cast.player(), cast.instance(), start, destination)) return destination;
            }
        }
        return null;
    }

    private static boolean clearPath(Player player, Instance world, Pos start, Pos end) {
        Vec move = end.asVec().sub(start);
        double length = move.length();
        if (length <= EPSILON) return false;
        return loadedDistance(player, world, start, move.mul(1 / length), length) >= length - EPSILON
                && clipBody(player, world, start, move, length) >= length - EPSILON;
    }

    private static double loadedDistance(Player player, Instance world, Pos start, Vec direction, double distance) {
        double clear = 0;
        var bounds = player.getBoundingBox();
        for (double sample = Math.min(STEP, distance); sample <= distance + EPSILON;
             sample = Math.min(distance, sample + STEP)) {
            Pos at = start.add(direction.mul(sample));
            if (!world.isChunkLoaded(at.add(bounds.minX(), 0, bounds.minZ()))
                    || !world.isChunkLoaded(at.add(bounds.maxX(), 0, bounds.minZ()))
                    || !world.isChunkLoaded(at.add(bounds.minX(), 0, bounds.maxZ()))
                    || !world.isChunkLoaded(at.add(bounds.maxX(), 0, bounds.maxZ()))) break;
            clear = sample;
            if (sample >= distance) break;
        }
        return clear;
    }

    private static double clipBody(Player player, Instance world, Pos start, Vec offset, double distance) {
        var movement = CollisionUtils.handlePhysics(world, world.getChunkAt(start), player.getBoundingBox(),
                start, offset, null, true);
        if (!movement.hasCollision() || movement.collisionFraction() >= 1 - EPSILON) return distance;
        return Math.max(0, distance * movement.collisionFraction() - 0.05);
    }
}
