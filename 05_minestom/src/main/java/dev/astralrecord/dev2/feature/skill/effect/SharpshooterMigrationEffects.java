package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.effect.SkillConditions.Type;
import dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.RANGED;

final class SharpshooterMigrationEffects {
    private SharpshooterMigrationEffects() {}

    static boolean elemental(Cast cast, boolean fire) {
        Element element = fire ? Element.FIRE : Element.ICE;
        Type condition = fire ? Type.BURNING : Type.FROZEN;
        Particle trail = fire ? Particle.FLAME : Particle.SNOWFLAKE;
        Particle impact = fire ? Particle.FLAME : Particle.ENCHANTED_HIT;
        var shot = RangedProjectiles.shot(cast, 16, 1.6, 0.6, trail, impact);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1, (target, ignored) -> {
            if (cast.hit(target, RANGED, element, cast.positive("damageRatio", 1.15))) {
                cast.condition(target, condition, cast.nonnegative("conditionChance", fire ? 24.5 : 50),
                        cast.positiveInt("conditionDurationTicks", fire ? 100 : 40), 0, RANGED);
            }
        }, null);
        cast.sound(cast.eye(), fire ? "entity.blaze.shoot" : "block.glass.break", 1.05f, fire ? 0.95f : 1.25f);
        return true;
    }

    static boolean glacialTrap(Cast cast) {
        Vec clipped = RangedProjectiles.clipped(cast, cast.positive("range", 16));
        Vec ground = RangedProjectiles.ground(cast, clipped, 2, 34);
        armTrap(cast, ground == null ? clipped : ground, 1);
        return true;
    }

    static void armTrap(Cast cast, Vec center, double multiplier) {
        double radius = cast.positive("radius", 3);
        SkillVisuals.ring(cast.instance(), center, radius, 24, Particle.SNOWFLAKE);
        cast.sound(center, "block.amethyst_block.chime", 0.8f, 1.4f);
        cast.later(12, () -> {
            double ratio = cast.positive("damageRatio", 0.9) * multiplier;
            for (var target : cast.targeting().sphere(cast.instance(), center, radius, cast.positiveInt("maxTargets", 5))) {
                if (cast.hit(target, RANGED, Element.ICE, ratio)) {
                    cast.condition(target, Type.FROZEN, cast.nonnegative("conditionChance", 35),
                            cast.positiveInt("conditionTicks", 40), 0, RANGED);
                }
            }
            SkillVisuals.ring(cast.instance(), center, radius, 24, Particle.ENCHANTED_HIT);
            cast.sound(center, "block.glass.break", 0.95f, 0.7f);
        });
    }

    static boolean phantomShot(Cast cast) {
        long[] lastHit = {-1};
        firePhantom(cast, lastHit);
        int interval = cast.positiveInt("shotIntervalTicks", 5);
        cast.later(interval, () -> firePhantom(RangedProjectiles.liveAim(cast), lastHit));
        cast.later(2 * interval, () -> firePhantom(RangedProjectiles.liveAim(cast), lastHit));
        return true;
    }

    private static void firePhantom(Cast cast, long[] lastHit) {
        var shot = RangedProjectiles.shot(cast, 16, 1.8, 1.1, Particle.ENCHANT, Particle.ENCHANTED_HIT);
        cast.sound(cast.eye(), "entity.arrow.shoot", 1.1f, 0.75f);
        cast.sound(cast.eye(), "entity.phantom.flap", 0.8f, 1.5f);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1, (target, impact) -> {
            boolean hit = cast.hit(target, RANGED, Element.NONE, cast.positive("damageRatio", 1.7));
            phantomImpact(cast, impact);
            if (!hit) return;
            long tick = cast.player().getAliveTicks();
            double recovery = cast.nonnegative("resourceRecoveryRatio", 0);
            if (recovery > 0 && lastHit[0] >= 0 && tick - lastHit[0] <= cast.positiveInt("successiveHitWindowTicks", 40)) {
                cast.recoverMana(cast.player(), SkillDamage.value(cast.stats(), "MAX_MANA", 0) * recovery);
                cast.recoverEnergy(cast.player(), SkillDamage.value(cast.stats(), "MAX_ENERGY", 0) * recovery);
            }
            lastHit[0] = tick;
        }, (block, visible) -> phantomImpact(cast, visible));
    }

    private static void phantomImpact(Cast cast, Vec impact) {
        SkillVisuals.ring(cast.instance(), impact, 1, 18, Particle.ENCHANTED_HIT);
        cast.sound(impact, "block.amethyst_block_chime", 0.9f, 0.6f);
    }

    static void inheritedPierce(Cast cast, LivingEntity first, Vec impact, Vec direction, double multiplier) {
        int maxHits = cast.positiveInt("maxHits", 3);
        pierce(cast, first, impact, multiplier, 0);
        if (maxHits <= 1) return;
        double speed = cast.positive("projectileSpeed", 2);
        double range = cast.positive("range", 23);
        var shot = new RangedProjectiles.Ballistic(direction.mul(speed), 0, (int) Math.ceil(range / speed),
                range, cast.positive("projectileHitRadius", 0.55), maxHits, Particle.ELECTRIC_SPARK, Particle.CRIT);
        var contacts = new AtomicInteger(1);
        RangedProjectiles.ballistic(cast, impact.add(direction.mul(0.1)), shot, Double.POSITIVE_INFINITY,
                Set.of(first.getUuid()), (target, position) -> pierce(cast, target, position, multiplier, contacts.getAndIncrement()),
                (block, visible) -> {});
    }

    private static void pierce(Cast cast, LivingEntity target, Vec impact, double multiplier, int index) {
        double ratio = cast.positive("damageRatio", 1.5) * multiplier * Math.pow(cast.positive("pierceDecay", 0.8), index);
        cast.hit(target, RANGED, Element.NONE, ratio);
        SkillVisuals.ring(cast.instance(), impact, 0.3, 8, Particle.ELECTRIC_SPARK);
    }

    static boolean ambition(Cast cast) {
        var shot = RangedProjectiles.shot(cast, 24, 1.6, 0.6, Particle.SPORE_BLOSSOM_AIR, Particle.CRIT);
        Vec origin = cast.eye().add(cast.forward().mul(0.8));
        int pellets = Math.min(48, cast.positiveInt("pelletCount", 1));
        for (Vec direction : RangedProjectiles.directions(cast.forward(), pellets, cast.nonnegative("spreadAngle", 20))) {
            SkillEffects.projectile(cast, origin, direction, shot, 1,
                    (target, impact) -> detonate(cast, impact, target),
                    (block, visible) -> detonate(cast, visible, null));
        }
        cast.sound(origin, "entity.arrow.shoot", 1.25f, 0.75f);
        cast.sound(origin, "block.grass.break", 0.95f, 1.35f);
        return true;
    }

    private static void detonate(Cast cast, Vec impact, LivingEntity direct) {
        double radius = cast.positive("explosionRadius", 3);
        int limit = cast.positiveInt("maxExplosionTargets", 6);
        if (direct != null) ambitionHit(cast, direct, cast.positive("damageRatio", 2));
        cast.targeting().sphere(cast.instance(), impact, radius, limit + (direct == null ? 0 : 1)).stream()
                .filter(target -> target != direct).limit(limit)
                .forEach(target -> ambitionHit(cast, target, cast.positive("explosionDamageRatio", 1)));
        SkillVisuals.ring(cast.instance(), impact, radius, 24, Particle.SPORE_BLOSSOM_AIR);
        cast.sound(impact, "entity.generic.explode", 0.95f, 1.3f);
    }

    private static void ambitionHit(Cast cast, LivingEntity target, double ratio) {
        cast.hit(target, RANGED, Element.NONE, cast.hasCondition(target) ? 2 * ratio : ratio);
    }

    static boolean thermalBreak(Cast cast) {
        var shot = RangedProjectiles.shot(cast, 18, 1.8, 0.6, Particle.ELECTRIC_SPARK, Particle.FLAME);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> thermalHit(cast, target, impact, 1),
                (block, visible) -> thermalImpact(cast, visible));
        cast.sound(cast.eye(), "entity.arrow.shoot", 1.05f, 0.9f);
        return true;
    }

    static void thermalHit(Cast cast, LivingEntity target, Vec impact, double multiplier) {
        boolean affected = cast.hasCondition(target, Type.BURNING) || cast.hasCondition(target, Type.FROZEN);
        double ratio = (cast.positive("damageRatio", 1.2) + (affected ? cast.nonnegative("statusBonusRatio", 0.9) : 0))
                * multiplier;
        cast.strike(target, RANGED, Map.of(Element.FIRE, ratio * 0.5, Element.ICE, ratio * 0.5));
        thermalImpact(cast, impact);
    }

    private static void thermalImpact(Cast cast, Vec point) {
        SkillVisuals.ring(cast.instance(), point, 0.4, 12, Particle.SNOWFLAKE);
        SkillVisuals.point(cast.instance(), point, Particle.FLAME);
        cast.sound(point, "block.amethyst_block.chime", 0.9f, 0.9f);
    }

    static void inheritedRicochet(Cast cast, LivingEntity first, Vec impact, double multiplier) {
        double ratio = cast.positive("damageRatio", 1.2) * multiplier;
        cast.hit(first, RANGED, Element.NONE, ratio);
        var visited = new HashSet<UUID>();
        visited.add(first.getUuid());
        double decay = cast.positive("bounceDecay", 0.7);
        bounce(cast, impact, visited, ratio * decay, decay, cast.positiveInt("bounceCount", 2));
    }

    private static void bounce(Cast cast, Vec from, Set<UUID> visited, double ratio, double decay, int remaining) {
        if (remaining <= 0) return;
        cast.later(3, () -> cast.targeting().sphere(cast.instance(), from, cast.positive("bounceRadius", 5), 24).stream()
                .filter(target -> !visited.contains(target.getUuid())).findFirst().ifPresent(target -> {
                    visited.add(target.getUuid());
                    Vec hit = SkillTargeting.center(target);
                    SkillVisuals.line(cast.instance(), from, hit, 0.3, Particle.ELECTRIC_SPARK);
                    cast.hit(target, RANGED, Element.NONE, ratio);
                    bounce(cast, hit, visited, ratio * decay, decay, remaining - 1);
                }));
    }
}
