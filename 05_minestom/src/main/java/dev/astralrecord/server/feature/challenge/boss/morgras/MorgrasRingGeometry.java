package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;

/** Shared, immutable geometry for the two legacy rings. Only an escapable scale is fixed. */
public record MorgrasRingGeometry(Kind kind, Vec origin, Vec direction, double scale) implements MorgrasAttackArea {
    public enum Kind {
        BRIAR(2.8, 7, 30, .6, 0, 155),
        QUAKE(0, 4.5, 40, .9, .55, 300);

        public final double inner, outer, damage, knockback;
        public final int warning, cooldown;
        Kind(double inner, double outer, int warning, double damage, double knockback, int cooldown) {
            this.inner = inner; this.outer = outer; this.warning = warning;
            this.damage = damage; this.knockback = knockback; this.cooldown = cooldown;
        }
    }

    public static MorgrasRingGeometry largestEscapable(Kind kind, Vec origin, Vec direction, Point target,
            double health, double maximum, Predicate<MorgrasRingGeometry> retreat) {
        var standard = new MorgrasRingGeometry(kind, origin, direction, 1);
        if (kind == Kind.QUAKE && (!Double.isFinite(health) || !Double.isFinite(maximum)
                || maximum <= 0 || health > maximum * .5)) return null;
        if (!standard.horizontal(target)) return null;
        if (retreat.test(standard)) return standard;
        var medium = new MorgrasRingGeometry(kind, origin, direction, .75);
        if (retreat.test(medium)) return medium;
        var small = new MorgrasRingGeometry(kind, origin, direction, .5);
        return retreat.test(small) ? small : null;
    }

    public double inner() { return kind.inner * scale; }
    public double outer() { return kind.outer * scale; }
    @Override public int warningTicks() { return kind.warning; }
    @Override public double damageRatio() { return kind.damage; }
    @Override public double knockback() { return kind.knockback; }

    private boolean horizontal(Point target) {
        double x = target.x() - origin.x(), z = target.z() - origin.z();
        double distance = x*x + z*z;
        return distance >= inner()*inner() - 1e-9 && distance <= outer()*outer() + 1e-9;
    }

    @Override public boolean hits(Point target) {
        double height = Math.abs(target.y() - origin.y());
        return height <= MorgrasSlamGeometry.MAX_VERTICAL && horizontal(target);
    }

    @Override public List<Vec> warning() {
        var out = new ArrayList<Vec>(kind == Kind.QUAKE ? 104 : 144);
        if (kind == Kind.BRIAR) {
            circle(out, inner(), 36);
            circle(out, outer(), 72);
            circle(out, (inner() + outer()) / 2, 36);
        } else {
            circle(out, outer(), 56);
            circle(out, outer() * 2 / 3, 32);
            circle(out, outer() / 3, 16);
        }
        return List.copyOf(out);
    }

    private void circle(List<Vec> list, double radius, int count) {
        for (int i = 0; i < count; i++) {
            double a = Math.TAU * i / count;
            list.add(origin.add(Math.cos(a)*radius, .10, Math.sin(a)*radius));
        }
    }
}
