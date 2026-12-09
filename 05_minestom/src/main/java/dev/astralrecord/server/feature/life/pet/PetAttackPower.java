package dev.astralrecord.server.feature.life.pet;

import java.util.function.ToDoubleFunction;

/** Paper と同じく、主人の最も高い攻撃系統を個体の POWER 継承率で補正する。 */
final class PetAttackPower {
    private PetAttackPower() {}

    static double inherited(ToDoubleFunction<String> ownerStats, PetData.PowerInheritance rule, double currentPower) {
        double common = ownerStats.applyAsDouble("ATTACK");
        double strongest = Math.max(
                type(ownerStats, common, "MELEE_ATTACK", "STRENGTH"),
                Math.max(type(ownerStats, common, "RANGED_ATTACK", "DEXTERITY"),
                        type(ownerStats, common, "MAGIC_ATTACK", "INTELLIGENCE")));
        double value = strongest * rule.coefficient(currentPower);
        return Double.isFinite(value) ? Math.max(0, value) : 0;
    }

    private static double type(ToDoubleFunction<String> stats, double common, String attack, String primary) {
        return (common + stats.applyAsDouble(attack)) * (1d + stats.applyAsDouble(primary) / 100d);
    }
}
