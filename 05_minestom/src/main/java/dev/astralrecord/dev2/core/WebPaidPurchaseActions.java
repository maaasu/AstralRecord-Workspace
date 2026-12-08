package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.channelboost.ChannelBoosts;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.WebAstrald;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import static dev.astralrecord.dev2.core.WebPaidPurchasePoller.*;

/** 明示的に組み込むための購入ポーラー。ここではスケジューラを登録しない。 */
final class WebPaidPurchaseActions implements WebPaidPurchasePoller.Host, AutoCloseable {
    private static final System.Logger LOG = System.getLogger(WebPaidPurchaseActions.class.getName());
    private static final String PAID_ASTRALD = "99a00021";
    private final AstralApi api;
    private final WebAstrald transport;
    private final PlayerSessions sessions;
    private final EconomySettlement economy;
    private final ChannelBoosts boosts;
    private final WebPaidPurchaseJournal journal;
    private final WebPaidPurchasePoller poller;
    private final UUID boot;
    private volatile boolean closed;
    private final java.util.concurrent.ConcurrentHashMap<Actor, ConfirmedBenefits> benefits = new java.util.concurrent.ConcurrentHashMap<>();

    record ConfirmedBenefits(long wallet, JsonObject benefits) {
        ConfirmedBenefits { benefits = benefits.deepCopy(); }
        @Override public JsonObject benefits() { return benefits.deepCopy(); }
    }

    /** 準備はtick外で呼ぶ。起動時に確定不明のIDを保留一覧より先に回復する。 */
    WebPaidPurchaseActions(Path root, AstralApi api, String canonical, UUID boot, PlayerSessions sessions,
                          EconomySettlement economy, ChannelBoosts boosts, int concurrent, int tracked) throws IOException {
        this.api = api;
        transport = api.webAstrald(canonical);
        this.sessions = sessions;
        this.economy = economy;
        this.boosts = boosts;
        this.boot = java.util.Objects.requireNonNull(boot);
        journal = new WebPaidPurchaseJournal(root);
        poller = new WebPaidPurchasePoller(this, canonical, concurrent, tracked);
        for (var operation : journal.pending())
            if (!poller.restore(operation)) throw new IOException("Web購入の復旧件数が上限を超えています");
    }

    void poll() {
        var roster = new ArrayList<Actor>();
        sessions.forEach((player, session) -> {
            var actor = actor(player);
            if (actor != null) roster.add(actor);
        });
        benefits.keySet().removeIf(actor -> !current(actor));
        poller.poll(roster);
    }

    ConfirmedBenefits benefits(Player player) {
        var current = actor(player);
        return current == null ? null : benefits.get(current);
    }

    private Actor actor(Player player) {
        if (closed) return null;
        var session = sessions.gameplay(player);
        if (session == null || !player.isOnline() || session.transferring || session.reloading || session.joining) return null;
        var character = session.character;
        var lease = session.leaseId;
        if (character == null || lease == null || !api.hasCharacterRuntime(player.getUuid(), character.accountId(), lease))
            return null;
        return new Actor(api.serverId(), player.getUuid(), character.accountId(), boot, lease, session.characterGeneration);
    }

    private Player player(Actor captured) {
        var online = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(captured.player());
        return online != null && captured.equals(actor(online)) ? online : null;
    }

    @Override public boolean current(Actor captured) { return player(captured) != null; }

    @Override public CompletionStage<List<Pending>> query(Actor captured) {
        var future = new CompletableFuture<List<Pending>>();
        var player = player(captured);
        var session = player == null ? null : sessions.gameplay(player);
        if (session == null || !sessions.submit(session, () -> {
            try {
                if (!current(captured)) throw new IOException("キャラクターが変更されました");
                var entries = transport.pending(captured.player(), captured.account(), captured.lease());
                if (!current(captured)) throw new IOException("キャラクターが変更されました");
                future.complete(entries.stream().map(entry -> new Pending(entry.operationId(), entry.accountId())).toList());
            } catch (IOException | RuntimeException error) {
                future.completeExceptionally(new IOException("Web購入の保留一覧を確認できません"));
            }
        })) future.completeExceptionally(new IOException("Web購入の照会を開始できません"));
        return future;
    }

    @Override public CompletionStage<Outcome> settle(Actor captured, Pending operation, boolean recovering) {
        var future = new CompletableFuture<Outcome>();
        var player = player(captured);
        var session = player == null ? null : sessions.gameplay(player);
        var expected = session == null ? null : session.inventory.view();
        if (expected == null || !captured.account().equals(operation.account())
                || !captured.account().equals(expected.accountId())) {
            future.complete(recovering ? Outcome.UNCERTAIN : Outcome.NOT_SENT);
            return future;
        }
        var mayHaveSubmitted = new java.util.concurrent.atomic.AtomicBoolean(recovering);
        economy.externalObserved(player, expected, (before, ignoredLaneId) -> {
            if (!current(captured)) throw new IOException("購入元の参加世代が変更されました");
            if (!journal.begin(operation)) mayHaveSubmitted.set(true);
            try {
                var receipt = transport.process(captured.player(), captured.account(), captured.lease(),
                    new WebAstrald.Pending(operation.operation(), operation.account()));
                mayHaveSubmitted.set(true);
                return receipt;
            } catch (WebAstrald.Uncertain unknown) {
                mayHaveSubmitted.set(true);
                throw new AstralApi.CommerceUncertain("Web購入の確定結果を照合できません");
            } catch (IOException notSent) {
                // WebAstrald は送信後の例外を必ず Uncertain に変換する。
                if (!mayHaveSubmitted.get()) {
                    try {
                        journal.finish(operation);
                    } catch (IOException journalFailure) {
                        mayHaveSubmitted.set(true);
                        throw new AstralApi.CommerceUncertain("Web購入の復旧記録を閉じられません");
                    }
                }
                throw notSent;
            }
        }, new EconomySettlement.ObservedExternal<WebAstrald.Receipt>(() -> current(captured),
            (receipt, inventory) -> reconcile(captured, operation, receipt, inventory),
            (receipt, error) -> {
                if (error != null) {
                    if (mayHaveSubmitted.get() || error instanceof AstralApi.CommerceUncertain) {
                        LOG.log(System.Logger.Level.WARNING, "Web購入の確認を保留しています。操作ID: " + operation.operation());
                        future.complete(Outcome.UNCERTAIN);
                    } else future.complete(Outcome.NOT_SENT);
                } else future.complete(receipt.status() == WebAstrald.Status.COMPLETED ? Outcome.COMPLETED : Outcome.REJECTED);
            }));
        return future;
    }

    private void reconcile(Actor captured, Pending operation, WebAstrald.Receipt receipt, View inventory) throws IOException {
        if (!current(captured) || !receipt.operation().operationId().equals(operation.operation())
                || !receipt.operation().accountId().equals(captured.account()))
            throw new IOException("Web購入の確定権限が失効しました");
        if (receipt.status() == WebAstrald.Status.COMPLETED) {
            if (inventory == null || !captured.account().equals(inventory.accountId())
                    || !captured.player().equals(inventory.playerId()) || receipt.inventorySnapshot() == null)
                throw new IOException("Web購入後の正本在庫を確認できません");
            var wallet = inventory.container("CURRENCY");
            if (wallet == null || !wallet.enabled()) throw new IOException("Web購入後の通貨残高を確認できません");
            long balance = 0;
            for (var row : wallet.rows()) if (PAID_ASTRALD.equals(row.itemId()))
                balance = Math.addExact(balance, row.quantity());
            // 最新の在庫再取得結果をそのまま使う。決済時点のスナップショットで後続の残高を巻き戻さない。
            var boost = boostUpdate(receipt);
            if (boost != null) boosts.applyActivation(boost);
            benefits.put(captured, new ConfirmedBenefits(balance, receipt.benefits()));
        }
        journal.finish(operation);
    }

    static JsonObject boostUpdate(WebAstrald.Receipt receipt) {
        JsonObject boost = receipt.currentServerBoost();
        if (boost == null || receipt.eventCursor() == null || receipt.status() != WebAstrald.Status.COMPLETED) return null;
        var update = new JsonObject();
        update.addProperty("status", "COMPLETED");
        update.addProperty("eventCursor", receipt.eventCursor());
        update.add("boost", boost);
        return update;
    }

    @Override public void close() {
        closed = true;
        poller.close();
        benefits.clear();
    }
}
