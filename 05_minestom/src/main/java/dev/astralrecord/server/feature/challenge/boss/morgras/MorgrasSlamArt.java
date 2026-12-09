package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;

/** Geometry for the existing resource pack's moss vines and impact spikes. */
public final class MorgrasSlamArt {
    private static final long BEDROCK_EFFECT = 0x4153544D4F534631L;
    private static final double[][] IMPACT_SPOTS = {{.9, 0}, {1.9, -22}, {1.9, 0}, {1.9, 22},
            {2.8, -31}, {2.8, -10}, {2.8, 10}, {2.8, 31}};

    public enum Style {
        RING(0, "astralrecord:midgard_moss_zombie_warning_ring"),
        SPORE_RING(1, "astralrecord:midgard_moss_zombie_warning_spore"),
        VINE(2, "astralrecord:midgard_moss_zombie_warning_vine"),
        SPIKES(3, "astralrecord:midgard_moss_zombie_impact_spikes"),
        SPORE_BURST(4, "astralrecord:midgard_moss_zombie_impact_spores");
        public final int number;
        public final String itemModel;
        Style(int number, String key) { this.number = number; itemModel = key; }
    }

    public record Shape(Style style, Pos at, float width, float height, float length) {
        public UUID marker(long random) {
            long payload = random & ~0xfff_ffff_ffffL;
            payload |= style.number | dimension(width) << 8 | dimension(length) << 20 | dimension(height) << 32;
            return new UUID(BEDROCK_EFFECT, payload);
        }
    }

    private static long dimension(float value) { return Math.clamp(Math.round(value * 32), 1, 0xfff); }
    public static int frameAt(Style style, long age) {
        age = Math.max(0, age);
        return style == Style.SPIKES || style == Style.SPORE_BURST ? (int)Math.min(3, age / 2) : (int)(age / 3 % 4);
    }

    public static List<Shape> warning(MorgrasAttackArea area) {
        if (area instanceof MorgrasSporeGeometry spore)
            return List.of(circle(Style.SPORE_RING, spore.origin(), MorgrasSporeGeometry.RADIUS, 1));
        if (area instanceof MorgrasRootLaneGeometry lane) {
            var shift = new Vec(-lane.direction().z(), 0, lane.direction().x()).mul(MorgrasRootLaneGeometry.HALF_WIDTH);
            var end = lane.origin().add(lane.direction().mul(lane.length()));
            return List.of(segment(lane.origin().add(shift), end.add(shift), .35f),
                    segment(lane.origin().sub(shift), end.sub(shift), .35f));
        }
        if (area instanceof MorgrasRingGeometry ring) {
            if (ring.kind() == MorgrasRingGeometry.Kind.BRIAR)
                return List.of(circle(Style.RING, ring.origin(), ring.inner(), .75),
                        circle(Style.RING, ring.origin(), ring.outer(), .75));
            return List.of(circle(Style.RING, ring.origin(), ring.outer(), 1.3));
        }
        var fan = (MorgrasSlamGeometry) area;
        double angle = Math.atan2(fan.direction().z(), fan.direction().x());
        var effects = new ArrayList<Shape>(8);
        effects.add(segment(fan.origin(), at(fan, angle - Math.PI / 4, MorgrasSlamGeometry.RADIUS)));
        effects.add(segment(fan.origin(), at(fan, angle + Math.PI / 4, MorgrasSlamGeometry.RADIUS)));
        for (int i = 0; i < 6; i++) {
            double a = angle - Math.PI / 4 + Math.PI * i / 12;
            effects.add(segment(at(fan, a, MorgrasSlamGeometry.RADIUS),
                    at(fan, a + Math.PI / 12, MorgrasSlamGeometry.RADIUS)));
        }
        return List.copyOf(effects);
    }

    public static List<Shape> impact(MorgrasAttackArea area) {
        if (area instanceof MorgrasSporeGeometry spore)
            return List.of(circle(Style.SPORE_BURST, spore.origin(), MorgrasSporeGeometry.RADIUS, 1));
        if (area instanceof MorgrasRootLaneGeometry lane) {
            var result = new ArrayList<Shape>();
            int steps = (int)Math.ceil(lane.length() * 2);
            for (int i = 2; i <= steps; i += 4) {
                var at = lane.origin().add(lane.direction().mul(lane.length() * i / steps));
                float diameter = (float) (MorgrasRootLaneGeometry.HALF_WIDTH * 2);
                result.add(new Shape(Style.SPIKES, new Pos(at.x(), at.y() + .08, at.z()), diameter, 1, diameter));
            }
            return List.copyOf(result);
        }
        if (area instanceof MorgrasRingGeometry ring) {
            if (ring.kind() == MorgrasRingGeometry.Kind.BRIAR) {
                var result = new ArrayList<Shape>(12);
                for (int i = 0; i < 12; i++) result.add(circle(Style.SPIKES,
                        offset(ring.origin(), Math.TAU * i / 12, (ring.inner() + ring.outer()) / 2), 1.1 * ring.scale(), 1));
                return List.copyOf(result);
            }
            var result = new ArrayList<Shape>(17);
            double scale = ring.scale();
            result.add(circle(Style.SPIKES, ring.origin(), .9 * scale, 1.2));
            for (int i = 0; i < 6; i++) result.add(circle(Style.SPIKES,
                    offset(ring.origin(), Math.TAU * i / 6, 2 * scale), .9 * scale, 1.2));
            for (int i = 0; i < 10; i++) result.add(circle(Style.SPIKES,
                    offset(ring.origin(), Math.TAU * (i + .5) / 10, 3.6 * scale), .9 * scale, 1.2));
            return List.copyOf(result);
        }
        var fan = (MorgrasSlamGeometry) area;
        double angle = Math.atan2(fan.direction().z(), fan.direction().x());
        var result = new ArrayList<Shape>(8);
        for (var spot : IMPACT_SPOTS) {
            var at = at(fan, angle + Math.toRadians(spot[1]), spot[0]);
            result.add(new Shape(Style.SPIKES, new Pos(at.x(), at.y() + .08, at.z()), 1.2f, 1, 1.2f));
        }
        return List.copyOf(result);
    }

    private static Shape circle(Style style, Vec center, double radius, double height) {
        float diameter = (float)(radius * 2);
        return new Shape(style, new Pos(center.x(), center.y() + .08, center.z()), diameter, (float)height, diameter);
    }

    private static Vec offset(Vec center, double angle, double radius) {
        return center.add(Math.cos(angle)*radius, 0, Math.sin(angle)*radius);
    }

    private static Vec at(MorgrasSlamGeometry fan, double angle, double radius) {
        return fan.origin().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
    }

    private static Shape segment(Vec first, Vec last) { return segment(first, last, .6f); }

    private static Shape segment(Vec first, Vec last, float width) {
        var delta = last.sub(first).withY(0);
        var middle = first.add(delta.mul(.5));
        float yaw = (float)Math.toDegrees(Math.atan2(-delta.x(), delta.z()));
        var position = new Pos(middle.x(), middle.y() + .08, middle.z(), yaw, 0);
        return new Shape(Style.VINE, position, width, 1, (float)delta.length());
    }
}
