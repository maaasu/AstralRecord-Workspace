package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.OverdriveProgram;
import java.util.List;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 共通バフを適用し、発動時の方角・演出計画のままプレイヤーの現在位置を追従する。 */
public final class CompiledOverdriveEffect {
    private CompiledOverdriveEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, OverdriveProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        if (!cast.buff(cast.player(), OverdriveProgram.ID, plan.duration(), List.of(
                new SkillBuffs.Modifier("FINAL_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FINAL_SCALAR,
                        plan.outgoingMultiplier() - 1),
                new SkillBuffs.Modifier("INCOMING_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FINAL_SCALAR,
                        plan.incomingMultiplier() - 1)), false)) return SkillEffects.Execution.FAILED;
        var sound = plan.sound();
        cast.sound(cast.feet().add(0, sound.height(), 0), "entity.blaze.shoot", sound.volume(), sound.pitch());
        for (long offset = 0; offset < plan.duration(); offset += plan.interval()) {
            int frame = (int) (offset / plan.interval());
            cast.later((int) offset, () -> draw(cast, plan, frame));
        }
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void draw(SkillEffects.Cast cast, OverdriveProgram.Plan plan, int frame) {
        var ring = plan.ring();
        var slash = plan.slash();
        Vec point = cast.player().getPosition().asVec().add(0, ring.height(), 0);
        SkillVisuals.ring(cast.instance(), point, ring.radius(), ring.points(), Particle.FLAME);
        var center = point.add(0, slash.height(), 0);
        Vec direction = cast.forward().rotateAroundY(frame * Math.PI / 2 * slash.quarterTurns()).withY(0);
        direction = direction.lengthSquared() < 1.0e-8 ? new Vec(0, 0, 1) : direction.normalize();
        for (int i = 0; i <= slash.segments(); i++) {
            double step = i / (double) slash.segments();
            Vec arm = direction.rotateAroundY(Math.toRadians(-slash.sweep() / 2 + slash.sweep() * step)).mul(slash.radius());
            SkillVisuals.point(cast.instance(), center.add(arm).add(0, (step - 0.5) * slash.rise(), 0), Particle.END_ROD);
        }
    }
}
