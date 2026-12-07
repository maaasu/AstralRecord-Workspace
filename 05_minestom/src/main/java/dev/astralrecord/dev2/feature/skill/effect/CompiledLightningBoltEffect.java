package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.scripting.LightningBoltProgram;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.MAGIC;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.LIGHTNING;

/** 飛翔・命中・可視性・対象順序は既存のゲームエンジンへ委譲する。 */
final class CompiledLightningBoltEffect {
    private CompiledLightningBoltEffect() {}

    static SkillEffects.Execution execute(SkillEffects.Cast cast, LightningBoltProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var tuning = program.resolve(cast.params());
        var cues = program.cues();
        SkillEffects.projectile(cast, tuning.range(), tuning.projectileSpeed(), tuning.projectileHitRadius(),
                Particle.ELECTRIC_SPARK, Particle.ELECTRIC_SPARK, (primary, impact) -> {
                    cast.hit(primary, MAGIC, LIGHTNING, tuning.damageRatio());
                    cast.sound(impact, "entity.lightning_bolt.impact", cues.primaryVolume(), cues.primaryPitch());
                    cast.targeting().radius(cast.instance(), impact, tuning.chainRadius(), Integer.MAX_VALUE).stream()
                            .filter(target -> target != primary && Boolean.TRUE.equals(target.getTag(SkillEffects.SHOCKED)))
                            .limit(tuning.maxChainTargets()).forEach(target -> {
                                var center = SkillTargeting.center(target);
                                SkillVisuals.line(cast.instance(), impact, center, cues.lineSpacing(), Particle.ELECTRIC_SPARK);
                                cast.hit(target, MAGIC, LIGHTNING, tuning.chainDamageRatio());
                                cast.sound(center, "entity.lightning_bolt.impact", cues.chainVolume(), cues.chainPitch());
                            });
                }, null);
        return SkillEffects.Execution.ACCEPTED;
    }
}
