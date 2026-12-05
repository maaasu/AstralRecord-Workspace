package dev.astralrecord.dev2.feature.skill.effect;

import java.util.Comparator;
import java.util.Map;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;

final class MagicSkillEffects {
    private static final Particle[] LANCE_STRANDS = {Particle.ENCHANT, Particle.ELECTRIC_SPARK, Particle.END_ROD};

    private MagicSkillEffects() {}

    static boolean selfHeal(SkillEffects.Cast cast) {
        double rate = Math.min(100, cast.positive("healPercent", 25)) / 100;
        SkillVisuals.ring(cast.instance(), cast.feet(), 0.8, 28, Particle.END_ROD);
        SkillVisuals.point(cast.instance(), cast.feet().add(0, 1, 0), Particle.HEART);
        if (heal(cast, cast.player(), cast.player().getAttributeValue(Attribute.MAX_HEALTH) * rate, cast.stats())) {
            SkillVisuals.line(cast.instance(), cast.feet(), cast.feet().add(0, 1.8, 0), 0.35, Particle.END_ROD);
            cast.sound(cast.feet(), "block.beacon.activate", 0.40f, 1.45f);
        }
        return true;
    }

    static boolean healAura(SkillEffects.Cast cast) {
        double radius = cast.positive("radius", 4);
        double height = cast.positive("height", 3);
        double minimum = cast.positive("healAmount", 5);
        double percent = cast.positive("healPercent", 1);
        SkillVisuals.ring(cast.instance(), cast.feet(), radius, 32, Particle.END_ROD);
        SkillVisuals.point(cast.instance(), cast.feet().add(0, 1, 0), Particle.HEART);
        cast.instance().getPlayers().stream()
                .filter(target -> target.isOnline() && !target.isDead())
                .filter(target -> {
                    Vec delta = target.getPosition().asVec().sub(cast.feet());
                    return delta.withY(0).lengthSquared() <= radius * radius && Math.abs(delta.y()) <= height;
                })
                .sorted(Comparator.comparing(target -> target.getUuid().toString()))
                .forEach(target -> {
                    var stats = target == cast.player() ? cast.stats() : cast.supportTargetStats().apply(target);
                    if (stats == null) return;
                    double amount = Math.max(minimum, target.getHealth() * percent / 100);
                    if (heal(cast, target, amount, stats)) {
                        SkillVisuals.point(cast.instance(), target.getPosition().asVec().add(0, 1, 0), Particle.HEART);
                    }
                });
        return true;
    }

    static boolean heal(SkillEffects.Cast cast, Player target, double baseAmount, Map<String, Double> targetStats) {
        if (!cast.present() || target.isDead() || SkillConditions.healingBlocked(target)) {
            return false;
        }
        double support = Math.max(0, SkillDamage.value(cast.stats(), "SUPPORT_POWER", 0));
        double received = Math.max(0, SkillDamage.value(targetStats, "HEALING_INCREASE", 0));
        float before = target.getHealth();
        double result = Math.min(target.getAttributeValue(Attribute.MAX_HEALTH),
                before + baseAmount * (1 + support / 100) * (1 + received / 100) * cast.hpRecoveryMultiplier());
        return applyHealing(cast, target, result);
    }

    static boolean applyHealing(SkillEffects.Cast cast, Player target, double result) {
        float before = target.getHealth();
        if (result <= before) return false;
        target.setHealth((float) result);
        float applied = target.getHealth() - before;
        if (applied > 0) cast.resources().healed(cast.player(), target, applied);
        return applied > 0;
    }

    static boolean fireball(SkillEffects.Cast cast) {
        double range = cast.positive("range", 16);
        double radius = cast.positive("radius", 2.25);
        double ratio = cast.positive("damageRatio", 1.32);
        int maxTargets = cast.positiveInt("maxTargets", 4);
        double speed = cast.positive("projectileSpeed", 1.45);
        double padding = cast.positive("projectileHitRadius", 0.45);
        SkillEffects.projectile(cast, range, speed, padding, Particle.FLAME, Particle.FLAME,
                (target, impact) -> fireballImpact(cast, impact, impact, radius, ratio, maxTargets),
                (impact, visible) -> fireballImpact(cast, impact, visible, radius, ratio, maxTargets));
        cast.sound(cast.eye(), "entity.blaze.shoot", 1, 1.05f);
        return true;
    }

    private static void fireballImpact(SkillEffects.Cast cast, Vec display, Vec center, double radius,
                                       double ratio, int maxTargets) {
        SkillVisuals.point(cast.instance(), display, Particle.EXPLOSION);
        SkillVisuals.ring(cast.instance(), display, radius, 18, Particle.FLAME);
        cast.targeting().radius(cast.instance(), center, radius, maxTargets).forEach(target ->
                cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.FIRE, ratio));
        cast.sound(display, "entity.generic.explode", 0.50f, 1.55f);
    }

    static boolean prismaticDart(SkillEffects.Cast cast) {
        double range = cast.positive("range", 16);
        double ratio = cast.positive("damageRatio", 1.4);
        double speed = cast.positive("projectileSpeed", 1.6);
        double padding = cast.positive("hitRadius", 0.3);
        normalRing(cast, cast.eye(), 0.4, Particle.ENCHANT);
        normalRing(cast, cast.eye().add(cast.forward().mul(0.25)), 0.23, Particle.END_ROD);
        SkillEffects.projectile(cast, range, speed, padding, Particle.ENCHANT, Particle.ENCHANTED_HIT,
                (target, impact) -> {
                    if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio)) {
                        normalRing(cast, impact, 0.45, Particle.ENCHANT);
                        cast.sound(impact, "block.amethyst_block.break", 0.60f, 1.55f);
                    }
                }, null);
        return true;
    }

    static boolean manaSiphon(SkillEffects.Cast cast) {
        if (cast.recoverMana() == null) return false;
        double range = cast.positive("range", 14);
        double ratio = cast.positive("damageRatio", 1.2);
        double speed = cast.positive("projectileSpeed", 1.2);
        double padding = cast.positive("hitRadius", 0.35);
        double recovered = cast.positive("manaRecovery", 20);
        normalRing(cast, cast.eye(), 0.45, Particle.SNOWFLAKE);
        SkillEffects.projectile(cast, range, speed, padding, Particle.SNOWFLAKE, Particle.ENCHANTED_HIT,
                (target, impact) -> {
                    if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio)) {
                        cast.sound(impact, "block.enchantment_table.use", 0.55f, 0.80f);
                        cast.recoverMana().accept(recovered);
                    }
                }, null);
        return true;
    }

    static boolean arcaneLance(SkillEffects.Cast cast) {
        double range = cast.positive("range", 20);
        double ratio = cast.positive("damageRatio", 3.2);
        double padding = cast.positive("hitRadius", 0.3);
        int limit = cast.positiveInt("maxTargets", 3);
        var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(range));
        double distance = wall == null ? range : wall.clearDistance();
        var end = cast.eye().add(cast.forward().mul(distance));
        cast.targeting().line(cast.instance(), cast.eye(), cast.forward(), distance, padding, wall != null)
                .limit(limit).forEach(hit -> cast.hit(hit.entity(), SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio));
        normalRing(cast, cast.eye().add(cast.forward().mul(Math.min(distance, 0.5))), 0.48, Particle.ENCHANT);
        cast.repeat(9, 2, frame -> {
            if (frame < 6) {
                lanceTrail(cast, distance * (frame + 1) / 6);
            } else {
                normalRing(cast, end.sub(cast.forward().mul(Math.min(distance, 0.12))),
                        0.24 + (frame - 6) * 0.18, Particle.END_ROD);
            }
        });
        return true;
    }

    private static void lanceTrail(SkillEffects.Cast cast, double front) {
        double start = Math.max(1, front - 5);
        if (front < start) return;
        Vec up = cast.right().cross(cast.forward()).normalize();
        for (int strand = 0; strand < LANCE_STRANDS.length; strand++) {
            int points = 8;
            for (int index = 0; index <= points; index++) {
                double distance = start + (front - start) * index / points;
                double taper = Math.min(1, (front - distance) / 0.85);
                double radius = 0.46 * Math.sin(Math.PI * distance / 3) * taper;
                double angle = Math.PI * 2 * (distance + strand) / 3;
                Vec point = cast.eye().add(cast.forward().mul(distance))
                        .add(cast.right().mul(radius * Math.cos(angle))).add(up.mul(radius * Math.sin(angle)));
                SkillVisuals.point(cast.instance(), point, LANCE_STRANDS[strand]);
            }
        }
    }

    private static void normalRing(SkillEffects.Cast cast, Vec center, double radius, Particle particle) {
        Vec up = cast.right().cross(cast.forward()).normalize();
        for (int index = 0; index < 16; index++) {
            double angle = Math.PI * 2 * index / 16;
            SkillVisuals.point(cast.instance(), center.add(cast.right().mul(radius * Math.cos(angle)))
                    .add(up.mul(radius * Math.sin(angle))), particle);
        }
    }
}
