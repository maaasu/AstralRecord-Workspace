package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.FlameLotusProgram;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillConditions.Type.BURNING;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.FIRE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 発動位置と計画を固定。対象検索、紋を含むダメージ通知、所有者確認は共通基盤へ任せる。 */
public final class CompiledFlameLotusEffect {
    private CompiledFlameLotusEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, FlameLotusProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        if ((long) (plan.count() - 1) * plan.interval() > Integer.MAX_VALUE) return SkillEffects.Execution.FAILED;
        var rings = plan.rings();
        var sound = plan.sound();
        var center = cast.feet().add(0, rings.centerHeight(), 0);
        SkillVisuals.ring(cast.instance(), center, plan.radius(), rings.openingPoints(), Particle.FLAME);
        for (int i = 0; i < plan.count(); i++) {
            int frame = i;
            cast.later(frame * plan.interval(), () -> {
                SkillVisuals.ring(cast.instance(), center.add(0, rings.pulseHeight() + frame * rings.heightStep(), 0),
                        plan.radius(), rings.pulsePoints(), Particle.FLAME);
                cast.sound(center, "item.firecharge.use", sound.volume(), sound.basePitch() + frame * sound.pitchStep());
                for (var target : cast.targeting().sphere(cast.instance(), center, plan.radius(), plan.limit())) {
                    var hit = cast.strike(target, MELEE, FIRE, plan.damage());
                    if (hit.damaged()) cast.condition(target, BURNING, plan.conditionChance(), plan.conditionTicks(), 1, MELEE);
                }
            });
        }
        return SkillEffects.Execution.ACCEPTED;
    }
}
