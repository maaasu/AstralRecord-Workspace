package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.HolySmashProgram;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.legacy.DefensiveMigrationEffects;
import dev.astralrecord.server.feature.skill.effect.legacy.PaladinDefenseDebuffs;
import dev.astralrecord.server.feature.skill.effect.legacy.PaladinFields;

/** 隔離パイロット。判定と命中、本人の聖域・既存追撃だけをホストから使う。 */
public final class CompiledHolySmashEffect {
    private CompiledHolySmashEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, HolySmashProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var slash = program.slash();
        var ring = program.defenseRing();
        boolean field = PaladinFields.withinOwnField(cast.player());
        boolean rewarded = false;
        SkillVisuals.arc(cast.instance(), cast.eye().add(0, slash.height(), 0), cast.forward(), cast.right(),
                plan.range() * slash.rangeScale(), -plan.angle() * slash.angleScale(), plan.angle() * slash.angleScale(),
                slash.points(), Particle.END_ROD);
        for (var target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                plan.range(), plan.angle(), plan.limit())) {
            var visit = PaladinDefenseDebuffs.capture(target, cast.instance());
            var hit = cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, plan.hitRatio());
            if (hit.damaged()) DefensiveMigrationEffects.chaseHolyHit(cast, target);
            if (!field || hit.evaded()) continue;
            PaladinDefenseDebuffs.apply(cast, target, visit, hit, PaladinDefenseDebuffs.Source.HOLY_SMASH,
                    plan.defense(), plan.defenseTicks());
            SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), ring.radius(), ring.points(), Particle.SMOKE);
            if (!rewarded) {
                cast.recoverEnergy(cast.player(), plan.energy());
                rewarded = true;
            }
        }
        if (!rewarded) return SkillEffects.Execution.ACCEPTED;
        double reduction = Math.clamp(SkillDamage.value(cast.stats(), "COOLDOWN_REDUCTION", 0), 0, 50);
        return new SkillEffects.Execution(true, (long) Math.ceil(plan.cooldown() * (1 - reduction / 100)));
    }
}
