package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.SmashProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 固定着弾点・共有対象検索・共有ノックバックを使う、宣言済みスマッシュの実行。 */
public final class CompiledSmashEffect {
    private static final Vec UP = new Vec(0, 1, 0);
    private CompiledSmashEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, SmashProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var ground = program.ground();
        var cues = program.cues();
        var candidates = cast.targeting().radius(cast.instance(), cast.eye(), plan.primaryRadius(), Integer.MAX_VALUE);
        LivingEntity primary = candidates.stream().filter(target -> Double.isFinite(
                        SkillTargeting.rayDistance(target, cast.eye(), cast.forward(), plan.primaryRadius())))
                .findFirst().orElse(candidates.isEmpty() ? null : candidates.getFirst());
        Vec direction = cast.player().getPosition().withPitch(0).direction();
        Vec impact = primary == null ? groundImpact(cast, direction, ground)
                : primary.getPosition().asVec().add(0, ground.contactLift(), 0);
        Vec strike = impact == null ? cast.feet() : impact;
        Vec right = direction.cross(UP).mul(cues.swingSide());
        SkillVisuals.line(cast.instance(), strike.add(right).add(0, cues.swingHeight(), 0), strike,
                cues.swingSpacing(), Particle.ELECTRIC_SPARK);
        cast.sound(cast.feet(), "entity.player.attack.sweep", cues.swingVolume(), cues.swingPitch());
        if (impact == null) return SkillEffects.Execution.ACCEPTED;
        cast.later(plan.impactDelayTicks(), () -> {
            if (primary != null) cast.hit(primary, MELEE, NONE, plan.damageRatio());
            cast.targeting().radius(cast.instance(), impact, plan.impactRadius(), Integer.MAX_VALUE).stream()
                    .filter(target -> target != primary).limit(plan.maxSecondaryTargets()).forEach(target -> {
                        if (!cast.hit(target, MELEE, NONE, plan.secondaryRatio())) return;
                        Vec away = target.getPosition().asVec().sub(impact).withY(0);
                        if (away.lengthSquared() > 1.0E-6) away = away.normalize().mul(plan.secondaryKnockback());
                        SkillMovement.applyMobVelocity(cast, target, away.withY(cues.knockbackLift()));
                    });
            SkillVisuals.point(cast.instance(), impact.add(0, cues.hitHeight(), 0), Particle.CRIT);
            cast.repeat(cues.ringFrames(), frame -> SkillVisuals.ring(cast.instance(), impact,
                    plan.impactRadius() * (frame + 1) / cues.ringFrames(), cues.ringPoints(), Particle.SWEEP_ATTACK));
            cast.sound(impact, "entity.player.attack.strong", cues.hitVolume(), cues.hitPitch());
        });
        return SkillEffects.Execution.ACCEPTED;
    }

    private static Vec groundImpact(SkillEffects.Cast cast, Vec direction, SmashProgram.Ground parameters) {
        Vec start = cast.feet().add(0, parameters.originHeight(), 0);
        var wall = SkillTargeting.blockHit(cast.instance(), start, direction.mul(parameters.forwardRange()));
        double clear = wall == null ? parameters.forwardRange() : wall.clearDistance();
        for (double distance = clear; distance > 0; distance -= parameters.backstep()) {
            var ground = SkillTargeting.blockHit(cast.instance(), start.add(direction.mul(distance)),
                    new Vec(0, -parameters.probeDepth(), 0));
            if (ground != null) return ground.position().add(0, parameters.contactLift(), 0);
        }
        var ground = SkillTargeting.blockHit(cast.instance(), start, new Vec(0, -parameters.fallbackDepth(), 0));
        return ground == null ? null : ground.position().add(0, parameters.contactLift(), 0);
    }
}
