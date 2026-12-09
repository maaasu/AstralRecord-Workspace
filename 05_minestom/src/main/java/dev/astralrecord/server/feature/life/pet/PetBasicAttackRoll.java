package dev.astralrecord.server.feature.life.pet;

import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.NormalAttack;
import java.util.function.DoubleSupplier;
import java.util.function.ToDoubleFunction;

/** Paper の近接/無属性/OTHER のペット基本攻撃。主人の通常攻撃補正や貫通は引き継がない。 */
final class PetBasicAttackRoll {
    record Roll(double damage, boolean hit, boolean critical, double power) {}

    private PetBasicAttackRoll() {}

    static Roll resolve(ToDoubleFunction<String> owner, PetData.PowerInheritance inheritance, double powerStat,
                        PetData.BasicAttack attack, CombatDefense target, DoubleSupplier random) {
        double power = PetAttackPower.inherited(owner, inheritance, powerStat);
        if (power <= 0 || attack == null) return new Roll(0, false, false, power);

        double accuracy = Math.max(100d, owner.applyAsDouble("ACCURACY"));
        double chance = target.hitChance(accuracy);
        if (chance < 100d && random.getAsDouble() * 100d >= chance) return new Roll(0, false, false, power);

        double damage = power * attack.damageRatio() * target.damageMultiplier(power, NormalAttack.Kind.MELEE, 0d, 0d);
        double criticalRate = Math.clamp(owner.applyAsDouble("CRITICAL_RATE"), 0d, 100d);
        boolean critical = damage > 0 && criticalRate > 0 && random.getAsDouble() * 100d < criticalRate;
        if (critical) {
            double rate = owner.applyAsDouble("CRITICAL_DAMAGE");
            damage *= Double.isFinite(rate) && rate > 0 ? rate / 100d : 1.5d;
        }
        return new Roll(Double.isFinite(damage) ? Math.max(0, damage) : 0d, true, critical, power);
    }
}
