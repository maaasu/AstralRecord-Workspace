package dev.astralrecord.dev2.feature.skill.effect;

import java.util.Map;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;

final class MagicSkillEffects {
    private static final Particle[] LANCE_STRANDS = {Particle.ENCHANT, Particle.ELECTRIC_SPARK, Particle.END_ROD};

    private MagicSkillEffects() {}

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

    static void normalRing(SkillEffects.Cast cast, Vec center, double radius, Particle particle) {
        Vec up = cast.right().cross(cast.forward()).normalize();
        for (int index = 0; index < 16; index++) {
            double angle = Math.PI * 2 * index / 16;
            SkillVisuals.point(cast.instance(), center.add(cast.right().mul(radius * Math.cos(angle)))
                    .add(up.mul(radius * Math.sin(angle))), particle);
        }
    }
}
