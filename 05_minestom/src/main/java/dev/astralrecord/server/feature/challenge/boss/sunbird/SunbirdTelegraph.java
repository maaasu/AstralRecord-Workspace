package dev.astralrecord.server.feature.challenge.boss.sunbird;

import java.util.List;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;

/** Visual dimensions are derived from the same committed hit geometry as the attack. */
public final class SunbirdTelegraph {
    private static final double METEOR_SAFE_HEIGHT = 2.5;
    public static final double CHARGE_RADIUS = 2.5;
    public static final double CHARGE_HEIGHT = 2.2;
    private static final double GROUND_OFFSET = .07;
    private SunbirdTelegraph() {}

    public enum Style {
        CIRCLE(0, "warning_circle"), LINE(1, "warning_line"), BOUNDARY(2, "warning_boundary"),
        IMPACT(3, "impact"), SAFE(4, "warning_safe"), IMPACT_LINE(5, "impact_line");

        public final int bedrock;
        public final String javaModel;

        Style(int bedrock, String model) {
            this.bedrock = bedrock;
            javaModel = "astralrecord:sunbird_" + model + "_v2";
        }
    }

    public record Shape(Style style, Pos at, float width, float height, float length) {
        public long bedrockPayload() {
            return style.bedrock | (dimension(width) << 8) | (dimension(length) << 20) | (dimension(height) << 32);
        }

        private static long dimension(float value) {
            return Math.clamp(Math.round(value * 32), 1, 0xfff);
        }
    }

    public static List<Shape> warning(SunbirdCastQueue.Window window) {
        if (window.meteor()) {
            double radius = SunbirdImpact.meteorSafeRadius();
            var safe = window.safeCenter();
            return List.of(circle(Style.BOUNDARY, window.anchor(), SunbirdImpact.METEOR.extent(), 1),
                    circle(Style.SAFE, safe, radius, 1),
                    circle(Style.SAFE, safe.add(0, METEOR_SAFE_HEIGHT - GROUND_OFFSET, 0), radius, 1));
        }
        var strike = SunbirdImpact.ordinary(window.attack());
        return strike.halfWidth() > 0
                ? List.of(lane(Style.LINE, window.anchor(), window.facing(), strike, 1))
                : List.of(circle(Style.CIRCLE, window.anchor(), strike.extent(), 1));
    }

    public static Shape impact(SunbirdCastQueue.Window window) {
        if (window.meteor()) return circle(Style.IMPACT, window.anchor().add(0, 5, 0),
                SunbirdImpact.METEOR.extent() * .45, 3);
        var strike = SunbirdImpact.ordinary(window.attack());
        return switch (window.attack()) {
            case SOLAR_FLARE -> circle(Style.IMPACT, window.anchor(), strike.extent(), .85);
            case SUNSTRIKE -> circle(Style.IMPACT, window.anchor(), strike.extent(), 5);
            case SOLAR_BEAM -> lane(Style.IMPACT_LINE, window.anchor(), window.facing(), strike, 1.65);
            case SOLAR_NOVA -> circle(Style.IMPACT, window.anchor(), strike.extent(), 2);
        };
    }

    public static Shape teleport(Vec center) {
        return circle(Style.IMPACT, center, 1.8, 1.6);
    }

    public static Shape charge(Vec center) {
        return circle(Style.IMPACT, center.add(0, -1.8, 0), CHARGE_RADIUS, CHARGE_HEIGHT);
    }

    public static List<Shape> tackle(SunbirdCastQueue.Tackle tackle, boolean burst) {
        return tackle.shape().extent() > 0 ? List.of(lane(burst ? Style.IMPACT_LINE : Style.LINE,
                tackle.origin(), tackle.facing(), tackle.shape(), burst ? .85 : 1)) : List.of();
    }

    private static Shape circle(Style style, Vec center, double radius, double height) {
        float diameter = (float) (2 * radius);
        return new Shape(style, new Pos(center.x(), center.y() + GROUND_OFFSET, center.z()), diameter, (float) height, diameter);
    }

    private static Shape lane(Style style, Vec origin, Vec direction, SunbirdImpact.Strike strike, double height) {
        double norm = Math.hypot(direction.x(), direction.z());
        double x = direction.x() / norm;
        double z = direction.z() / norm;
        double halfLength = strike.extent() * .5;
        return new Shape(style, new Pos(origin.x() + x * halfLength, origin.y() + GROUND_OFFSET,
                origin.z() + z * halfLength, (float) Math.toDegrees(Math.atan2(-x, z)), 0),
                (float) (2 * strike.halfWidth()), (float) height, (float) strike.extent());
    }
}
