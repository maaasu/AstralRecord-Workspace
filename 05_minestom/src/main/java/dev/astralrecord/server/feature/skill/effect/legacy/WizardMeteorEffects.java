package dev.astralrecord.server.feature.skill.effect.legacy;

import dev.astralrecord.server.feature.skill.SkillDefinition;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicCircles;
import dev.astralrecord.server.feature.skill.effect.MagicDisplays;
import dev.astralrecord.server.feature.skill.effect.MagicSparks;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 着弾まで陣を数え、その後は中央から外へ一度ずつ火属性ダメージを適用する。 */
public final class WizardMeteorEffects {
    private static final Block[] MATERIALS = {Block.MAGMA_BLOCK, Block.BLACKSTONE, Block.GILDED_BLACKSTONE,
            Block.MAGMA_BLOCK, Block.BLACKSTONE, Block.MAGMA_BLOCK, Block.GILDED_BLACKSTONE};
    private static final double IMPACT_RADIUS = 3;
    private final MagicCircles circles;

    public WizardMeteorEffects(MagicCircles circles) {
        this.circles = circles;
    }

    public boolean meteor(SkillEffects.Cast cast) {
        double range = cast.positive("range", 16);
        Vec offset = cast.forward().mul(range);
        var wall = MagicSparks.surface(cast.instance(), cast.eye(), offset);
        Vec impact = wall == null ? cast.eye().add(offset) : wall.position().add(wall.normal().mul(0.12));
        var spec = new Meteor(cast.positive("radius", 8), cast.positive("damageRatio", 6.30),
                cast.positiveInt("impactDelayTicks", 60), 1,
                cast.nonnegative("burningChance", 25), cast.positiveInt("burningDurationTicks", 100), true);
        if (spec.delay < 4 || (spec.delay & 1) != 0) return false;
        summon(cast, impact, spec);
        SkillVisuals.line(cast.instance(), cast.eye(), impact, 0.5, Particle.FLAME);
        SkillVisuals.ring(cast.instance(), impact, 0.65, 18, Particle.FLAME);
        return true;
    }

    public void compactStrike(SkillEffects.Cast cast, Vec impact, double radius, double ratio, int delay, double scale) {
        summon(cast, impact, new Meteor(radius, ratio, delay, scale, 0, 0, false));
    }

    public void phoenixHatch(SkillEffects.Cast cast, Vec impact, SkillDefinition.Resolved maximumLevel) {
        var params = maximumLevel.params();
        int delay = maximumLevelValue(params, "impactDelayTicks", 60).intValue();
        if (delay < 4 || (delay & 1) != 0) return;
        summon(cast, impact, new Meteor(maximumLevelValue(params, "radius", 8),
                maximumLevelValue(params, "damageRatio", 6.30), delay, 1,
                maximumLevelValue(params, "burningChance", 25),
                maximumLevelValue(params, "burningDurationTicks", 100).intValue(), true));
    }

    private static Double maximumLevelValue(com.google.gson.JsonObject params, String name, double fallback) {
        var raw = params.get(name);
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isNumber()) return fallback;
        double value = raw.getAsDouble();
        return Double.isFinite(value) && value >= 0 ? value : fallback;
    }

    private void summon(SkillEffects.Cast cast, Vec impact, Meteor spec) {
        var random = ThreadLocalRandom.current();
        double azimuth = random.nextDouble(Math.PI * 2);
        double sideways = 18 * Math.tan(Math.toRadians(random.nextDouble(25, 40)));
        Vec slope = new Vec(Math.cos(azimuth) * sideways, 18, Math.sin(azimuth) * sideways);
        Vec origin = impact.add(slope);
        var displays = new MagicDisplays(cast.instance());
        Entity[] blocks = new Entity[MATERIALS.length];
        var circle = circles.open(cast, null, null, displays::close);
        Set<UUID> struck = new HashSet<>();
        try {
            for (int index = 0; index < blocks.length; index++) {
                double scale = (index == 0 ? 1.3 : 0.35 + (index % 3) * 0.10) * spec.scale;
                blocks[index] = displays.add(origin, MATERIALS[index], new Vec(scale), 0, 0);
            }
            circle.repeat(spec.delay / 2 + 1, 2, frame -> {
                int age = frame * 2;
                if (age >= spec.delay) {
                    circle.close();
                    detonate(cast, impact, spec, struck);
                    return false;
                }
                int flight = spec.delay - 2;
                Vec center = impact.add(slope.mul(1 - Math.pow(Math.min(1, age / (double) flight), 1.45)));
                for (int index = 0; index < blocks.length; index++) {
                    double orbit = index * Math.PI * 0.72 + age * 0.11;
                    double distance = index == 0 ? 0 : (0.58 + index % 3 * 0.22) * spec.scale;
                    Vec shard = center.add(Math.cos(orbit) * distance,
                            index == 0 ? 0 : (index % 3 - 1) * 0.44 * spec.scale, Math.sin(orbit) * distance);
                    displays.update(blocks[index], shard, age * 0.09 + orbit, age * 0.07 + index);
                }
                if (age < flight) {
                    SkillVisuals.point(cast.instance(), center, Particle.FLAME);
                    SkillVisuals.point(cast.instance(), center.add(slope.normalize().mul(0.8 * spec.scale)), Particle.SMOKE);
                }
                if (age % 4 == 0) sigil(cast, impact, spec.radius);
                return true;
            });
        } catch (RuntimeException | Error failure) {
            circle.close();
            throw failure;
        }
    }

    private static void sigil(SkillEffects.Cast cast, Vec impact, double radius) {
        SkillVisuals.ring(cast.instance(), impact, radius, 28, Particle.FLAME);
        SkillVisuals.ring(cast.instance(), impact, radius * 0.8, 20, Particle.FLAME);
        double center = Math.min(2.65, radius * 0.55);
        for (int point = 0; point < 5; point++) {
            double begin = point * Math.PI * 2 / 5;
            double finish = begin + Math.PI * 4 / 5;
            Vec from = impact.add(Math.cos(begin) * center, 0.06, Math.sin(begin) * center);
            Vec to = impact.add(Math.cos(finish) * center, 0.06, Math.sin(finish) * center);
            SkillVisuals.line(cast.instance(), from, to, 0.45, Particle.ELECTRIC_SPARK);
        }
    }

    private static void detonate(SkillEffects.Cast cast, Vec impact, Meteor spec, Set<UUID> struck) {
        Vec burst = impact.add(0, 0.45, 0);
        SkillVisuals.point(cast.instance(), burst, Particle.EXPLOSION);
        SkillVisuals.point(cast.instance(), burst, Particle.FLAME);
        SkillVisuals.point(cast.instance(), burst, Particle.SMOKE);
        cast.sound(impact, "entity.generic.explode", (float) (2 * spec.scale), 0.72f);
        boolean wave = spec.expands && spec.radius > IMPACT_RADIUS;
        damage(cast, impact, 0, wave ? IMPACT_RADIUS : spec.radius, spec, struck);
        if (!wave) return;
        cast.later(1, () -> cast.repeat(10, 2, frame -> {
            double previous = IMPACT_RADIUS + (spec.radius - IMPACT_RADIUS) * frame / 10;
            double now = IMPACT_RADIUS + (spec.radius - IMPACT_RADIUS) * (frame + 1) / 10;
            SkillVisuals.ring(cast.instance(), impact.add(0, 0.12, 0), now, 28, Particle.FLAME);
            SkillVisuals.ring(cast.instance(), impact.add(0, 0.4, 0), Math.max(IMPACT_RADIUS, now - 0.45),
                    20, Particle.SMOKE);
            damage(cast, impact, previous, now, spec, struck);
        }));
    }

    private static void damage(SkillEffects.Cast cast, Vec impact, double previous, double radius,
                               Meteor spec, Set<UUID> struck) {
        Set<UUID> passed = new HashSet<>();
        if (previous > 0) {
            cast.targeting().sphere(cast.instance(), impact, previous, Integer.MAX_VALUE)
                    .forEach(target -> passed.add(target.getUuid()));
        }
        for (var target : cast.targeting().sphere(cast.instance(), impact, radius, Integer.MAX_VALUE)) {
            if (passed.contains(target.getUuid()) || !struck.add(target.getUuid())) continue;
            if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.FIRE, spec.ratio)
                    && spec.burningChance > 0) {
                cast.condition(target, SkillConditions.Type.BURNING, spec.burningChance, spec.burningDuration, 1);
            }
        }
    }

    private record Meteor(double radius, double ratio, int delay, double scale, double burningChance,
                          int burningDuration, boolean expands) {}
}
