package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.UUID;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;

final class LobbyTransfers {
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final LoginPresentation login;
    private final InventoryActions inventory;
    private final Set<DeferredDeparture> deferred = ConcurrentHashMap.newKeySet();
    // sessions のロック内で、停止時の tick 回収と先に発生した切断のどちらかが引き取る。
    private final Map<Session, CompletableFuture<CompletableFuture<Void>>> shutdownCaptures = new HashMap<>();

    private record DeferredDeparture(UUID user, Session session, CharacterState character,
                                     PlayerControls.Values controls, AtomicBoolean retrying) {}

    LobbyTransfers(
            AstralApi api,
            PlayerSessions sessions,
            LoginPresentation login,
            InventoryActions inventory) {
        this.api = api;
        this.sessions = sessions;
        this.login = login;
        this.inventory = inventory;
    }

    CompletableFuture<Void> endSession(Player player) {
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
        CompletableFuture<Void> done =
                sessions.finish(
                        session,
                        () -> {
                            try {
                                inventory.flush(session);
                            } catch (IOException unavailable) {
                                deferred.add(new DeferredDeparture(
                                        player.getUuid(), session, character, last, new AtomicBoolean()));
                                System.err.println("退出時の所持品保存を保留しました。確定結果を再確認します。");
                                return;
                            }
                            finishDeparture(session, character, last);
                        });
        sessions.trackDeparture(player.getUuid(), done);
        var capture = shutdownCaptures.remove(session);
        if (capture != null) capture.complete(done);
        return done;
    }

    private void finishDeparture(Session session, CharacterState character, PlayerControls.Values controls) {
        try {
            flushControls(session, character, controls);
        } catch (IOException failure) {
            System.err.println("退出時の選択スロット・視線の保存結果を確認できませんでした。");
        } finally {
            session.closeLease(api);
        }
    }

    void retryDeparture(UUID player) throws IOException {
        for (var pending : deferred) {
            if (pending.user().equals(player)) retryDeparture(pending, false);
        }
    }

    private void retryDeparture(DeferredDeparture pending, boolean stopping) throws IOException {
        synchronized (pending) {
            if (!deferred.contains(pending)) return;
            var session = pending.session();
            if (session.economyBusy) throw new IOException("決済の確定結果を確認中です");
            session.flushSettings(api);
            var character = pending.character();
            if (session.inventory.dirty() && !session.inventoryOperationPending() && character != null
                    && !character.accountId().equals(api.selectedSettingsAccount(pending.user()))) {
                // 旧選択の受領済み操作は今確定できる。未保存の所持品は元の選択でのみ書く。
                UUID operation = session.inventory.pendingSnapshotId();
                if (operation != null && api.findInventorySnapshot(character.accountId(), operation) != null)
                    inventory.saveOne(session);
                if (session.inventory.dirty()) {
                    session.closeLease(api);
                    if (stopping) throw new IOException("選択外のキャラクターに未確定の所持品があります");
                    return;
                }
            }
            session.updateLease(api, character);
            inventory.flushCharacter(session);
            finishDeparture(session, character, pending.controls());
            deferred.remove(pending);
        }
    }

    void retryDepartures() {
        MinecraftServer.getSchedulerManager().buildTask(() -> deferred.forEach(pending -> {
            if (!pending.retrying().compareAndSet(false, true)) return;
            if (!sessions.submit(pending.session(), () -> {
                try {
                    retryDeparture(pending, false);
                } catch (IOException unavailable) {
                    // 所持品を保持したまま、次の周期または再参加時に再確認する。
                } finally {
                    pending.retrying().set(false);
                }
            })) pending.retrying().set(false);
        })).repeat(net.minestom.server.timer.TaskSchedule.seconds(5)).schedule();
    }

    boolean prepareShutdown() {
        var results = new ArrayList<CompletableFuture<?>>();
        var resume = new ConcurrentHashMap<Player, Session>();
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
                            synchronized (session) {
                                if (!session.transferring) resume.put(player, session);
                                session.pausePlayTime();
                                session.transferring = true;
                                PlayerSettingMenu.collect(player);
                            }
                            capture.complete(sessions.finish(session, () -> {
                                try {
                                    inventory.flush(session);
                                } catch (IOException unavailable) {
                                    throw new CompletionException(unavailable);
                                }
                            }));
                        } catch (RuntimeException error) {
                            capture.completeExceptionally(error);
                        }
                    }
                });
            });
            Collections.addAll(results, sessions.currentDepartures());
        }
        try {
            CompletableFuture.allOf(results.toArray(CompletableFuture[]::new)).join();
            // 退出処理が保存保留を登録し終わってから、未確定分も停止判定に含める。
            results.clear();
            deferred.forEach(pending -> results.add(sessions.finish(pending.session(), () -> {
                try {
                    retryDeparture(pending, true);
                } catch (IOException unavailable) {
                    throw new CompletionException(unavailable);
                }
            })));
            CompletableFuture.allOf(results.toArray(CompletableFuture[]::new)).join();
            return true;
        } catch (CompletionException unavailable) {
            resume.forEach((player, session) -> player.scheduler().scheduleNextTick(() -> {
                if (!sessions.isCurrent(player, session)) return;
                session.transferring = false;
                session.resumePlayTime(session.character);
                if (session.settings != null) PlayerSettingActions.applyLoaded(player, session.settings);
            }));
            sessions.setDraining(false);
            return false;
        }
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

    static PlayerControls.Values captureControls(Player player) {
        var position = player.getPosition();
        return new PlayerControls.Values(player.getHeldSlot(), position.yaw(), position.pitch());
    }

    void flushControls(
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

    void returnToLobby(Player player, PlayerProfiles profiles, Runnable beforeTransfer) {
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
