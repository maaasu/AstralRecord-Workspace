package dev.astralrecord.server.feature.challenge.boss.morgras;

import dev.astralrecord.server.feature.skill.effect.MorgrasSlamDamage;
import java.util.List;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;

/** Computes escape safety for current combat targets, with the arena topology fixed for this request. */
public final class MorgrasSlamRetreat {
    public record Subject(Vec feet, double width, double height, double speed, boolean halfSteps, boolean blocked) {}
    public record Body(Vec at, double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {
        public MorgrasEscapeSearch.Obstacle blocks(int floorY, double headroom) {
            if (at.y() + maxY <= floorY || at.y() + minY >= floorY + headroom) return null;
            return new MorgrasEscapeSearch.Obstacle(at.x() + minX, at.x() + maxX, at.z() + minZ, at.z() + maxZ);
        }
    }

    public static boolean anyInDangerCanNotRetreat(Instance world, Predicate<Point> room, MorgrasAttackArea fan,
                                           Body boss, List<Subject> targets) {
        if (!room.test(fan.origin())) return true;
        var terrain = new MorgrasEscapeTerrain(world, room);
        for (var target : targets) {
            var feet = target.feet();
            if (!room.test(feet) || !fan.hits(feet)) continue;
            if (target.blocked() || !safeRoute(world, terrain, boss, fan, target)) return true;
        }
        return false;
    }

    private static boolean safeRoute(Instance world, MorgrasEscapeTerrain terrain, Body boss, MorgrasAttackArea fan, Subject player) {
        var at = MorgrasSlamDamage.groundBelow(world, player.feet());
        if (at == null) return false;
        // X/Z are preserved: quantizing the position on the edge of a block can create a fictitious exit.
        double y = Math.rint(at.y() * 2) / 2;
        int floorY = (int)Math.floor(y);
        if (Math.abs(y - at.y()) > .02 || !player.halfSteps() && y - floorY > .01) return false;
        double budget = Math.max(0, fan.warningTicks() - 6) * .16
                * Math.clamp(player.speed() / .1, 0, 1);
        int headroom = Math.max(2, (int)Math.ceil(player.height()));
        return MorgrasEscapeSearch.canEscape(new Vec(at.x(), y, at.z()), player.width() * .5, budget,
                fan::hits, terrain.floorAt(floorY, headroom, player.halfSteps()), boss.blocks(floorY, player.height()));
    }
}
