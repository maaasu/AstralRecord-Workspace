package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.storage.gui.StorageMenus;
import dev.astralrecord.dev2.feature.storage.service.StorageService;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.io.IOException;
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

/** 同じ接続内の所持品状態から倉庫を開き、入出庫を反映する。 */
final class StorageActions {
    private static final double NPC_REACH = 3.0;
    private static final BoundingBox SIGHT_POINT = new BoundingBox(0, 0, 0);
    final StorageMenus menus;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;

    StorageActions(AstralApi api, PlayerSessions sessions, InventoryActions inventory) {
        this.api = api;
        this.sessions = sessions;
        this.inventory = inventory;
        menus = new StorageMenus(this::dispatch, inventory.menus::storageSource,
                this::message, inventory::requestSave);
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
        api.messages().sendSystem(player, session == null ? "ja" : session.language, key);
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

    private void dispatch(Player player, StorageMenus.Transfer change, Consumer<StorageMenus.Result> success,
                          Consumer<Exception> failure) {
        Session session = sessions.get(player);
        CharacterState character = session == null ? null : session.character;
        if (character == null || !canDisplay(player, session, character.accountId())) {
            failure.accept(new IOException("この接続では現在、倉庫を操作できません"));
            return;
        }
        UUID account = character.accountId();
        if (change == null) {
            inventory.readLocal(player, view -> {
                if (canDisplay(player, session, account) && account.equals(view.accountId())) {
                    success.accept(new StorageMenus.Result(StorageService.view(view, inventory.definitions(session)), 0));
                } else {
                    failure.accept(new IOException("選択キャラクターが変わりました"));
                }
            }, failure);
            return;
        }
        if (!account.equals(change.shown().accountId())) {
            failure.accept(new IOException("選択キャラクターが変わりました"));
            return;
        }

        StorageMenus.Result updated;
        try {
            var result = StorageService.transfer(change.shown(), change.operationId(), change.source(),
                    change.entryId(), change.amount());
            var view = inventory.mutateLocal(player, change.shown().inventory(), current -> result.inventory());
            updated = new StorageMenus.Result(StorageService.view(view, inventory.definitions(session)), result.moved());
        } catch (Exception error) {
            failure.accept(error);
            return;
        }
        success.accept(updated);
    }

    private void message(Player player, String key, Component... args) {
        Session session = sessions.get(player);
        if (session != null) api.messages().sendSystem(player, session.language, key, args);
    }

    private boolean canDisplay(Player player, Session session, UUID account) {
        return player.isOnline() && !session.joining && !session.transferring
                && !session.reloading
                && ownsCharacter(player, session, account);
    }

    private boolean ownsCharacter(Player player, Session session, UUID account) {
        var current = session.character;
        return sessions.isCurrent(player, session) && current != null && current.gameplay()
                && player.getUuid().equals(current.playerId()) && account.equals(current.accountId());
    }

}
