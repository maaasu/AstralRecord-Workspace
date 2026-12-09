package dev.astralrecord.server.feature.challenge.boss.sunbird;

import net.minestom.server.coordinate.Vec;

/** Clamped, continuous Sunbird poses and parent-relative joint transforms for the Java V2 resource pack. */
public final class SunbirdWingPose {
    private static final long BLEND_TICKS = 6L;

    private int motion;
    private long changedAt = Long.MIN_VALUE;
    private Angles previous;

    public Frame sample(int nextMotion, long tick, int lookAhead) {
        if (changedAt == Long.MIN_VALUE) {
            changedAt = tick;
            motion = nextMotion;
        } else if (nextMotion != motion) {
            previous = angles(tick);
            motion = nextMotion;
            changedAt = tick;
        }
        return new Frame(angles(tick + lookAhead));
    }

    private Angles angles(long tick) {
        Angles target = target(motion, tick, tick - changedAt);
        if (previous == null) return target;
        long blend = motion == 3 ? 2 : BLEND_TICKS;
        float p = smooth((tick - changedAt) / (float) blend);
        return previous.blend(target, p);
    }

    private static Angles target(int motion, long tick, long age) {
        // Phase stays continuous across the 5-tick state updates; wing tips lag the roots.
        double time = tick * 0.05D;
        return switch (motion) {
            case 1 -> flap(time, 0.68D, 10, 39, 25, 0.20F, 7);
            case 2 -> flap(time, 1.24D, 31, 11, 9, 0.26F, -10);
            case 3 -> {
                float sweep = smooth(age / 4.0F);
                yield new Angles(.24F + .18F * sweep, radians(-10 + 17 * sweep),
                        radians(31 - 56 * sweep), radians(10 - 25 * sweep), radians(14 + 12 * sweep));
            }
            default -> flap(time, 1.60D, 8, 19, 14, 0.16F, -2);
        };
    }

    private static Angles flap(double time, double period, int lift, int magnitude, int tip,
                               float height, int pitch) {
        double phase = (time % period) * Math.TAU / period;
        double wave = Math.sin(phase);
        return new Angles(height + (float) wave * 0.085F,
            radians(pitch + wave * 3), radians(lift + magnitude * wave),
            radians(tip * Math.sin(phase - 0.88D)), radians(8 + wave * 5));
    }

    private static float smooth(float value) {
        float x = Math.clamp(value, 0.0F, 1.0F);
        return x * x * (3.0F - 2.0F * x);
    }

    private static float radians(double degrees) {
        return (float) Math.toRadians(degrees);
    }

    /** Each client item uses a FIXED, unit-scale geometry baked about that part's origin. */
    public enum Part {
        BODY("sunbird_body_v2", 0, false),
        LEFT_WING("sunbird_wing_left_v2", 1, false),
        RIGHT_WING("sunbird_wing_right_v2", -1, false),
        LEFT_TIP("sunbird_tip_left_v2", 1, true),
        RIGHT_TIP("sunbird_tip_right_v2", -1, true);

        private final String model;
        private final int side;
        private final boolean tip;

        Part(String model, int side, boolean tip) {
            this.model = model;
            this.side = side;
            this.tip = tip;
        }

        public String model() {
            return model;
        }
    }

    private record Angles(float elevation, float pitch, float wing, float tip, float sweep) {
        public Angles blend(Angles target, float progress) {
            return new Angles(lerp(elevation, target.elevation, progress), lerp(pitch, target.pitch, progress),
                lerp(wing, target.wing, progress), lerp(tip, target.tip, progress),
                lerp(sweep, target.sweep, progress));
        }

        private static float lerp(float a, float b, float progress) {
            return a + (b - a) * progress;
        }
    }

    public static final class Frame {
        private final Angles angles;

        private Frame(Angles angles) {
            this.angles = angles;
        }

        public Transform transform(Part part) {
            Q rotation = Q.x(angles.pitch());
            Vec translation = new Vec(0, angles.elevation(), 0);
            if (part.side != 0) {
                translation = translation.add(rotation.apply(new Vec(part.side * .4375, 1.5625, .0625)));
                rotation = rotation.multiply(Q.y(part.side * -angles.sweep())).multiply(Q.z(part.side * angles.wing()));
                if (part.tip) {
                    translation = translation.add(rotation.apply(new Vec(part.side * 1.0625, -.0625, .3125)));
                    rotation = rotation.multiply(Q.z(part.side * angles.tip()));
                }
            }
            return new Transform(translation, rotation.array());
        }
    }

    public record Transform(Vec translation, float[] rotation) {}

    /** Hamilton product in the same X → Y → Z order as the Paper display. */
    public record Q(double x, double y, double z, double w) {
        public static Q x(double angle) { return new Q(Math.sin(angle / 2), 0, 0, Math.cos(angle / 2)); }
        public static Q y(double angle) { return new Q(0, Math.sin(angle / 2), 0, Math.cos(angle / 2)); }
        public static Q z(double angle) { return new Q(0, 0, Math.sin(angle / 2), Math.cos(angle / 2)); }

        public Q multiply(Q q) {
            return new Q(w*q.x+x*q.w+y*q.z-z*q.y, w*q.y-x*q.z+y*q.w+z*q.x,
                    w*q.z+x*q.y-y*q.x+z*q.w, w*q.w-x*q.x-y*q.y-z*q.z);
        }

        public Vec apply(Vec value) {
            var axis = new Vec(x, y, z);
            var cross = axis.cross(value);
            return value.add(cross.mul(2*w)).add(axis.cross(cross).mul(2));
        }

        public float[] array() { return new float[]{(float)x, (float)y, (float)z, (float)w}; }
    }
}
