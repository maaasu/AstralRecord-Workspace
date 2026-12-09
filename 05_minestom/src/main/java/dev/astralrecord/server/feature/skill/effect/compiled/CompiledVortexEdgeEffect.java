package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.VortexEdgeProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 攻撃・移動は共通戦闘基盤へ委譲し、専用計画は渦の形と引き寄せ条件を指定する。 */
public final class CompiledVortexEdgeEffect {
    private CompiledVortexEdgeEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, VortexEdgeProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var vortex = plan.vortex();
        var pull = plan.pull();
        Vec center = cast.feet().add(0, vortex.centerHeight(), 0);
        for (int arm = 0; arm < vortex.arms(); arm++) {
            for (int point = 0; point <= vortex.intervals(); point++) {
                double progress = point / (double) vortex.intervals();
                double angle = arm * Math.PI * 2 / vortex.arms() + progress * Math.PI * vortex.turns();
                double sweepRadius = plan.radius() * (1 - progress * vortex.taper());
                SkillVisuals.point(cast.instance(), center.add(Math.cos(angle) * sweepRadius,
                        Math.sin(progress * Math.PI) * vortex.lift(), Math.sin(angle) * sweepRadius), Particle.PORTAL);
            }
        }
        SkillVisuals.ring(cast.instance(), center, plan.radius(), vortex.ringPoints(), Particle.SWEEP_ATTACK);
        cast.sound(center, "entity.player.attack.sweep", plan.sound().volume(), plan.sound().pitch());
        for (var target : cast.targeting().sphere(cast.instance(), center, plan.radius(), plan.limit())) {
            var hit = cast.strike(target, MELEE, NONE, plan.damage());
            if (!hit.damaged() || hit.killed()) continue;
            Vec toward = center.sub(target.getPosition()).withY(0);
            double distance = toward.length();
            if (distance <= plan.stop()) continue;
            double speed = Math.min(plan.strength(), (distance - plan.stop()) * pull.convergence());
            SkillMovement.applyMobVelocity(cast, target, toward.mul(speed / distance).withY(pull.lift()));
            SkillVisuals.line(cast.instance(), target.getPosition().asVec().add(0, vortex.centerHeight(), 0),
                    center, pull.trailSpacing(), Particle.PORTAL);
        }
        return SkillEffects.Execution.ACCEPTED;
    }
}
