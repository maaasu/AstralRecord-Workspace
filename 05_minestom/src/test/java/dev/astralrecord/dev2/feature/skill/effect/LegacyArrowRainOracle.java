package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.effect.RangedProjectiles.Ballistic;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.util.HashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.NONE;

final class LegacyArrowRainOracle {
    private static final int ARROWS_PER_TICK = 3;
    private LegacyArrowRainOracle() {}

    static boolean arrowRain(Cast cast) {
        var shot = new Ballistic(cast.forward().mul(cast.positive("openingSpeed", 1.6)), 0.05, 24,
                cast.positive("range", 18), cast.positive("openingHitRadius", 0.45), 1,
                Particle.CRIT, Particle.ENCHANTED_HIT);
        RangedProjectiles.ballistic(cast, cast.eye(), shot, Double.POSITIVE_INFINITY, (target, impact) -> {
            shieldHit(cast, target, cast.ratioAt("damageRatios", 0, 0.84), 0.1);
            rain(cast, impact, impact.y(), 1);
        }, (impact, visible) -> rain(cast, visible, impact.y(), 1));
        cast.sound(cast.eye(), "entity.arrow.shoot", 1f, 0.8f);
        return true;
    }

    static void rain(Cast cast, Vec center, double openingHeight, double multiplier) {
        double radius = cast.positive("radius", 3);
        int arrows = Math.min(96, cast.positiveInt("arrowCount", 45));
        double ratio = cast.ratioAt("damageRatios", 1, 0.36) * multiplier;
        double hitRadius = cast.positive("rainHitRadius", 0.75);
        Vec above = cast.eye().add(0, 5, 0);
        SkillVisuals.ring(cast.instance(), center.add(0, 0.08, 0), radius,
                Math.max(16, (int) Math.ceil(radius * 8)), Particle.ENCHANT);
        cast.repeat((arrows + ARROWS_PER_TICK - 1) / ARROWS_PER_TICK, frame -> {
            var random = ThreadLocalRandom.current();
            for (int index = frame * ARROWS_PER_TICK; index < Math.min(arrows, (frame + 1) * ARROWS_PER_TICK); index++) {
                Vec origin = above.add(offset(random, 1.25)).add(0, random.nextDouble(-0.45, 0.46), 0);
                Vec probe = center.add(offset(random, radius));
                Vec ground = RangedProjectiles.ground(cast, probe, 6, 32);
                Vec destination = ground == null ? probe : ground;
                int ticks = random.nextInt(10, 15);
                var shot = new Ballistic(RangedProjectiles.velocity(origin, destination, ticks, 0.14),
                        0.14, ticks, Double.POSITIVE_INFINITY, hitRadius, 1, Particle.CRIT, Particle.ENCHANTED_HIT);
                RangedProjectiles.ballistic(cast, origin, shot, openingHeight,
                        (victim, ignored) -> shieldHit(cast, victim, ratio, 0.1), (block, visible) -> {});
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
