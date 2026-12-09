package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ArrowRainProgram;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles.Ballistic;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.HashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 開幕矢と雨の着弾は共有投射物へ委譲し、世代に依存する値は発動済み計画から得る。 */
public final class CompiledArrowRainEffect {
    private CompiledArrowRainEffect() {}

    public static SkillEffects.Execution execute(Cast cast, ArrowRainProgram.CastPlan plan) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var opening = plan.opening();
        var shot = new Ballistic(cast.forward().mul(opening.speed()), opening.gravity(), opening.ticks(),
                opening.range(), opening.padding(), 1, Particle.CRIT, Particle.ENCHANTED_HIT);
        RangedProjectiles.ballistic(cast, cast.eye(), shot, Double.POSITIVE_INFINITY, (target, impact) -> {
            shieldHit(cast, target, opening.damage(), opening.shieldMultiplier());
            rain(cast, impact, impact.y(), 1, plan.rain());
        }, (impact, visible) -> rain(cast, visible, impact.y(), 1, plan.rain()));
        cast.sound(cast.eye(), "entity.arrow.shoot", opening.volume(), opening.pitch());
        return SkillEffects.Execution.ACCEPTED;
    }

    public static void rain(Cast cast, Vec center, double openingHeight, double multiplier, ArrowRainProgram.RainPlan plan) {
        if (!cast.present()) return;
        var pattern = plan.pattern();
        Vec above = cast.eye().add(0, pattern.sourceHeight(), 0);
        SkillVisuals.ring(cast.instance(), center.add(0, pattern.ringHeight(), 0), plan.radius(),
                Math.max(pattern.ringMinimum(), (int) Math.ceil(plan.radius() * pattern.ringDensity())), Particle.ENCHANT);
        int perTick = pattern.arrowsPerTick();
        double ratio = plan.damage() * multiplier;
        cast.repeat((plan.arrows() + perTick - 1) / perTick, frame -> {
            var random = ThreadLocalRandom.current();
            for (int index = frame * perTick; index < Math.min(plan.arrows(), (frame + 1) * perTick); index++) {
                Vec origin = above.add(offset(random, pattern.sourceRadius()))
                        .add(0, random.nextDouble(pattern.minJitter(), pattern.maxJitter()), 0);
                Vec probe = center.add(offset(random, plan.radius()));
                Vec ground = RangedProjectiles.ground(cast, probe, pattern.groundAbove(), pattern.groundBelow());
                Vec destination = ground == null ? probe : ground;
                int ticks = random.nextInt(pattern.minFlight(), pattern.maxFlightExclusive());
                var shot = new Ballistic(RangedProjectiles.velocity(origin, destination, ticks, pattern.gravity()),
                        pattern.gravity(), ticks, Double.POSITIVE_INFINITY, plan.padding(), 1, Particle.CRIT, Particle.ENCHANTED_HIT);
                RangedProjectiles.ballistic(cast, origin, shot, openingHeight,
                        (victim, ignored) -> shieldHit(cast, victim, ratio, plan.shieldMultiplier()), (block, visible) -> {});
            }
        });
    }

    private static Vec offset(ThreadLocalRandom random, double radius) {
        double angle = random.nextDouble(2 * Math.PI);
        double length = Math.sqrt(random.nextDouble()) * radius;
        return new Vec(Math.cos(angle) * length, 0, Math.sin(angle) * length);
    }

    private static void shieldHit(Cast cast, LivingEntity target, double ratio, double shield) {
        var stats = new HashMap<>(cast.stats());
        stats.put("SHIELD_DAMAGE_MULTIPLIER", shield);
        RangedProjectiles.withStats(cast, stats).hit(target, RANGED, NONE, ratio);
    }
}
