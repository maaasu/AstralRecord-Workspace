package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.combat.CombatLog;
import dev.astralrecord.server.feature.account.history.PlayerActivityEvents;
import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.Instance;
import dev.astralrecord.server.feature.skill.effect.legacy.DefensiveMigrationEffects;

/** Connects a previously resolved Selenea hit to the shared neutral magic skill damage path. */
public final class SeleneaMagicDamage {
    public static final String MOB_ID = "selenea_eclipse_witch";
    private SeleneaMagicDamage() {}

    public static boolean hit(CombatMob boss, Player target, Instance arena,
                              Map<String, Double> defense, double ratio) {
        if (!MOB_ID.equals(boss.mobId()) || boss.isRemoved() || boss.isDead() || boss.getInstance() != arena
                || !target.isOnline() || target.isDead() || target.isRemoved() || target.getInstance() != arena
                || target.getGameMode() == GameMode.SPECTATOR || target.getGameMode() == GameMode.CREATIVE
                || !(ratio > 0) || !Double.isFinite(ratio)) return false;
        var skill = SkillDamage.calculate(boss.skillStats(), SkillBuffs.values(target, defense),
                SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio, 1,
                () -> ThreadLocalRandom.current().nextDouble(100));
        if (skill.evaded()) {
            skill.log().miss(target, false);
            return false;
        }
        double incoming = skill.amount() * SkillConditions.damageMultiplier(boss) * boss.seleneaOutgoingFactor()
                * DefensiveMigrationEffects.incomingMultiplier(target);
        if (!(incoming > 0) || !Double.isFinite(incoming)) return false;
        var damage = Damage.fromEntity(boss, (float)Math.min(incoming,Float.MAX_VALUE));
        DefensiveMigrationEffects.markIncomingMultiplierApplied(damage);
        damage.setTag(CombatLog.ATTACK,skill.log());
        double before = target.getHealth();
        boolean accepted = target.damage(damage);
        double applied = Math.max(0,before - target.getHealth());
        double absorbed = damage.getTag(CombatLog.ABSORBED);
        if (applied > 0) PlayerActivityEvents.mobHit(target,boss.mobId(),boss.historyName(),applied,target.isDead());
        if (accepted || absorbed > 0) {
            skill.log().hit(target,false,applied,absorbed,skill.critical(),before,target.getHealth(),CombatLog.maximum(target));
        }
        return accepted || absorbed > 0;
    }
}
