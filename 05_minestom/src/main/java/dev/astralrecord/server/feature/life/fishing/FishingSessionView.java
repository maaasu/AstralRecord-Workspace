package dev.astralrecord.server.feature.life.fishing;

import dev.astralrecord.server.feature.life.fishing.service.FishingGeneration;
import dev.astralrecord.server.feature.life.fishing.service.FishingPlayerContexts;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.combat.AttackActions;

/** 釣りの入力からは、既に公開済みのキャラクター・所持品・マスターだけを参照する。 */
public final class FishingSessionView implements Function<Player, FishingPlayerContexts.PlayerView> {
    private final Function<Player, PlayerSessions.Session> sessions;
    private final Function<Instance, String> worlds;
    private final Supplier<FishingGeneration> catalog;

    public FishingSessionView(Function<Player, PlayerSessions.Session> sessions, Function<Instance, String> worlds,
                       Supplier<FishingGeneration> catalog) {
        this.sessions = Objects.requireNonNull(sessions);
        this.worlds = Objects.requireNonNull(worlds);
        this.catalog = Objects.requireNonNull(catalog);
    }

    @Override public FishingPlayerContexts.PlayerView apply(Player player) {
        var session = sessions.apply(player);
        if (session == null || !usable(player, session)) return null;
        var state = session.character;
        var lease = session.leaseId;
        var definitions = session.inventoryDefinitions;
        var world = player.getInstance();
        if (state == null || lease == null || definitions == null || world == null
                || !state.gameplay() || !player.getUuid().equals(state.playerId())
                || !state.accountId().equals(session.leaseAccount)) return null;

        String worldId = worlds.apply(world);
        var generation = catalog.get();
        if (worldId == null || generation == null || sessions.apply(player) != session
                || state != session.character || !lease.equals(session.leaseId)
                || definitions != session.inventoryDefinitions || world != player.getInstance()
                || !state.accountId().equals(session.leaseAccount) || !usable(player, session)) return null;
        return new FishingPlayerContexts.PlayerView(state, session.connectionIdentity(), lease, worldId,
                definitions.revision(), generation, true);
    }

    private static boolean usable(Player player, PlayerSessions.Session session) {
        return AttackActions.canFight(player) && !session.departed && !session.joining
                && !session.reloading && !session.transferring
                && !session.uncertainInventory && !session.inventoryOperationPending()
                && !session.inventory.skillPending() && player.getOpenInventory() == null;
    }
}
