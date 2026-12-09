package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.combat.CombatLog;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.account.history.PlayerActivityEvents;
import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleConsumer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import dev.astralrecord.server.feature.skill.effect.legacy.DefensiveMigrationEffects;

/** Resolves a field mob's elemental hit using the shared skill damage and shield path. */
public final class FieldMobMagicDamage {
    private FieldMobMagicDamage() {}

    public static boolean fire(CombatMob mob, Player player, Map<String, Double> defense, double ratio) {
        return hit(mob, player, defense, SkillDamage.Element.FIRE, ratio);
    }

    public static boolean neutral(CombatMob mob, Player player, Map<String, Double> defense, double ratio) {
        return hit(mob, player, defense, SkillDamage.Element.NONE, ratio);
    }

    public static void petFire(CombatMob mob, CombatDefense defense, double ratio, DoubleConsumer accept) {
        petHit(mob, defense, ratio, SkillDamage.Element.FIRE, accept);
    }

    public static void petNeutral(CombatMob mob, CombatDefense defense, double ratio, DoubleConsumer accept) {
        petHit(mob, defense, ratio, SkillDamage.Element.NONE, accept);
    }

    private static void petHit(CombatMob mob, CombatDefense defense, double ratio, SkillDamage.Element element,
                               DoubleConsumer accept) {
        if (mob.inChallenge() || mob.isRemoved() || mob.isDead() || mob.getInstance() == null
                || !(ratio > 0) || !Double.isFinite(ratio)) return;
        // Paper pet stats expose their derived defense/evasion; elemental resistances aren't inherited from their owner.
        var stats = Map.of("EVASION", defense.evasion(), "DEFENSE", defense.general(), "MAGIC_DEFENSE", defense.magic());
        var result = SkillDamage.calculate(mob.skillStats(), stats, SkillDamage.Attack.MAGIC, element, ratio, 1,
                () -> ThreadLocalRandom.current().nextDouble(100));
        double amount = result.amount() * SkillConditions.damageMultiplier(mob);
        if (!result.evaded() && amount > 0 && Double.isFinite(amount)) accept.accept(amount);
    }

    private static boolean hit(CombatMob mob, Player player, Map<String, Double> defense, SkillDamage.Element element,
                               double ratio) {
        if (mob.inChallenge() || mob.isRemoved() || mob.isDead() || mob.getInstance() == null
                || player.getInstance() != mob.getInstance() || !CombatMob.canReceiveFieldSpell(player)
                || !(ratio > 0) || !Double.isFinite(ratio)) return false;
        var roll = ThreadLocalRandom.current();
        var result = SkillDamage.calculate(mob.skillStats(), SkillBuffs.values(player, defense),
                SkillDamage.Attack.MAGIC, element, ratio, 1, () -> roll.nextDouble(100));
        if (result.evaded()) {
            result.log().miss(player, false);
            return false;
        }
        double amount = result.amount() * SkillConditions.damageMultiplier(mob)
                * DefensiveMigrationEffects.incomingMultiplier(player);
        if (!(amount > 0) || !Double.isFinite(amount)) return false;
        var damage = Damage.fromEntity(mob, (float) Math.min(amount, Float.MAX_VALUE));
        DefensiveMigrationEffects.markIncomingMultiplierApplied(damage);
        damage.setTag(CombatLog.ATTACK, result.log());
        double before = player.getHealth();
        boolean accepted = player.damage(damage);
        double applied = Math.max(0, before - player.getHealth());
        double absorbed = damage.getTag(CombatLog.ABSORBED);
        if (accepted && applied > 0)
            PlayerActivityEvents.mobHit(player, mob.mobId(), mob.historyName(), applied, player.isDead());
        if (accepted || absorbed > 0)
            result.log().hit(player, false, applied, absorbed, result.critical(),
                    before, player.getHealth(), CombatLog.maximum(player));
        return accepted && applied > 0 || absorbed > 0;
    }
}
