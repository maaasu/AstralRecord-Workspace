package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.BastionStrikeProgram;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resource;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 共通の照準・ダメージ・資源管理を同期で呼び、元の被弾を無効化できるかだけを返す。 */
public final class CompiledBastionStrikeEffect {
    private CompiledBastionStrikeEffect() {}

    public static boolean tryNegate(Player player, BastionStrikeProgram.Plan plan, double currentMana,
                                    Map<String, Double> stats, SkillEffects.Resources resources,
                                    Predicate<LivingEntity> hostile) {
        Objects.requireNonNull(plan);
        var world = player.getInstance();
        if (world == null || !player.isOnline() || player.isDead()
                || !plan.admitsMana(currentMana, SkillDamage.value(stats, "MAX_MANA", 0))) return false;
        var eye = player.getPosition().asVec().add(0, player.getEyeHeight(), 0);
        var direction = player.getPosition().direction().normalize();
        var targeting = new SkillTargeting(hostile);
        var victim = targeting.firstHit(world, eye, direction, plan.range(), 0, false);
        if (victim == null) return false;
        var target = victim.entity();
        double spent = plan.spentMana(currentMana);
        if (spent > 0 && !resources.consume(player, Map.of(Resource.MANA, spent))) return false;
        var hitRatios = Map.of(SkillDamage.Element.NONE, plan.ratio());
        var hit = SkillDamage.hit(targeting, player, target, stats, SkillDamage.Attack.MELEE,
                hitRatios, resources.targetStats(target));
        if (!hit.damaged()) {
            if (spent > 0) resources.recover(player, Resource.MANA, spent);
            return false;
        }
        resources.recoverShield(player, Math.max(0, SkillDamage.value(stats, "MAX_SHIELD", 0)
                - resources.currentShield(player)));
        var telemetryMeta = new SkillEffects.TelemetryMeta(0L, BastionStrikeProgram.ID, BastionStrikeProgram.ID,
                0, List.of(), 0L, spent > 0 ? Resource.MANA.name() : null, spent);
        resources.skillTelemetryHit(player, target, telemetryMeta, SkillDamage.Attack.MELEE, hitRatios, hit);
        resources.hit(player, target, hit.applied(), hit.finalDamage(), hit.critical(), hit.killed());
        var cues = plan.cues();
        SkillVisuals.line(world, eye, SkillTargeting.center(target), cues.trailSpacing(), Particle.SOUL_FIRE_FLAME);
        SkillVisuals.sound(world, eye, "item.shield.block", cues.soundVolume(), cues.soundPitch());
        return true;
    }
}
