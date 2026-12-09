package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.PiercingLineProgram;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 隔離候補。直射と継承で共有飛翔を使い分け、着弾の戦闘処理は Java のまま。 */
public final class CompiledPiercingLineEffect {
    private CompiledPiercingLineEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, PiercingLineProgram program) {
        return execute(cast, program, program.launchPlan(cast.params()));
    }

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, PiercingLineProgram program,
                                          PiercingLineProgram.LaunchPlan plan) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var values = plan.directValues();
        var visual = plan.directVisual();
        var shot = new SkillEffects.Projectile(values.range(), values.speed(), values.padding(),
                Particle.END_ROD, Particle.ENCHANTED_HIT);
        cast.sound(cast.eye(), "entity.arrow.shoot", visual.volume(), visual.pitch());
        int[] hits = {0};
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, values.maxHits(), (target, impact) -> {
            int index = hits[0]++;
            hit(cast, target, values, 1, index);
            impact(cast, impact, visual, index);
        }, (impact, visible) -> impact(cast, impact, visual, hits[0]));
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void impact(SkillEffects.Cast cast, Vec point, PiercingLineProgram.Direct visual, int index) {
        SkillVisuals.ring(cast.instance(), point, visual.impactRadius(), visual.impactPoints(), Particle.END_ROD);
        cast.sound(point, "entity.arrow.hit", visual.impactVolume(), 1 + index * visual.pitchStep());
    }

    public static void inherited(SkillEffects.Cast cast, LivingEntity first, Vec impact, Vec direction, double multiplier,
                          PiercingLineProgram.Values plan, PiercingLineProgram.Inherited visual) {
        if (!cast.present()) return;
        inheritedHit(cast, first, impact, multiplier, 0, plan, visual);
        if (plan.maxHits() <= 1) return;
        var shot = new RangedProjectiles.Ballistic(direction.mul(plan.speed()), 0,
                (int) Math.ceil(plan.range() / plan.speed()), plan.range(), plan.padding(),
                plan.maxHits(), Particle.ELECTRIC_SPARK, Particle.CRIT);
        var hits = new AtomicInteger(1);
        RangedProjectiles.ballistic(cast, impact.add(direction.mul(visual.advance())), shot,
                Double.POSITIVE_INFINITY, Set.of(first.getUuid()),
                (target, at) -> inheritedHit(cast, target, at, multiplier, hits.getAndIncrement(), plan, visual),
                (block, visible) -> {});
    }

    private static void inheritedHit(SkillEffects.Cast cast, LivingEntity target, Vec impact, double multiplier,
                                     int index, PiercingLineProgram.Values plan, PiercingLineProgram.Inherited visual) {
        hit(cast, target, plan, multiplier, index);
        SkillVisuals.ring(cast.instance(), impact, visual.impactRadius(), visual.impactPoints(), Particle.ELECTRIC_SPARK);
    }

    private static void hit(SkillEffects.Cast cast, LivingEntity target, PiercingLineProgram.Values plan,
                            double multiplier, int index) {
        cast.hit(target, RANGED, NONE, plan.damage() * multiplier * Math.pow(plan.decay(), index));
    }
}
