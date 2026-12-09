package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.RiposteProgram;
import java.util.function.BooleanSupplier;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 既存の剣気ストアと斬撃演出への限定された二つの呼び出しだけを受ける。 */
public final class CompiledRiposteEffect {
    @FunctionalInterface
    public interface Slash {
        void draw(double range, Particle particle, boolean rising);
    }

    private CompiledRiposteEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, RiposteProgram program,
                                          BooleanSupplier useOneExistingReserve, Slash slash) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        boolean empowered = useOneExistingReserve.getAsBoolean();
        slash.draw(plan.range(), empowered ? Particle.END_ROD : Particle.SWEEP_ATTACK, empowered);
        var sound = plan.sound();
        cast.sound(cast.eye(), "entity.player.attack.sweep", sound.volume(),
                empowered ? sound.empoweredPitch() : sound.normalPitch());
        double ratio = plan.damage() * (empowered ? plan.multiplier() : 1d);
        boolean landed = false;
        for (var target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                plan.range(), plan.angle(), plan.limit())) {
            if (cast.hit(target, MELEE, NONE, ratio) && empowered) {
                landed = true;
                SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), plan.finish().radius(),
                        plan.finish().points(), Particle.END_ROD);
            }
        }
        if (landed && plan.reset() != null) {
            cast.clearCooldown(plan.reset().first());
            cast.clearCooldown(plan.reset().second());
        }
        return SkillEffects.Execution.ACCEPTED;
    }
}
