package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.FadeShotProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 検証済みの扇状射撃を共有の投射物・移動処理へ適用する。 */
public final class CompiledFadeShotEffect {
    private CompiledFadeShotEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, FadeShotProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(), Particle.CRIT, Particle.ENCHANTED_HIT);
        for (int index = 0; index < plan.pellets(); index++) {
            double angle = Math.toRadians(-plan.spread() / 2 + plan.spread() * index / (plan.pellets() - 1));
            Vec aim = cast.forward().mul(Math.cos(angle)).add(cast.right().mul(Math.sin(angle))).normalize();
            SkillEffects.projectile(cast, cast.eye(), aim, shot, 1,
                    (target, impact) -> cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, plan.damage()), null);
        }
        Vec step = SkillMovement.backstepVelocity(cast, plan.backstep());
        if (step != null) {
            Vec start = cast.eye().add(0, -plan.eyeOffset(), 0);
            SkillVisuals.line(cast.instance(), start, start.add(step), plan.spacing(), Particle.CLOUD);
        }
        cast.sound(cast.eye(), "entity.arrow.shoot", plan.volume(), plan.pitch());
        return SkillEffects.Execution.ACCEPTED;
    }
}
