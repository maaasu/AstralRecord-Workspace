package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.ArrayList;
import java.util.List;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;

/** Shared warning and impact geometry for Morgras's stationary frontal slam. */
public record MorgrasSlamGeometry(Vec origin, Vec direction) implements MorgrasAttackArea {
    public static final double RADIUS = 3.5;
    public static final double MAX_VERTICAL = 1.25;
    public static final int WARNING_TICKS = 30;
    public static final double DAMAGE_RATIO = .80;
    public static final double KNOCKBACK = .35;
    private static final double HALF_ANGLE = Math.PI / 4;
    private static final double COS_ANGLE = Math.cos(HALF_ANGLE);

    public static MorgrasSlamGeometry targeted(Point origin, Point target, Vec currentDirection) {
        Vec delta = target.asVec().sub(origin).withY(0);
        if (delta.lengthSquared() > RADIUS * RADIUS) return null;
        if (delta.lengthSquared() < .01) delta = currentDirection.withY(0);
        if (delta.lengthSquared() < .01 || !Double.isFinite(delta.lengthSquared())) return null;
        return new MorgrasSlamGeometry(origin.asVec(), delta.normalize());
    }

    @Override public int warningTicks() { return WARNING_TICKS; }
    @Override public double damageRatio() { return DAMAGE_RATIO; }
    @Override public double knockback() { return KNOCKBACK; }

    @Override public boolean hits(Point p) {
        var delta = p.asVec().sub(origin);
        if (!Double.isFinite(delta.y()) || Math.abs(delta.y()) > MAX_VERTICAL) return false;
        var horizontal = delta.withY(0);
        double square = horizontal.lengthSquared();
        return square <= RADIUS * RADIUS + 1e-9 && horizontal.dot(direction) + 1e-9 >= Math.sqrt(square) * COS_ANGLE;
    }

    @Override public List<Vec> warning() {
        var points = new ArrayList<Vec>(63);
        double base = Math.atan2(direction.z(), direction.x());
        for (int row = 1; row <= 3; row++) {
            double reach = RADIUS * row / 3;
            int steps = 8 + row * 4;
            for (int step = 0; step <= steps; step++) {
                points.add(offset(base - HALF_ANGLE + 2 * HALF_ANGLE * step / steps, reach));
            }
        }
        for (int sign : new int[] {-1, 1}) for (double radius = .5; radius < RADIUS; radius += .5) {
            points.add(offset(base + HALF_ANGLE * sign, radius));
        }
        return List.copyOf(points);
    }

    private Vec offset(double angle, double distance) {
        return origin.add(Math.cos(angle) * distance, .1, Math.sin(angle) * distance);
    }
}
