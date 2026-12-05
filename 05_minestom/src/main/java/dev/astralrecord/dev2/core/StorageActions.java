package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.storage.gui.StorageMenus;
import dev.astralrecord.dev2.feature.storage.service.StorageService;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.feature.storage.service.StorageService.MoveRejected;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.collision.SweepResult;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.block.Block;

/** 倉庫への入出庫を、所持品の更新と同じ参加セッションのキューで処理する。 */
final class StorageActions {
    private static final double NPC_REACH = 3.0;
    private static final BoundingBox SIGHT_POINT = new BoundingBox(0, 0, 0);
    final StorageMenus menus;
    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;
    private final StorageService service;

    StorageActions(AstralApi api, MasterData masters, PlayerSessions sessions, InventoryActions inventory) {
        this.api = api;
        this.masters = masters;
        this.sessions = sessions;
        this.inventory = inventory;
        service = new StorageService(api);
        menus = new StorageMenus(this::dispatch, inventory.menus::storageSource);
    }

    void visitNpc(Player player, Entity target) {
        Session session = sessions.get(player);
        CharacterState character = session == null ? null : session.character;
        if (character == null || !canDisplay(player, session, character.accountId())) return;
        menus.open(player, session.guiPackReady,
                () -> canDisplay(player, session, character.accountId()) && canReach(player, target));
    }

    /**
     * 実行者の管理権限を共有 API で確認し、通常プレイのキャラクターの倉庫を開きます。
     *
     * @param player コマンドを実行したプレイヤー
     */
    void openFromCommand(Player player) {
        Session session = sessions.get(player);
        if (session == null) {
            sendCommandMessage(player, null, "inventory_loading");
            return;
        }
        synchronized (session) {
            CharacterState character = session.character;
            if (character == null || !canDisplay(player, session, character.accountId())) {
                sendCommandMessage(player, session, "inventory_loading");
                return;
            }
            UUID account = character.accountId();
            if (sessions.submit(session, () -> resolveCommandAccess(player, session, account))) return;
        }
        sendCommandMessage(player, session, "request_pending");
    }

    /**
     * セッションの直列キューで権限を照会し、表示の直前に同じキャラクターか再確認します。
     *
     * @param player コマンドを実行したプレイヤー
     * @param session コマンドを受理した接続
     * @param account コマンドを受理したときのキャラクター
     */
    private void resolveCommandAccess(Player player, Session session, UUID account) {
        final String denied;
        if (session.joining || session.transferring || !ownsCharacter(player, session, account)) {
            denied = "inventory_loading";
        } else {
            denied = commandPermissionError(player.getUuid());
        }
        sessions.onTick(player, session, () -> {
            if (!canDisplay(player, session, account)) {
                sendCommandMessage(player, session, "inventory_loading");
            } else if (denied != null) {
                sendCommandMessage(player, session, denied);
            } else {
                menus.open(player, session.guiPackReady, () -> canDisplay(player, session, account));
            }
        });
    }

    /**
     * 実行者本人の現在の権限を照会します。取得できない権限では開けません。
     *
     * @param playerId 実行者の UUID
     * @return 拒否または読込失敗時の辞書キー。管理者の場合は null
     */
    private String commandPermissionError(UUID playerId) {
        try {
            return api.hasAdministratorPermission(playerId) ? null : "storage_command_denied";
        } catch (IOException | RuntimeException failure) {
            return "storage_command_permission_unavailable";
        }
    }

    /**
     * 実行者の言語でコマンドの案内を送ります。
     *
     * @param player 通知先
     * @param session 現在の接続。準備中は null
     * @param key 案内の辞書キー
     */
    private void sendCommandMessage(Player player, Session session, String key) {
        player.sendMessage(Component.text(api.message(session == null ? "ja" : session.language, key)));
    }

    private static boolean canReach(Player player, Entity target) {
        var instance = player.getInstance();
        if (instance == null || instance != target.getInstance() || !target.isActive() || target.isRemoved())
            return false;
        var position = player.getPosition();
        var eye = position.add(0, player.getEyeHeight(), 0);
        var ray = position.direction().mul(NPC_REACH);
        var chunk = instance.getChunkAt(eye);
        if (chunk == null) return false;
        Block eyeBlock;
        chunk.lockReadLock();
        try {
            if (!chunk.isLoaded()) return false;
            eyeBlock = chunk.getBlock(eye);
        } finally {
            chunk.unlockReadLock();
        }
        if (eyeBlock.collisionShape().intersectBox(
                eye.sub(eye.blockX(), eye.blockY(), eye.blockZ()), SIGHT_POINT)) return false;
        var at = target.getPosition();
        // 宝箱型の NPC はクライアントにも送る Interaction の寸法で当たり判定を取る。
        var box = target.getEntityMeta() instanceof InteractionMeta interaction
                ? new BoundingBox(interaction.getWidth(), interaction.getHeight(), interaction.getWidth())
                : target.getBoundingBox();
        if (box.intersectBox(eye.sub(at), SIGHT_POINT)) return true;
        if (!box.intersectBoxSwept(eye, ray, at, SIGHT_POINT, sweep(1))) return false;
        var obstruction = CollisionUtils.handlePhysics(instance, chunk, SIGHT_POINT, eye, ray, null, true);
        return !obstruction.hasCollision()
                || box.intersectBoxSwept(eye, ray, at, SIGHT_POINT, sweep(obstruction.collisionFraction()));
    }

    private static SweepResult sweep(double maxFraction) {
        return new SweepResult(maxFraction, 0, 0, 0, null, 0, 0, 0, 0, 0, 0);
    }

    private record Request(Player player, Session session, UUID account, StorageMenus.Transfer change,
                           Consumer<StorageMenus.Result> success, Consumer<Exception> failure) {}

    private void dispatch(Player player, StorageMenus.Transfer change, Consumer<StorageMenus.Result> success,
                          Consumer<Exception> failure) {
        Session session = sessions.get(player);
        if (session != null) {
            synchronized (session) {
                // finish と同じロック内で受理し、受理済み操作の後ろにロビー転送が並ぶようにする。
                CharacterState character = session.character;
                if (character != null && canDisplay(player, session, character.accountId())) {
                    var request = new Request(player, session, character.accountId(), change, success, failure);
                    if (sessions.submit(session, () -> resolve(request))) return;
                }
            }
        }
        failure.accept(new IOException("この接続では現在、倉庫を操作できません"));
    }

    private void resolve(Request request) {
        Player player = request.player();
        Session session = request.session();
        UUID account = request.account();
        if (!ownsCharacter(player, session, account)) {
            fail(request, new IOException("選択キャラクターが変わりました"), false);
            return;
        }
        var change = request.change();
        if (change != null && (session.uncertainInventory
                || !account.equals(change.shown().accountId()) || !account.equals(session.leaseAccount)
                || !api.hasCharacterRuntime(player.getUuid(), account, session.leaseId))) {
            fail(request, new IOException("倉庫の状態または保存権限を確認できません"), false);
            return;
        }

        try {
            long moved = change == null ? 0 : service.transfer(change.shown(), session.leaseId,
                    change.operationId(), change.source(), change.entryId(), change.amount());
            var snapshot = masters.snapshot();
            var updated = api.loadCharacter(player.getUuid(), snapshot).state();
            if (updated == null || !updated.gameplay() || !player.getUuid().equals(updated.playerId())
                    || !account.equals(updated.accountId())) throw new IOException("選択キャラクターが変わりました");
            var bag = inventory.store.load(player.getUuid(), account, snapshot);
            var storage = service.load(player.getUuid(), account, snapshot, bag);
            confirmRead(updated, bag, storage);
            if (ownsCharacter(player, session, account)) session.uncertainInventory = false;
            sessions.onTick(player, session, () -> {
                if (!canDisplay(player, session, account)) {
                    request.failure().accept(new IOException("倉庫を開いたときの参加状態が変わりました"));
                    return;
                }
                try {
                    updated.apply(player, false);
                    inventory.menus.projectBag(player, InventoryActions.inventoryData(bag, snapshot, session, updated));
                    session.character = updated;
                } catch (RuntimeException error) {
                    inventory.menus.invalidate(player);
                    request.failure().accept(error);
                    System.err.println("倉庫の所持品表示を更新できませんでした　" + error.getClass().getSimpleName());
                    return;
                }
                request.success().accept(new StorageMenus.Result(storage, moved));
            });
        } catch (MoveRejected denied) {
            fail(request, denied, false);
        } catch (Exception error) {
            // ACK またはその後の再取得を確認できない間は、次の所持品操作やロビー転送を保留する。
            if (change != null && ownsCharacter(player, session, account)) session.uncertainInventory = true;
            fail(request, error, change != null);
            System.err.println("倉庫の読込または保存を確認できません　" + error.getClass().getSimpleName());
        }
    }

    private void fail(Request request, Exception error, boolean invalidate) {
        sessions.onTick(request.player(), request.session(), () -> {
            if (invalidate && ownsCharacter(request.player(), request.session(), request.account()))
                inventory.menus.invalidate(request.player());
            request.failure().accept(error);
        });
    }

    private boolean canDisplay(Player player, Session session, UUID account) {
        return player.isOnline() && !session.joining && !session.transferring
                && ownsCharacter(player, session, account);
    }

    private boolean ownsCharacter(Player player, Session session, UUID account) {
        var current = session.character;
        return sessions.isCurrent(player, session) && current != null && current.gameplay()
                && player.getUuid().equals(current.playerId()) && account.equals(current.accountId());
    }

    private static void confirmRead(CharacterState character, InventoryStore.View bag, StorageService.View storage)
            throws IOException {
        var bagRows = new HashSet<>(bag.entries());
        var expected = new HashMap<CharacterState.Entry, Integer>();
        var actual = new HashMap<CharacterState.Entry, Integer>();
        for (Kind kind : Kind.values()) {
            for (var row : storage.entries(kind)) {
                if ((kind == Kind.BAG || kind == Kind.HOTBAR) && !bagRows.remove(new InventoryStore.Entry(
                        row.id(), kind.name(), row.slot(), row.itemId(), row.category(), row.instanceId(),
                        row.instanceType(), row.quantity(), row.metadataJson(), row.updatedAt())))
                    throw new IOException("倉庫と所持品の表示版が一致しません");
                expected.merge(characterRow(new CharacterState.Entry(kind.name(), row.slot(), row.itemId(),
                        row.category(), row.quantity(), row.instanceId())), 1, Integer::sum);
            }
            for (var row : character.entries())
                if (kind.name().equals(row.inventory())) actual.merge(characterRow(row), 1, Integer::sum);
        }
        if (!bagRows.isEmpty() || !expected.equals(actual))
            throw new IOException("倉庫と所持品の取得結果が一致しません");
    }

    private static CharacterState.Entry characterRow(CharacterState.Entry row) {
        // 旧装備行では itemId が空の場合もあり、個体の一致は instanceId で確認する。
        if (row.instanceId() == null) return row;
        return new CharacterState.Entry(row.inventory(), row.slot(), null, row.category(),
                row.quantity(), row.instanceId());
    }
}
