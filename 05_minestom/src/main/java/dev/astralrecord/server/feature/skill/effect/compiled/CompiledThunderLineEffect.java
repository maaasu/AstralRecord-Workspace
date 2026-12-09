package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ThunderLineProgram;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.LIGHTNING;
import static dev.astralrecord.server.feature.skill.effect.SkillConditions.Type.SHOCKED;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 雷の線分を即時処理する。命中・近接の紋・状態付与は共通戦闘側を通す。 */
public final class CompiledThunderLineEffect {
    private CompiledThunderLineEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, ThunderLineProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var cues = program.cues();
        var ray = cast.forward().mul(plan.range());
        var block = SkillTargeting.blockHit(cast.instance(), cast.eye(), ray);
        var end = block == null ? cast.eye().add(ray) : block.position();
        SkillVisuals.line(cast.instance(), cast.eye(), end, cues.spacing(), Particle.ELECTRIC_SPARK);
        cast.sound(end, "entity.lightning_bolt.impact", cues.impactVolume(), cues.impactPitch());
        for (var contact : cast.targeting().line(cast.instance(), cast.eye(), cast.forward(),
                cast.eye().distance(end), plan.hitRadius(), block != null).limit(plan.maxTargets()).toList()) {
            var target = contact.entity();
            var hit = cast.strike(target, MELEE, LIGHTNING, plan.damageRatio());
            if (hit.damaged()) cast.condition(target, SHOCKED, plan.conditionChance(), plan.conditionTicks(), 1d, MELEE);
        }
        return SkillEffects.Execution.ACCEPTED;
    }
}
