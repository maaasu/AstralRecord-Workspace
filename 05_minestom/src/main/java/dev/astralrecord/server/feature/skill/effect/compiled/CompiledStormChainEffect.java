package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.StormChainProgram;
import java.util.HashSet;
import java.util.UUID;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MAGIC;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.LIGHTNING;
import dev.astralrecord.server.feature.skill.effect.MagicTerrain;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 照準だけを発動時に固定し、後続の連鎖は着弾時に共有の敵検索へ委譲する。 */
public final class CompiledStormChainEffect {
    private CompiledStormChainEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, StormChainProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var cues = program.cues();
        var block = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(plan.range()));
        double clear = block == null ? plan.range() : block.clearDistance();
        var first = cast.targeting().line(cast.instance(), cast.eye(), cast.forward(), clear, plan.hitRadius(), block != null)
                .findFirst().map(SkillTargeting.Hit::entity).orElse(null);
        var missed = MagicTerrain.clipped(cast, plan.range());
        cast.later(cues.delayTicks(), () -> {
            if (first == null) {
                SkillVisuals.line(cast.instance(), cast.eye(), missed, cues.missSpacing(), Particle.ELECTRIC_SPARK);
                return;
            }
            LivingEntity target = first;
            var visited = new HashSet<UUID>();
            var from = cast.eye();
            for (int index = 0; target != null && index < plan.maxTargets(); index++) {
                if (!cast.targeting().canHit(cast.instance(), target)) break;
                var impact = SkillTargeting.center(target);
                visited.add(target.getUuid());
                SkillVisuals.line(cast.instance(), from, impact, cues.hopSpacing(), Particle.ELECTRIC_SPARK);
                if (cast.hit(target, MAGIC, LIGHTNING, plan.damageRatio())) {
                    cast.condition(target, SkillConditions.Type.SHOCKED, plan.conditionChance(), plan.conditionTicks(), 1);
                    SkillVisuals.ring(cast.instance(), impact, cues.ringRadius(), cues.ringPoints(), Particle.ELECTRIC_SPARK);
                    cast.sound(impact, "entity.lightning_bolt.impact", cues.hitVolume(), cues.hitPitch());
                }
                from = impact;
                target = cast.targeting().radius(cast.instance(), impact, plan.chainRadius(), Integer.MAX_VALUE)
                        .stream().filter(candidate -> !visited.contains(candidate.getUuid())).findFirst().orElse(null);
            }
        });
        return SkillEffects.Execution.ACCEPTED;
    }
}
