package dev.astralrecord.dev2.feature.skill.effect;

import java.util.List;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;

final class SwordSkillEffects {
    private SwordSkillEffects() {}

    static SkillEffects.Execution galeReaper(SkillEffects.Cast cast) {
        double range = cast.positive("range", 7);
        double padding = cast.positive("hitRadius", 1.25);
        double ratio = cast.positive("damageRatio", 3.4);
        int maximum = cast.positiveInt("maxTargets", 6);
        Vec destination = SkillMovement.dash(cast, range);
        if (destination == null) return SkillEffects.Execution.FAILED;
        Vec start = cast.feet().add(0, 0.9, 0);
        Vec end = destination.add(0, 0.9, 0);
        Vec direction = end.sub(start).normalize();
        boolean defeated = false;
        for (var hit : cast.targeting().line(cast.instance(), start, direction, start.distance(end), padding, false)
                .limit(maximum).toList()) {
            defeated |= melee(cast, hit.entity(), ratio).killed();
        }
        SkillVisuals.line(cast.instance(), start, end, 0.23, Particle.SWEEP_ATTACK);
        cast.sound(end, "entity.player.attack.strong", 0.85f, 1.3f);
        slash(cast, end, direction, 2.2, Particle.SWEEP_ATTACK, false);
        if (defeated) {
            SkillVisuals.ring(cast.instance(), end, 1.1, 24, Particle.CRIT);
            cast.sound(end, "block.amethyst_block.chime", 0.9f, 1.8f);
        }
        return defeated ? new SkillEffects.Execution(true, 1) : SkillEffects.Execution.ACCEPTED;
    }

    static boolean heartseeker(SkillEffects.Cast cast) {
        double range = cast.positive("range", 6);
        double padding = cast.positive("hitRadius", 0.8);
        var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(range));
        double distance = wall == null ? range : wall.clearDistance();
        var candidate = cast.targeting().firstHit(cast.instance(), cast.eye(), cast.forward(), distance, padding, wall != null);
        if (candidate == null) return false;
        var target = candidate.entity();
        double threshold = Math.min(1, cast.positive("executeThreshold", 0.35));
        double ratio = cast.positive("damageRatio", 5.2);
        double targetHealthRatio = target.getHealth() / Math.max(1, target.getAttributeValue(Attribute.MAX_HEALTH));
        if (targetHealthRatio <= threshold) ratio *= cast.positive("executeMultiplier", 1.5);
        Vec impact = target.getPosition().asVec().add(0, 0.9, 0);
        SkillVisuals.line(cast.instance(), cast.eye(), impact, 0.23, Particle.CRIT);
        cast.sound(impact, "entity.player.attack.strong", 0.85f, 1.3f);
        if (melee(cast, target, ratio).killed()) {
            double maximum = cast.player().getAttributeValue(Attribute.MAX_HEALTH);
            double recovery = Math.min(1, cast.positive("healHpRatio", 0.04));
            MagicSkillEffects.heal(cast, cast.player(), maximum * recovery, cast.stats());
        }
        return true;
    }

    static boolean mirageRetreat(SkillEffects.Cast cast) {
        double range = cast.positive("range", 4);
        double radius = cast.positive("radius", 2.8);
        double ratio = cast.positive("damageRatio", 1.35);
        int maximum = cast.positiveInt("maxTargets", 5);
        int hits = cast.positiveInt("hitCount", 3);
        int interval = cast.positiveInt("intervalTicks", 4);
        Vec end = SkillMovement.backstep(cast, range);
        if (end == null) return false;
        Vec echo = cast.feet().add(0, 0.8, 0);
        SkillVisuals.line(cast.instance(), echo, end.add(0, 0.8, 0), 0.35, Particle.PORTAL);
        cast.sound(echo, "entity.enderman.teleport", 0.45f, 1.7f);
        cast.repeat(hits, interval, frame -> {
            slash(cast, echo, cast.forward().rotateAroundY(frame * Math.PI * 2 / 3), radius,
                    Particle.PORTAL, frame % 2 == 0);
            SkillVisuals.ring(cast.instance(), echo, radius, 32, Particle.SWEEP_ATTACK);
            cast.targeting().sphere(cast.instance(), echo, radius, maximum).forEach(target -> melee(cast, target, ratio));
        });
        return true;
    }

    static boolean crescentDuet(SkillEffects.Cast cast) {
        double range = cast.positive("range", 4.5);
        double angle = cast.positive("angle", 65);
        double ratio = cast.positive("damageRatio", 2);
        double multiplier = cast.positive("criticalMultiplier", 1.6);
        int maximum = cast.positiveInt("maxTargets", 5);
        int interval = cast.positiveInt("intervalTicks", 4);
        cast.later(1, () -> {
            boolean critical = crescentSlash(cast, range, angle, maximum, ratio, false, false);
            cast.later(interval, () -> crescentSlash(cast, range, angle, maximum,
                    ratio * (critical ? multiplier : 1), true, critical));
        });
        return true;
    }

    private static boolean crescentSlash(SkillEffects.Cast cast, double range, double angle, int maximum,
                                         double ratio, boolean rising, boolean empowered) {
        var position = cast.player().getPosition();
        Vec feet = position.asVec();
        Vec eye = feet.add(0, cast.player().getEyeHeight(), 0);
        Vec direction = position.direction().normalize();
        slash(cast, eye, direction, range, empowered ? Particle.CRIT : Particle.PORTAL, rising);
        boolean critical = false;
        for (var target : cone(cast, feet, eye, direction, range, angle, maximum)) {
            critical |= melee(cast, target, ratio).critical();
        }
        return critical;
    }

    static boolean starCleave(SkillEffects.Cast cast) {
        double range = cast.positive("range", 5);
        double angle = cast.positive("angle", 70);
        double ratio = cast.positive("damageRatio", 3.8);
        double burstRadius = cast.positive("burstRadius", 3);
        double burstRatio = cast.positive("burstRatio", 1.4);
        int maximum = cast.positiveInt("maxTargets", 5);
        slash(cast, cast.eye(), cast.forward(), range, Particle.CRIT, true);
        Vec center = null;
        for (var target : cone(cast, cast.feet(), cast.eye(), cast.forward(), range, angle, maximum)) {
            Vec impact = target.getPosition().asVec().add(0, 0.8, 0);
            if (melee(cast, target, ratio).critical() && center == null) center = impact;
        }
        if (center != null) {
            Vec burstCenter = center;
            cast.later(1, () -> {
                for (int ray = 0; ray < 8; ray++) {
                    double arm = ray * Math.PI / 4;
                    Vec tip = burstCenter.add(burstRadius * Math.cos(arm), 0.2, burstRadius * Math.sin(arm));
                    SkillVisuals.line(cast.instance(), burstCenter, tip, 0.5, Particle.CRIT);
                }
                SkillVisuals.ring(cast.instance(), burstCenter, burstRadius, 22, Particle.CRIT);
                cast.sound(burstCenter, "block.amethyst_block.break", 1, 1.5f);
                cast.targeting().sphere(cast.instance(), burstCenter, burstRadius, maximum)
                        .forEach(target -> melee(cast, target, burstRatio));
            });
        }
        return true;
    }

    static boolean bladeTempest(SkillEffects.Cast cast) {
        double radius = cast.positive("radius", 4);
        double ratio = cast.positive("damageRatio", 1.5);
        int maximum = cast.positiveInt("maxTargets", 6);
        int hits = cast.positiveInt("hitCount", 4);
        int interval = cast.positiveInt("intervalTicks", 4);
        cast.repeat(hits, interval, frame -> {
            var position = cast.player().getPosition();
            Vec center = position.asVec().add(0, 0.8, 0);
            SkillVisuals.ring(cast.instance(), center, radius, 24, Particle.SWEEP_ATTACK);
            slash(cast, center, position.direction().rotateAroundY(frame * Math.PI / 2), radius,
                    Particle.PORTAL, frame % 2 == 0);
            for (var target : cast.targeting().sphere(cast.instance(), center, radius, maximum)) {
                if (melee(cast, target, ratio).critical()) {
                    SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), 0.7, 12, Particle.CRIT);
                }
            }
        });
        return true;
    }

    static boolean vortexEdge(SkillEffects.Cast cast) {
        double radius = cast.positive("radius", 5);
        double ratio = cast.positive("damageRatio", 3.2);
        double strength = Math.min(1.5, cast.positive("pullStrength", 0.85));
        double stop = cast.positive("stopDistance", 1.6);
        int maximum = cast.positiveInt("maxTargets", 6);
        Vec center = cast.feet().add(0, 0.8, 0);
        for (int arm = 0; arm < 3; arm++) {
            for (int point = 0; point <= 12; point++) {
                double progress = point / 12.0;
                double angle = arm * Math.PI * 2 / 3 + progress * Math.PI * 1.5;
                double sweepRadius = radius * (1 - progress * 0.85);
                SkillVisuals.point(cast.instance(), center.add(Math.cos(angle) * sweepRadius,
                        Math.sin(progress * Math.PI) * 0.45, Math.sin(angle) * sweepRadius), Particle.PORTAL);
            }
        }
        SkillVisuals.ring(cast.instance(), center, radius, 24, Particle.SWEEP_ATTACK);
        cast.sound(center, "entity.player.attack.sweep", 1, 0.65f);
        for (var target : cast.targeting().sphere(cast.instance(), center, radius, maximum)) {
            var hit = melee(cast, target, ratio);
            if (!hit.damaged() || hit.killed()) continue;
            Vec toward = center.sub(target.getPosition()).withY(0);
            double distance = toward.length();
            if (distance <= stop) continue;
            double speed = Math.min(strength, (distance - stop) * 0.5);
            SkillMovement.applyMobVelocity(cast, target, toward.mul(speed / distance).withY(0.08));
            SkillVisuals.line(cast.instance(), target.getPosition().asVec().add(0, 0.8, 0),
                    center, 0.3, Particle.PORTAL);
        }
        return true;
    }

    static boolean shieldImpact(SkillEffects.Cast cast) {
        double radius = cast.positive("radius", 6);
        double ratio = cast.positive("damageRatio", 0.55);
        double reduction = cast.nonnegative("defenseReductionRatio", 30);
        int duration = cast.positiveInt("defenseDebuffDurationTicks", 100);
        Vec center = cast.feet().add(0, 1, 0);
        cast.sound(center, "entity.player.attack.strong", 0.85f, 0.85f);
        cast.sound(center, "item.shield.block", 0.75f, 0.80f);
        for (int ring = 1; ring <= 5; ring++) {
            SkillVisuals.ring(cast.instance(), center.add(0, -0.85, 0), radius * ring / 5, 12 + 4 * ring, Particle.CRIT);
        }
        SkillVisuals.point(cast.instance(), center, Particle.EXPLOSION);
        for (var target : cast.targeting().radius(cast.instance(), center, radius, radius, Integer.MAX_VALUE, false)) {
            var visit = PaladinDefenseDebuffs.capture(target, cast.instance());
            var hit = melee(cast, target, ratio);
            if (hit.evaded()) continue;
            PaladinDefenseDebuffs.apply(cast, target, visit, hit, PaladinDefenseDebuffs.Source.SHIELD_IMPACT, reduction, duration);
            Vec point = SkillTargeting.center(target);
            SkillVisuals.line(cast.instance(), point.add(0, 0.9, 0), point.add(0, -0.4, 0), 0.2, Particle.SMOKE);
        }
        return true;
    }

    private static List<LivingEntity> cone(SkillEffects.Cast cast, Vec feet, Vec eye, Vec forward,
                                            double range, double angle, int maximum) {
        return cast.targeting().cone(cast.instance(), feet, eye, forward, range, angle, maximum);
    }

    private static SkillDamage.Hit melee(SkillEffects.Cast cast, LivingEntity target, double ratio) {
        return cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio);
    }

    private static void slash(SkillEffects.Cast cast, Vec center, Vec direction, double radius,
                              Particle particle, boolean rising) {
        Vec flat = direction.withY(0);
        Vec forward = flat.lengthSquared() > 1.0e-8 ? flat.normalize() : new Vec(0, 0, 1);
        Vec right = new Vec(-forward.z(), 0, forward.x());
        for (int band = 0; band < 2; band++) {
            for (int sample = 0; sample <= 12; sample++) {
                double angle = Math.toRadians(-65 + sample * 130.0 / 12);
                Vec offset = forward.mul(Math.cos(angle) * radius).add(right.mul(Math.sin(angle) * radius));
                SkillVisuals.point(cast.instance(), center.add(offset)
                        .add(0, band * 0.14 + (rising ? Math.sin(angle) * 1.1 : 0), 0), particle);
            }
        }
        cast.sound(center, "entity.player.attack.sweep", 0.8f, rising ? 1.4f : 0.9f);
    }
}
