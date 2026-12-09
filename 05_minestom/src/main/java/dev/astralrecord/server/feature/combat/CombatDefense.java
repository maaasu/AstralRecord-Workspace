package dev.astralrecord.server.feature.combat;

/** 攻撃を受ける側の回避率と防御力。 */
public record CombatDefense(double evasion, double general, double melee, double ranged, double magic) {
    public static final CombatDefense NONE = new CombatDefense(0d, 0d, 0d, 0d, 0d);

    private static final double FULL_BLOCK_DEFENSE_RATIO = 2.5d;
    private static final double DEFENSE_EXPONENT = Math.log(.5d) / Math.log(1d - 1d / FULL_BLOCK_DEFENSE_RATIO);

    public double hitChance(double accuracy) {
        return Math.clamp(accuracy - Math.max(0d, evasion), 1d, 100d);
    }

    public double damageMultiplier(double power, NormalAttack.Kind kind, double generalPenetration,
                                   double typedPenetration) {
        if (!(power > 0d) || !Double.isFinite(power)) return 0d;
        double effectiveDefense = effective(kind, generalPenetration, typedPenetration);
        double remaining = Math.max(0d, 1d - effectiveDefense / power / FULL_BLOCK_DEFENSE_RATIO);
        return Math.pow(remaining, DEFENSE_EXPONENT);
    }

    public double effective(NormalAttack.Kind kind, double generalPenetration, double typedPenetration) {
        double typed = switch (kind) {
            case MELEE -> melee;
            case RANGED -> ranged;
            case MAGIC -> magic;
        };
        return penetrate(general, generalPenetration) + penetrate(typed, typedPenetration);
    }

    private static double penetrate(double defense, double rate) {
        return Math.max(0d, defense) * (1d - Math.clamp(rate, 0d, 100d) / 100d);
    }
}
