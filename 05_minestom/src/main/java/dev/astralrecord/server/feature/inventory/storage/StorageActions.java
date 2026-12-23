package dev.astralrecord.server.feature.inventory.storage;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.storage.gui.StorageMenus;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.collision.SweepResult;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.block.Block;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** 同じ接続内の所持品状態から倉庫を開き、入出庫を反映する。 */
public final class StorageActions {
    private static final double NPC_REACH = 3.0;
    private static final BoundingBox SIGHT_POINT = new BoundingBox(0, 0, 0);
    public final StorageMenus menus;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;

    public StorageActions(AstralApi api, PlayerSessions sessions, InventoryActions inventory) {
        this.api = api;
        this.sessions = sessions;
        this.inventory = inventory;
        menus = new StorageMenus(this::dispatch, inventory.menus::storageSource,
                this::message, inventory::requestSave);
    }

    public void visitNpc(Player player, Entity target) {
        Session session = sessions.get(player);
        CharacterState character = session == null ? null : session.character;
        if (character == null || !canDisplay(player, session, character.accountId())) return;
        open(player, session, character.accountId(), () -> canReach(player, target));
    }

    public void hintNpc(Player player, Entity target) {
        Session session = sessions.get(player);
        CharacterState character = session == null ? null : session.character;
        if (character != null && canDisplay(player, session, character.accountId()) && canReach(player, target))
            api.messages().sendSystem(player, session.language, "storage_npc_hint");
    }

    public void register(AdminCommandAccess access) {
        var command = new Command("storage");
        command.setCondition(access.condition(false));
        command.setDefaultExecutor((sender, context) -> {
            if (!(sender instanceof Player player)) return;
            access.run(player, "storage_command_denied", "storage_command_permission_unavailable", session -> {
                var character = session.character;
                if (character == null || !canDisplay(player, session, character.accountId())) {
                    api.messages().sendSystem(player, session.language, "inventory_loading");
                    return;
                }
                open(player, session, character.accountId(), () -> true);
            });
        });
        MinecraftServer.getCommandManager().register(command);
    }

    private void open(Player player, Session session, UUID account, java.util.function.BooleanSupplier reach) {
        long generation = session.characterGeneration;
        menus.open(player, session.guiPackReady, () -> canDisplay(player, session, account) && reach.getAsBoolean(),
                () -> session.characterGeneration == generation && ownsCharacter(player, session, account));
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
            inventory.notifyLowBagSpace(player, session, change.shown().inventory(), view);
            updated = new StorageMenus.Result(StorageService.view(view, inventory.definitions(session)), result.moved());
        } catch (Exception error) {
            if (!(error instanceof StorageService.MoveRejected)) {
                ServerExceptions.report("StorageActions#dispatch", error);
            }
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
