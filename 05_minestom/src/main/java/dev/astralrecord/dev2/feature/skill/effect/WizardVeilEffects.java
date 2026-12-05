package dev.astralrecord.dev2.feature.skill.effect;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

final class WizardVeilEffects {
    private static final String ID = "wizard_mana_veil";

    private WizardVeilEffects() {}

    static boolean cast(SkillEffects.Cast cast) {
        int duration = cast.positiveInt("durationTicks", 100);
        double incoming = Math.min(1, cast.positive("incomingMultiplier", 0.8));
        double outgoing = Math.min(1, cast.positive("outgoingMultiplier", 0.8));
        double regeneration = cast.positive("manaRegenBonus", 40);
        double reduction = BigDecimal.ONE.subtract(BigDecimal.valueOf(incoming)).movePointRight(2)
                .setScale(8, RoundingMode.HALF_UP).doubleValue();
        var modifiers = List.of(
                new SkillBuffs.Modifier("DAMAGE_REDUCTION_RATE", SkillBuffs.Operation.FLAT, reduction),
                new SkillBuffs.Modifier("FINAL_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FINAL_SCALAR, outgoing - 1),
                new SkillBuffs.Modifier("MP_REGEN", SkillBuffs.Operation.FLAT, regeneration));
        if (!cast.buff(cast.player(), ID, duration, modifiers, false)) return false;
        draw(cast, 0);
        cast.sound(cast.feet(), "block.amethyst_block.resonate", 0.65f, 1.5f);
        if (duration > 5) cast.later(4, () -> cast.repeat((duration - 1) / 5, 5, frame -> {
            if (SkillBuffs.has(cast.player(), ID)) draw(cast, frame + 1);
        }));
        return true;
    }

    private static void draw(SkillEffects.Cast cast, int frame) {
        Vec center = cast.player().getPosition().asVec().add(0, 0.32, 0);
        for (int index = 0; index < 30; index++) {
            double progress = index / 29.0;
            double angle = Math.PI * 2 * progress + frame * 0.35;
            double radius = 0.75 + Math.sin(progress * Math.PI) * 0.24;
            SkillVisuals.point(cast.instance(), center.add(Math.cos(angle) * radius, progress * 1.5,
                    Math.sin(angle) * radius), index % 3 == 0 ? Particle.END_ROD : Particle.ENCHANT);
        }
    }
}
