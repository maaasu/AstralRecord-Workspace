package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Seal progress on the encounter tick. Each input entry is one seal's ordered eligible holders. */
public final class SeleneaSeals {
    public static final long HOLD_TICKS = 30;
    private final List<Seal> seals = new ArrayList<>();
    private final long deadline;
    private int required;
    private int completed;
    private Result result = Result.ACTIVE;
    private long exposureTicks;
    private long lastTick = Long.MIN_VALUE;

    public SeleneaSeals(int initialPlayers, long deadline) {
        if (initialPlayers <= 0) throw new IllegalArgumentException("No participants");
        this.deadline = deadline;
        this.required = requiredFor(initialPlayers);
        for (int i = 0; i < required; i++) seals.add(new Seal());
    }

    public static int requiredFor(int players) { return Math.clamp((players + 1L) / 2, 1, 3); }

    public Result step(long tick, List<UUID> activePlayers, List<List<UUID>> eligible) {
        if (result != Result.ACTIVE || tick <= lastTick) return result;
        if (eligible.size() != seals.size()) throw new IllegalArgumentException("Incomplete seal snapshot");
        lastTick = tick;
        Set<UUID> active = Set.copyOf(activePlayers);
        if (!active.isEmpty()) required = Math.min(required, completed + requiredFor(active.size()));
        Set<UUID> assigned = new HashSet<>();
        for (int i = 0; i < seals.size(); i++) {
            Seal seal = seals.get(i);
            if (seal.complete) continue;
            Set<UUID> present = new HashSet<>();
            for (UUID player : eligible.get(i)) {
                if (!active.contains(player) || !assigned.add(player)) continue;
                present.add(player);
                long start = seal.holders.computeIfAbsent(player, ignored -> tick);
                if (tick - start >= HOLD_TICKS) {
                    seal.complete = true;
                    completed++;
                    seal.holders.clear();
                    break;
                }
            }
            seal.holders.keySet().retainAll(present);
        }
        if (!active.isEmpty() && completed >= required) {
            result = Result.EXPOSURE;
            exposureTicks = 100 + Math.min(60, Math.max(0, deadline - tick) / 80 * 20);
        } else if (tick >= deadline) {
            result = Result.ECLIPSE;
        }
        return result;
    }

    public int required() { return required; }
    public boolean complete(int seal) { return seals.get(seal).complete; }
    public long exposureTicks() { return exposureTicks; }

    public Progress progress() {
        long held=0;
        if(lastTick!=Long.MIN_VALUE && result==Result.ACTIVE) {
            for(var seal:seals) for(long started:seal.holders.values()) held=Math.max(held,lastTick-started);
        }
        return new Progress(completed,required,(int)Math.clamp(held*100/HOLD_TICKS,0,100));
    }

    public record Progress(int completed,int required,int percent) {}
    public enum Result { ACTIVE, EXPOSURE, ECLIPSE }

    private static final class Seal {
        private final Map<UUID, Long> holders = new HashMap<>();
        private boolean complete;
    }
}
