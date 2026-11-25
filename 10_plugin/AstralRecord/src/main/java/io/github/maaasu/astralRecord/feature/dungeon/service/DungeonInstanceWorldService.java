package io.github.maaasu.astralRecord.feature.dungeon.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.dungeon.generation.DungeonVoidChunkGenerator;
import io.github.maaasu.astralRecord.feature.dungeon.generation.DungeonPlainsBiomeProvider;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonBlockPlan;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonDefinition;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonLandscape;
import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.scheduler.BukkitRunnable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** void ワールドの作成、ブロック反映、アンロード、削除を担当します。 */
public final class DungeonInstanceWorldService {
    private static final int MAX_BLOCK_WRITES_PER_TICK = 8_000;
    private static final int MAX_BLOCK_CHECKS_PER_TICK = 32_000;
    private static final int BLOCK_BATCH_SIZE = 128;
    private static final long BLOCK_BUDGET_NANOS = TimeUnit.MILLISECONDS.toNanos(4);
    private static final long CLEANUP_RETRY_TICKS = 20L;
    private static final String INSTANCE_PREFIX = "dungeon-";

    private final AstralRecord plugin;
    private final WorldService worldService;
    private final Map<UUID, InstanceWorld> trackedInstances = new LinkedHashMap<>();

    public DungeonInstanceWorldService(
            @NotNull AstralRecord plugin,
            @NotNull WorldService worldService
    ) {
        this.plugin = plugin;
        this.worldService = worldService;
    }

    /**
     * メインスレッドで void ワールドを作成し、必要チャンクを準備してからブロックを分割反映します。
     *
     * @param sessionId セッション ID
     * @param definition ダンジョン定義
     * @param worldData DUNGEON World マスタ
     * @param blockPlan ブロック計画
     * @return 完全に生成済みのインスタンスワールド
     */
    public @NotNull CompletableFuture<InstanceWorld> create(
            @NotNull UUID sessionId,
            @NotNull DungeonDefinition definition,
            @NotNull WorldMasterData worldData,
            @NotNull DungeonBlockPlan blockPlan
    ) {
        return create(sessionId, definition, worldData, blockPlan, null);
    }

    /**
     * 一時ワールドを生成し、指定された場合はメインスレッドで分割反映済み件数を記録します。
     *
     * @param sessionId セッション ID
     * @param definition ダンジョン定義
     * @param worldData DUNGEON World マスタ
     * @param blockPlan ブロック計画
     * @param progress この作成だけの件数格納先。不要なら {@code null}
     * @return 完全に生成済みのインスタンスワールド
     */
    @NotNull CompletableFuture<InstanceWorld> create(
            @NotNull UUID sessionId,
            @NotNull DungeonDefinition definition,
            @NotNull WorldMasterData worldData,
            @NotNull DungeonBlockPlan blockPlan,
            @Nullable BlockApplicationProgress progress
    ) {
        requireMainThread();
        CompletableFuture<InstanceWorld> result = new CompletableFuture<>();
        Path root = resolveRoot(worldData.instanceRootPath());
        String folderName = INSTANCE_PREFIX + sanitize(definition.id()) + "-"
                + sessionId.toString().replace("-", "");
        Path target = root.resolve(folderName).normalize();
        if (!target.startsWith(root) || target.equals(root)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Unsafe dungeon instance path"));
        }

        World world = null;
        String worldName = worldCreatorName(target);
        boolean pending = false;
        try {
            Files.createDirectories(root);
            worldService.prepareWorldLoad(worldName, worldData);
            pending = true;
            WorldCreator creator = new WorldCreator(worldName)
                    .generator(new DungeonVoidChunkGenerator())
                    .generateStructures(false);
            if (definition.theme().landscape() == DungeonLandscape.PLAINS) {
                creator.biomeProvider(new DungeonPlainsBiomeProvider());
            }
            world = Bukkit.createWorld(creator);
            if (world == null) {
                throw new IllegalStateException("Bukkit could not create dungeon world: " + worldName);
            }
            worldService.registerRuntimeWorld(world, worldData);
            worldService.applyRpgGameRules(world);
            world.setAutoSave(false);
            world.setSpawnLocation(
                    blockPlan.playerSpawn().x(),
                    blockPlan.playerSpawn().y(),
                    blockPlan.playerSpawn().z()
            );
            trackedInstances.put(world.getUID(), new InstanceWorld(world, target, Set.of()));
        } catch (Throwable failure) {
            if (world != null) {
                worldService.unregisterRuntimeWorld(world);
                Bukkit.unloadWorld(world, false);
            }
            deleteDirectoryQuietly(target);
            result.completeExceptionally(failure);
            return result;
        } finally {
            if (pending) {
                worldService.cancelWorldLoad(worldName, worldData);
            }
        }

        World createdWorld = world;
        Set<ChunkCoordinate> chunks = requiredChunks(blockPlan);
        List<CompletableFuture<Chunk>> chunkFutures = chunks.stream()
                .map(chunk -> createdWorld.getChunkAtAsync(chunk.x(), chunk.z(), true))
                .toList();
        CompletableFuture.allOf(chunkFutures.toArray(CompletableFuture[]::new))
                .whenComplete((ignored, chunkFailure) -> runMain(() -> {
                    if (chunkFailure != null) {
                        failCreation(createdWorld, target, chunkFailure, result);
                        return;
                    }
                    for (CompletableFuture<Chunk> future : chunkFutures) {
                        future.join().addPluginChunkTicket(plugin);
                    }
                    applyBlocks(createdWorld, target, chunks, blockPlan, result, progress);
                }));
        return result;
    }

    /**
     * 既存のバッチ境界で反映件数を更新し、完了した一時ワールドを返します。
     *
     * @param world 候補チャンクを準備済みのワールド
     * @param target ワールドフォルダ
     * @param chunks 作成中に確保したチャンク
     * @param blockPlan 反映するブロック計画
     * @param result ワールド作成結果
     * @param progress 反映件数の格納先。不要なら {@code null}
     */
    private void applyBlocks(
            @NotNull World world,
            @NotNull Path target,
            @NotNull Set<ChunkCoordinate> chunks,
            @NotNull DungeonBlockPlan blockPlan,
            @NotNull CompletableFuture<InstanceWorld> result,
            @Nullable BlockApplicationProgress progress
    ) {
        List<DungeonBlockPlan.Placement> placements = blockPlan.placements();
        int totalPlacements = placements.size();
        if (progress != null) {
            progress.totalPlacements = totalPlacements;
        }
        new BukkitRunnable() {
            private int index;

            @Override
            public void run() {
                try {
                    long startedAt = System.nanoTime();
                    int checkLimit = index + Math.min(totalPlacements - index, MAX_BLOCK_CHECKS_PER_TICK);
                    int writes = 0;
                    while (index < checkLimit && writes < MAX_BLOCK_WRITES_PER_TICK) {
                        int batchEnd = index + Math.min(checkLimit - index, BLOCK_BATCH_SIZE);
                        do {
                            if (apply(world, placements.get(index))) {
                                writes++;
                            }
                            index++;
                        } while (index < batchEnd && writes < MAX_BLOCK_WRITES_PER_TICK);
                        if (System.nanoTime() - startedAt >= BLOCK_BUDGET_NANOS) {
                            break;
                        }
                    }
                    if (progress != null) {
                        progress.appliedPlacements = index;
                    }
                    if (index >= totalPlacements) {
                        cancel();
                        InstanceWorld completed = new InstanceWorld(world, target, chunks);
                        trackedInstances.put(world.getUID(), completed);
                        result.complete(completed);
                    }
                } catch (Throwable failure) {
                    cancel();
                    failCreation(world, target, failure, result);
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** メインスレッド内で共有する、1インスタンス分のブロック確認・反映件数です。 */
    static final class BlockApplicationProgress {
        private int totalPlacements;
        private int appliedPlacements;

        /** @return 反映する総件数。チャンク準備中は0 */
        int totalPlacements() {
            return totalPlacements;
        }

        /** @return バッチ境界までに処理した件数。通常の空気がすでにあって更新を省いた場合も含む */
        int appliedPlacements() {
            return appliedPlacements;
        }
    }

    /**
     * 確定済みの配置を物理更新なしで反映し、装飾用の葉は自然消滅しない状態にします。
     *
     * @param world メインスレッドで操作する生成先ワールド
     * @param placement 反映するブロックと階段の向き
     * @return Bukkit へ書き込みを発行した場合は true
     * @throws IllegalArgumentException 階段設定の Material が階段ではない場合
     */
    private boolean apply(@NotNull World world, @NotNull DungeonBlockPlan.Placement placement) {
        DungeonBlockPlan.Position position = placement.position();
        Material material = placement.material();
        Block block = world.getBlockAt(position.x(), position.y(), position.z());
        if (placement.stair() == null) {
            if (material == Material.AIR) {
                // 既存の非空気や別種の空気は、計画どおり通常の空気に置き換える。
                if (block.getType() == Material.AIR) {
                    return false;
                }
                block.setType(Material.AIR, false);
            } else if (Tag.LEAVES.isTagged(material)) {
                Leaves leaves = (Leaves) material.createBlockData();
                leaves.setPersistent(true);
                block.setBlockData(leaves, false);
            } else {
                block.setType(material, false);
            }
            return true;
        }
        BlockData blockData = material.createBlockData();
        if (!(blockData instanceof Stairs stairs)) {
            throw new IllegalArgumentException("Configured pillar stair is not stairs: " + material);
        }
        stairs.setFacing(BlockFace.valueOf(placement.stair().facing().name()));
        stairs.setHalf(placement.stair().topHalf() ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
        block.setBlockData(stairs, false);
        return true;
    }

    private void failCreation(
            @NotNull World world,
            @NotNull Path target,
            @NotNull Throwable failure,
            @NotNull CompletableFuture<InstanceWorld> result
    ) {
        releaseTickets(world);
        if (Bukkit.unloadWorld(world, false)) {
            worldService.unregisterRuntimeWorld(world);
            trackedInstances.remove(world.getUID());
            runAsync(() -> deleteDirectoryQuietly(target));
        } else {
            Logger.log(LogId.E_7003, world.getName(), target.toString());
            scheduleDestroyRetry(new InstanceWorld(world, target, Set.of()));
        }
        result.completeExceptionally(failure);
    }

    /**
     * プレイヤー退避後のワールドをアンロードし、フォルダを非同期削除します。
     *
     * @param instance 破棄対象
     * @return 削除結果
     */
    public @NotNull CompletableFuture<Boolean> destroyAsync(@NotNull InstanceWorld instance) {
        requireMainThread();
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        attemptDestroy(instance, result);
        return result;
    }

    private void attemptDestroy(
            @NotNull InstanceWorld instance,
            @NotNull CompletableFuture<Boolean> result
    ) {
        if (result.isDone()) return;
        World loaded = Bukkit.getWorld(instance.world().getUID());
        if (loaded != null) {
            releaseTickets(loaded);
            if (!Bukkit.unloadWorld(loaded, false)) {
                Logger.log(LogId.E_7003, instance.world().getName(), instance.folder().toString());
                scheduleDestroyRetry(instance, result);
                return;
            }
        }
        worldService.unregisterRuntimeWorld(instance.world());
        trackedInstances.remove(instance.world().getUID());
        runAsync(() -> {
            try {
                deleteDirectory(instance.folder());
                result.complete(true);
            } catch (IOException ex) {
                Logger.log(LogId.E_7002, ex, instance.folder().toString());
                scheduleDestroyRetry(instance, result);
            }
        });
    }

    /** プラグイン停止時にスケジューラを使わずワールドとフォルダを回収します。 */
    public void destroyNow(@NotNull InstanceWorld instance) {
        requireMainThread();
        releaseTickets(instance.world());
        World loaded = Bukkit.getWorld(instance.world().getUID());
        if (loaded != null && !Bukkit.unloadWorld(loaded, false)) {
            Logger.log(LogId.E_7003, instance.world().getName(), instance.folder().toString());
            return;
        }
        worldService.unregisterRuntimeWorld(instance.world());
        trackedInstances.remove(instance.world().getUID());
        deleteDirectoryQuietly(instance.folder());
    }

    /** 作成開始済みで、まだ回収されていないインスタンス一覧を返します。 */
    public @NotNull List<InstanceWorld> activeInstances() {
        requireMainThread();
        return List.copyOf(trackedInstances.values());
    }

    /** Plugin 停止時に、セッション状態から切り離された準備中・終了中ワールドも回収します。 */
    public void destroyAllNow() {
        requireMainThread();
        for (InstanceWorld instance : List.copyOf(trackedInstances.values())) {
            destroyNow(instance);
        }
    }

    private void scheduleDestroyRetry(@NotNull InstanceWorld instance) {
        if (!plugin.isEnabled()) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (trackedInstances.containsKey(instance.world().getUID())) {
                destroyAsync(instance);
            }
        }, CLEANUP_RETRY_TICKS);
    }

    private void scheduleDestroyRetry(
            @NotNull InstanceWorld instance,
            @NotNull CompletableFuture<Boolean> result
    ) {
        if (!plugin.isEnabled()) {
            result.complete(false);
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> attemptDestroy(instance, result), CLEANUP_RETRY_TICKS);
    }

    /**
     * 起動時に、定義された instanceRootPath 直下の本機能生成フォルダだけを回収します。
     *
     * @param worldDefinitions 使用中の DUNGEON World マスタ
     */
    public void cleanupStaleInstances(@NotNull Collection<WorldMasterData> worldDefinitions) {
        requireMainThread();
        Set<Path> stale = new LinkedHashSet<>();
        for (WorldMasterData worldData : worldDefinitions) {
            Path root = resolveRoot(worldData.instanceRootPath());
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> stream = Files.list(root)) {
                stream.filter(Files::isDirectory)
                        .filter(path -> path.getFileName().toString().startsWith(INSTANCE_PREFIX))
                        .forEach(stale::add);
            } catch (IOException ex) {
                Logger.log(LogId.E_7002, ex, root.toString());
            }
        }
        if (stale.isEmpty()) {
            return;
        }
        runAsync(() -> stale.forEach(this::deleteDirectoryQuietly));
    }

    /** 配置列から必要チャンクを列挙し、連続した同一チャンクの座標生成を省きます。 */
    private @NotNull Set<ChunkCoordinate> requiredChunks(@NotNull DungeonBlockPlan plan) {
        Set<ChunkCoordinate> chunks = new LinkedHashSet<>();
        ChunkCoordinate previous = null;
        for (DungeonBlockPlan.Placement placement : plan.placements()) {
            int chunkX = placement.position().x() >> 4;
            int chunkZ = placement.position().z() >> 4;
            if (previous == null || previous.x() != chunkX || previous.z() != chunkZ) {
                previous = new ChunkCoordinate(chunkX, chunkZ);
                chunks.add(previous);
            }
        }
        return Set.copyOf(chunks);
    }

    private void releaseTickets(@NotNull World world) {
        for (Chunk chunk : world.getLoadedChunks()) {
            chunk.removePluginChunkTicket(plugin);
        }
    }

    private @NotNull Path resolveRoot(@NotNull String rawPath) {
        Path configured = Path.of(rawPath);
        Path root = configured.isAbsolute()
                ? configured
                : Bukkit.getWorldContainer().toPath().resolve(configured);
        return root.toAbsolutePath().normalize();
    }

    private @NotNull String worldCreatorName(@NotNull Path folder) {
        Path container = Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
        Path absolute = folder.toAbsolutePath().normalize();
        return absolute.startsWith(container)
                ? container.relativize(absolute).toString().replace('\\', '/')
                : absolute.toString();
    }

    private @NotNull String sanitize(@NotNull String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
    }

    private void deleteDirectoryQuietly(@NotNull Path directory) {
        try {
            deleteDirectory(directory);
        } catch (IOException ex) {
            Logger.log(LogId.E_7002, ex, directory.toString());
        }
    }

    private void deleteDirectory(@NotNull Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(directory)) {
            for (Path path : stream.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private void runMain(@NotNull Runnable action) {
        if (!plugin.isEnabled()) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, action);
    }

    private void runAsync(@NotNull Runnable action) {
        if (!plugin.isEnabled()) {
            action.run();
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, action);
    }

    private void requireMainThread() {
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("Dungeon world mutation must run on the main thread");
        }
    }

    /** ロード済み一時ワールドと、その回収情報です。 */
    public record InstanceWorld(
            @NotNull World world,
            @NotNull Path folder,
            @NotNull Set<ChunkCoordinate> chunks
    ) {
        public InstanceWorld {
            chunks = Set.copyOf(chunks);
        }
    }

    /** チャンク座標です。 */
    public record ChunkCoordinate(int x, int z) {
    }
}
