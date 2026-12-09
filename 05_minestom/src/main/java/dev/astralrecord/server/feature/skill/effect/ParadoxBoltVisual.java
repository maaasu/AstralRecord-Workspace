package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.ArrayList;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

/** 火と氷の色が交差する軌跡。戦闘判定とは独立した描画プリミティブ。 */
public final class ParadoxBoltVisual {
    private static final double TAU = 2d * Math.PI;
    private static final Vec UP = new Vec(0d, 1d, 0d);
    private static final Particle FIRE = Particle.DUST.withProperties(TextColor.color(255, 97, 39), 1.15f);
    private static final Particle ICE = Particle.DUST.withProperties(TextColor.color(84, 220, 255), 1.15f);
    private static final Particle FLASH = Particle.FLASH.withColor(TextColor.color(255, 255, 255));

    private ParadoxBoltVisual() {}

    public static void launch(Cast cast) {
        var center = cast.eye();
        var frame = basis(cast.forward());
        var fire = new ArrayList<Vec>(56);
        var ice = new ArrayList<Vec>(56);
        for (int i = 0; i < 56; i++) {
            double t = i / 55d, angle = TAU * t * 2d, radius = .34d * (1d - .55d * t);
            double along = .25d + 2.6d * t, x = Math.cos(angle) * radius, y = Math.sin(angle) * radius;
            fire.add(frame.at(center, along, x, y));
            ice.add(frame.at(center, along, -x, -y));
        }
        show(cast, center, fire, ice);
        cast.sound(center, "entity.blaze.shoot", .7f, 1.25f);
        cast.sound(center, "block.amethyst_block.chime", .55f, 1.6f);
    }

    public static void flight(Cast cast, Vec from, Vec to) {
        var offset = to.sub(from);
        if (offset.lengthSquared() < 1e-8) return;
        var frame = basis(offset.normalize());
        double length = offset.length(), phase = from.dot(frame.forward()) * 4.1d;
        var fire = new ArrayList<Vec>(32);
        var ice = new ArrayList<Vec>(32);
        for (int i = 0; i < 32; i++) {
            double along = length * i / 31d, angle = phase + along * 4.1d;
            double x = Math.cos(angle) * .25d, y = Math.sin(angle) * .25d;
            fire.add(frame.at(from, along, x, y));
            ice.add(frame.at(from, along, -x, -y));
        }
        show(cast, from, fire, ice);
    }

    public static void impact(Cast cast, Vec center) {
        var fire = new ArrayList<Vec>(48);
        var ice = new ArrayList<Vec>(48);
        for (int ray = 0; ray < 8; ray++) {
            double angle = TAU * ray / 8d;
            var points = ray % 2 == 0 ? fire : ice;
            for (int i = 1; i <= 12; i++) {
                double t = i / 12d;
                points.add(center.add(Math.cos(angle) * t * 1.15d, .12d + Math.sin(Math.PI * t) * .65d,
                        Math.sin(angle) * t * 1.15d));
            }
        }
        show(cast, center, fire, ice);
        SkillVisuals.point(cast.instance(), center, FLASH);
        cast.sound(center, "block.glass.break", .8f, 1.2f);
    }

    private static void show(Cast cast, Vec center, java.util.List<Vec> fire, java.util.List<Vec> ice) {
        SkillVisuals.pattern(cast.instance(), center, fire, FIRE);
        SkillVisuals.pattern(cast.instance(), center, ice, ICE);
    }

    private static Frame basis(Vec forward) {
        var lateral = forward.cross(UP);
        var right = lateral.lengthSquared() < 1e-8 ? new Vec(1d, 0d, 0d) : lateral.normalize();
        return new Frame(forward, right, right.cross(forward));
    }

    private record Frame(Vec forward, Vec right, Vec up) {
        public Vec at(Vec anchor, double advance, double x, double y) {
            return anchor.add(forward.mul(advance)).add(right.mul(x)).add(up.mul(y));
        }
    }
}
