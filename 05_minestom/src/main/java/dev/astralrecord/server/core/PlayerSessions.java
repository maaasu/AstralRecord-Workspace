package dev.astralrecord.server.core;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.account.history.PlayerActivityEvents;
import dev.astralrecord.server.feature.inventory.persistence.InventoryMemory;
import dev.astralrecord.server.feature.player.PlayerPlayTimeService;
import dev.astralrecord.server.feature.account.login.LoginPresentation;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.text.MessageCatalog;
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
import dev.astralrecord.server.feature.challenge.DropReservations;
import dev.astralrecord.server.feature.combat.AttackActions;
import dev.astralrecord.server.feature.inventory.ExternalInventoryActions;
import dev.astralrecord.server.feature.inventory.ItemPetGrants;
import dev.astralrecord.server.feature.quest.QuestActions;

/** 接続ごとに処理の順序を保ち、切断した接続へ非同期結果を配信しない。 */
public final class PlayerSessions {
    private static final int ADMIN_ACCOUNT_MODE = 2;

    public final PlayerActivityEvents activity = new PlayerActivityEvents(player -> {
        var session = get(player);
        return session == null ? null : session.character;
    });

    public static void withPlayTime(PlayerPlayTimeService service, Consumer<PlayerPlayTimeService> action) {
        if (service == null) return;
        try {
            action.accept(service);
        } catch (RuntimeException failure) {
            System.getLogger(PlayerSessions.class.getName()).log(System.Logger.Level.WARNING,
                    "プレイ時間の記録に失敗しました", failure);
        }
    }

    public void startPlayTime() {
        withPlayTime(playTime, PlayerPlayTimeService::start);
    }

    public void stopPlayTime() {
        withPlayTime(playTime, PlayerPlayTimeService::stop);
    }

    public boolean worldManagementReady(Player player) {
        return worldManagementReady(get(player));
    }

    public boolean adminCharacter(Player player) {
        Session session = get(player);
        CharacterState character = session == null ? null : session.character;
        return character != null && worldManagementReady(session) && character.mode() == ADMIN_ACCOUNT_MODE;
    }

    private static boolean worldManagementReady(Session session) {
        return session != null && session.character != null && !session.joining
                && !session.reloading && !session.transferring;
    }

    public static final class Session {
        public final DropReservations dropReservations = new DropReservations();
        private final UUID connectionIdentity = UUID.randomUUID();
        private final AtomicLong lastConnectionWarning = new AtomicLong();
        public UUID connectionIdentity() { return connectionIdentity; }

        public UUID userId;
        public volatile boolean departed;
        private PlayerPlayTimeService playTime;

        public synchronized void pausePlayTime() {
            withPlayTime(playTime, service -> service.pause(leaseAccount, leaseId));
        }

        public synchronized void resumePlayTime(CharacterState state) {
            if (state != null && !transferring) withPlayTime(playTime, service -> service.resume(state, leaseId));
        }

        public void finishPlayTime() {
            withPlayTime(playTime, service -> service.finish(leaseAccount, leaseId));
        }

        public volatile String language = "ja";
        public String pendingLanguage;
        public volatile PlayerSettings settings;
        public Runnable onSettingsRebased = () -> {};
        public final AtomicBoolean settingsMaintenance = new AtomicBoolean();

        // REST は接続キューで直列化する。tick からの編集は通信中も追記できる。
        public boolean flushSettings(AstralApi api) throws IOException {
            try {
                if (settings == null) {
                    synchronized (this) {
                        if (!transferring || pendingLanguage == null) return true;
                    }
                    settings = api.loadPlayerSettings(userId);
                }
                flushSettings(api, settings);
                return true;
            } catch (IOException unavailable) {
                if (character == null && unavailable instanceof AstralApi.NoSelectedAccount
                        && settings != null && settings.onlyLanguagePending()) return false;
                if (departed && (settings == null || settings.onlyLanguagePending())) return false;
                throw unavailable;
            }
        }

        private void flushSettings(AstralApi api, PlayerSettings model)
                throws IOException {
            synchronized (this) {
                // 読込直後の退出では、tick で反映する前に設定を保存する場合がある。
                if (pendingLanguage != null) {
                    model.edit(java.util.Map.of(PlayerSettingKey.LANGUAGE, pendingLanguage));
                    pendingLanguage = null;
                }
            }
            var owner = character;
            if (!model.pending()) return;
            var user = model.user();
            UUID destination = owner == null ? null : owner.accountId();
            if (destination == null && departed) destination = model.pendingAccount();
            if (destination == null) destination = api.selectedSettingsAccount(user);
            int conflicts = 0;
            PlayerSettings.Snapshot pending;
            while ((pending = model.nextSnapshot(destination, departed)) != null) {
                var account = pending.account();
                var receipt = api.findInventorySnapshot(account, pending.id());
                if (receipt == null) {
                    destination = api.selectedSettingsAccount(user);
                    if (!destination.equals(account)) {
                        if (++conflicts > 2) throw new IOException("設定の保存中にキャラクター選択が変わりました");
                        model.rebase(api.loadPlayerSettings(user), departed);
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
                        receipt = api.savePlayerSettings(user, account, lease, pending.id(), pending.section());
                    } catch (AstralApi.SnapshotConflict conflict) {
                        if (++conflicts > 2) throw conflict;
                        if (!conflict.selectionChanged() && !conflict.authorityLost()
                                && api.hasCharacterRuntime(user, account, lease)) {
                            model.rebase(api.loadPlayerSettings(user), departed);
                            onSettingsRebased.run();
                        }
                        continue;
                    } finally {
                        if (temporaryLease != null) api.closeCharacterRuntime(account, temporaryLease);
                    }
                }
                model.acknowledge(pending, receipt);
            }
        }

        public boolean settingsSaveDue() {
            return character != null && settings != null && settings.pending();
        }
        public volatile ItemPetGrants.Operation pendingPetGrant;
        public volatile CharacterState character;
        public volatile QuestActions.Tracking questTracking;
        public volatile QuestActions.GuideOverlay questGuideOverlay;
        public volatile boolean transferring;
        public volatile boolean joining = true;
        public volatile boolean reloading;
        public volatile boolean economyBusy;
        public boolean adminCommandsVisible;
        public boolean builderCommandsVisible;
        public boolean permissionCommandsVisible;
        public volatile long diagnosticWorldChanges;
        public final InventoryMemory inventory = new InventoryMemory();
        public volatile MasterData.Snapshot inventoryDefinitions;
        public final AttackActions.State attackInput = new AttackActions.State();
        public LoginPresentation.Attempt login;
        public PlayerControls controls;
        public boolean controlsConflict;
        public int observedSlot = -1;
        public long controlsDue;
        public volatile boolean uncertainInventory;
        public volatile ExternalInventoryActions.Pending externalInventory;
        public volatile long characterGeneration;
        public String guideMainHand;
        // 権限を更新するのは接続キューで、所持品を操作するときはサーバーtickから参照する。
        public volatile UUID leaseAccount;
        public volatile UUID leaseId;
        public volatile UUID packRequestId;
        public final AtomicBoolean waitingForPack = new AtomicBoolean();
        public volatile boolean guiPackReady;
        private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);
        private int queued;
        private CompletableFuture<Void> settingsSave;

        public boolean inventoryOperationPending() {
            return economyBusy || externalInventory != null || pendingPetGrant != null;
        }

        public synchronized boolean submit(ExecutorService executor, Runnable action) {
            if (queued >= 8) return false;
            queued++;
            tail =
                    tail.handleAsync(
                            (ignored, previousError) -> {
                                try {
                                    ApiConnectionStatus.forPlayer(userId, () -> !departed).run(action);
                                } catch (Throwable failure) {
                                    ServerExceptions.report("PlayerSessions#submit", failure);
                                    if (failure instanceof Error error) throw error;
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

        public synchronized CompletableFuture<Void> finish(ExecutorService executor, Runnable cleanup) {
            tail =
                    tail.handleAsync(
                            (ignored, error) -> {
                                ApiConnectionStatus.forPlayer(userId, () -> !departed).run(cleanup);
                                return null;
                            },
                            executor);
            return ServerExceptions.observe("PlayerSessions#finish", tail);
        }

        public boolean updateLease(AstralApi api, CharacterState next) {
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
                System.err.println("保存リースの取得に失敗しました " + next.accountId() + " " + unavailable);
                return false;
            }
        }

        public void closeLease(AstralApi api) {
            if (leaseId == null) return;
            try {
                finishPlayTime();
                api.closeCharacterRuntime(leaseAccount, leaseId);
            } catch (Exception unavailable) {
                ServerExceptions.report("PlayerSessions#closeLease(" + leaseAccount + ")", unavailable);
                System.err.println("キャラクター保存セッションの終了応答を確認できませんでした。");
            } finally {
                leaseAccount = null;
                leaseId = null;
            }
        }
    }

    public PlayerPlayTimeService playTime;
    private final ExecutorService requests = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentHashMap<Player, Session> connections = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, CompletableFuture<Void>> departures =
            new ConcurrentHashMap<>();
    private boolean draining;

    public synchronized Session begin(Player player) {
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

    public Session get(Player player) {
        return connections.get(player);
    }

    public Session gameplay(Player player) {
        var session = get(player);
        var character = session == null ? null : session.character;
        return player.isOnline() && character != null && character.gameplay()
                && !session.joining && !session.reloading && !session.transferring ? session : null;
    }

    public String language(Player player) {
        var session = get(player);
        return session == null ? "ja" : session.language;
    }

    public Session remove(Player player) {
        Session session = connections.remove(player);
        if (session != null) {
            session.departed = true;
            System.out.printf("[退出] %s がサーバーから退出しました。%n", player.getUsername());
        }
        return session;
    }

    public boolean isCurrent(Player player, Session session) {
        return session != null && connections.get(player) == session;
    }

    public boolean submit(Session session, Runnable task) {
        return session.submit(requests, task);
    }

    public CompletableFuture<Void> finish(Session session, Runnable task) {
        return session.finish(requests, task);
    }

    public CompletableFuture<Void> scheduleSettingsSave(Session session, AstralApi api, Runnable failed) {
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

    public void forEach(BiConsumer<Player, Session> visit) {
        connections.forEach(visit);
    }

    public void apiUnavailable(ApiConnectionStatus.Audience target, MessageCatalog messages) {
        if (target.user() == null) {
            forEach((player, session) -> warnConnection(player, session, target, messages));
            return;
        }
        var player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(target.user());
        var session = player == null ? null : get(player);
        if (session != null) warnConnection(player, session, target, messages);
    }

    private void warnConnection(Player player, Session session, ApiConnectionStatus.Audience target, MessageCatalog messages) {
        long previous = session.lastConnectionWarning.get();
        long now = System.nanoTime();
        if (previous != 0 && now - previous < TimeUnit.SECONDS.toNanos(30)) return;
        if (session.lastConnectionWarning.compareAndSet(previous, now))
            onTick(player, session, () -> {
                if (target.current().getAsBoolean()) messages.sendSystem(player, session.language, "api_connection_failed");
            });
    }

    public void onTick(Player player, Session session, Runnable task) {
        MinecraftServer.getSchedulerManager()
                .scheduleNextTick(
                        () -> {
                            if (player.isOnline() && isCurrent(player, session)) task.run();
                        });
    }

    public void awaitPriorDeparture(UUID id) {
        CompletableFuture<Void> prior;
        synchronized (this) {
            prior = departures.get(id);
        }
        if (prior != null) prior.join();
    }

    public void trackDeparture(UUID id, CompletableFuture<Void> done) {
        departures.put(id, done);
        done.whenComplete((ignored, error) -> departures.remove(id, done));
    }

    public synchronized boolean draining() { return draining; }

    public synchronized void setDraining(boolean draining) {
        this.draining = draining;
    }

    public CompletableFuture<?>[] currentDepartures() {
        return departures.values().toArray(CompletableFuture[]::new);
    }

    public void shutdown(Function<Player, CompletableFuture<Void>> disconnect) {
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
