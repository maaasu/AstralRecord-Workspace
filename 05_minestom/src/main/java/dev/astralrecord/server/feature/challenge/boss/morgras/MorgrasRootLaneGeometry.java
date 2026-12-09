package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;

/** Legacy 14m ground lane, truncated once to the first real collision before the warning. */
public record MorgrasRootLaneGeometry(Vec origin, Vec direction, double length) implements MorgrasAttackArea {
    public static final double LENGTH = 14, HALF_WIDTH = 1.2, MAX_VERTICAL = 1.25, DAMAGE_RATIO = .55;
    public static final int WARNING_TICKS = 25, COOLDOWN = 125;

    public static MorgrasRootLaneGeometry targeted(Point origin, Point target, ToDoubleFunction<Vec> clearDistance) {
        var vector = target.asVec().sub(origin).withY(0);
        if (!Double.isFinite(vector.lengthSquared()) || vector.lengthSquared() < .01) return null;
        var direction = vector.normalize();
        double clear = clearDistance.applyAsDouble(direction);
        if (!Double.isFinite(clear) || clear < 1) return null;
        return new MorgrasRootLaneGeometry(origin.asVec(), direction, Math.min(LENGTH, clear));
    }

    @Override public int warningTicks() { return WARNING_TICKS; }
    @Override public double damageRatio() { return DAMAGE_RATIO; }
    @Override public double knockback() { return 0; }

    @Override public boolean hits(Point target) {
        var d = target.asVec().sub(origin);
        if (!Double.isFinite(d.y()) || Math.abs(d.y()) > MAX_VERTICAL) return false;
        double along = d.x() * direction.x() + d.z() * direction.z();
        double across = d.z() * direction.x() - d.x() * direction.z();
        return along >= -1e-9 && along <= length + 1e-9 && Math.abs(across) <= HALF_WIDTH + 1e-9;
    }

    @Override public List<Vec> warning() {
        var side = new Vec(-direction.z(), 0, direction.x()).mul(HALF_WIDTH);
        var points = new ArrayList<Vec>();
        var base = origin.add(0,.1,0);
        int steps = (int)Math.ceil(length * 2);
        for (int i = 0; i <= steps; i++) {
            var center = base.add(direction.mul(length * i / steps));
            points.add(center.add(side));
            points.add(center.sub(side));
        }
        for (int i = -1; i <= 1; i++) {
            var offset = side.mul(.5 * i);
            points.add(base.add(offset));
            points.add(base.add(direction.mul(length)).add(offset));
        }
        return List.copyOf(points);
    }
}
