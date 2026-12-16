package dev.astralrecord.server.feature.inventory;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.PlayerSessions;

/** API側で所持品を動かす操作を、通常の所持品保存と同じ接続キューへ入れる。 */
public final class ExternalInventoryActions {
    @FunctionalInterface
    public interface Prepare {
        Request prepare(InventoryStore.View saved) throws IOException;
    }

    @FunctionalInterface
    public interface Request {
        JsonObject submit() throws IOException;

        default JsonObject findReceipt() throws IOException { return null; }

    }

    public static final class Pending {
        public final Player player;
        public final UUID account;
        public final boolean refreshInventory;
        public final Prepare prepare;
        public final CompletableFuture<JsonObject> result = new CompletableFuture<>();
        public Request request;
        public JsonObject receipt;
        public boolean queued;
        public boolean reported;
        public boolean uncertain;

        public Pending(Player player, UUID account, boolean refreshInventory, Prepare prepare) {
            this.player = player;
            this.account = account;
            this.refreshInventory = refreshInventory;
            this.prepare = prepare;
        }
    }

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventories;

    public ExternalInventoryActions(AstralApi api, PlayerSessions sessions, InventoryActions inventories) {
        this.api = api;
        this.sessions = sessions;
        this.inventories = inventories;
    }

    public CompletableFuture<JsonObject> submit(Player player, UUID account, boolean refreshInventory,
                                         Prepare prepare) {
        Session session = sessions.get(player);
        if (session == null) return denied();
        synchronized (session) {
            if (!canStart(player, session, account) || session.inventoryOperationPending()
                    || session.inventory.blocked() || session.inventory.questRewardPending()) return denied();
            var operation = new Pending(player, account, refreshInventory, prepare);
            session.externalInventory = operation;
            if (!retry(session)) {
                session.externalInventory = null;
                return denied();
            }
            return operation.result;
        }
    }

    /** すでに同じ接続の保存キューを所有する処理向け。キューを二重に取らない。 */
    public CompletableFuture<JsonObject> applyOnConnectionQueue(Player player, Session session, UUID account,
                                                          boolean refreshInventory, Prepare prepare) {
        Pending operation;
        synchronized (session) {
            if (!canStart(player, session, account) || session.inventoryOperationPending()
                    || session.inventory.blocked() || session.inventory.questRewardPending()) return denied();
            operation = new Pending(player, account, refreshInventory, prepare);
            session.externalInventory = operation;
        }
        try {
            reconcile(session);
        } catch (IOException unavailable) {
            // 保留操作は次の既存インベントリ保存周期が結果を照会する。
            ServerExceptions.report("ExternalInventoryActions#applyOnConnectionQueue", unavailable);
        }
        return operation.result;
    }

    private static CompletableFuture<JsonObject> denied() {
        return CompletableFuture.failedFuture(new IOException("所持品を変更できません"));
    }

    public boolean retry(Session session) {
        synchronized (session) {
            Pending operation = session.externalInventory;
            if (operation == null || operation.queued) return false;
            operation.queued = true;
            if (sessions.submit(session, () -> {
                try {
                    if (session.externalInventory == operation) reconcile(session);
                } catch (IOException unavailable) {
                    if (!operation.reported) {
                        operation.reported = true;
                        sessions.onTick(operation.player, session, () -> api.messages().sendSystem(
                                operation.player, session.language, "inventory_save_pending"));
                        ServerExceptions.report("ExternalInventoryActions#retry", unavailable);
                    }
                } finally {
                    synchronized (session) { operation.queued = false; }
                }
            })) return true;
            operation.queued = false;
            return false;
        }
    }

    private boolean canStart(Player player, Session session, UUID account) {
        var character = session.character;
        return sessions.isCurrent(player, session) && player.isOnline()
                && !session.joining && !session.reloading && !session.transferring
                && character != null && character.gameplay() && account.equals(character.accountId())
                && api.hasCharacterRuntime(player.getUuid(), account, session.leaseId);
    }

    /** 接続キュー専用。確定応答が届くまで、最初に作った操作IDと要求本文で再送する。 */
    public void reconcile(Session session) throws IOException {
        Pending operation = session.externalInventory;
        if (operation == null) return;
        if (operation.request == null) {
            try {
                if (!canStart(operation.player, session, operation.account))
                    throw new IOException("操作対象のキャラクターを確認できません");
                inventories.flushLocal(session);
                var saved = inventories.store.load(operation.player.getUuid(), operation.account,
                        inventories.definitions(session));
                if (!canStart(operation.player, session, operation.account))
                    throw new IOException("操作対象のキャラクターが変わりました");
                operation.request = operation.prepare.prepare(saved);
            } catch (IOException | RuntimeException invalid) {
                // 呼び出し元の CompletableFuture へ失敗（業務拒否を含む）を伝播する。
                finish(session, operation, invalid);
                return;
            }
        }
        try {
            if (operation.receipt == null) operation.receipt = settle(session, operation);
            if (operation.receipt == null) {
                session.uncertainInventory = false;
                finish(session, operation, new IOException("退出後の確定結果は再参加時に読み込みます"));
                return;
            }
            if (operation.refreshInventory && requiresRefresh(operation.receipt) && sameAccount(session, operation)) {
                var fresh = inventories.store.load(operation.player.getUuid(), operation.account,
                        inventories.definitions(session));
                boolean projected = false;
                synchronized (session) {
                    // 通信を待っている間に操作元とは別のキャラクターへ切り替わり得る。
                    if (sameAccount(session, operation)) {
                        if (!operation.account.equals(fresh.accountId())
                                || !operation.player.getUuid().equals(fresh.playerId()))
                            throw new IOException("確定後の所持品が操作元のキャラクターと一致しません");
                        session.inventory.initialize(fresh, true);
                        projected = true;
                    }
                }
                if (projected) inventories.showRecoveredInventory(session);
            }
            session.uncertainInventory = false;
            finish(session, operation, null);
        } catch (AstralApi.RequestRejected rejected) {
            // 応答消失後はゲートウェイや認証のエラーだけで未実行と判定できない。
            if (operation.receipt != null || operation.uncertain || rejected.status() == 408
                    || rejected.status() == 425 || rejected.status() == 429)
                throw uncertain(session, operation, rejected);
            session.uncertainInventory = false;
            finish(session, operation, rejected);
        } catch (IOException | RuntimeException unavailable) {
            throw uncertain(session, operation, unavailable);
        }
    }

    private JsonObject settle(Session session, Pending operation) throws IOException {
        if (operation.uncertain) {
            try {
                JsonObject recorded = operation.request.findReceipt();
                if (recorded != null) return recorded;
            } catch (IOException unavailable) {
                if (sameConnection(session, operation)) throw unavailable;
                ServerExceptions.report("ExternalInventoryActions#settle", unavailable);
            }
        }
        // 退出済みの接続から消費を開始しない。再参加時に既存の確定結果を読み込む。
        if (!sameConnection(session, operation)) return null;
        var character = session.character;
        if (character == null || !character.gameplay() || !operation.account.equals(character.accountId()))
            return null;
        if (!api.hasCharacterRuntime(character.playerId(), operation.account, session.leaseId)
                && !session.updateLease(api, character)) throw new IOException("保存権限を再取得できません");
        if (!sameConnection(session, operation)) return null;
        return operation.request.submit();
    }

    private boolean sameConnection(Session session, Pending operation) {
        return sessions.isCurrent(operation.player, session) && operation.player.isOnline();
    }

    private boolean sameAccount(Session session, Pending operation) {
        var character = session.character;
        return sameConnection(session, operation) && session.externalInventory == operation
                && character != null && character.gameplay() && operation.account.equals(character.accountId())
                && operation.player.getUuid().equals(character.playerId());
    }

    private static IOException uncertain(Session session, Pending operation, Exception failure) {
        operation.uncertain = true;
        session.uncertainInventory = true;
        return new IOException("所持品を使う操作の確定結果が不明です", failure);
    }

    private static boolean requiresRefresh(JsonObject receipt) {
        var result = receipt.get("result");
        if (result != null && !result.isJsonNull()) return "SUCCESS".equals(result.getAsString());
        var status = receipt.get("status");
        var failure = receipt.get("failure");
        return (status == null || "COMPLETED".equals(status.getAsString()) || "RELOAD_ONLY".equals(status.getAsString()))
                && (failure == null || failure.isJsonNull());
    }

    private static void finish(Session session, Pending operation, Exception failure) {
        synchronized (session) {
            if (session.externalInventory != operation) return;
            session.externalInventory = null;
        }
        if (failure == null) operation.result.complete(operation.receipt);
        else operation.result.completeExceptionally(failure);
    }
}
