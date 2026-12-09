package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.MirageRetreatProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 移動と遅延・攻撃は共有処理に任せ、専用計画は発動位置を固定する。 */
public final class CompiledMirageRetreatEffect {
    @FunctionalInterface
    public interface Slash {
        void draw(Vec center, Vec direction, double radius, Particle particle, boolean rising);
    }

    private CompiledMirageRetreatEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, MirageRetreatProgram program, Slash slash) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        Vec end = SkillMovement.backstep(cast, plan.movement());
        if (end == null) return SkillEffects.Execution.FAILED;
        var echo = plan.echo();
        Vec center = cast.feet().add(0, echo.height(), 0);
        SkillVisuals.line(cast.instance(), center, end.add(0, echo.height(), 0), echo.trailSpacing(), Particle.PORTAL);
        cast.sound(center, "entity.enderman.teleport", plan.sound().volume(), plan.sound().pitch());
        cast.repeat(plan.count(), plan.interval(), frame -> {
            slash.draw(center, cast.forward().rotateAroundY(frame * Math.PI * 2 / echo.stepsPerTurn()),
                    plan.radius(), Particle.PORTAL, frame % 2 == 0);
            SkillVisuals.ring(cast.instance(), center, plan.radius(), echo.ringPoints(), Particle.SWEEP_ATTACK);
            cast.targeting().sphere(cast.instance(), center, plan.radius(), plan.limit())
                    .forEach(target -> cast.strike(target, MELEE, NONE, plan.damage()));
        });
        return SkillEffects.Execution.ACCEPTED;
    }
}
