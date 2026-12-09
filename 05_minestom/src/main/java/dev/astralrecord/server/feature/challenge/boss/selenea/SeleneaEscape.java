package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;

/** Skip a warning if an enlisted participant lacks a walkable, body-width escape in its duration. */
public final class SeleneaEscape {
    private static final Vec[] SEARCH = directions(24);
    private static final Vec[] EDGE = directions(16);
    private static final double MARGIN = 1.5 + .35;
    private static final double MAX_ESCAPE = SeleneaAttackArea.FIELD_RADIUS * 2;

    private SeleneaEscape() {}

    /** Null means the entire warning must be deferred; no partial set of player hints is committed. */
    public static List<Vec> plan(SeleneaAttackArea area, long warningTicks, List<Vec> roster, SeleneaFloor floor) {
        if (roster.isEmpty() || warningTicks < 0) return null;
        var hints = new java.util.ArrayList<Vec>(roster.size());
        for (Vec point : roster) {
            Vec safe = find(area, warningTicks, point, floor);
            if (safe == null) return null;
            hints.add(safe);
        }
        return List.copyOf(hints);
    }

    public static Vec find(SeleneaAttackArea area, long warningTicks, Vec from, SeleneaFloor floor) {
        Double y = area.field() ? floor.fieldFloor(from) : floor.nearbyFloor(from);
        if (y == null) return null;
        Vec start = from.withY(y);
        double limit = Math.min(MAX_ESCAPE, Math.min(area.radius() * 2, warningTicks / 20.0 * 3));
        for (int distance = 0; distance <= limit; distance++) {
            for (int i = 0; i < (distance == 0 ? 1 : SEARCH.length); i++) {
                Vec sample = start.add(SEARCH[i].mul(distance));
                Double candidateFloor = floor.nearbyFloor(sample);
                if (candidateFloor == null) continue;
                Vec candidate = sample.withY(candidateFloor);
                if (clear(area, floor, candidate) && SeleneaSealPlacement.walkable(start, candidate, floor)) return candidate;
            }
        }
        return null;
    }

    private static boolean clear(SeleneaAttackArea area, SeleneaFloor floor, Vec point) {
        if (!safe(area, floor, point)) return false;
        for (Vec direction : EDGE) {
            if (!safe(area, floor, point.add(direction.mul(MARGIN / 2)))
                    || !safe(area, floor, point.add(direction.mul(MARGIN)))) return false;
        }
        return true;
    }

    private static boolean safe(SeleneaAttackArea area, SeleneaFloor floor, Vec point) {
        Double surface = floor.nearbyFloor(point);
        if (surface == null || Math.abs(surface - point.y()) > .1) return false;
        UUID world = area.instance();
        return area.inside(world, point, floor::fieldFloor) && !area.hits(world, point, floor::fieldFloor);
    }

    private static Vec[] directions(int count) {
        var out = new Vec[count];
        for (int k = 0; k < count; k++) {
            double angle = k * Math.PI * 2 / count;
            out[k] = new Vec(Math.cos(angle), 0, Math.sin(angle));
        }
        return out;
    }
}
