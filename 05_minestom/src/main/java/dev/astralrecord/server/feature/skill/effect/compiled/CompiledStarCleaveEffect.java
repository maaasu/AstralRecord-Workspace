package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.StarCleaveProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 会心結果と遅延の所有判定は既存の戦闘・タスク処理に任せる。 */
public final class CompiledStarCleaveEffect {
    @FunctionalInterface
    public interface Slash {
        void draw(Vec center, Vec direction, double radius, Particle particle, boolean rising);
    }

    private CompiledStarCleaveEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, StarCleaveProgram program, Slash slash) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        slash.draw(cast.eye(), cast.forward(), plan.range(), Particle.CRIT, true);
        Vec center = null;
        for (var target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                plan.range(), plan.angle(), plan.limit())) {
            Vec impact = target.getPosition().asVec().add(0, plan.burst().anchorHeight(), 0);
            if (cast.strike(target, MELEE, NONE, plan.damage()).critical() && center == null) center = impact;
        }
        if (center != null) {
            Vec capturedCenter = center;
            cast.later(plan.burst().delay(), () -> burst(cast, capturedCenter, plan));
        }
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void burst(SkillEffects.Cast cast, Vec center, StarCleaveProgram.Plan plan) {
        var effect = plan.burst();
        double radius = plan.burstRadius();
        for (int ray = 0; ray < effect.rayCount(); ray++) {
            double arm = ray * Math.PI / (effect.rayCount() * .5);
            Vec tip = center.add(radius * Math.cos(arm), effect.tipHeight(), radius * Math.sin(arm));
            SkillVisuals.line(cast.instance(), center, tip, effect.raySpacing(), Particle.CRIT);
        }
        SkillVisuals.ring(cast.instance(), center, radius, effect.ringPoints(), Particle.CRIT);
        cast.sound(center, "block.amethyst_block.break", plan.sound().volume(), plan.sound().pitch());
        cast.targeting().sphere(cast.instance(), center, radius, plan.limit())
                .forEach(target -> cast.strike(target, MELEE, NONE, plan.burstDamage()));
    }
}
