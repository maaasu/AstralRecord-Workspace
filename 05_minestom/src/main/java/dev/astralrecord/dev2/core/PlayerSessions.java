package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.history.PlayerActivityEvents;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryMemory;
import dev.astralrecord.dev2.feature.player.PlayerPlayTimeService;
import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.feature.playersetting.LanguagePreference;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import dev.astralrecord.dev2.shared.gui.ChestGuiTitle;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;

/** 接続ごとに処理の順序を保ち、切断した接続へ非同期結果を配信しない。 */
final class PlayerSessions {
    private static final int ADMIN_ACCOUNT_MODE = 2;
    private static final ScopedValue<Session> REQUEST_SESSION = ScopedValue.newInstance();

    final PlayerActivityEvents activity = new PlayerActivityEvents(player -> {
        var session = get(player);
        return session == null ? null : session.character;
    });

    static void withPlayTime(PlayerPlayTimeService service, Consumer<PlayerPlayTimeService> action) {
        if (service == null) return;
        try {
            action.accept(service);
        } catch (RuntimeException failure) {
            System.getLogger(PlayerSessions.class.getName()).log(System.Logger.Level.WARNING,
                    "プレイ時間の記録に失敗しました", failure);
        }
    }

    void startPlayTime() {
        withPlayTime(playTime, PlayerPlayTimeService::start);
    }

    void stopPlayTime() {
        withPlayTime(playTime, PlayerPlayTimeService::stop);
    }

    boolean worldManagementReady(Player player) {
        return worldManagementReady(get(player));
    }

    boolean adminCharacter(Player player) {
        Session session = get(player);
        CharacterState character = session == null ? null : session.character;
        return character != null && worldManagementReady(session) && character.mode() == ADMIN_ACCOUNT_MODE;
    }

    private static boolean worldManagementReady(Session session) {
        return session != null && session.character != null && !session.joining
                && !session.reloading && !session.transferring;
    }

    static final class Session {
        final DropReservations dropReservations = new DropReservations();
        private final UUID connectionIdentity = UUID.randomUUID();
        private final AtomicLong lastConnectionWarning = new AtomicLong();
        UUID connectionIdentity() { return connectionIdentity; }

        UUID userId;
        volatile boolean departed;
        private PlayerPlayTimeService playTime;

        synchronized void pausePlayTime() {
            withPlayTime(playTime, service -> service.pause(leaseAccount, leaseId));
        }

        synchronized void resumePlayTime(CharacterState state) {
            if (state != null && !transferring) withPlayTime(playTime, service -> service.resume(state, leaseId));
        }

        void finishPlayTime() {
            withPlayTime(playTime, service -> service.finish(leaseAccount, leaseId));
        }

        volatile String language = "ja";
        volatile String localLanguage;
        String pendingLanguage;
        boolean choseLanguage;
        private volatile String languageToConfirm;
        volatile PlayerSettings settings;
        Runnable onSettingsRebased = () -> {};
        final AtomicBoolean settingsMaintenance = new AtomicBoolean();

        // REST は接続キューで直列化する。tick からの編集は通信中も追記できる。
        boolean flushSettings(AstralApi api) throws IOException {
            return flushSettings(api, null);
        }

        /** 言語だけの保留を後で再試行できる場合は false を返す。 */
        boolean flushSettings(AstralApi api, InventoryMemory.BeforeSave beforeSave) throws IOException {
            try {
                confirmLocalLanguage(api);
                if (settings == null) {
                    synchronized (this) {
                        if (!transferring || pendingLanguage == null) return true;
                    }
                    settings = api.loadPlayerSettings(userId);
                }
                flushSettings(api, settings, beforeSave);
                return true;
            } catch (IOException unavailable) {
                if (unavailable instanceof AstralApi.NoSelectedAccount && character == null
                        && settings != null && settings.onlyLanguagePending() && (!departed || !choseLanguage))
                    return false;
                // 退出後に言語だけの旧接続を再送すると、再参加後の選択を上書きしてしまう。
                if (departed && (settings == null || settings.onlyLanguagePending())) {
                    var saved = api.savedLanguagePreference(userId);
                    String language = settings == null ? pendingLanguage : settings.explicit(PlayerSettingKey.LANGUAGE);
                    if (saved != null && saved.pending() && saved.language().equals(language)) return false;
                }
                throw unavailable;
            }
        }

        private void flushSettings(AstralApi api, PlayerSettings model, InventoryMemory.BeforeSave beforeSave)
                throws IOException {
            synchronized (this) {
                // 読込直後の退出では、tick で反映する前に設定を保存する場合がある。
                if (pendingLanguage != null || transferring) {
                    var decision = LanguagePreference.resolve(
                            pendingLanguage, model.explicit(PlayerSettingKey.LANGUAGE),
                            transferring ? localLanguage : null);
                    decision.apply(model);
                    pendingLanguage = null;
                }
            }
            var owner = character;
            if (!model.pending()) return;
            var user = model.user();
            UUID destination = owner == null ? null : owner.accountId();
            if (destination == null && beforeSave != null) destination = model.pendingAccount();
            if (destination == null) destination = api.selectedSettingsAccount(user);
            int conflicts = 0;
            PlayerSettings.Snapshot pending;
            while ((pending = model.nextSnapshot(destination, beforeSave != null)) != null) {
                var account = pending.account();
                var receipt = api.findInventorySnapshot(account, pending.id());
                if (receipt == null) {
                    destination = api.selectedSettingsAccount(user);
                    if (!destination.equals(account)) {
                        if (++conflicts > 2) throw new IOException("設定の保存中にキャラクター選択が変わりました");
                        model.rebase(api.loadPlayerSettings(user), beforeSave != null);
                        onSettingsRebased.run();
                        continue;
                    }
                    UUID temporaryLease = null;
                    UUID lease = leaseId;
                    try {
                        if (!api.hasCharacterRuntime(user, account, lease)) {
                            if (owner != null && account.equals(owner.accountId())) {
                                closeLease(api);
                                lease = api.openSettingsRuntime(user, account);
                                leaseId = lease;
                                leaseAccount = account;
                            } else {
                                // 所持品・操作状態のリースは退出元のキャラクターに残す。
                                temporaryLease = api.openSettingsRuntime(user, account);
                                lease = temporaryLease;
                            }
                        }
                        if (beforeSave != null) beforeSave.record();
                        receipt = api.savePlayerSettings(user, account, lease, pending.id(), pending.section());
                    } catch (AstralApi.SnapshotConflict conflict) {
                        if (++conflicts > 2) throw conflict;
                        if (!conflict.selectionChanged() && !conflict.authorityLost()
                                && api.hasCharacterRuntime(user, account, lease)) {
                            model.rebase(api.loadPlayerSettings(user), beforeSave != null);
                            onSettingsRebased.run();
                        }
                        continue;
                    } finally {
                        if (temporaryLease != null) api.closeCharacterRuntime(account, temporaryLease);
                    }
                }
                model.acknowledge(pending, receipt);
                languageToConfirm = pending.changes().get(PlayerSettingKey.LANGUAGE);
                confirmLocalLanguage(api);
            }
        }

        private void confirmLocalLanguage(AstralApi api) throws IOException {
            if (languageToConfirm == null) return;
            api.acknowledgeLanguage(userId, languageToConfirm);
            languageToConfirm = null;
        }

        boolean settingsSaveDue() {
            return languageToConfirm != null || character != null && settings != null && settings.pending();
        }
        volatile ItemPetGrants.Operation pendingPetGrant;
        volatile CharacterState character;
        volatile QuestActions.Tracking questTracking;
        volatile QuestActions.GuideOverlay questGuideOverlay;
        volatile boolean transferring;
        volatile boolean joining = true;
        volatile boolean reloading;
        volatile boolean economyBusy;
        boolean adminCommandsVisible;
        boolean permissionCommandsVisible;
        volatile long diagnosticWorldChanges;
        final InventoryMemory inventory = new InventoryMemory();
        volatile MasterData.Snapshot inventoryDefinitions;
        final AttackActions.State attackInput = new AttackActions.State();
        LoginPresentation.Attempt login;
        PlayerControls controls;
        boolean controlsConflict;
        int observedSlot = -1;
        long controlsDue;
        volatile boolean uncertainInventory;
        volatile ExternalInventoryActions.Pending externalInventory;
        volatile long characterGeneration;
        String guideMainHand;
        // 権限を更新するのは接続キューで、所持品を操作するときはサーバーtickから参照する。
        volatile UUID leaseAccount;
        volatile UUID leaseId;
        volatile UUID packRequestId;
        final AtomicBoolean waitingForPack = new AtomicBoolean();
        volatile boolean guiPackReady;
        private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);
        private int queued;
        private CompletableFuture<Void> settingsSave;

        boolean inventoryOperationPending() {
            return economyBusy || externalInventory != null || pendingPetGrant != null;
        }

        synchronized boolean submit(ExecutorService executor, Runnable action) {
            if (queued >= 8) return false;
            queued++;
            tail =
                    tail.handleAsync(
                            (ignored, previousError) -> {
                                try {
                                    ScopedValue.where(REQUEST_SESSION, this).run(action);
                                } finally {
                                    synchronized (this) {
                                        queued--;
                                    }
                                }
                                return null;
                            },
                            executor);
            return true;
        }

        synchronized CompletableFuture<Void> finish(ExecutorService executor, Runnable cleanup) {
            tail =
                    tail.handleAsync(
                            (ignored, error) -> {
                                ScopedValue.where(REQUEST_SESSION, this).run(cleanup);
                                return null;
                            },
                            executor);
            return tail;
        }

        boolean updateLease(AstralApi api, CharacterState next) {
            if (reloading || next == null || !next.gameplay()) pausePlayTime();
            if (leaseId != null
                    && (next == null
                            || (!next.gameplay() && next.mode() != 2)
                            || !next.accountId().equals(leaseAccount))) {
                closeLease(api);
            }
            if (next == null || !next.gameplay()) return false;
            if (leaseId != null) {
                if (api.hasCharacterRuntime(next.playerId(), next.accountId(), leaseId))
                    return true;
                closeLease(api);
            }
            try {
                UUID lease = api.openCharacterRuntime(next);
                leaseAccount = next.accountId();
                leaseId = lease;
                synchronized (this) {
                    if (lease != null) withPlayTime(playTime, service -> {
                        service.open(next, lease, false);
                        // 読込中は反映成功を待つ。表示中のキャラクターの保存権限だけを取り直した場合は再開する。
                        var applied = character;
                        if (!reloading && !transferring && applied != null && next.accountId().equals(applied.accountId()))
                            service.resume(applied, lease);
                    });
                }
                return lease != null;
            } catch (Exception unavailable) {
                return false;
            }
        }

        void closeLease(AstralApi api) {
            if (leaseId == null) return;
            try {
                finishPlayTime();
                api.closeCharacterRuntime(leaseAccount, leaseId);
            } catch (Exception unavailable) {
                System.err.println("キャラクター保存セッションの終了応答を確認できませんでした。");
            } finally {
                leaseAccount = null;
                leaseId = null;
            }
        }
    }

    PlayerPlayTimeService playTime;
    private final ExecutorService requests = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentHashMap<Player, Session> connections = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, CompletableFuture<Void>> departures =
            new ConcurrentHashMap<>();
    private boolean draining;

    synchronized Session begin(Player player) {
        if (draining) return null;
        Session session = new Session();
        session.userId = player.getUuid();
        session.playTime = playTime;
        session.guiPackReady = ChestGuiTitle.isApplied(player);
        connections.put(player, session);
        activity.connected(player);
        System.out.printf("[入室] %s がサーバーに参加しました。%n", player.getUsername());
        return session;
    }

    Session get(Player player) {
        return connections.get(player);
    }

    Session gameplay(Player player) {
        var session = get(player);
        var character = session == null ? null : session.character;
        return player.isOnline() && character != null && character.gameplay()
                && !session.joining && !session.reloading && !session.transferring ? session : null;
    }

    String language(Player player) {
        var session = get(player);
        return session == null ? "ja" : session.language;
    }

    Session remove(Player player) {
        Session session = connections.remove(player);
        if (session != null) {
            session.departed = true;
            System.out.printf("[退出] %s がサーバーから退出しました。%n", player.getUsername());
        }
        return session;
    }

    boolean isCurrent(Player player, Session session) {
        return session != null && connections.get(player) == session;
    }

    boolean submit(Session session, Runnable task) {
        return session.submit(requests, task);
    }

    CompletableFuture<Void> finish(Session session, Runnable task) {
        return session.finish(requests, task);
    }

    CompletableFuture<Void> scheduleSettingsSave(Session session, AstralApi api, Runnable failed) {
        synchronized (session) {
            if (session.settingsSave != null) return session.settingsSave;
            session.settingsSave = finish(session, () -> {
                try {
                    while (true) {
                        boolean saved = session.flushSettings(api);
                        synchronized (session) {
                            if (saved && session.settings.pending()) continue;
                            session.settingsSave = null;
                            return;
                        }
                    }
                } catch (IOException | RuntimeException error) {
                    synchronized (session) { session.settingsSave = null; }
                    failed.run();
                    throw new java.util.concurrent.CompletionException(error);
                }
            });
            return session.settingsSave;
        }
    }

    void forEach(BiConsumer<Player, Session> visit) {
        connections.forEach(visit);
    }

    void apiUnavailable(MessageCatalog messages) {
        Session requester = REQUEST_SESSION.orElse(null);
        if (requester != null) {
            var player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(requester.userId);
            if (player != null && isCurrent(player, requester)) warnConnection(player, requester, messages);
        } else {
            // ハートビート・定期保存など接続全体に関わる障害。
            forEach((player, session) -> warnConnection(player, session, messages));
        }
    }

    private void warnConnection(Player player, Session session, MessageCatalog messages) {
        long previous = session.lastConnectionWarning.get();
        long now = System.nanoTime();
        if (previous != 0 && now - previous < TimeUnit.SECONDS.toNanos(30)) return;
        if (session.lastConnectionWarning.compareAndSet(previous, now))
            onTick(player, session, () -> messages.sendSystem(player, session.language, "api_connection_failed"));
    }

    void onTick(Player player, Session session, Runnable task) {
        MinecraftServer.getSchedulerManager()
                .scheduleNextTick(
                        () -> {
                            if (player.isOnline() && isCurrent(player, session)) task.run();
                        });
    }

    void awaitPriorDeparture(UUID id) {
        CompletableFuture<Void> prior;
        synchronized (this) {
            prior = departures.get(id);
        }
        if (prior != null) prior.join();
    }

    void trackDeparture(UUID id, CompletableFuture<Void> done) {
        departures.put(id, done);
        done.whenComplete((ignored, error) -> departures.remove(id, done));
    }

    synchronized boolean draining() { return draining; }

    synchronized void setDraining(boolean draining) {
        this.draining = draining;
    }

    CompletableFuture<?>[] currentDepartures() {
        return departures.values().toArray(CompletableFuture[]::new);
    }

    void shutdown(Function<Player, CompletableFuture<Void>> disconnect) {
        var remaining = new java.util.ArrayList<CompletableFuture<?>>();
        synchronized (this) {
            for (var player : connections.keySet()) remaining.add(disconnect.apply(player));
            java.util.Collections.addAll(remaining, currentDepartures());
        }
        try {
            CompletableFuture.allOf(remaining.toArray(CompletableFuture[]::new)).orTimeout(40, TimeUnit.SECONDS).join();
        } catch (java.util.concurrent.CompletionException unavailable) {
            System.err.println("終了時のプレイヤー保存結果を確認できませんでした " + unavailable);
        }
        requests.shutdown();
        try {
            if (!requests.awaitTermination(40, TimeUnit.SECONDS)) requests.shutdownNow();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            requests.shutdownNow();
        }
    }
}
