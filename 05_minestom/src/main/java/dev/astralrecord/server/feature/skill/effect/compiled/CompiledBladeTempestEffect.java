package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.BladeTempestProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 発動時の計画で、各斬撃だけをプレイヤーの現在位置・視線から処理する。 */
public final class CompiledBladeTempestEffect {
    private CompiledBladeTempestEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, BladeTempestProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        cast.repeat(plan.count(), plan.interval(), frame -> {
            var position = cast.player().getPosition();
            var motion = plan.motion();
            Vec center = position.asVec().add(0, motion.centerHeight(), 0);
            SkillVisuals.ring(cast.instance(), center, plan.radius(), plan.cues().sweepPoints(), Particle.SWEEP_ATTACK);
            slash(cast, center, position.direction().rotateAroundY(frame * Math.PI / 2 * motion.quarterTurns()),
                    plan.radius(), plan.slash(), motion.rising(frame));
            for (var target : cast.targeting().sphere(cast.instance(), center, plan.radius(), plan.limit())) {
                if (cast.strike(target, MELEE, NONE, plan.damage()).critical()) {
                    SkillVisuals.ring(cast.instance(), SkillTargeting.center(target),
                            plan.cues().criticalRadius(), plan.cues().criticalPoints(), Particle.CRIT);
                }
            }
        });
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void slash(SkillEffects.Cast cast, Vec center, Vec direction, double radius,
                              BladeTempestProgram.Slash plan, boolean rising) {
        Vec flat = direction.withY(0);
        Vec forward = flat.lengthSquared() > 1.0e-8 ? flat.normalize() : new Vec(0, 0, 1);
        Vec right = new Vec(-forward.z(), 0, forward.x());
        for (int band = 0; band < plan.bands(); band++) {
            for (int sample = 0; sample <= plan.segments(); sample++) {
                double angle = Math.toRadians(-plan.halfAngle() + sample * (2 * plan.halfAngle()) / plan.segments());
                Vec offset = forward.mul(Math.cos(angle) * radius).add(right.mul(Math.sin(angle) * radius));
                SkillVisuals.point(cast.instance(), center.add(offset)
                        .add(0, band * plan.bandHeight() + (rising ? Math.sin(angle) * plan.rise() : 0), 0), Particle.PORTAL);
            }
        }
        cast.sound(center, "entity.player.attack.sweep", plan.volume(), rising ? plan.risingPitch() : plan.flatPitch());
    }
}
