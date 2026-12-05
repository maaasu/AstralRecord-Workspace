package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.effect.RangedProjectiles.Ballistic;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.TaskSchedule;

import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.NONE;

final class HunterMigrationEffects {
    private static final int ARROWS_PER_TICK = 3;

    private HunterMigrationEffects() {}

    static boolean healArrow(Cast cast, boolean alpha) {
        if (alpha) RangedState.of(cast).healReceived = RangedState.until(cast, 60, true);
        var shot = new Ballistic(cast.forward().mul(cast.positive("projectileSpeed", 1.25)), 0.14, 80, 48,
                cast.positive("projectileHitRadius", 0.45), Integer.MAX_VALUE, Particle.HAPPY_VILLAGER, Particle.HEART);
        RangedProjectiles.ballistic(cast, cast.eye(), shot, Double.POSITIVE_INFINITY, (target, impact) -> {
            cast.hit(target, RANGED, NONE, cast.positive("damageRatio", 0.36));
            healingArea(cast, impact, alpha);
        }, (impact, visible) -> healingArea(cast, visible, alpha));
        cast.sound(cast.eye(), "entity.arrow.shoot", 1f, 0.78f);
        return true;
    }

    private static void healingArea(Cast cast, Vec center, boolean alpha) {
        double radius = cast.positive("radius", 2);
        var healed = new HashSet<UUID>();
        cast.sound(center, "block.beacon.power_select", 0.8f, 1.35f);
        SkillVisuals.point(cast.instance(), center, Particle.HEART);
        cast.repeat(cast.positiveInt("areaDurationTicks", 60), tick -> {
            if (tick % 5 == 0) SkillVisuals.ring(cast.instance(), center, radius, 20, Particle.HAPPY_VILLAGER);
            for (var player : cast.instance().getPlayers()) {
                Vec delta = player.getPosition().asVec().sub(center);
                if (!player.isOnline() || player.isDead() || Math.abs(delta.y()) > radius
                        || delta.withY(0).lengthSquared() > radius * radius) continue;
                var stats = player == cast.player() ? cast.stats() : cast.supportTargetStats().apply(player);
                if (stats == null || !healed.add(player.getUuid())) continue;
                double amount = alpha ? player.getAttributeValue(Attribute.MAX_HEALTH)
                        * cast.positive("healPercent", 3.5) / 100d : cast.positive("healAmount", 45);
                if (MagicSkillEffects.heal(cast, player, amount, RangedState.modified(player, stats))) {
                    SkillVisuals.point(cast.instance(), player.getPosition().asVec().add(0, 1, 0), Particle.HEART);
                }
            }
        });
    }

    static boolean arrowRain(Cast cast) {
        var shot = new Ballistic(cast.forward().mul(cast.positive("openingSpeed", 1.6)), 0.05, 24,
                cast.positive("range", 18), cast.positive("openingHitRadius", 0.45), 1,
                Particle.CRIT, Particle.ENCHANTED_HIT);
        RangedProjectiles.ballistic(cast, cast.eye(), shot, Double.POSITIVE_INFINITY, (target, impact) -> {
            shieldHit(cast, target, cast.ratioAt("damageRatios", 0, 0.84), 0.1, null);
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
                        (victim, ignored) -> shieldHit(cast, victim, ratio, 0.1, null), (block, visible) -> {});
            }
        });
    }

    private static Vec offset(ThreadLocalRandom random, double radius) {
        double angle = random.nextDouble(2 * Math.PI);
        double length = Math.sqrt(random.nextDouble()) * radius;
        return new Vec(Math.cos(angle) * length, 0, Math.sin(angle) * length);
    }

    static boolean buildUp(Cast cast) {
        int duration = cast.positiveInt("buffDurationTicks", 200);
        var state = RangedState.of(cast);
        var buff = RangedState.until(cast, duration, cast.positive("rangedAttackIncreaseRatio", 0.11));
        state.rangedPower = buff;
        cast.sound(cast.feet(), "block.beacon.power_select", 0.8f, 1.2f);
        SkillVisuals.ring(cast.instance(), cast.feet(), 0.85, 16, Particle.ENCHANT);
        double recovery = cast.positive("energyRecoveryRatio", 0.01);
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private long nextRecovery = 20;

            @Override public TaskSchedule get() {
                if (!cast.present() || state.rangedPower != buff || nextRecovery > duration) return TaskSchedule.stop();
                double maximum = SkillDamage.value(cast.stats(), "MAX_ENERGY", 0);
                if (cast.recoverEnergy(cast.player(), maximum * recovery) > 0) {
                    SkillVisuals.point(cast.instance(), cast.player().getPosition().asVec().add(0, 1, 0),
                            Particle.HAPPY_VILLAGER);
                }
                nextRecovery += 20;
                return nextRecovery <= duration ? TaskSchedule.tick(20) : TaskSchedule.stop();
            }
        }, TaskSchedule.tick(20));
        return true;
    }

    static boolean crashArrow(Cast cast) {
        var shot = RangedProjectiles.shot(cast, 14, 1.35, 0.45, Particle.ELECTRIC_SPARK, Particle.CRIT);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, ignored) -> crashHit(cast, target, 1), (block, visible) -> {});
        cast.sound(cast.eye(), "entity.arrow.shoot", 1.15f, 0.75f);
        return true;
    }

    static void crashHit(Cast cast, LivingEntity target, double multiplier) {
        shieldHit(cast, target, cast.positive("damageRatio", 0.45) * multiplier,
                cast.positive("shieldBreakMultiplier", 3), cast.nonnegative("superStarCriticalChance", 50));
    }

    private static void shieldHit(Cast cast, LivingEntity target, double ratio, double shield, Double superCritical) {
        var stats = new HashMap<>(cast.stats());
        stats.put("SHIELD_DAMAGE_MULTIPLIER", shield);
        if (superCritical != null) stats.put("SUPER_CRITICAL_RATE", superCritical);
        RangedProjectiles.withStats(cast, stats).hit(target, RANGED, NONE, ratio);
    }
}
