package dev.astralrecord.server.feature.social.channelboost;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;

public final class ChannelBoostActions {
    public final ChannelBoosts boosts;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventories;

    public ChannelBoostActions(AstralApi api, PlayerSessions sessions, InventoryActions inventories) {
        this.api = api;
        this.sessions = sessions;
        this.inventories = inventories;
        boosts = new ChannelBoosts(api, api.serverId(), events -> MinecraftServer.getSchedulerManager().scheduleNextTick(
                () -> sessions.forEach((player, session) -> {
                    if (player.isOnline() && !session.transferring)
                        events.forEach(event -> player.sendMessage(event.message(api.messages(), session.language)));
                })));
    }

    public void show(Player player) {
        boosts.show(player, sessions.language(player));
    }

    public boolean useHeld(Player player, PlayerHand hand) {
        var session = sessions.gameplay(player);
        var view = session == null ? null : session.inventory.view();
        if (view == null || hand != PlayerHand.MAIN) return false;
        return use(player, view.entryAt(new InventoryStore.Slot("HOTBAR", player.getHeldSlot() + 1)));
    }

    public boolean use(Player player, InventoryStore.Entry entry) {
        var session = sessions.gameplay(player);
        if (session == null || entry == null || entry.itemId() == null
                || !ChannelBoosts.isTicket(inventories.definitions(session).item(entry.itemId()))) return false;
        if (session.externalInventory != null) return true;
        UUID account = session.character.accountId();
        UUID operation = UUID.randomUUID();
        inventories.external.submit(player, account, true, saved -> {
            var row = saved.row(entry.id());
            if (row == null || !entry.itemId().equals(row.itemId()) || row.updatedAt() == null
                    || !("BAG".equals(row.container()) || "HOTBAR".equals(row.container())))
                throw new IOException("サーバーブースト券を確認できません");
            var body = new JsonObject();
            body.addProperty("operationId", operation.toString());
            body.addProperty("accountId", account.toString());
            body.addProperty("inventoryEntryId", row.id().toString());
            body.addProperty("expectedUpdatedAt", row.updatedAt());
            return () -> {
                JsonObject reply = api.activateChannelBoost(boosts.channelId(), body);
                if (!operation.toString().equalsIgnoreCase(reply.get("operationId").getAsString()))
                    throw new IOException("サーバーブースト券の確定結果が一致しません");
                boosts.applyActivation(reply);
                return reply;
            };
        }).whenComplete((reply, failure) -> {
            if (failure != null) {
                Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
                if (!(cause instanceof CancellationException)) {
                    ServerExceptions.report("ChannelBoostActions#use", cause);
                }
            }
            sessions.onTick(player, session, () -> {
            var current = sessions.gameplay(player);
            if (current != session || !account.equals(current.character.accountId())) return;
            String key;
            if (failure != null) key = "P_7607";
            else if ("COMPLETED".equals(reply.get("status").getAsString())) key = "P_7613";
            else if (reply.has("reason") && !reply.get("reason").isJsonNull()
                    && "boost_already_active".equals(reply.get("reason").getAsString())) key = "P_7614";
            else key = "P_7607";
            api.messages().sendSystem(player, session.language, key);
            });
        });
        return true;
    }
}
