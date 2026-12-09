package dev.astralrecord.server.feature.life.pet;

import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.function.Predicate;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;

/** 1秒ごとの索敵と、個体ごとの攻撃間隔を保持する。ダメージの確定は別経路で行う。 */
final class PetBasicAttackState {
    enum Action { FOLLOW, PURSUE, WAIT, STRIKE }

    record Decision(Action action, CombatMob target) {}

    private CombatMob target;
    private long nextScan;
    private long cooldownUntil;

    void prefer(CombatMob candidate) {
        if (candidate != null) target = candidate;
    }

    Decision decide(Player owner, LivingEntity pet, PetData.BasicAttack basic, double autonomousRange,
                    long tick, long now, Predicate<CombatMob> permitted, Predicate<CombatMob> visible) {
        if (basic == null || !PetCombatTargeting.available(owner, pet)) {
            target = null;
            return new Decision(Action.FOLLOW, null);
        }
        if (!PetCombatTargeting.valid(owner, pet, target, permitted)) target = null;
        if (target == null && tick >= nextScan) {
            nextScan = after(tick, 20);
            target = PetCombatTargeting.choose(owner, pet, null, autonomousRange, permitted, visible);
        }
        if (target == null) return new Decision(Action.FOLLOW, null);
        if (pet.getDistanceSquared(target) > basic.range() * basic.range() || !visible.test(target))
            return new Decision(Action.PURSUE, target);
        if (now < cooldownUntil) return new Decision(Action.WAIT, target);
        return new Decision(Action.STRIKE, target);
    }

    void restore(long due) { cooldownUntil = Math.max(cooldownUntil, due); }

    void emitted(PetData.BasicAttack basic, long now) {
        cooldownUntil = after(now, basic.cooldownMillis());
    }

    private static long after(long base, long interval) {
        return base > Long.MAX_VALUE - interval ? Long.MAX_VALUE : base + interval;
    }
}
