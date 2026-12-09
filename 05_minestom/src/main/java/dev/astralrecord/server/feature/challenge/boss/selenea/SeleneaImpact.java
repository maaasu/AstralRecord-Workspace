package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;

/** One warned attack using the same geometry at impact; never replay after the deadline callback. */
public final class SeleneaImpact {
    private final SeleneaAttackArea area;
    private final Instance arena;
    private final SeleneaFloor floors;
    private final long deadline;
    private final double ratio;
    private final List<Vec> escapeHints;
    private boolean resolved;

    private SeleneaImpact(SeleneaAttackArea area, Instance arena, SeleneaFloor floors,
                          long deadline, double ratio, List<Vec> escapeHints) {
        this.area = area;
        this.arena = arena;
        this.floors = floors;
        this.deadline = deadline;
        this.ratio = ratio;
        this.escapeHints = escapeHints;
    }

    public static SeleneaImpact prepare(SeleneaCadence.Move move, SeleneaAttackArea area, Instance arena,
                                  long tick, int wave, List<Vec> targets) {
        var implementation = attack(move, wave);
        if (implementation == null || area.shape() != implementation.shape
                || !arena.getUuid().equals(area.instance())) return null;
        long warning = move == SeleneaCadence.Move.ULTIMATE
                ? SeleneaUltimateWarning.ticks(area, wave, targets) : move.warningTicks(area.field());
        var floor = new SeleneaFloor(arena, area.center());
        var hints = SeleneaEscape.plan(area, warning, targets, floor);
        return hints == null ? null : new SeleneaImpact(area, arena, floor, tick + warning, implementation.ratio, hints);
    }

    /** Null until due or after cancellation/impact; an empty result is a valid committed miss. */
    public List<Hit> resolve(long tick, List<Participant> roster) {
        if (resolved || tick < deadline) return null;
        resolved = true;
        var hits = new ArrayList<Hit>();
        var seen = new HashSet<UUID>();
        for (var p : roster) {
            if (!p.alive || !area.instance().equals(p.world)
                    || !area.hits(p.world, p.feet, floors::fieldFloor)) continue;
            Vec origin = area.shape() == SeleneaAttackArea.Shape.MARKS
                    ? area.marks().stream().min(Comparator.comparingDouble(mark -> radialSquared(mark, p.feet))).orElse(area.center())
                    : area.center();
            if (SeleneaSealProximity.visible(arena, origin.add(0, 1, 0), p.eyes) && seen.add(p.id)) {
                hits.add(new Hit(p.id, ratio));
            }
        }
        return List.copyOf(hits);
    }

    public void cancel() { resolved = true; }
    public long deadline() { return deadline; }
    public List<Vec> escapeHints() { return escapeHints; }

    private static double radialSquared(Vec from, Vec to) {
        double x = from.x() - to.x(), z = from.z() - to.z();
        return x * x + z * z;
    }

    private static Attack attack(SeleneaCadence.Move move, int wave) {
        return switch (move) {
            case FORK, ECHO -> new Attack(SeleneaAttackArea.Shape.FORK, .75);
            case MARKS, REPRINT -> new Attack(SeleneaAttackArea.Shape.MARKS, .80);
            case INNER -> new Attack(SeleneaAttackArea.Shape.INNER, .85);
            case OUTER -> new Attack(SeleneaAttackArea.Shape.OUTER, .85);
            case PASSAGE, TURN_PAGE -> new Attack(SeleneaAttackArea.Shape.PASSAGE, .90);
            case ECLIPSE -> new Attack(SeleneaAttackArea.Shape.PASSAGE, 1.10);
            case ULTIMATE -> new Attack(SeleneaCadence.waveShape(wave), 1.60);
            case RETURN -> new Attack(SeleneaAttackArea.Shape.RETURN, .90);
            default -> null;
        };
    }

    private record Attack(SeleneaAttackArea.Shape shape, double ratio) {}
    public record Participant(UUID id, UUID world, Vec feet, Vec eyes, boolean alive) {}
    public record Hit(UUID player, double ratio) {}
}
