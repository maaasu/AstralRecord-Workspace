package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;

final class LobbyTransfers {
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final LoginPresentation login;
    private final InventoryMenus inventories;
    private final PlayerProfiles profiles;

    LobbyTransfers(
            AstralApi api,
            PlayerSessions sessions,
            LoginPresentation login,
            InventoryMenus inventories,
            PlayerProfiles profiles) {
        this.api = api;
        this.sessions = sessions;
        this.login = login;
        this.inventories = inventories;
        this.profiles = profiles;
    }

    CompletableFuture<Void> endSession(Player player) {
        Session session = sessions.remove(player);
        if (session == null) return CompletableFuture.completedFuture(null);
        session.transferring = true;
        login.cancel(session.login);
        inventories.forget(player);
        CharacterState character = session.character;
        PlayerControls.Values last = captureControls(player);
        CompletableFuture<Void> done =
                sessions.finish(
                        session,
                        () -> {
                            try {
                                flushControls(session, character, last);
                            } catch (IOException failure) {
                                System.err.println("退出時の選択スロット・視線の保存結果を確認できませんでした。");
                            } finally {
                                session.closeLease(api);
                            }
                        });
        sessions.trackDeparture(player.getUuid(), done);
        return done;
    }

    void watchSelectedSlot() {
        // サーバー側の setHeldItemSlot はクライアントのスクロールイベントを発生させない。
        // 両方の入口を同じ周期で集約し、変更がある接続だけを保存する。
        MinecraftServer.getSchedulerManager()
                .buildTask(
                        () ->
                                sessions.forEach(
                                        (player, session) -> {
                                            CharacterState character = session.character;
                                            if (character == null
                                                    || session.joining
                                                    || session.transferring
                                                    || !player.isOnline()
                                                    || session.observedSlot == player.getHeldSlot())
                                                return;
                                            var values = captureControls(player);
                                            inventories.refreshMainHand(player);
                                            boolean queued =
                                                    sessions.submit(
                                                            session,
                                                            () -> {
                                                                try {
                                                                    flushControls(
                                                                            session, character,
                                                                            values);
                                                                } catch (IOException failure) {
                                                                    System.err.println(
                                                                            "選択スロットの保存応答を確認できません。移動・退出時に再照合します。");
                                                                }
                                                            });
                                            if (queued) session.observedSlot = values.slot();
                                        }))
                .delay(net.minestom.server.timer.TaskSchedule.seconds(1))
                .repeat(net.minestom.server.timer.TaskSchedule.seconds(1))
                .schedule();
    }

    private static PlayerControls.Values captureControls(Player player) {
        var position = player.getPosition();
        return new PlayerControls.Values(player.getHeldSlot(), position.yaw(), position.pitch());
    }

    private void flushControls(
            Session session, CharacterState character, PlayerControls.Values values)
            throws IOException {
        if (character == null
                || !character.gameplay()
                || session.leaseId == null
                || session.controls == null
                || !session.controls.account().equals(character.accountId())) return;
        if (session.controlsConflict) throw new IOException("保存先の版を再取得してください");
        try {
            session.controls.flush(
                    values,
                    (operation, version, v) ->
                            api.saveControls(
                                    character.playerId(),
                                    character.accountId(),
                                    session.leaseId,
                                    operation,
                                    version,
                                    v.slot(),
                                    v.yaw(),
                                    v.pitch()));
        } catch (AstralApi.SnapshotConflict conflict) {
            session.controlsConflict = true;
            throw conflict;
        }
    }

    void returnToLobby(Player player) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        if (session.character == null) {
            player.sendMessage(Component.text(api.message(session.language, "inventory_loading")));
            return;
        }
        session.transferring = true;
        player.closeInventory();
        var controls = captureControls(player);
        CharacterState character = session.character;
        sessions.finish(
                session,
                () -> {
                    try {
                        if (!sessions.isCurrent(player, session)) return;
                        if (session.uncertainInventory) throw new IOException("所持品の保存結果を確認できません");
                        flushControls(session, character, controls);
                        if (session.leaseId != null) {
                            api.closeCharacterRuntime(session.leaseAccount, session.leaseId);
                            session.leaseId = null;
                            session.leaseAccount = null;
                        }
                        sessions.onTick(
                                player,
                                session,
                                () -> {
                                    player.sendPluginMessage(
                                            "astralrecord:network", lobbyPayload());
                                    MinecraftServer.getSchedulerManager()
                                            .buildTask(
                                                    () -> {
                                                        if (!sessions.isCurrent(player, session)
                                                                || !player.isOnline()) return;
                                                        session.transferring = false;
                                                        player.sendMessage(
                                                                Component.text(
                                                                        api.message(
                                                                                session.language,
                                                                                "transfer_retry")));
                                                        profiles.load(player, session, false);
                                                    })
                                            .delay(
                                                    net.minestom.server.timer.TaskSchedule.seconds(
                                                            10))
                                            .schedule();
                                });
                    } catch (Exception error) {
                        MinecraftServer.getSchedulerManager()
                                .scheduleNextTick(
                                        () -> {
                                            session.transferring = false;
                                            if (player.isOnline()
                                                    && sessions.get(player) == session)
                                                player.sendMessage(
                                                        Component.text(
                                                                api.message(
                                                                        session.language,
                                                                        "transfer_save_failed")));
                                        });
                    }
                });
    }

    static byte[] lobbyPayload() {
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) {
            data.writeUTF("connect");
            data.writeUTF("Lobby");
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return bytes.toByteArray();
    }
}
