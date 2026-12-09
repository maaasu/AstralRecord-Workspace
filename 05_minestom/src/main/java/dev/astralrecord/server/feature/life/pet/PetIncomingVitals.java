package dev.astralrecord.server.feature.life.pet;

import dev.astralrecord.server.feature.combat.CombatDefense;

/** Paper と同じく、ペット固有のHP比率を主人の最大HPとペットの体力係数から解決する。 */
final class PetIncomingVitals {
    record Hit(double before, double after, double damage, boolean defeated) {}

    private double ratio;
    private volatile boolean dead;

    PetIncomingVitals(double ratio, boolean dead) {
        this.ratio = Double.isFinite(ratio) ? Math.clamp(ratio, 0d, 1d) : 0d;
        this.dead = dead || this.ratio == 0d;
        if (this.dead) this.ratio = 0d;
    }

    static double maxHealth(double ownerHealth, double vitalityCoefficient) {
        double product = ownerHealth * vitalityCoefficient;
        return Double.isFinite(product) ? Math.max(1d, product) : 1d;
    }

    static CombatDefense defense(double ownerDefense, double ownerEvasion, double defenseCoefficient,
                                 double evasionCoefficient) {
        return new CombatDefense(Math.min(20d, nonnegative(ownerEvasion) + nonnegative(evasionCoefficient) * 100d),
                nonnegative(ownerDefense * defenseCoefficient), 0d, 0d, 0d);
    }

    Hit damage(double finalDamage, double maxHealth) {
        double max = Double.isFinite(maxHealth) ? Math.max(1d, maxHealth) : 1d;
        double before = ratio * max;
        if (dead || !(finalDamage > 0d) || !Double.isFinite(finalDamage)) {
            return new Hit(before, before, 0d, false);
        }
        ratio = Math.max(0d, ratio - finalDamage / max);
        double after = ratio * max;
        dead = ratio == 0d;
        return new Hit(before, after, before - after, dead);
    }

    double ratio() { return ratio; }
    boolean dead() { return dead; }

    private static double nonnegative(double value) { return Double.isFinite(value) ? Math.max(0, value) : 0d; }
}
