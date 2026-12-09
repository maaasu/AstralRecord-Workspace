package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.ArrayList;
import java.util.List;
import net.minestom.server.coordinate.Vec;

/** Freeze the full set before any seal can appear; an incomplete placement must be retried. */
public final class SeleneaSealPlacement {
    private static final double RING_RADIUS = 9;
    public static final double SEAL_RADIUS = 3;
    private static final double FOOT_CLEARANCE = .35;
    private static final double MAX_STEP = .6;

    private SeleneaSealPlacement() {}

    public static List<Vec> find(Vec center, boolean field, int offset, long warningTicks,
                          List<Vec> participants, SeleneaFloor floors) {
        if (participants.isEmpty() || warningTicks <= SeleneaSeals.HOLD_TICKS) return List.of();
        int required = SeleneaSeals.requiredFor(participants.size());
        List<Vec> anchors = new ArrayList<>(required);
        List<Vec> origins = new ArrayList<>(participants.size());
        for (Vec player : participants) {
            Double y = field ? floors.fieldFloor(player) : floors.nearbyFloor(player);
            if (y != null) origins.add(player.withY(y));
        }
        double travel = (warningTicks - SeleneaSeals.HOLD_TICKS) / 20.0 * 3.0;
        for (int i = 0; i < 12 && anchors.size() < required; i++) {
            double angle = (Math.floorMod(offset, 12) + i * 5) * Math.PI / 6;
            Vec horizontal = center.add(Math.cos(angle) * RING_RADIUS, 0, Math.sin(angle) * RING_RADIUS);
            Double floor = floors.nearbyFloor(horizontal);
            if (floor == null) continue;
            Vec candidate = horizontal.withY(floor);
            double spacing = 2 * SEAL_RADIUS;
            if (anchors.stream().anyMatch(anchor -> distanceSquared(anchor, candidate) < spacing * spacing)) continue;
            if (origins.stream().anyMatch(origin -> distanceSquared(origin, candidate) <= travel * travel
                    && walkable(origin, candidate, floors))) anchors.add(candidate);
        }
        return anchors.size() == required ? List.copyOf(anchors) : List.of();
    }

    public static boolean walkable(Vec from, Vec to, SeleneaFloor floors) {
        double dx = to.x() - from.x(), dz = to.z() - from.z();
        double length = Math.hypot(dx, dz);
        // Both encounter bounds plus the fixed seal radius fit inside this limit.
        if (!Double.isFinite(length) || length > 100) return false;
        int steps = Math.max(1, (int) Math.ceil(length / .5));
        double sideX = length < .0317 ? 0 : -dz / length * FOOT_CLEARANCE;
        double sideZ = length < .0317 ? 0 : dx / length * FOOT_CLEARANCE;
        double previous = from.y();
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            Vec sample = new Vec(from.x() + dx * t, previous, from.z() + dz * t);
            Double surface = floors.nearbyFloor(sample);
            if (surface == null || Math.abs(surface - previous) > MAX_STEP) return false;
            Vec projected = sample.withY(surface);
            if (!levelAt(floors, projected.add(sideX, 0, sideZ))
                    || !levelAt(floors, projected.add(-sideX, 0, -sideZ))) return false;
            previous = surface;
        }
        return Math.abs(previous - to.y()) <= MAX_STEP;
    }

    private static boolean levelAt(SeleneaFloor floors, Vec point) {
        Double surface = floors.nearbyFloor(point);
        return surface != null && Math.abs(surface - point.y()) <= .1;
    }

    private static double distanceSquared(Vec first, Vec second) {
        double x = first.x() - second.x(), z = first.z() - second.z();
        return x * x + z * z;
    }
}
