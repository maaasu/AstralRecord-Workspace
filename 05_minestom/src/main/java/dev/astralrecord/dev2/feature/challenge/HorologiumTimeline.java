package dev.astralrecord.dev2.feature.challenge;

import net.minestom.server.coordinate.Pos;

/** 一波の時刻と判定。すべてゲーム tick と歩行面の座標を使う。 */
record HorologiumTimeline(long start, long lock, long strike, long replay, long echo, double echoRatio) {
    static HorologiumTimeline begin(long tick, int phase, double gearDistance) {
        long duration = phase == 3 ? 30 : 40;
        double approach = Math.max(0, gearDistance - HorologiumGearMarks.RADIUS);
        duration = Math.max(duration, (long) Math.ceil(approach / 3 * 20) + 20);
        long lock = tick + (duration + 4) / 5 * 5;
        long strike = lock + (phase == 1 ? 40 : 30);
        long replay = phase == 3 ? strike + 35 : -1;
        return new HorologiumTimeline(tick, lock, strike, replay, (phase == 3 ? replay : strike) + 35,
                phase == 3 ? .65 : .55);
    }

    static int nextPhase(int phase, double hp, double maximum) {
        int eligible = hp <= maximum * .35 ? 3 : hp <= maximum * .70 ? 2 : 1;
        return eligible > phase ? phase + 1 : phase;
    }

    static long seconds(long remaining) { return Math.max(0, (remaining + 19) / 20); }

    static double horizontalSquared(Pos a, Pos b) {
        double x = a.x() - b.x(), z = a.z() - b.z();
        return x * x + z * z;
    }

    static boolean inside(Pos point, Pos center) {
        return Math.abs(point.y() - center.y()) <= 6 && horizontalSquared(point, center) <= 24 * 24;
    }

    static boolean echoHits(Pos point, Pos mark) {
        return Math.abs(point.y() - mark.y()) <= 2 && point.distanceSquared(mark) <= 9;
    }

    record Hand(double x, double z, int bearing) {
        static Hand aim(Pos point, Pos center) {
            double x = point.x() - center.x(), z = point.z() - center.z();
            double length = Math.hypot(x, z);
            if (length < .01) return new Hand(0, 1, 180);
            int bearing = Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(x, -z))), 360);
            return new Hand(x / length, z / length, bearing);
        }

        Hand impact(int phase) {
            return phase == 1 ? this : new Hand(-z, x, (bearing + 90) % 360);
        }

        boolean hits(Pos point, Pos center) {
            double dx = point.x() - center.x(), dz = point.z() - center.z();
            double along = dx * x + dz * z;
            return inside(point, center) && along >= 0 && along <= 24 && Math.abs(dx * z - dz * x) <= 2.4;
        }
    }

    record Recovery(long start, long end, double multiplier) {
        static Recovery after(long tick, boolean gearSuccess) {
            return new Recovery(tick, tick + (gearSuccess ? 180 : 120), gearSuccess ? 1.35 : 1.25);
        }

        double multiplierAt(long tick) { return tick >= start && tick < end ? multiplier : 1; }
    }
}
