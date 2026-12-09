package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ShieldDrainProgram;
import java.util.ArrayList;
import java.util.HashMap;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** HPとシールドの実損を分離し、通常シールドが実際に回復した場合だけ吸収を演出する。 */
public final class CompiledShieldDrainEffect {
    private CompiledShieldDrainEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, ShieldDrainProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var targets = cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                plan.range(), plan.angle(), plan.limit());
        var fan = plan.fan();
        var sounds = plan.sounds();
        Vec origin = cast.eye().add(cast.forward().mul(fan.forwardOffset())).add(0, fan.height(), 0);
        for (double radius : fan.sizeRatios()) {
            SkillVisuals.arc(cast.instance(), origin, cast.forward(), cast.right(), plan.range() * radius,
                    -plan.angle() / 2, plan.angle() / 2, fan.points(), Particle.ENCHANT);
        }
        cast.sound(origin, "entity.player.attack.sweep", sounds.sweepVolume(), sounds.sweepPitch());

        var stats = new HashMap<>(cast.stats());
        stats.put("SHIELD_DAMAGE_MULTIPLIER", plan.shieldMultiplier());
        var strike = RangedProjectiles.withStats(cast, stats);
        var recoveredFrom = new ArrayList<Vec>();
        for (var target : targets) {
            Vec point = SkillTargeting.center(target);
            float damage = strike.strike(target, MELEE, NONE, plan.ratio()).shieldDamage();
            if (damage <= 0) continue;
            SkillVisuals.point(cast.instance(), point, Particle.ELECTRIC_SPARK);
            if (cast.recoverShield(cast.player(), damage * plan.absorbRatio()) > 0) recoveredFrom.add(point);
        }
        if (!recoveredFrom.isEmpty()) {
            var transfer = plan.transfer();
            cast.repeat(transfer.frames(), frame -> {
                Vec arrival = cast.player().getPosition().asVec().add(0, transfer.height(), 0);
                for (Vec point : recoveredFrom) {
                    SkillVisuals.point(cast.instance(), point.lerp(arrival, (frame + 1d) / transfer.frames()), Particle.END_ROD);
                }
                if (frame == transfer.frames() - 1) {
                    SkillVisuals.ring(cast.instance(), arrival, transfer.ringRadius(), transfer.ringPoints(), Particle.END_ROD);
                    cast.sound(arrival, "block.amethyst_block.chime", sounds.arrivalVolume(), sounds.arrivalPitch());
                }
            });
        }
        return SkillEffects.Execution.ACCEPTED;
    }
}
