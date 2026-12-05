package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryMemory;
import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;

/** 接続ごとに処理の順序を保ち、切断した接続へ非同期結果を配信しない。 */
final class PlayerSessions {
    private static final int ADMIN_ACCOUNT_MODE = 2;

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
        volatile String language = "ja";
        volatile ItemPetGrants.Operation pendingPetGrant;
        volatile CharacterState character;
        volatile QuestActions.Tracking questTracking;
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
        final AtomicBoolean waitingForPack = new AtomicBoolean();
        volatile boolean guiPackReady;
        private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);
        private int queued;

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
                                    action.run();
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
                                cleanup.run();
                                return null;
                            },
                            executor);
            return tail;
        }

        boolean updateLease(AstralApi api, CharacterState next) {
            if (leaseId != null
                    && (next == null
                            || !next.gameplay()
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
                return lease != null;
            } catch (Exception unavailable) {
                return false;
            }
        }

        void closeLease(AstralApi api) {
            if (leaseId == null) return;
            try {
                api.closeCharacterRuntime(leaseAccount, leaseId);
            } catch (Exception unavailable) {
                System.err.println("キャラクター保存セッションの終了応答を確認できませんでした。");
            } finally {
                leaseAccount = null;
                leaseId = null;
            }
        }
    }

    private final ExecutorService requests = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentHashMap<Player, Session> connections = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, CompletableFuture<Void>> departures =
            new ConcurrentHashMap<>();
    private boolean draining;

    synchronized Session begin(Player player) {
        if (draining) return null;
        Session session = new Session();
        connections.put(player, session);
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

    void forEach(BiConsumer<Player, Session> visit) {
        connections.forEach(visit);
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

    synchronized void setDraining(boolean draining) {
        this.draining = draining;
    }

    CompletableFuture<?>[] currentDepartures() {
        return departures.values().toArray(CompletableFuture[]::new);
    }

    void shutdown(Function<Player, CompletableFuture<Void>> disconnect) {
        CompletableFuture.allOf(
                        connections.keySet().stream()
                                .map(disconnect)
                                .toArray(CompletableFuture[]::new))
                .join();
        requests.shutdown();
        try {
            if (!requests.awaitTermination(40, TimeUnit.SECONDS)) requests.shutdownNow();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            requests.shutdownNow();
        }
    }
}
