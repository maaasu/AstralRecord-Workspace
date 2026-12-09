package dev.astralrecord.server.feature.combat;

import java.util.Locale;

public enum NormalAttack {
    SWORD(Kind.MELEE, 10, 1.00, 2.45, 0.85, 1.05, -0.15, new Melee(0.60, 6, 1, 0)),
    HAMMER(Kind.MELEE, 22, 1.90, 3.0, 1.20, 1.25, -0.25, new Melee(0.70, 8, 1, 0)),
    SPEAR(Kind.MELEE, 14, 0.43, 5.5, 0.45, 1.0, -0.12, new Melee(0.35, 3, 3, 2)),
    BOW(Kind.RANGED, 12, 1.20, 15.75, 0.75, 1.2, -0.1, new Projectile(1.35, 0.04)),
    SHORTBOW(Kind.RANGED, 7, 0.70, 10.5, 0.75, 1.2, -0.1, new Projectile(1.80, 0.04)),
    LONGBOW(Kind.RANGED, 17, 1.80, 23.1, 0.75, 1.2, -0.1, new Projectile(1.00, 0.02)),
    WAND(Kind.MAGIC, 9, 0.90, 9.0, 0.75, 1.0, -0.05, new Projectile(1.45, 0)),
    STAFF(Kind.MAGIC, 14, 1.50, 9.0, 0.75, 1.0, -0.05, new Projectile(1.30, 0));

    public enum Kind {
        MELEE,
        RANGED,
        MAGIC
    }

    sealed interface Motion permits Melee, Projectile {}

    record Melee(double stepDistance, int maxTargets, int hitCount, int hitIntervalTicks)
            implements Motion {}

    record Projectile(double speed, double gravity) implements Motion {}

    private final Kind kind;
    private final int cooldownTicks;
    final double damageRatio;
    final double range;
    final double hitRadius;
    final double forwardOffset;
    final double upwardOffset;
    final Motion motion;

    NormalAttack(
            Kind kind,
            int cooldownTicks,
            double damageRatio,
            double range,
            double hitRadius,
            double forwardOffset,
            double upwardOffset,
            Motion motion) {
        this.kind = kind;
        this.cooldownTicks = cooldownTicks;
        this.damageRatio = damageRatio;
        this.range = range;
        this.hitRadius = hitRadius;
        this.forwardOffset = forwardOffset;
        this.upwardOffset = upwardOffset;
        this.motion = motion;
    }

    public static NormalAttack fromTag(String tag) {
        if (tag == null) return null;
        return switch (tag.trim().toUpperCase(Locale.ROOT)) {
            case "SWORD" -> SWORD;
            case "HAMMER" -> HAMMER;
            case "SPEAR" -> SPEAR;
            case "BOW" -> BOW;
            case "SHORTBOW" -> SHORTBOW;
            case "LONGBOW" -> LONGBOW;
            case "WAND" -> WAND;
            case "STAFF" -> STAFF;
            default -> null;
        };
    }

    public Kind kind() {
        return kind;
    }

    public int cooldownTicks() {
        return cooldownTicks;
    }
}
