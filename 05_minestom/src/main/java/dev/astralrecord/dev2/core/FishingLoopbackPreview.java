package dev.astralrecord.dev2.core;

import com.google.gson.Gson;
import dev.astralrecord.dev2.feature.fishing.gui.FishingFeedback;
import dev.astralrecord.dev2.feature.fishing.gui.FishingPresentation;
import dev.astralrecord.dev2.feature.fishing.service.FishingCatchOutbox;
import dev.astralrecord.dev2.feature.fishing.service.FishingFileJournal;
import dev.astralrecord.dev2.feature.fishing.service.FishingGeneration;
import dev.astralrecord.dev2.feature.fishing.service.FishingPlayerContexts;
import dev.astralrecord.dev2.feature.fishing.service.FishingReceipt;
import dev.astralrecord.dev2.feature.fishing.service.FishingRecoveryBatch;
import dev.astralrecord.dev2.feature.fishing.service.FishingSettlement;
import dev.astralrecord.dev2.feature.fishing.service.NativeFishingCombat;
import dev.astralrecord.dev2.feature.inventory.persistence.FishingRewardLane;
import dev.astralrecord.dev2.feature.inventory.persistence.FishingSnapshotFiles;
import dev.astralrecord.dev2.feature.inventory.persistence.FishingSnapshotTransport;
import dev.astralrecord.dev2.feature.world.NpcAttackTargeting;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.random.RandomGenerator;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.TaskSchedule;

/** 共有環境を変更せず実際の起動順と保存処理を検証するための、既定無効のループバック専用経路。 */
final class FishingLoopbackPreview {
    private static final String FLAG = "astralrecord.fishing.loopbackPreview";
    private static final System.Logger LOG = System.getLogger(FishingLoopbackPreview.class.getName());
    private static final Gson JSON = new Gson();

    private FishingLoopbackPreview() {}

    static boolean requested() { return Boolean.getBoolean(FLAG); }

    static boolean allowed(boolean explicit, AstralApi api, String bind) {
        return explicit && api != null && api.usesNumericLoopbackEndpoints()
                && ("127.0.0.1".equals(bind) || "::1".equals(bind) || "[::1]".equals(bind));
    }

    static Predicate<Player> npcPriority(Predicate<Entity> isNpc) {
        return player -> NpcAttackTargeting.find(player,
                player.getPosition().add(0, player.getEyeHeight(), 0), isNpc) != null;
    }

    static FishingPacketGate start(Path root, AstralApi api, MasterData masters, PlayerSessions sessions,
                                   Worlds worlds, InventoryActions inventories, ServerResourcePack pack,
                                   ServerResourcePack.Features packFeatures, String bind, Function<Entity, Player> companionOwner, Predicate<Entity> isNpc) {
        boolean explicit = requested();
        if (!allowed(explicit, api, bind)) {
            if (explicit) LOG.log(System.Logger.Level.WARNING, "釣りの検証起動には隔離されたローカルAPIが必要です");
            return null;
        }

        ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("fishing-preview-io").factory());
        FishingRuntime started = null;
        try {
            var generation = new AtomicReference<>(readGeneration(masters.snapshot(), api));
            Path data = localData(root);
            var outbox = new FishingCatchOutbox(child(data, "accepted"));
            var snapshots = new FishingSnapshotFiles(child(data, "snapshots"));
            var journal = new FishingFileJournal(child(data, "settlements"));
            var transport = new FishingSnapshotTransport(snapshots::read, api);
            var lane = new FishingRewardLane(snapshots, new FishingSettlement(journal, transport));
            var recovery = new FishingRecoveryBatch(journal, transport);
            var events = MinecraftServer.getGlobalEventHandler();
            var bedrock = FishingBedrockReadiness.install(events);
            var visuals = new FishingPresentation(viewer -> pack.fishingCapabilities(viewer, packFeatures, bedrock),
                    (viewer, owner) -> viewer == owner || owner.getViewers().contains(viewer),
                    failure -> MinecraftServer.getExceptionManager().handleException(failure));
            var feedback = new FishingFeedback(root, sessions::language, visuals);
            var source = new FishingSessionView(sessions::get, worlds::worldId, generation::get);
            var contexts = new FishingPlayerContexts(player -> {
                var candidate = source.apply(player);
                return candidate != null && !recovery.pendingFor(candidate.character().accountId()) ? candidate : null;
            }, () -> java.util.concurrent.ThreadLocalRandom.current().nextDouble());

            var binding = new FishingInventoryBinding(inventories.external, lane, outbox,
                    (player, session, proof, result) -> {
                        BooleanSupplier current = () -> sameCatchConnection(session, proof);
                        if (!result.isDone()) {
                            var pending = pendingNotice(result, current, () -> feedback.pending(player));
                            MinecraftServer.getSchedulerManager().buildTask(() -> sessions.onTick(player, session, pending))
                                    .delay(TaskSchedule.seconds(3)).schedule();
                        }
                        result.whenComplete((receipt, failure) -> sessions.onTick(player, session, () -> {
                            if (!current.getAsBoolean()) return;
                            if (failure != null || receipt == null || !receipt.has("fishingReceipt")) {
                                feedback.rejected(player);
                                return;
                            }
                            var decoded = JSON.fromJson(receipt.get("fishingReceipt"), FishingReceipt.class);
                            if (decoded != null && proof.operation().equals(decoded.operation())) feedback.saved(player, decoded);
                        }));
                    });
            var awards = new FishingRewardQueue(sessions, outbox, worker, binding);
            var runtime = new FishingRuntime(events, contexts, new NativeFishingCombat(companionOwner), awards,
                    (player, failure) -> LOG.log(System.Logger.Level.WARNING, "釣果を所持品キューに渡せませんでした"),
                    feedback, npcPriority(isNpc), RandomGenerator.getDefault());
            started = runtime;
            var scheduler = MinecraftServer.getSchedulerManager();
            var busy = new AtomicBoolean();
            var task = scheduler.scheduleTask(() -> {
                if (!busy.compareAndSet(false, true)) return;
                try {
                    worker.execute(() -> {
                        try {
                            var current = masters.snapshot();
                            if (!current.revision().equals(generation.get().revision()))
                                generation.set(readGeneration(current, api));
                            for (var result : recovery.check(8).confirmed()) outbox.releaseAfterConfirmation(result);
                        } catch (IOException | RuntimeException failure) {
                            LOG.log(System.Logger.Level.WARNING, "釣りの検証データを更新できませんでした");
                        } finally { busy.set(false); }
                    });
                } catch (RejectedExecutionException closed) { busy.set(false); }
            }, TaskSchedule.tick(100), TaskSchedule.tick(100));
            scheduler.buildShutdownTask(() -> {
                task.cancel();
                try { runtime.close(); }
                finally {
                    worker.shutdown();
                    try { if (!worker.awaitTermination(8, TimeUnit.SECONDS)) worker.shutdownNow(); }
                    catch (InterruptedException interrupted) {
                        worker.shutdownNow();
                        Thread.currentThread().interrupt();
                    }
                }
            });
            LOG.log(System.Logger.Level.INFO, "釣りの隔離プレビューを開始しました");
            return runtime.packets();
        } catch (IOException | RuntimeException invalid) {
            if (started != null) {
                try { started.close(); }
                catch (RuntimeException cleanup) { invalid.addSuppressed(cleanup); }
            }
            worker.shutdownNow();
            LOG.log(System.Logger.Level.WARNING, "釣りの検証条件を満たさないため無効のまま起動します");
            return null;
        }
    }

    private static boolean sameCatchConnection(PlayerSessions.Session session, FishingCatchOutbox.CatchProof proof) {
        var selected = session.character;
        return selected != null && selected.accountId().equals(proof.identity().character())
                && session.connectionIdentity().equals(proof.identity().connection());
    }

    /** 釣果の再照会・再送ではなく、未確定であることを本人へ一度だけ知らせる。 */
    static Runnable pendingNotice(CompletableFuture<?> result, BooleanSupplier current, Runnable show) {
        var sent = new AtomicBoolean();
        return () -> {
            if (!result.isDone() && current.getAsBoolean() && sent.compareAndSet(false, true)) show.run();
        };
    }

    private static FishingGeneration readGeneration(MasterData.Snapshot snapshot, AstralApi api) throws IOException {
        return FishingGeneration.read(api::readMaster, new FishingGeneration.RewardItems(snapshot.revision(), snapshot::item));
    }

    private static Path localData(Path root) throws IOException {
        Path trusted = root.toRealPath();
        return child(child(trusted, "data"), "fishing-preview");
    }

    private static Path child(Path parent, String name) throws IOException {
        Path selected = parent.resolve(name);
        Files.createDirectories(selected);
        Path actual = selected.toRealPath();
        if (!actual.getParent().equals(parent)) throw new IOException("Unexpected fishing preview directory");
        return actual;
    }
}
