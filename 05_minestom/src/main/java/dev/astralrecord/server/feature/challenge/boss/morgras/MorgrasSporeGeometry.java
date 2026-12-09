package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.ArrayList;
import java.util.List;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;

/** Once the target's floor is resolved, the spore warning and burst never follow that player. */
public record MorgrasSporeGeometry(Vec origin, Vec direction) implements MorgrasAttackArea {
    public static final double RADIUS = 2, MIN_DISTANCE = 4, ACTIVATION_RANGE = 12;
    public static final int COOLDOWN = 200, WARNING_TICKS = 30;

    public static MorgrasSporeGeometry place(Point boss, Vec floor, Vec facing) {
        if (floor == null || Math.abs(boss.y() - floor.y()) > MorgrasSlamGeometry.MAX_VERTICAL) return null;
        var delta = floor.sub(boss).withY(0);
        if (!Double.isFinite(delta.lengthSquared()) || delta.lengthSquared() < MIN_DISTANCE * MIN_DISTANCE) return null;
        // This move does not turn the body towards the remote circle.
        return new MorgrasSporeGeometry(floor, facing);
    }

    @Override public int warningTicks() { return WARNING_TICKS; }
    @Override public double damageRatio() { return .6; }
    @Override public double knockback() { return 0; }

    @Override public boolean hits(Point target) {
        var delta = target.asVec().sub(origin);
        return Math.abs(delta.y()) <= MorgrasSlamGeometry.MAX_VERTICAL
                && delta.withY(0).lengthSquared() <= RADIUS * RADIUS + 1e-9;
    }

    @Override public List<Vec> warning() {
        var points = new ArrayList<Vec>(56);
        for (int ring = 0; ring < 2; ring++) {
            int steps = ring == 0 ? 40 : 16;
            double radius = ring == 0 ? RADIUS : RADIUS * .5;
            for (int i = 0; i < steps; i++) {
                double angle = (Math.TAU * i) / steps;
                points.add(origin.add(Math.cos(angle) * radius, .1, Math.sin(angle) * radius));
            }
        }
        return List.copyOf(points);
    }
}
