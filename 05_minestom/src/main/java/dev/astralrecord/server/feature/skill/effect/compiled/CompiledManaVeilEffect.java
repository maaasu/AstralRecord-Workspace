package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ManaVeilProgram;
import java.util.List;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 現行と同じバフを書き込む。被ダメージ経路・盾・自然回復そのものは変更しない。 */
public final class CompiledManaVeilEffect {
    private static final String ID = "wizard_mana_veil";

    private CompiledManaVeilEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, ManaVeilProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var visual = program.visual();
        var modifiers = List.of(
                new SkillBuffs.Modifier("DAMAGE_REDUCTION_RATE", SkillBuffs.Operation.FLAT, plan.incomingReduction()),
                new SkillBuffs.Modifier("FINAL_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FINAL_SCALAR, plan.outgoingScalar()),
                new SkillBuffs.Modifier("MP_REGEN", SkillBuffs.Operation.FLAT, plan.manaRegen()));
        if (!cast.buff(cast.player(), ID, plan.duration(), modifiers, false)) return SkillEffects.Execution.FAILED;
        draw(cast, 0, visual);
        cast.sound(cast.feet(), "block.amethyst_block.resonate", visual.volume(), visual.pitch());
        if (plan.duration() > visual.interval())
            cast.later(visual.interval() - 1, () -> cast.repeat((plan.duration() - 1) / visual.interval(),
                    visual.interval(), frame -> {
                        if (SkillBuffs.has(cast.player(), ID)) draw(cast, frame + 1, visual);
                    }));
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void draw(SkillEffects.Cast cast, int frame, ManaVeilProgram.Visual visual) {
        var center = cast.player().getPosition().asVec().add(0, visual.baseHeight(), 0);
        for (int index = 0; index < visual.points(); index++) {
            double progress = index / (double) (visual.points() - 1);
            double angle = Math.PI * 2 * progress + frame * visual.anglePerFrame();
            double radius = visual.baseRadius() + Math.sin(progress * Math.PI) * visual.bulge();
            SkillVisuals.point(cast.instance(), center.add(Math.cos(angle) * radius, progress * visual.height(),
                    Math.sin(angle) * radius), index % visual.rodEvery() == 0 ? Particle.END_ROD : Particle.ENCHANT);
        }
    }
}
