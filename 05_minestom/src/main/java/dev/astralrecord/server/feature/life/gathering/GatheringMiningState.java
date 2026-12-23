package dev.astralrecord.server.feature.life.gathering;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Shared resource HP and per-player mining cadence. The caller revalidates reach and gameplay before each pulse. */
final class GatheringMiningState {
    static final int INTERVAL_TICKS = 8;

    record Tool(String item, UUID equipment, String tag, int gatheringLevel, int miningDamage,
                boolean usable) {
        boolean sameHand(Tool other) {
            return other != null && Objects.equals(item, other.item) && Objects.equals(equipment, other.equipment)
                    && Objects.equals(tag, other.tag);
        }
    }
    record Contribution(UUID player, UUID equipment) {}
    enum Status { MISS, TOOL_MISMATCH, LEVEL_REQUIRED, ACTIVE, DAMAGED, BROKEN }
    record Result(Status status, int remaining, List<Contribution> contributions) {}
    private record Mining(Tool tool, long next) {}

    private final int maxHealth;
    private final int level;
    private final Set<String> tags;
    private final LinkedHashMap<UUID, Mining> active = new LinkedHashMap<>();
    private final LinkedHashSet<UUID> contributed = new LinkedHashSet<>();
    private final LinkedHashMap<UUID, UUID> equipment = new LinkedHashMap<>();
    private int remaining;

    GatheringMiningState(int maxHealth, int level, Set<String> tags) {
        if (maxHealth <= 0 || level < 0) throw new IllegalArgumentException("Invalid gathering definition");
        this.maxHealth = remaining = maxHealth;
        this.level = level;
        this.tags = tags.stream().filter(Objects::nonNull).map(GatheringMiningState::normalize)
                .filter(tag -> !tag.isEmpty()).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    Result start(UUID actor, Tool tool, long tick, boolean canReach) {
        if (remaining == 0) return result(Status.MISS);
        var allowed = checks(tool, canReach);
        if (allowed != Status.ACTIVE) {
            stop(actor);
            return result(allowed);
        }
        var existing = active.get(actor);
        if (existing != null && existing.tool().sameHand(tool)) return result(Status.ACTIVE);
        if (existing != null) stop(actor);
        return damage(actor, tool, tick);
    }

    Result pulse(UUID actor, Tool tool, long tick, boolean canReach) {
        var session = active.get(actor);
        if (remaining == 0 || session == null) return result(Status.MISS);
        var allowed = checks(tool, canReach);
        if (allowed != Status.ACTIVE || !session.tool().sameHand(tool)) {
            stop(actor);
            return result(allowed == Status.ACTIVE ? Status.MISS : allowed);
        }
        if (tick < session.next()) return result(Status.ACTIVE);
        return damage(actor, tool, tick);
    }

    void stop(UUID actor) {
        if (active.remove(actor) == null || !active.isEmpty() || remaining == 0) return;
        remaining = maxHealth;
        contributed.clear();
        equipment.clear();
    }

    private Result damage(UUID actor, Tool tool, long tick) {
        if (remaining == 0) return result(Status.MISS);
        active.put(actor, new Mining(tool, tick > Long.MAX_VALUE - INTERVAL_TICKS ? Long.MAX_VALUE : tick + INTERVAL_TICKS));
        contributed.add(actor);
        if (tool.equipment() == null) equipment.remove(actor);
        else equipment.put(actor, tool.equipment());
        remaining = Math.max(0, remaining - Math.max(1, tool.miningDamage()));
        if (remaining > 0) return result(Status.DAMAGED);
        active.clear();
        var awarded = contributed.stream().map(player -> new Contribution(player, equipment.get(player))).toList();
        contributed.clear();
        equipment.clear();
        return new Result(Status.BROKEN, 0, awarded);
    }

    private Status checks(Tool tool, boolean reachable) {
        if (!reachable || tool == null || !tool.usable() || tool.item() == null || tool.item().isBlank())
            return Status.MISS;
        if (!tags.isEmpty() && !tags.contains(normalize(tool.tag())))
            return Status.TOOL_MISMATCH;
        return tool.gatheringLevel() < level ? Status.LEVEL_REQUIRED : Status.ACTIVE;
    }

    private Result result(Status status) { return new Result(status, remaining, List.of()); }
    private static String normalize(String tag) { return tag == null ? "" : tag.trim().toUpperCase(Locale.ROOT); }
}
