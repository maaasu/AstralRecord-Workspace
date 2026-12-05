package dev.astralrecord.dev2.feature.challenge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minestom.server.coordinate.Pos;

record HorologiumGearMarks(double x, double z, int bearing, boolean inner) {
    static final double RADIUS = 1.5;
    private static final double D = 16 / Math.sqrt(2);
    static final List<HorologiumGearMarks> ALL = List.of(
            new HorologiumGearMarks(0, -8, 0, true), new HorologiumGearMarks(8, 0, 90, true),
            new HorologiumGearMarks(0, 8, 180, true), new HorologiumGearMarks(-8, 0, 270, true),
            new HorologiumGearMarks(0, -16, 0, false), new HorologiumGearMarks(D, -D, 45, false),
            new HorologiumGearMarks(16, 0, 90, false), new HorologiumGearMarks(D, D, 135, false),
            new HorologiumGearMarks(0, 16, 180, false), new HorologiumGearMarks(-D, D, 225, false),
            new HorologiumGearMarks(-16, 0, 270, false), new HorologiumGearMarks(-D, -D, 315, false));

    static HorologiumGearMarks nearest(Pos point, Pos center) {
        return ALL.stream().min(Comparator.comparingDouble(mark -> mark.distance(point, center))).orElseThrow();
    }

    double distance(Pos point, Pos center) {
        return Math.hypot(point.x() - center.x() - x, point.z() - center.z() - z);
    }

    boolean containsPaintedFloor(Pos point, Pos center) {
        return paints(point.blockX() - center.blockX(), point.blockZ() - center.blockZ());
    }

    private boolean paints(int cellX, int cellZ) {
        double dx = cellX - x, dz = cellZ - z;
        return dx * dx + dz * dz <= RADIUS * RADIUS;
    }

    List<Pos> outline(Pos center) {
        var points = new ArrayList<Pos>();
        for (int i = (int) Math.floor(x - RADIUS); i <= Math.ceil(x + RADIUS); i++) {
            for (int j = (int) Math.floor(z - RADIUS); j <= Math.ceil(z + RADIUS); j++) {
                if (!paints(i, j)) continue;
                if (!paints(i - 1, j)) points.add(center.add(i - .5, .35, j));
                if (!paints(i + 1, j)) points.add(center.add(i + .5, .35, j));
                if (!paints(i, j - 1)) points.add(center.add(i, .35, j - .5));
                if (!paints(i, j + 1)) points.add(center.add(i, .35, j + .5));
            }
        }
        return points;
    }
}
