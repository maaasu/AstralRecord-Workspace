package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.AirShiftProgram;
import java.util.function.BooleanSupplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.RangedState;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 速度を設定するのみ。ワールドの移動・衝突処理や既存着地検出を置き換えない。 */
public final class CompiledAirShiftEffect {
    private CompiledAirShiftEffect() {}

    public static boolean apply(SkillEffects.Cast cast, AirShiftProgram.Plan plan, Vec worldMoveInput,
                         BooleanSupplier spendEnergy, Runnable justDodge) {
        Player player = cast.player();
        if (plan == null || !cast.present() || player.isOnGround() || player.isFlying()
                || player.isFlyingWithElytra() || player.getVehicle() != null
                || Boolean.TRUE.equals(player.getTag(SkillEffects.MOVEMENT_BLOCKED))) return false;
        var state = RangedState.of(cast);
        if (state.airShiftUsed) return true;
        Vec horizontal = worldMoveInput.withY(0);
        if (horizontal.lengthSquared() <= 1e-8) horizontal = player.getPosition().withPitch(0).direction().neg();
        Vec shift = horizontal.normalize().mul(plan.horizontal()).withY(plan.vertical());
        var velocity = shift.mul(20);
        if (!Double.isFinite(velocity.x()) || !Double.isFinite(velocity.y()) || !Double.isFinite(velocity.z())) return false;
        if (!spendEnergy.getAsBoolean()) {
            sound(cast, plan.denied());
            return true;
        }
        player.setVelocity(velocity);
        state.airShiftUsed = true;
        justDodge.run();
        sound(cast, plan.trigger());
        SkillVisuals.line(cast.instance(), cast.feet(), cast.feet().add(shift), plan.lineSpacing(), Particle.CLOUD);
        return true;
    }

    private static void sound(SkillEffects.Cast cast, AirShiftProgram.Sound sound) {
        cast.sound(cast.feet(), sound.key(), sound.volume(), sound.pitch());
    }
}
