package dev.astralrecord.server.feature.challenge.boss.sunbird;

import net.minestom.server.coordinate.Point;

/** 旧版と同じ水平面の攻撃範囲と技倍率。会場・参加者・命中とダメージの適用は別に管理する。 */
public final class SunbirdImpact {
    private static final double ARENA_RADIUS = 18, METEOR_SAFE_RADIUS = 3;
    private static final Strike NOVA = new Strike(12, 0, 1.45, 1.1, 25);
    private static final Strike FLARE = new Strike(5, 0, .65, .75, 0);
    private static final Strike SUNSTRIKE = new Strike(3, 0, .75, .25, 0);
    private static final Strike BEAM = new Strike(24, 1.25, .85, .35, 0);
    public static final Strike ARENA_BURN = new Strike(ARENA_RADIUS, 0, .18, 0, 0);
    public static final Strike METEOR = new Strike(ARENA_RADIUS, 0, 30, 0, 1000);

    private SunbirdImpact() {}

    public record Strike(double extent, double halfWidth, double multiplier, double knockback, double accuracyBonus) {
        public boolean hits(Point origin, Point direction, Point target) {
            if (!horizontal(origin) || !horizontal(target)) return false;
            if (halfWidth == 0) return distanceSquared(origin, target) <= extent * extent;
            if (!horizontal(direction)) return false;
            double dx = direction.x(), dz = direction.z();
            double magnitude = dx * dx + dz * dz;
            if (!Double.isFinite(magnitude) || magnitude <= .001d) return false;
            double inv = 1d / Math.sqrt(magnitude);
            double ux = dx * inv, uz = dz * inv;
            double x = target.x() - origin.x(), z = target.z() - origin.z();
            double forward = x * ux + z * uz;
            if (forward < 0 || forward > extent) return false;
            double sideways = x * uz - z * ux;
            return Math.abs(sideways) <= halfWidth;
        }
    }

    public static Strike ordinary(SunbirdCadence.Attack attack) {
        return switch (attack) {
            case SOLAR_NOVA -> NOVA;
            case SOLAR_FLARE -> FLARE;
            case SUNSTRIKE -> SUNSTRIKE;
            case SOLAR_BEAM -> BEAM;
        };
    }

    public static double meteorSafeRadius() { return METEOR_SAFE_RADIUS; }

    public static double maximumMeteorSafeCenterOffset() { return ARENA_RADIUS - METEOR_SAFE_RADIUS; }

    public static boolean outsideArena(Point arena, Point target) {
        return horizontal(arena) && horizontal(target) && distanceSquared(arena, target) > ARENA_RADIUS * ARENA_RADIUS;
    }

    public static boolean meteorHits(Point arena, Point safe, Point target) {
        return horizontal(safe) && METEOR.hits(arena, null, target)
                && distanceSquared(safe, target) > METEOR_SAFE_RADIUS * METEOR_SAFE_RADIUS;
    }

    private static boolean horizontal(Point p) {
        return p != null && Double.isFinite(p.x()) && Double.isFinite(p.z());
    }

    private static double distanceSquared(Point left, Point right) {
        double x = left.x() - right.x(), z = left.z() - right.z();
        return x * x + z * z;
    }
}
