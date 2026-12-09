package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ShieldImpactProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.legacy.PaladinDefenseDebuffs;

/** 盾の範囲打撃・防御低下を既存の戦闘APIに委ねる。 */
public final class CompiledShieldImpactEffect {
    private CompiledShieldImpactEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, ShieldImpactProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var keys = program.keys();
        double radius = cast.positive(keys.radius(), 6);
        double ratio = cast.positive(keys.damage(), 0.55);
        double reduction = cast.nonnegative(keys.reduction(), 30);
        int duration = cast.positiveInt(keys.duration(), 100);
        var flash = program.flash();
        var sounds = program.sounds();
        Vec center = cast.feet().add(0, flash.height(), 0);
        cast.sound(center, "entity.player.attack.strong", sounds.strikeVolume(), sounds.strikePitch());
        cast.sound(center, "item.shield.block", sounds.shieldVolume(), sounds.shieldPitch());
        for (int ring = 1; ring <= flash.rings(); ring++) {
            SkillVisuals.ring(cast.instance(), center.add(0, flash.ringHeight(), 0), radius * ring / flash.rings(),
                    flash.ringBasePoints() + flash.ringStepPoints() * ring, Particle.CRIT);
        }
        SkillVisuals.point(cast.instance(), center, Particle.EXPLOSION);
        for (var target : cast.targeting().radius(cast.instance(), center, radius, radius, Integer.MAX_VALUE, false)) {
            var visit = PaladinDefenseDebuffs.capture(target, cast.instance());
            var hit = cast.strike(target, MELEE, NONE, ratio);
            if (hit.evaded()) continue;
            PaladinDefenseDebuffs.apply(cast, target, visit, hit, PaladinDefenseDebuffs.Source.SHIELD_IMPACT, reduction, duration);
            Vec point = SkillTargeting.center(target);
            var debuff = program.debuff();
            SkillVisuals.line(cast.instance(), point.add(0, debuff.top(), 0), point.add(0, debuff.bottom(), 0),
                    debuff.spacing(), Particle.SMOKE);
        }
        return SkillEffects.Execution.ACCEPTED;
    }
}
