package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.CrescentDuetProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 同一発動の計画を閉じ込め、各段だけ現在位置・視線から対象を選ぶ。 */
public final class CompiledCrescentDuetEffect {
    private CompiledCrescentDuetEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, CrescentDuetProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        cast.later(plan.firstDelay(), () -> {
            boolean critical = slash(cast, plan, plan.opening(), plan.damage());
            cast.later(plan.interval(), () -> slash(cast, plan, critical ? plan.empowered() : plan.normal(),
                    plan.damage() * (critical ? plan.multiplier() : 1d)));
        });
        return SkillEffects.Execution.ACCEPTED;
    }

    private static boolean slash(SkillEffects.Cast cast, CrescentDuetProgram.Plan plan, CrescentDuetProgram.Cue cue,
                                 double ratio) {
        var position = cast.player().getPosition();
        Vec feet = position.asVec();
        Vec eye = feet.add(0, cast.player().getEyeHeight(), 0);
        Vec direction = position.direction().normalize();
        draw(cast, eye, direction, plan.range(), plan.shape(), cue);
        boolean critical = false;
        for (var target : cast.targeting().cone(cast.instance(), feet, eye, direction, plan.range(), plan.angle(), plan.limit())) {
            critical |= cast.strike(target, MELEE, NONE, ratio).critical();
        }
        return critical;
    }

    private static void draw(SkillEffects.Cast cast, Vec eye, Vec direction, double radius,
                             CrescentDuetProgram.Shape shape, CrescentDuetProgram.Cue cue) {
        Vec flat = direction.withY(0);
        Vec forward = flat.lengthSquared() > 1.0e-8 ? flat.normalize() : new Vec(0, 0, 1);
        Vec right = new Vec(-forward.z(), 0, forward.x());
        var particle = cue.particle() == CrescentDuetProgram.Particle.CRIT ? Particle.CRIT : Particle.PORTAL;
        for (int band = 0; band < shape.bands(); band++) {
            for (int sample = 0; sample <= shape.segments(); sample++) {
                double angle = Math.toRadians(-shape.halfAngle() + sample * (2 * shape.halfAngle()) / shape.segments());
                Vec offset = forward.mul(Math.cos(angle) * radius).add(right.mul(Math.sin(angle) * radius));
                SkillVisuals.point(cast.instance(), eye.add(offset)
                        .add(0, band * shape.bandHeight() + Math.sin(angle) * cue.rise(), 0), particle);
            }
        }
        cast.sound(eye, "entity.player.attack.sweep", shape.volume(), cue.pitch());
    }
}
