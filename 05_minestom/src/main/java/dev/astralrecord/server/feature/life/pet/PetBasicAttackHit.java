package dev.astralrecord.server.feature.life.pet;

import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;

/** 召喚された本人のペットに限り、釣り魚と通常Mobへ同じダメージ処理を渡す。 */
final class PetBasicAttackHit {
    record Hit(double applied, double healthDamage, boolean critical, boolean defeated) {
        static final Hit NONE = new Hit(0, 0, false, false);
    }

    private PetBasicAttackHit() {}

    static Hit strike(Player owner, LivingEntity companion, CombatMob target, PetData.BasicAttack basic,
                      PetData.PowerInheritance power, double powerStat, ToDoubleFunction<String> ownerStats,
                      Function<LivingEntity, Player> companionOwner, Predicate<CombatMob> permitted,
                      Predicate<CombatMob> visible, DoubleSupplier random) {
        if (basic == null || companionOwner.apply(companion) != owner
                || !PetCombatTargeting.available(owner, companion)
                || !PetCombatTargeting.valid(owner, companion, target, permitted)
                || companion.getDistanceSquared(target) > basic.range() * basic.range()
                || !visible.test(target)) return Hit.NONE;
        var roll = PetBasicAttackRoll.resolve(ownerStats, power, powerStat, basic, target.defense(), random);
        if (!roll.hit() || roll.damage() <= 0) return Hit.NONE;

        var split = target.absorbShield(roll.damage(), 1d);
        float before = target.currentHealth();
        if (split.health() > 0) {
            var event = Damage.fromEntity(companion, (float) Math.min(split.health(), Float.MAX_VALUE));
            if (!target.damage(event) && split.shield() == 0) return Hit.NONE;
        }
        double health = Math.max(0, before - target.currentHealth());
        double total = health + split.shield();
        if (total <= 0) return Hit.NONE;
        if (!target.isDead() && !target.isFishingMob()) target.retaliateAgainst(owner);
        return new Hit(total, health, roll.critical(), target.isDead());
    }
}
