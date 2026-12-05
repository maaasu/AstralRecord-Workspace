package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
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
    private final DepartureJournal journal;
    private final Set<DeferredDeparture> deferred = ConcurrentHashMap.newKeySet();
    // sessions のロック内で、停止時の tick 回収と先に発生した切断のどちらかが引き取る。
    private final Map<Session, CompletableFuture<CompletableFuture<Void>>> shutdownCaptures = new HashMap<>();

    private static final class OtherSelection extends IOException {
        OtherSelection() { super("選択外のキャラクターに未確定の退出時保存があります"); }
    }

    private final class DeferredDeparture {
        final UUID id, user;
        final long createdAt;
        final Session session;
        final CharacterState character;
        final PlayerControls.Values controls;
        final AtomicBoolean retrying = new AtomicBoolean();
        DepartureJournal.Entry recorded;

        DeferredDeparture(UUID id, UUID user, long createdAt, Session session, CharacterState character,
                          PlayerControls.Values controls, DepartureJournal.Entry recorded) {
            this.id = id;
            this.user = user;
            this.createdAt = createdAt;
            this.session = session;
            this.character = character;
            this.controls = controls;
            this.recorded = recorded;
            session.inventory.beforeDepartureSave(() -> {
                if (!session.inventoryOperationPending()) requireSelection();
                checkpoint();
            });
        }

        void requireSelection() throws IOException {
            if (character != null && !character.accountId().equals(api.selectedSettingsAccount(user)))
                throw new OtherSelection();
        }

        void checkpoint() throws IOException {
            var batch = session.inventory.departureBatch();
            var settings = session.settings == null ? null
                    : session.settings.departure(character == null ? null : character.accountId());
            var operation = !session.controlsConflict && hasControls(session, character)
                    ? session.controls.departure(controls) : null;
            if (batch == null && settings == null && operation == null) {
                if (recorded != null) {
                    journal.remove(user, id);
                    recorded = null;
                }
                return;
            }
            UUID lease = character != null && character.accountId().equals(session.leaseAccount) ? session.leaseId : null;
            var entry = new DepartureJournal.Entry(user, id, createdAt, DepartureJournal.Character.from(character),
                    lease == null ? null : session.leaseAccount, lease, batch, settings, operation);
            if (entry.equals(recorded)) return;
            journal.write(entry);
            recorded = entry;
        }
    }

    LobbyTransfers(
            AstralApi api,
            PlayerSessions sessions,
            LoginPresentation login,
            InventoryActions inventory, Path root) {
        this.api = api;
        this.sessions = sessions;
        this.login = login;
        this.inventory = inventory;
        this.journal = new DepartureJournal(root);
    }

    void restoreDepartures() {
        journal.restore(entry -> {
            var session = new Session();
            session.userId = entry.user();
            session.departed = true;
            var character = entry.character() == null ? null : entry.character().restore();
            session.character = character;
            session.transferring = true;
            session.leaseAccount = entry.leaseAccount();
            session.leaseId = entry.leaseId();
            if (entry.inventory() != null) {
                if (character == null) throw new IOException("所持品の保留記録にキャラクターがありません");
                session.inventory.restoreDeparture(entry.inventory(), inventory.definitions(session),
                        entry.user(), character.accountId());
            }
            if (entry.settings() != null) session.settings = PlayerSettings.restoreDeparture(entry.user(), entry.settings());
            var controls = entry.controls();
            if (controls != null) {
                if (character == null || !character.gameplay()) throw new IOException("操作状態のキャラクターが不正です");
                session.controls = PlayerControls.restoreDeparture(character.accountId(), controls);
            }
            deferred.add(new DeferredDeparture(entry.id(), entry.user(), entry.createdAt(), session, character,
                    controls == null ? null : controls.latest(), entry));
        });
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
                            var pending = new DeferredDeparture(UUID.randomUUID(), player.getUuid(),
                                    System.currentTimeMillis(), session, character, last, null);
                            try {
                                saveDeparture(pending);
                            } catch (IOException unavailable) {
                                if (session.inventory.questRewardPending() || session.inventory.waystoneUnlockPending()
                                        || session.inventory.skillPending())
                                    System.err.println("退出時の報酬・道標・スキルの特殊バッチはファイルに記録できません "
                                            + pending.user + " " + session.inventory.pendingSnapshotId());
                                deferred.add(pending);
                                System.err.println("退出時の保存を保留しました " + pending.user + " " + unavailable);
                            }
                        });
        sessions.trackDeparture(player.getUuid(), done);
        var capture = shutdownCaptures.remove(session);
        if (capture != null) capture.complete(done);
        return done;
    }

    void retryDeparture(UUID player) throws IOException {
        for (var pending : deferred) {
            if (pending.user.equals(player)) retryDeparture(pending, false);
        }
    }

    private void retryDeparture(DeferredDeparture pending, boolean stopping) throws IOException {
        synchronized (pending) {
            if (!deferred.contains(pending)) return;
            try {
                saveDeparture(pending);
            } catch (OtherSelection | AstralApi.NoSelectedAccount changed) {
                pending.session.closeLease(api);
                if (stopping) throw changed;
                return;
            }
            deferred.remove(pending);
        }
    }

    private void saveDeparture(DeferredDeparture pending) throws IOException {
        var session = pending.session;
        pending.checkpoint();
        if (session.economyBusy) throw new IOException("決済の確定結果を確認中です");
        session.flushSettings(api, pending::checkpoint);
        if (pending.recorded != null && pending.recorded.settings() != null) pending.checkpoint();
        var character = pending.character;
        // 通常バッチは受領照会後の通知で選択を調べる。特殊バッチの再送も退出元に限る。
        if (character != null && !session.inventoryOperationPending() && (session.inventory.questRewardPending()
                || session.inventory.waystoneUnlockPending() || session.inventory.skillPending()
                || session.inventory.needsInventoryRefresh())) {
            var operation = session.inventory.pendingSnapshotId();
            if (operation == null || api.findInventorySnapshot(character.accountId(), operation) == null)
                pending.requireSelection();
        }
        if (session.inventoryOperationPending()) session.updateLease(api, character);
        inventory.flushCharacter(session);
        flushDepartureControls(session, character, pending.controls, pending);
        session.closeLease(api);
        if (pending.recorded != null) journal.remove(pending.user, pending.id);
    }

    void retryDepartures() {
        MinecraftServer.getSchedulerManager().buildTask(() -> deferred.forEach(pending -> {
            if (!pending.retrying.compareAndSet(false, true)) return;
            if (!sessions.submit(pending.session, () -> {
                try {
                    retryDeparture(pending, false);
                } catch (IOException unavailable) {
                    // 所持品を保持したまま、次の周期または再参加時に再確認する。
                } finally {
                    pending.retrying.set(false);
                }
            })) pending.retrying.set(false);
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
            deferred.forEach(pending -> results.add(sessions.finish(pending.session, () -> {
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

    private static boolean hasControls(Session session, CharacterState character) {
        return character != null && character.gameplay() && session.controls != null
                && session.controls.account().equals(character.accountId());
    }

    private void flushDepartureControls(Session session, CharacterState character, PlayerControls.Values values,
                                        DeferredDeparture pending) throws IOException {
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
                pending.requireSelection();
                if (!session.updateLease(api, character)) throw new IOException("操作状態の保存リースがありません");
                pending.checkpoint();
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

    void flushControls(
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
