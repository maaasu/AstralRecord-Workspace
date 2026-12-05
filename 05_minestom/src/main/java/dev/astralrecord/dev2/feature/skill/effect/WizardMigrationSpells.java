package dev.astralrecord.dev2.feature.skill.effect;

import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.MAGIC;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.FIRE;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.ICE;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.LIGHTNING;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.NONE;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;

final class WizardMigrationSpells {
    private WizardMigrationSpells() {}

    static boolean arcaneOverload(SkillEffects.Cast cast) {
        double threshold = cast.positive("manaThreshold", 0.6);
        boolean empowered = cast.manaRatio() >= threshold;
        double ratio = cast.positive("damageRatio", 3.8) * (empowered ? cast.positive("empoweredMultiplier", 1.4) : 1);
        double radius = cast.positive("radius", 3.5);
        int maximum = cast.positiveInt("maxTargets", 5);
        Vec center = groundTarget(cast, cast.positive("range", 16));
        SkillVisuals.point(cast.instance(), center.add(0, 0.45, 0), Particle.EXPLOSION);
        cast.sound(center, "block.amethyst_block.resonate", 1.1f, empowered ? 1.3f : 0.8f);
        cast.targeting().sphere(cast.instance(), center, radius, maximum)
                .forEach(target -> cast.hit(target, MAGIC, NONE, ratio));
        cast.repeat(4, 2, frame -> {
            double wave = radius * (frame + 1) / 4;
            SkillVisuals.ring(cast.instance(), center, wave, 24, empowered ? Particle.END_ROD : Particle.ENCHANT);
            SkillVisuals.ring(cast.instance(), center.add(0, 0.24, 0), wave * 0.78, 18, Particle.ENCHANTED_HIT);
        });
        return true;
    }

    static boolean cinderLance(SkillEffects.Cast cast) {
        double range = cast.positive("range", 16);
        double radius = cast.positive("hitRadius", 0.6);
        double ratio = cast.positive("damageRatio", 2.2);
        double chance = cast.nonnegative("conditionChance", 70);
        int duration = cast.positiveInt("conditionTicks", 140);
        var targets = line(cast, range, radius, cast.positiveInt("maxTargets", 3));
        Vec end = MagicTerrain.clipped(cast, range);
        SkillVisuals.line(cast.instance(), cast.eye(), end, 0.30, Particle.FLAME);
        SkillVisuals.ring(cast.instance(), end, 0.48, 20, Particle.FLAME);
        cast.sound(cast.eye(), "entity.blaze.shoot", 0.7f, 0.8f);
        cast.later(1, () -> {
            for (var hit : targets) {
                if (!cast.hit(hit.entity(), MAGIC, FIRE, ratio)) continue;
                cast.condition(hit.entity(), SkillConditions.Type.BURNING, chance, duration, 1);
                Vec impact = SkillTargeting.center(hit.entity());
                SkillVisuals.point(cast.instance(), impact, Particle.FLAME);
                cast.sound(impact, "block.fire.extinguish", 0.4f, 1.55f);
            }
        });
        cast.repeat(3, frame -> SkillVisuals.ring(cast.instance(), end, 0.25 + frame * 0.15, 16, Particle.FLAME));
        return true;
    }

    static boolean stormChain(SkillEffects.Cast cast) {
        double range = cast.positive("range", 16);
        double radius = cast.positive("hitRadius", 0.5);
        double chain = cast.positive("chainRadius", 4);
        double ratio = cast.positive("damageRatio", 2);
        double chance = cast.nonnegative("conditionChance", 70);
        int duration = cast.positiveInt("conditionTicks", 120);
        int maximum = cast.positiveInt("maxTargets", 4);
        var hits = line(cast, range, radius, 1);
        Vec missed = MagicTerrain.clipped(cast, range);
        cast.later(1, () -> {
            if (hits.isEmpty()) {
                SkillVisuals.line(cast.instance(), cast.eye(), missed, 0.30, Particle.ELECTRIC_SPARK);
                return;
            }
            var target = hits.getFirst().entity();
            var visited = new HashSet<UUID>();
            Vec from = cast.eye();
            for (int index = 0; target != null && index < maximum; index++) {
                if (!cast.targeting().canHit(cast.instance(), target)) break;
                Vec impact = SkillTargeting.center(target);
                visited.add(target.getUuid());
                SkillVisuals.line(cast.instance(), from, impact, 0.25, Particle.ELECTRIC_SPARK);
                if (cast.hit(target, MAGIC, LIGHTNING, ratio)) {
                    cast.condition(target, SkillConditions.Type.SHOCKED, chance, duration, 1);
                    SkillVisuals.ring(cast.instance(), impact, 0.42, 10, Particle.ELECTRIC_SPARK);
                    cast.sound(impact, "entity.lightning_bolt.impact", 0.55f, 1.35f);
                }
                from = impact;
                target = cast.targeting().radius(cast.instance(), impact, chain, Integer.MAX_VALUE)
                        .stream().filter(candidate -> !visited.contains(candidate.getUuid())).findFirst().orElse(null);
            }
        });
        return true;
    }

    static boolean triadConvergence(SkillEffects.Cast cast) {
        Vec center = groundTarget(cast, cast.positive("range", 16));
        double radius = cast.positive("radius", 3);
        double ratio = cast.positive("damageRatio", 1.2);
        double bonus = cast.positive("conditionBonusRatio", 0.25);
        int maximum = cast.positiveInt("maxTargets", 5);
        SkillVisuals.point(cast.instance(), center.add(0, 0.45, 0), Particle.EXPLOSION);
        cast.sound(center, "entity.generic.explode", 0.75f, 1.25f);
        cast.sound(center, "block.glass.break", 0.55f, 0.7f);
        for (var target : cast.targeting().sphere(cast.instance(), center, radius, maximum)) {
            int count = 0;
            if (cast.hasCondition(target, SkillConditions.Type.BURNING)) count++;
            if (cast.hasCondition(target, SkillConditions.Type.CHILLED)) count++;
            if (cast.hasCondition(target, SkillConditions.Type.SHOCKED)) count++;
            double adjusted = ratio * (1 + count * bonus);
            var hit = cast.strike(target, MAGIC, Map.of(FIRE, adjusted, ICE, adjusted, LIGHTNING, adjusted));
            if (hit.damaged()) SkillVisuals.point(cast.instance(), SkillTargeting.center(target), Particle.ELECTRIC_SPARK);
        }
        cast.repeat(4, frame -> {
            double wave = radius * (frame + 1) / 4;
            SkillVisuals.ring(cast.instance(), center, wave, 24, Particle.FLAME);
            SkillVisuals.ring(cast.instance(), center.add(0, 0.20, 0), wave, 24, Particle.SNOWFLAKE);
            SkillVisuals.ring(cast.instance(), center.add(0, 0.40, 0), wave, 18, Particle.ELECTRIC_SPARK);
        });
        return true;
    }

    static boolean rimeNova(SkillEffects.Cast cast) {
        Vec center = cast.feet().add(0, 0.6, 0);
        double radius = cast.positive("radius", 8);
        double ratio = cast.positive("damageRatio", 2.2);
        double burningMultiplier = cast.positive("burningMultiplier", 1.4);
        double chance = cast.nonnegative("conditionChance", 100);
        int frozen = cast.positiveInt("frozenTicks", 40);
        int chill = cast.positiveInt("conditionTicks", 120);
        int limit = cast.positiveInt("maxTargets", 8);
        var struck = new HashSet<UUID>();
        var visuals = new MagicDisplays(cast.instance());
        Entity[] crystals = new Entity[6];
        drawSnowflake(cast, center);
        cast.repeat(9, 2, frame -> {
            if (frame == 0) {
                cast.sound(center, "block.glass.break", 1.2f, 0.65f);
                SkillVisuals.point(cast.instance(), center, Particle.SNOWFLAKE);
                for (int index = 0; index < crystals.length; index++) {
                    crystals[index] = visuals.add(rimeCrystal(center, radius, index, 0),
                            Block.PACKED_ICE, new Vec(0.22, 0.68, 0.22), index, 0);
                }
            }
            if (frame < 5) {
                double wave = radius * (frame + 1) / 5;
                SkillVisuals.ring(cast.instance(), center, wave, 28, Particle.SNOWFLAKE);
                SkillVisuals.ring(cast.instance(), center.add(0, 0.28, 0), wave, 18, Particle.END_ROD);
                applyRime(cast, center, wave, ratio, burningMultiplier, chance, frozen, chill, limit, struck);
            }
            for (int index = 0; index < crystals.length; index++) {
                visuals.update(crystals[index], rimeCrystal(center, radius, index, frame), frame * 0.2 + index, 0.1);
            }
            if (frame == 4) cast.sound(center, "block.amethyst_block.resonate", 1, 1.65f);
        }, visuals::close);
        return true;
    }

    private static void applyRime(SkillEffects.Cast cast, Vec center, double wave, double ratio,
                                  double burningMultiplier, double chance, int frozen, int chill, int limit,
                                  HashSet<UUID> struck) {
        for (var target : cast.targeting().sphere(cast.instance(), center, wave, limit + struck.size())) {
            if (struck.size() >= limit) break;
            if (!struck.add(target.getUuid())) continue;
            boolean burning = cast.hasCondition(target, SkillConditions.Type.BURNING);
            if (!cast.hit(target, MAGIC, ICE, ratio * (burning ? burningMultiplier : 1))) continue;
            cast.condition(target, SkillConditions.Type.FROZEN, chance, frozen, 1);
            cast.condition(target, SkillConditions.Type.CHILLED, chance, chill, 1);
            Vec impact = SkillTargeting.center(target);
            SkillVisuals.point(cast.instance(), impact, Particle.SNOWFLAKE);
            if (burning) {
                SkillVisuals.point(cast.instance(), impact, Particle.CLOUD);
                cast.sound(impact, "block.fire.extinguish", 0.45f, 1.6f);
            }
        }
    }

    private static void drawSnowflake(SkillEffects.Cast cast, Vec center) {
        Vec base = center.add(0, -0.52, 0);
        for (int index = 0; index < 6; index++) {
            double angle = Math.PI * index / 3;
            Vec outward = new Vec(Math.cos(angle), 0, Math.sin(angle));
            SkillVisuals.line(cast.instance(), base, base.add(outward.mul(1.76)), 0.20, Particle.SNOWFLAKE);
            for (int sign : new int[]{-1, 1}) {
                Vec branch = base.add(outward.mul(1.3));
                double twig = angle + sign * Math.PI / 3;
                SkillVisuals.line(cast.instance(), branch, branch.add(0.5 * Math.cos(twig), 0, 0.5 * Math.sin(twig)),
                        0.18, Particle.SNOWFLAKE);
            }
        }
    }

    private static Vec rimeCrystal(Vec center, double radius, int index, int frame) {
        double angle = Math.PI * index / 3;
        double distance = radius * Math.min(1, (frame + 1) / 5.0);
        return center.add(Math.cos(angle) * distance, 0.15 + Math.sin(Math.PI * frame / 8) * 0.45,
                Math.sin(angle) * distance);
    }

    static Vec groundTarget(SkillEffects.Cast cast, double range) {
        Vec aim = MagicTerrain.clipped(cast, range);
        Vec ground = MagicTerrain.ground(cast.instance(), aim, 3, 32);
        return ground == null ? aim : ground;
    }

    private static List<SkillTargeting.Hit> line(SkillEffects.Cast cast, double range, double padding, int maximum) {
        var block = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(range));
        double clear = block == null ? range : block.clearDistance();
        return cast.targeting().line(cast.instance(), cast.eye(), cast.forward(), clear, padding, block != null)
                .limit(maximum).toList();
    }
}
