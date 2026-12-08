package dev.astralrecord.dev2.feature.challenge;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** One warning wave. No client damage eligibility may be inferred from loaded server chunks. */
final class MorgrasRefugeExposure {
    static final long MIN_WARNING_TICKS = 40;
    record Viewer(UUID player, UUID connection) {}
    record Tile(int x, int y, int z) {
        boolean chunk(int cx, int cz) { return (x >> 4) == cx && (z >> 4) == cz; }
    }

    private static final class Delivery {
        final Set<Tile> painted = new HashSet<>();
        long completeSince = -1, latest = -1;
    }

    private final Set<Tile> floor;
    private final Set<Viewer> eligible;
    private final Map<Viewer, Delivery> deliveries = new HashMap<>();

    MorgrasRefugeExposure(Set<Tile> floor, Set<Viewer> eligible) {
        this.floor = Set.copyOf(floor);
        this.eligible = new HashSet<>(eligible);
    }

    /** Candidates are captured at wave start; a viewer who leaves is never readmitted to this wave. */
    void retainPresent(Set<Viewer> present) {
        eligible.retainAll(present);
        deliveries.keySet().retainAll(eligible);
    }

    /** Call only after the corresponding warning floors were sent for this exact connection. */
    void floorSent(Viewer viewer, Set<Tile> tiles, long tick) {
        if (tick < 0 || floor.isEmpty() || !eligible.contains(viewer)) return;
        var delivery = deliveries.computeIfAbsent(viewer, ignored -> new Delivery());
        if (tick < delivery.latest) return;
        delivery.latest = tick;
        for (var tile : tiles) if (floor.contains(tile)) delivery.painted.add(tile);
        if (delivery.completeSince < 0 && delivery.painted.size() == floor.size()) delivery.completeSince = tick;
    }

    void forgetChunk(Viewer viewer, int x, int z, long tick) {
        var delivery = deliveries.get(viewer);
        if (delivery == null || tick < delivery.latest) return;
        delivery.latest = tick;
        if (delivery.painted.removeIf(tile -> tile.chunk(x, z))) delivery.completeSince = -1;
    }

    boolean canBeHit(Viewer viewer, Tile feet, long impactTick, Predicate<Tile> walkable,
                     Predicate<Tile> stillSent) {
        if (!eligible.contains(viewer) || floor.isEmpty()) return false;
        var delivery = deliveries.get(viewer);
        if (delivery == null || delivery.completeSince < 0 || impactTick < delivery.latest
                || impactTick - delivery.completeSince < MIN_WARNING_TICKS) return false;
        // Floor collision changes exempt the entire wave. Do not replace the marked refuge at impact.
        return floor.stream().allMatch(walkable) && floor.stream().allMatch(stillSent)
                && floor.stream().noneMatch(tile -> tile.x() == feet.x() && tile.z() == feet.z());
    }
}
