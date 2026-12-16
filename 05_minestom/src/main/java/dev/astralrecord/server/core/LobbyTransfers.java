package dev.astralrecord.server.core;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.account.login.LoginPresentation;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.UUID;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingMenu;

public final class LobbyTransfers {
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final LoginPresentation login;
    private final InventoryActions inventory;
    // sessions のロック内で、停止時の tick 回収と先に発生した切断のどちらかが引き取る。
    private final Map<Session, CompletableFuture<CompletableFuture<Void>>> shutdownCaptures = new HashMap<>();

    public LobbyTransfers(
            AstralApi api,
            PlayerSessions sessions,
            LoginPresentation login,
            InventoryActions inventory) {
        this.api = api;
        this.sessions = sessions;
        this.login = login;
        this.inventory = inventory;
    }

    public CompletableFuture<Void> endSession(Player player) {
        synchronized (sessions) {
            return queueDeparture(player);
        }
    }

    private CompletableFuture<Void> queueDeparture(Player player) {
        Session session = sessions.remove(player);
        if (session == null) return CompletableFuture.completedFuture(null);
        synchronized (session) {
            session.pausePlayTime();
            session.transferring = true;
            PlayerSettingMenu.collect(player);
        }
        login.cancel(session.login);
        inventory.menus.forget(player);
        CharacterState character = session.character;
        PlayerControls.Values last = captureControls(player);
        CompletableFuture<Void> done = sessions.finish(session, () -> saveDeparture(player.getUuid(), session, character, last));
        sessions.trackDeparture(player.getUuid(), done);
        var capture = shutdownCaptures.remove(session);
        if (capture != null) capture.complete(done);
        return done;
    }

    private void saveDeparture(UUID user, Session session, CharacterState character, PlayerControls.Values controls) {
        try {
            if (session.economyBusy) throw new IOException("決済の確定結果を確認中です");
            session.flushSettings(api);
            if (character != null) {
                session.inventory.beforeDepartureSave(() -> {
                    if (!session.inventoryOperationPending()) requireSelection(user, character);
                });
                if (session.inventoryOperationPending()) session.updateLease(api, character);
                else if (session.inventory.questRewardPending() || session.inventory.waystoneUnlockPending()
                        || session.inventory.skillPending() || session.inventory.needsInventoryRefresh()) {
                    var operation = session.inventory.pendingSnapshotId();
                    if (operation == null || api.findInventorySnapshot(character.accountId(), operation) == null)
                        requireSelection(user, character);
                }
            }
            inventory.flushCharacter(session);
            flushDepartureControls(session, character, controls);
        } catch (IOException unavailable) {
            System.err.println("退出時の保存結果を確認できませんでした " + user + " " + unavailable);
        } finally {
            session.closeLease(api);
        }
    }

    private void requireSelection(UUID user, CharacterState character) throws IOException {
        if (!character.accountId().equals(api.selectedSettingsAccount(user)))
            throw new IOException("選択中のキャラクターが変更されました");
    }

    public void prepareShutdown() {
        var results = new ArrayList<CompletableFuture<?>>();
        synchronized (sessions) {
            sessions.setDraining(true);
            sessions.forEach((player, session) -> {
                var capture = new CompletableFuture<CompletableFuture<Void>>();
                results.add(capture.thenCompose(saved -> saved));
                shutdownCaptures.put(session, capture);
                player.scheduler().scheduleNextTick(() -> {
                    synchronized (sessions) {
                        if (shutdownCaptures.remove(session) == null) return;
                        try {
                            capture.complete(queueDeparture(player));
                        } catch (RuntimeException error) {
                            capture.completeExceptionally(error);
                        }
                    }
                });
            });
            Collections.addAll(results, sessions.currentDepartures());
        }
        try {
            CompletableFuture.allOf(results.toArray(CompletableFuture[]::new))
                    .orTimeout(30, TimeUnit.SECONDS).join();
        } catch (CompletionException unavailable) {
            System.err.println("停止前の保存結果を確認できませんでした " + unavailable);
        }
    }

    public void watchSelectedSlot() {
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
                                                    || session.reloading
                                                    || !player.isOnline())
                                                return;
                                            long now = System.nanoTime();
                                            if (session.observedSlot != player.getHeldSlot()) {
                                                session.observedSlot = player.getHeldSlot();
                                                inventory.menus.refreshMainHand(player);
                                                if (session.controlsDue == 0)
                                                    session.controlsDue = now + TimeUnit.SECONDS.toNanos(5);
                                            }
                                            if (session.controlsDue == 0 || now - session.controlsDue < 0)
                                                return;
                                            var values = captureControls(player);
                                            boolean queued =
                                                    sessions.submit(
                                                            session,
                                                            () -> {
                                                                try {
                                                                    flushControls(
                                                                            session, character,
                                                                            values);
                                                                } catch (IOException failure) {
                                                                    ServerExceptions.report("LobbyTransfers#watchSelectedSlot", failure);
                                                                    System.err.println(
                                                                            "選択スロットの保存応答を確認できません。移動・退出時に再照合します。");
                                                                }
                                                            });
                                            if (queued) session.controlsDue = 0;
                                        }))
                .delay(net.minestom.server.timer.TaskSchedule.seconds(1))
                .repeat(net.minestom.server.timer.TaskSchedule.seconds(1))
                .schedule();
    }

    public static PlayerControls.Values captureControls(Player player) {
        var position = player.getPosition();
        return new PlayerControls.Values(player.getHeldSlot(), position.yaw(), position.pitch());
    }

    private static boolean hasControls(Session session, CharacterState character) {
        return character != null && character.gameplay() && session.controls != null
                && session.controls.account().equals(character.accountId());
    }

    private void flushDepartureControls(Session session, CharacterState character, PlayerControls.Values values) throws IOException {
        if (!hasControls(session, character)) return;
        if (session.controlsConflict) {
            System.err.println("保存先の操作状態が新しい版のため、退出時の選択スロット・視線は保存しません。");
            return;
        }
        var account = character.accountId();
        PlayerControls.Departure sent;
        while ((sent = session.controls.departure(values)) != null) {
            var receipt = api.findInventorySnapshot(account, sent.operation());
            int next;
            if (receipt != null) {
                try {
                    var section = receipt.getAsJsonObject("accountControls");
                    if (!account.toString().equalsIgnoreCase(section.get("accountId").getAsString()))
                        throw new IOException("操作状態の保存先が一致しません");
                    next = section.get("version").getAsInt();
                } catch (RuntimeException malformed) {
                    throw new IOException("操作状態の保存応答が不正です", malformed);
                }
            } else {
                requireSelection(character.playerId(), character);
                if (!session.updateLease(api, character)) throw new IOException("操作状態の保存リースがありません");
                try {
                    next = saveControls(session, character, sent.operation(), sent.version(), sent.values());
                } catch (AstralApi.SnapshotConflict newer) {
                    if (!newer.staleControlsVersion()) throw newer;
                    // 版が進んだ保存先を古い値で上書きせず、再送を打ち切って退出を完了させる。
                    System.err.println("保存先の操作状態が新しい版のため、退出時の選択スロット・視線は保存しません。");
                    return;
                } catch (RuntimeException malformed) {
                    throw new IOException("操作状態の保存応答が不正です", malformed);
                }
            }
            session.controls.acknowledge(sent, next);
        }
    }

    private int saveControls(Session session, CharacterState character, UUID operation, int version,
                             PlayerControls.Values values) throws IOException {
        return api.saveControls(character.playerId(), character.accountId(), session.leaseId, operation, version,
                values.slot(), values.yaw(), values.pitch());
    }

    public void flushControls(
            Session session, CharacterState character, PlayerControls.Values values)
            throws IOException {
        if (session.leaseId == null || !hasControls(session, character)) return;
        if (session.controlsConflict) throw new IOException("保存先の版を再取得してください");
        try {
            session.controls.flush(
                    values,
                    (operation, version, v) -> saveControls(session, character, operation, version, v));
        } catch (AstralApi.SnapshotConflict conflict) {
            session.controlsConflict = conflict.staleControlsVersion();
            throw conflict;
        }
    }

    public void returnToLobby(Player player, PlayerProfiles profiles, Runnable beforeTransfer) {
        Session session = sessions.get(player);
        if (session == null) return;
        synchronized (session) {
            if (session.transferring) return;
            if (session.economyBusy) {
                api.messages().sendSystem(player, session.language, "economy_pending");
                return;
            }
            if (session.reloading) {
                api.messages().sendSystem(player, session.language, "request_pending");
                return;
            }
            if (session.character == null) {
                api.messages().sendSystem(player, session.language, "inventory_loading");
                return;
            }
            PlayerSettingMenu.finish(player);
            session.pausePlayTime();
            session.transferring = true;
        }
        beforeTransfer.run();
        player.closeInventory();
        var controls = captureControls(player);
        CharacterState character = session.character;
        sessions.finish(
                session,
                () -> {
                    try {
                        if (!sessions.isCurrent(player, session)) return;
                        inventory.flush(session);
                        if (session.uncertainInventory) throw new IOException("所持品の保存結果を確認できません");
                        flushControls(session, character, controls);
                        if (session.leaseId != null) {
                            session.finishPlayTime();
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
                                                        api.messages().sendSystem(player, session.language,
                                                                "transfer_retry");
                                                        profiles.load(player, session, false);
                                                    })
                                            .delay(
                                                    net.minestom.server.timer.TaskSchedule.seconds(
                                                            10))
                                            .schedule();
                                });
                    } catch (Exception error) {
                        ServerExceptions.report("LobbyTransfers#returnToLobby", error);
                        MinecraftServer.getSchedulerManager()
                                .scheduleNextTick(
                                        () -> {
                                            session.transferring = false;
                                            if (sessions.isCurrent(player, session)) session.resumePlayTime(session.character);
                                            if (player.isOnline()
                                                    && sessions.get(player) == session)
                                                api.messages().sendSystem(player, session.language,
                                                        "transfer_save_failed");
                                        });
                    }
                });
    }

    public static byte[] lobbyPayload() {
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
