package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.challenge.ChallengeLoot.Reward;
import dev.astralrecord.server.feature.inventory.persistence.InventoryQuestRewards;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 同じバッグの未確定ドロップが同じ空きを使わないよう、確定まで受取数を予約する。 */
public final class DropReservations {
    public record Reservation(List<Reward> drops, boolean bagFull, Runnable release) {}

    private final Map<UUID, List<Reward>> pending = new LinkedHashMap<>();
    private long generation;
    private UUID account;
    private View baseline;
    private View projected;

    public synchronized Reservation reserve(View bag, UUID owner, long currentGeneration, UUID operation, List<Reward> rolled) {
        if (generation != currentGeneration || !owner.equals(account)) {
            pending.clear();
            baseline = projected = null;
            account = owner;
            generation = currentGeneration;
        }
        if (pending.containsKey(operation)) return null;
        if (bag == null || !owner.equals(bag.accountId()) || rolled.isEmpty())
            return new Reservation(List.of(), false, () -> {});
        if (bag != baseline) {
            baseline = bag;
            projected = bag;
            for (var earlier : pending.values()) projected = InventoryQuestRewards.fitDrops(projected, earlier).view();
        }
        var fit = InventoryQuestRewards.fitDrops(projected, rolled);
        projected = fit.view();
        if (fit.received().isEmpty()) return new Reservation(List.of(), fit.bagFull(), () -> {});
        pending.put(operation, fit.received());
        return new Reservation(fit.received(), fit.bagFull(), () -> release(currentGeneration, operation));
    }

    private synchronized void release(long sourceGeneration, UUID operation) {
        if (generation == sourceGeneration && pending.remove(operation) != null)
            baseline = projected = null;
    }
}
