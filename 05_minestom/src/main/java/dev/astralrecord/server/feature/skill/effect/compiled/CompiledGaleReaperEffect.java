package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.GaleReaperProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 共通の安全移動と近接命中を使い、突進で直接倒した場合だけ1tickのCDを返す。 */
public final class CompiledGaleReaperEffect {
    private CompiledGaleReaperEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, GaleReaperProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        Vec destination = SkillMovement.dash(cast, plan.range());
        if (destination == null) return SkillEffects.Execution.FAILED;
        Vec start = cast.feet().add(0, plan.track().height(), 0);
        Vec end = destination.add(0, plan.track().height(), 0);
        Vec direction = end.sub(start).normalize();
        boolean defeated = false;
        // 終点によるクリップだけを使う。旧疾風抜刀は各標的の視線を追加判定しない。
        for (var contact : cast.targeting().line(cast.instance(), start, direction, start.distance(end),
                plan.padding(), false).limit(plan.limit()).toList()) {
            defeated |= cast.strike(contact.entity(), MELEE, NONE, plan.damage()).killed();
        }
        var sound = plan.sound();
        SkillVisuals.line(cast.instance(), start, end, plan.track().spacing(), Particle.SWEEP_ATTACK);
        cast.sound(end, "entity.player.attack.strong", sound.arrivalVolume(), sound.arrivalPitch());
        slash(cast, end, direction, plan.slash());
        cast.sound(end, "entity.player.attack.sweep", sound.slashVolume(), sound.slashPitch());
        if (!defeated) return SkillEffects.Execution.ACCEPTED;
        var finish = plan.finish();
        SkillVisuals.ring(cast.instance(), end, finish.ringRadius(), finish.ringPoints(), Particle.CRIT);
        cast.sound(end, "block.amethyst_block.chime", sound.killVolume(), sound.killPitch());
        return new SkillEffects.Execution(true, finish.cooldownTicks());
    }

    private static void slash(SkillEffects.Cast cast, Vec center, Vec direction, GaleReaperProgram.Slash plan) {
        Vec flat = direction.withY(0);
        Vec forward = flat.lengthSquared() > 1.0e-8 ? flat.normalize() : new Vec(0, 0, 1);
        Vec right = new Vec(-forward.z(), 0, forward.x());
        for (int band = 0; band < plan.bands(); band++) {
            for (int sample = 0; sample <= plan.segments(); sample++) {
                double angle = Math.toRadians(-plan.halfAngle() + sample * (2 * plan.halfAngle()) / plan.segments());
                Vec offset = forward.mul(Math.cos(angle) * plan.radius()).add(right.mul(Math.sin(angle) * plan.radius()));
                SkillVisuals.point(cast.instance(), center.add(offset).add(0, band * plan.bandHeight(), 0), Particle.SWEEP_ATTACK);
            }
        }
    }
}
