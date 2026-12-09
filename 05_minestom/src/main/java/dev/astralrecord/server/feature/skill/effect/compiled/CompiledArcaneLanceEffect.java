package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ArcaneLanceProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicSkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 検証用。即時の直線ダメージと、発動の有効性を再確認する遅延演出を分ける。 */
public final class CompiledArcaneLanceEffect {
    private static final Particle[] STRANDS = {Particle.ENCHANT, Particle.ELECTRIC_SPARK, Particle.END_ROD};

    private CompiledArcaneLanceEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, ArcaneLanceProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(plan.range()));
        double distance = wall == null ? plan.range() : wall.clearDistance();
        var end = cast.eye().add(cast.forward().mul(distance));
        cast.targeting().line(cast.instance(), cast.eye(), cast.forward(), distance, plan.padding(), wall != null)
                .limit(plan.maxTargets()).forEach(hit -> cast.hit(hit.entity(), SkillDamage.Attack.MAGIC,
                        SkillDamage.Element.NONE, plan.ratio()));
        var muzzle = program.muzzle();
        var cadence = program.cadence();
        var tip = program.tip();
        MagicSkillEffects.normalRing(cast, cast.eye().add(cast.forward().mul(Math.min(distance, muzzle.maximumAdvance()))),
                muzzle.radius(), Particle.ENCHANT);
        cast.repeat(cadence.travelFrames() + cadence.terminalFrames(), cadence.interval(), frame -> {
            if (frame < cadence.travelFrames()) {
                drawTrail(cast, distance * (frame + 1) / cadence.travelFrames(), program.helix());
            } else {
                MagicSkillEffects.normalRing(cast, end.sub(cast.forward().mul(Math.min(distance, tip.maximumRetreat()))),
                        tip.radius() + (frame - cadence.travelFrames()) * tip.growth(), Particle.END_ROD);
            }
        });
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void drawTrail(SkillEffects.Cast cast, double front, ArcaneLanceProgram.Helix helix) {
        double start = Math.max(helix.minimumDepth(), front - helix.visibleLength());
        if (front < start) return;
        Vec up = cast.right().cross(cast.forward()).normalize();
        for (int strand = 0; strand < STRANDS.length; strand++) {
            for (int index = 0; index <= helix.segments(); index++) {
                double distance = start + (front - start) * index / helix.segments();
                double taper = Math.min(1, (front - distance) / helix.taperLength());
                double radius = helix.amplitude() * Math.sin(Math.PI * distance / helix.period()) * taper;
                double angle = Math.PI * 2 * (distance + strand) / helix.period();
                Vec point = cast.eye().add(cast.forward().mul(distance))
                        .add(cast.right().mul(radius * Math.cos(angle))).add(up.mul(radius * Math.sin(angle)));
                SkillVisuals.point(cast.instance(), point, STRANDS[strand]);
            }
        }
    }
}
