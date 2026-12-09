package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.FrostBloomProgram;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillConditions.Type.CHILLED;
import static dev.astralrecord.server.feature.skill.effect.SkillConditions.Type.SHOCKED;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.ICE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** CHILLEDも感電追撃も共有戦闘基盤を通し、直撃前の状態と実ダメージを条件にする。 */
public final class CompiledFrostBloomEffect {
    private CompiledFrostBloomEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, FrostBloomProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var vfx = plan.bloom();
        var center = cast.feet().add(0, vfx.height(), 0);
        SkillVisuals.ring(cast.instance(), center, plan.radius(), vfx.points(), Particle.SNOWFLAKE);
        cast.sound(center, "block.glass.break", vfx.volume(), vfx.pitch());
        for (var target : cast.targeting().sphere(cast.instance(), center, plan.radius(), plan.limit())) {
            boolean shocked = cast.hasCondition(target, SHOCKED);
            var hit = cast.strike(target, MELEE, ICE, plan.damage());
            if (!hit.damaged()) continue;
            cast.condition(target, CHILLED, plan.conditionChance(), plan.conditionTicks(), 1d, MELEE);
            if (shocked) {
                SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), plan.bonus().radius(),
                        plan.bonus().points(), Particle.ELECTRIC_SPARK);
                cast.hit(target, MELEE, ICE, plan.bonusDamage());
            }
        }
        return SkillEffects.Execution.ACCEPTED;
    }
}
