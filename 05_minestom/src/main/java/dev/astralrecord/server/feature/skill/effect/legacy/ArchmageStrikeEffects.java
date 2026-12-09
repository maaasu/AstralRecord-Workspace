package dev.astralrecord.server.feature.skill.effect.legacy;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicCircles;
import dev.astralrecord.server.feature.skill.effect.MagicTerrain;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 現存する魔法陣数を発動時点で確定するアークメイジの攻撃。 */
public final class ArchmageStrikeEffects {
    private final MagicCircles circles;

    public ArchmageStrikeEffects(MagicCircles circles) {
        this.circles = circles;
    }

    public boolean starfall(SkillEffects.Cast cast) {
        Vec center = MagicTerrain.archmageGround(cast, cast.positive("range", 16));
        if (center == null) return false;
        double radius = cast.positive("radius", 3);
        double ratio = cast.positive("power", 1.4) * (1 + circleBonus(cast) * 0.2);
        begin(cast, center);
        SkillVisuals.ring(cast.instance(), center, radius, 24, Particle.END_ROD);
        for (var target : targets(cast, center, radius, 6)) {
            if (!hit(cast, target, ratio)) continue;
            Vec impact = SkillTargeting.center(target);
            SkillVisuals.line(cast.instance(), impact.add(0.45, 3.3, 0), impact, 0.23, Particle.END_ROD);
            SkillVisuals.point(cast.instance(), impact, Particle.CRIT);
        }
        return true;
    }

    public boolean astralSpear(SkillEffects.Cast cast) {
        Vec center = MagicTerrain.archmageGround(cast, cast.positive("range", 18));
        if (center == null) return false;
        double radius = cast.positive("radius", 2);
        double ratio = cast.positive("power", 2) * (1 + circleBonus(cast) * 0.3);
        begin(cast, center);
        var ordered = targets(cast, center, radius, 1);
        if (ordered.isEmpty()) {
            SkillVisuals.line(cast.instance(), cast.eye(), center, 0.35, Particle.END_ROD);
            return true;
        }
        var target = ordered.getFirst();
        Vec impact = SkillTargeting.center(target);
        SkillVisuals.line(cast.instance(), cast.eye(), impact, 0.2, Particle.END_ROD);
        if (hit(cast, target, ratio)) {
            SkillVisuals.ring(cast.instance(), impact, 0.62, 16, Particle.END_ROD);
        }
        return true;
    }

    public boolean gravityNova(SkillEffects.Cast cast) {
        Vec center = MagicTerrain.archmageGround(cast, cast.positive("range", 16));
        if (center == null) return false;
        double radius = cast.positive("radius", 2.5) + circleBonus(cast) * 0.75;
        double ratio = cast.positive("power", 1.2);
        begin(cast, center);
        SkillVisuals.ring(cast.instance(), center, radius, 24, Particle.PORTAL);
        SkillVisuals.ring(cast.instance(), center.add(0, 0.4, 0), radius * 0.55, 18, Particle.ENCHANT);
        for (var target : targets(cast, center, radius, 8)) {
            var struck = cast.strike(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio);
            if (!struck.damaged()) continue;
            SkillVisuals.point(cast.instance(), SkillTargeting.center(target), Particle.PORTAL);
            if (!struck.killed()) knockback(cast, target, center, 0.75, 0.2);
        }
        return true;
    }

    public boolean orbitalVolley(SkillEffects.Cast cast) {
        Vec center = MagicTerrain.archmageGround(cast, cast.positive("range", 18));
        if (center == null) return false;
        double radius = cast.positive("radius", 4);
        double ratio = cast.positive("power", 0.75);
        int shots = 2 + circleBonus(cast);
        begin(cast, center);
        SkillVisuals.ring(cast.instance(), center.add(0, 0.35, 0), radius, 24, Particle.ENCHANT);
        cast.repeat(shots, 3, index -> {
            var ordered = targets(cast, center, radius, 4);
            var target = ordered.isEmpty() ? null : ordered.get(index % ordered.size());
            Vec impact = target == null ? center.add(0, 0.2, 0) : SkillTargeting.center(target);
            double angle = Math.PI * 2 * index / shots;
            Vec origin = center.add(Math.cos(angle) * 1.2, 1.7, Math.sin(angle) * 1.2);
            SkillVisuals.line(cast.instance(), origin, impact, 0.23, Particle.END_ROD);
            if (target != null && hit(cast, target, ratio)) {
                SkillVisuals.point(cast.instance(), impact, Particle.ENCHANTED_HIT);
                cast.sound(impact, "block.amethyst_block.hit", 0.4f, 1.15f + index * 0.1f);
            }
        });
        return true;
    }

    public boolean astralRay(SkillEffects.Cast cast) {
        int count = Math.addExact(cast.positiveInt("circleCount", 1), Math.multiplyExact(circles.count(cast), 2));
        int interval = cast.positiveInt("circleIntervalTicks", 5);
        double range = cast.positive("range", 18);
        double ratio = cast.positive("damageRatio", 1.2);
        cast.repeat(count, interval, ignored -> summonRay(cast, range, ratio));
        return true;
    }

    private void summonRay(SkillEffects.Cast cast, double range, double ratio) {
        var random = ThreadLocalRandom.current();
        double bearing = random.nextDouble(Math.PI * 2);
        double radius = random.nextDouble(2, 8);
        Vec center = cast.player().getPosition().asVec().add(Math.cos(bearing) * radius,
                random.nextDouble(6, 10), Math.sin(bearing) * radius);
        var dimension = MinecraftServer.getDimensionTypeRegistry().get(cast.instance().getDimensionType());
        if (dimension != null) center = center.withY(Math.min(center.y(), dimension.minY() + dimension.height() - 2));
        double tilt = Math.toRadians(random.nextDouble(25, 40));
        double direction = random.nextDouble(Math.PI * 2);
        Vec right = new Vec(Math.cos(direction), 0, Math.sin(direction));
        Vec across = new Vec(-Math.sin(direction) * Math.cos(tilt), Math.sin(tilt),
                Math.cos(direction) * Math.cos(tilt));
        Vec rayOrigin = center;
        var circle = circles.open(cast, null, null, null);
        Vec[] beamEnd = {null};
        circle.repeat(11, 2, frame -> {
            int age = frame * 2;
            if (age < 20) drawRayCircle(cast, rayOrigin, right, across, age);
            if (age == 10) beamEnd[0] = fireRay(cast, rayOrigin, range, ratio);
            if (beamEnd[0] != null && age >= 10 && age < 20) {
                SkillVisuals.line(cast.instance(), rayOrigin, beamEnd[0], 0.28 + (age - 10) * 0.02, Particle.END_ROD);
            }
            return true;
        });
    }

    private static Vec fireRay(SkillEffects.Cast cast, Vec origin, double range, double ratio) {
        Vec feet = cast.player().getPosition().asVec();
        var candidates = cast.targeting().sphere(cast.instance(), feet, range, Integer.MAX_VALUE, false)
                .stream().filter(target -> SkillTargeting.visible(cast.instance(), origin, SkillTargeting.center(target)))
                .toList();
        if (candidates.isEmpty()) return null;
        var target = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        Vec impact = SkillTargeting.center(target);
        cast.sound(origin, "block.beacon.activate", 0.65f, 1.8f);
        if (hit(cast, target, ratio)) {
            SkillVisuals.ring(cast.instance(), impact, 0.65, 20, Particle.END_ROD);
            cast.sound(impact, "block.amethyst_block.chime", 0.45f, 1.65f);
        }
        return impact;
    }

    private static void drawRayCircle(SkillEffects.Cast cast, Vec center, Vec right, Vec across, int age) {
        int shown = Math.min(24, (int) Math.ceil(24 * (age + 2) / 10d));
        double scale = age <= 10 ? 1 : (20 - age) / 10d;
        for (int index = 0; index < shown; index++) {
            double angle = Math.PI * 2 * index / 24;
            Vec outward = right.mul(Math.cos(angle)).add(across.mul(Math.sin(angle)));
            SkillVisuals.point(cast.instance(), center.add(outward.mul(1.35 * scale)), Particle.END_ROD);
            SkillVisuals.point(cast.instance(), center.add(outward.mul(1.05 * scale)), Particle.ENCHANT);
        }
    }

    private int circleBonus(SkillEffects.Cast cast) {
        return Math.min(3, circles.count(cast));
    }

    private static void begin(SkillEffects.Cast cast, Vec center) {
        cast.sound(center, "block.beacon.power_select", 0.5f, 1.7f);
    }

    private static List<LivingEntity> targets(SkillEffects.Cast cast, Vec center, double radius, int maximum) {
        return cast.targeting().radius(cast.instance(), center, radius, 3, maximum, true);
    }

    public static boolean hit(SkillEffects.Cast cast, LivingEntity target, double ratio) {
        return cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio);
    }

    public static void knockback(SkillEffects.Cast cast, LivingEntity target, Vec center, double strength, double vertical) {
        Vec away = target.getPosition().asVec().sub(center).withY(0);
        if (away.lengthSquared() > 1.0e-8) away = away.normalize().mul(strength);
        SkillMovement.applyMobVelocity(cast, target, away.withY(vertical));
    }
}
