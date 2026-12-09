package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.SereneMendProgram;
import java.util.function.BooleanSupplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicSkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 剣気は既存の所有者からのみ取得・付与し、このアダプターはタグや状態を所有しない。 */
public final class CompiledSereneMendEffect {
    private CompiledSereneMendEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, SereneMendProgram program, boolean empowered,
                                          BooleanSupplier gainOneExistingReserve) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var player = cast.player();
        double maximum = player.getAttributeValue(Attribute.MAX_HEALTH);
        double ratio = plan.health() + (empowered ? plan.bonusHealth() : 0);
        if (!SkillConditions.healingBlocked(player)) MagicSkillEffects.applyHealing(cast, player, Math.min(maximum,
                player.getHealth() + maximum * ratio * cast.hpRecoveryMultiplier()));
        if (empowered) cast.recoverEnergy(player, plan.energy());
        boolean gained = !empowered && plan.gain() && gainOneExistingReserve.getAsBoolean();
        var ring = plan.rings();
        Vec center = cast.feet().add(0, ring.centerHeight(), 0);
        for (int i = 0; i < ring.frames(); i++) {
            int frame = i;
            cast.later(i * ring.interval(), () -> SkillVisuals.ring(cast.instance(),
                    center.add(0, frame * ring.heightStep(), 0), ring.baseRadius() - frame * ring.radiusStep(),
                    ring.points(), gained && frame == ring.frames() - 1 ? Particle.END_ROD : Particle.HAPPY_VILLAGER));
        }
        var sound = plan.sound();
        cast.sound(center, "block.amethyst_block.resonate", sound.volume(),
                gained ? sound.reinforcedPitch() : sound.normalPitch());
        return SkillEffects.Execution.ACCEPTED;
    }
}
