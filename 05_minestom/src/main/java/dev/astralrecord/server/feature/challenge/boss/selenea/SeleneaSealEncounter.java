package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;

/** One room's seal cast, using frozen anchors and refreshed server-side participant snapshots. */
public final class SeleneaSealEncounter {
    private final Instance arena;
    private final Vec center;
    private final double radius;
    private final boolean field;
    private final SeleneaFloor floors;
    private final List<Vec> anchors;
    private final SeleneaSeals holds;

    private SeleneaSealEncounter(Instance arena, Vec center, double radius, boolean field,
                                 SeleneaFloor floors, List<Vec> anchors, SeleneaSeals holds) {
        this.arena = arena;
        this.center = center;
        this.radius = radius;
        this.field = field;
        this.floors = floors;
        this.anchors = anchors;
        this.holds = holds;
    }

    public static SeleneaSealEncounter prepare(Instance arena, Vec center, double radius, boolean field,
                                        int offset, long tick, List<Participant> roster) {
        var floors = new SeleneaFloor(arena, center);
        var inside = active(arena, center, radius, field, floors, roster);
        long duration = SeleneaCadence.Move.SEALS.warningTicks(field);
        var anchors = SeleneaSealPlacement.find(center, field, offset, duration,
                inside.stream().map(Participant::feet).toList(), floors);
        if (anchors.isEmpty()) return null;
        return new SeleneaSealEncounter(arena, center, radius, field, floors, anchors,
                new SeleneaSeals(inside.size(), tick + duration));
    }

    public SeleneaSeals.Result tick(long tick, List<Participant> roster) {
        var inside = active(arena, center, radius, field, floors, roster);
        var eligible = new ArrayList<List<UUID>>(anchors.size());
        for (int i = 0; i < anchors.size(); i++) {
            Vec anchor = anchors.get(i);
            eligible.add(holds.complete(i) ? List.of() : inside.stream()
                    .filter(p -> SeleneaSealProximity.eligible(arena, floors, anchor, p.world(),
                            p.feet(), p.eyeHeight(), p.sneaking()))
                    .map(Participant::id).toList());
        }
        return holds.step(tick, inside.stream().map(Participant::id).toList(), eligible);
    }

    public List<Vec> anchors() { return anchors; }
    public boolean complete(int index) { return holds.complete(index); }
    public SeleneaSeals.Progress progress() { return holds.progress(); }
    public long exposureTicks() { return holds.exposureTicks(); }

    private static List<Participant> active(Instance arena, Vec center, double radius, boolean field,
                                            SeleneaFloor floors, List<Participant> roster) {
        if (!(radius > 0) || !Double.isFinite(radius)) return List.of();
        var inside = new ArrayList<Participant>(roster.size());
        var present = new HashSet<UUID>();
        for (var p : roster) {
            if (!p.alive() || !arena.getUuid().equals(p.world()) || present.contains(p.id())) continue;
            double x = p.feet().x() - center.x(), z = p.feet().z() - center.z();
            double squared = x * x + z * z, y = p.feet().y() - center.y();
            if (!Double.isFinite(squared) || !Double.isFinite(y) || squared > radius * radius) continue;
            if (field) {
                Double floor = floors.fieldFloor(p.feet());
                if (floor == null || Math.abs(floor - center.y()) > .6) continue;
            } else if (Math.abs(y) > 3) continue;
            present.add(p.id());
            inside.add(p);
        }
        return inside;
    }

    /** Caller supplies this cast's enlisted roster, not all nearby players. */
    public record Participant(UUID id, UUID world, Vec feet, double eyeHeight, boolean sneaking, boolean alive) {}
}
