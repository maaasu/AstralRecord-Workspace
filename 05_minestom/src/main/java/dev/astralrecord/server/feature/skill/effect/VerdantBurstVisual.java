package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.ArrayList;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;

public final class VerdantBurstVisual {
    private static final Particle TRAIL = Particle.DUST.withProperties(TextColor.color(78, 205, 76), 1.35f);
    private static final Particle RING = Particle.DUST.withProperties(TextColor.color(165, 240, 90), 1.65f);

    private VerdantBurstVisual() {}

    public static void launch(Cast cast, Vec point) {
        SkillVisuals.cloud(cast.instance(), point, Particle.COMPOSTER, new Vec(.3, .25, .3), .04f, 20);
        cast.sound(point, "entity.arrow.shoot", 1.25f, .75f);
        cast.sound(point, "block.grass.break", .95f, 1.35f);
    }

    public static void flight(Cast cast, Vec from, Vec to) {
        SkillVisuals.cloud(cast.instance(), to, TRAIL, new Vec(.13, .13, .13), 0f, 7);
    }

    public static void impact(Cast cast, Vec point, boolean direct, double radius) {
        var instance = cast.instance();
        if (direct) {
            SkillVisuals.cloud(instance, point, Particle.HAPPY_VILLAGER, new Vec(.3, .3, .3), .03f, 12);
        }
        SkillVisuals.cloud(instance, point, Particle.EXPLOSION, new Vec(.22, .18, .22), 0f, 3);
        SkillVisuals.cloud(instance, point, Particle.COMPOSTER, new Vec(.8, .6, .8), .12f, 36);
        SkillVisuals.cloud(instance, point, Particle.BLOCK.withBlock(Block.MOSS_BLOCK), new Vec(.7, .45, .7), .08f, 28);
        var ring = new ArrayList<Vec>(24);
        for (int i = 0; i < 24; i++) {
            double theta = 2d * Math.PI * i / 24d;
            ring.add(point.add(radius * Math.cos(theta), 0d, radius * Math.sin(theta)));
        }
        SkillVisuals.pattern(instance, point, ring, RING, new Vec(.04, .04, .04), 0f, 2);
        cast.sound(point, "entity.generic.explode", .95f, 1.3f);
        cast.sound(point, "block.grass.break", 1.1f, .75f);
        cast.sound(point, "entity.firework_rocket.blast", .65f, 1.5f);
    }
}
