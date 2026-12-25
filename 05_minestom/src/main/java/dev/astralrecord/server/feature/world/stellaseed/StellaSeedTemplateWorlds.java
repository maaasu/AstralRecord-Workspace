package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.AnvilCompatibility;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.feature.world.admin.WorldDefinition;
import dev.astralrecord.server.feature.world.buildticket.BuildDecorationEntities;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventFilter;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.instance.AddEntityToInstanceEvent;
import net.minestom.server.event.instance.InstanceChunkLoadEvent;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.event.trait.InstanceEvent;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.Section;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import net.minestom.server.world.DimensionType;

/**
 * 常設フォルダ {@code worlds/stella_seed/<areaId>} のステラシード挑戦テンプレートワールドを
 * {@link Worlds} へ登録し、{@code /world}・{@code /wtp}・建築チケットからの移動・編集を可能にする。
 *
 * <p>起動時のスポーン座標プローブチャンクは未登録状態で走査後ただちにアンロードし、
 * 無人時は常駐ロード済みチャンク数を {@code 0} に保つことで {@code DynamicChunk.tick} 負荷と
 * メモリ消費をゼロに抑える。一時的な訪問・編集後も一定時間の無活動後に保存・アンロードして {@code 0} に戻す。
 */
public final class StellaSeedTemplateWorlds {
    private static final System.Logger LOGGER = System.getLogger(StellaSeedTemplateWorlds.class.getName());
    private static final Pos DEFAULT_FALLBACK_SPAWN = new Pos(0.5, 64.0, 0.5, 0f, 0f);
    private static final long IDLE_EVICT_NANOS = TimeUnit.SECONDS.toNanos(90);
    private static final int IDLE_SWEEP_INTERVAL_SECONDS = 30;

    private final Worlds worlds;
    private final Set<StellaSeedArea> mountedAreas = ConcurrentHashMap.newKeySet();
    private final Map<String, StellaSeedArea> areaByWorldId = new ConcurrentHashMap<>();
    private final Set<StellaSeedArea> dirtyAreas = ConcurrentHashMap.newKeySet();
    private final Map<StellaSeedArea, AtomicLong> lastActivityNanos = new ConcurrentHashMap<>();
    private final Map<StellaSeedArea, Object> areaSaveLocks;
    private final Map<StellaSeedArea, CompletableFuture<Void>> inFlightSaves = new ConcurrentHashMap<>();
    private final AtomicBoolean idleSweeperStarted = new AtomicBoolean();
    private volatile Task idleSweepTask;
    private volatile boolean shuttingDown;
    private volatile List<WorldDefinition> definitionsSnapshot = List.of();

    public StellaSeedTemplateWorlds(Worlds worlds) {
        this.worlds = Objects.requireNonNull(worlds);
        EnumMap<StellaSeedArea, Object> locks = new EnumMap<>(StellaSeedArea.class);
        for (StellaSeedArea area : StellaSeedArea.values()) {
            locks.put(area, new Object());
        }
        this.areaSaveLocks = locks;
    }

    /** {@code worlds/stella_seed/<areaId>} に配置済みのテンプレートワールドをすべて登録する（無人チャンク 0 件）。 */
    public void loadAllFromDisk() {
        List<WorldDefinition> loaded = new ArrayList<>();
        for (StellaSeedArea area : StellaSeedArea.values()) {
            Path dir = StellaSeedMapTemplates.worldDir(worlds.worldsRoot(), area);
            if (!StellaSeedMapTemplates.isValidAnvilWorld(dir)) continue;
            String id = StellaSeedMapTemplates.worldId(area);
            if (worlds.contains(id)) continue;
            try {
                WorldDefinition definition = mountArea(area, dir, id);
                loaded.add(definition);
                mountedAreas.add(area);
                areaByWorldId.put(id, area);
                LOGGER.log(System.Logger.Level.INFO,
                        "ステラシード常設テンプレートを登録しました（常駐チャンク "
                                + countLoadedChunks(id) + " 件）: " + id + " (" + area.displayName() + ")");
            } catch (IOException | RuntimeException ex) {
                ServerExceptions.report("StellaSeedTemplateWorlds#loadAllFromDisk:" + id, ex);
            }
        }
        definitionsSnapshot = List.copyOf(loaded);
        if (!mountedAreas.isEmpty()) {
            ensureIdleSweeperStarted();
        }
    }

    public List<WorldDefinition> definitions() {
        return definitionsSnapshot;
    }

    /** 建築チケット自動反映など、ブロック変更イベントを経由しない更新後に dirty を記録する。 */
    public void markDirtyByWorldId(String worldId) {
        if (worldId == null || worldId.isBlank()) return;
        String resolved = worlds.resolve(worldId);
        String key = (resolved != null ? resolved : worldId.strip()).toLowerCase(Locale.ROOT);
        StellaSeedArea area = areaByWorldId.get(key);
        if (area != null) {
            touchActivity(area);
            dirtyAreas.add(area);
        }
    }

    /**
     * 挑戦マップ抽出の直前に呼び出し、マウント中のテンプレートワールドで編集・滞在中なら
     * 最新チャンクをディスクへ書き出してからコピーさせる。
     * 保存完了を確認できない場合は dirty を復元して例外を送出し、書込途中の不完全コピーを防ぐ。
     */
    public void flushAreaToDisk(StellaSeedArea area) throws IOException {
        if (area == null || !mountedAreas.contains(area)) return;
        String id = StellaSeedMapTemplates.worldId(area);
        InstanceContainer inst = worlds.findInstance(id);
        if (inst == null) return;

        CompletableFuture<Void> toAwait;
        synchronized (areaSaveLocks.get(area)) {
            boolean wasDirty = dirtyAreas.remove(area);
            boolean hasPlayers = !inst.getPlayers().isEmpty();
            CompletableFuture<Void> existing = inFlightSaves.get(area);
            if (!wasDirty && !hasPlayers) {
                if (existing == null) return;
                toAwait = existing;
            } else if (inst.getChunks().isEmpty()) {
                toAwait = existing;
            } else {
                toAwait = enqueueSaveLocked(area, inst, "StellaSeedTemplateWorlds#flushAreaToDisk:" + id);
            }
        }
        if (toAwait == null) return;
        try {
            toAwait.orTimeout(10, TimeUnit.SECONDS).join();
        } catch (RuntimeException failure) {
            dirtyAreas.add(area);
            ServerExceptions.report("StellaSeedTemplateWorlds#flushAreaToDisk:" + id, failure);
            throw new IOException("テンプレートワールドの保存待機に失敗しました: " + id, failure);
        }
    }

    private CompletableFuture<Void> enqueueSaveLocked(
            StellaSeedArea area, InstanceContainer inst, String observeTag) {
        CompletableFuture<Void> previous = inFlightSaves.get(area);
        CompletableFuture<Void> next = previous == null
                ? inst.saveChunksToStorage().orTimeout(10, TimeUnit.SECONDS)
                : previous.handle((unused, ignoredError) -> null)
                        .thenCompose(ignored -> inst.saveChunksToStorage().orTimeout(10, TimeUnit.SECONDS));
        ServerExceptions.observe(observeTag, next);
        inFlightSaves.put(area, next);
        next.whenComplete((unused, failure) -> {
            synchronized (areaSaveLocks.get(area)) {
                if (failure != null) {
                    dirtyAreas.add(area);
                }
                inFlightSaves.remove(area, next);
            }
        });
        return next;
    }

    private WorldDefinition mountArea(StellaSeedArea area, Path dir, String id) throws IOException {
        Path regionDir = StellaSeedMapTemplates.resolveRegionDir(dir);
        if (regionDir != null) {
            int converted = AnvilCompatibility.prepare(regionDir);
            if (converted > 0) {
                LOGGER.log(System.Logger.Level.INFO, id + ": 地形 " + converted + " チャンクを zlib に変換しました。");
            }
        }
        AnvilLoader loader = Worlds.anvilLoader(dir);
        // 初期スポーン座標のプローブ中は未登録のまま扱い、プローブ用チャンクをすべて解放してから登録する。
        InstanceContainer instance = new InstanceContainer(UUID.randomUUID(), DimensionType.OVERWORLD, loader);
        instance.setChunkSupplier(LightingChunk::new);
        if (!instance.getCachedDimensionType().hasFixedTime() && instance.defaultClock() != null) {
            instance.setTime(6000L);
            instance.defaultClock().pause();
            instance.refreshTime();
        }

        Pos spawn = resolveEditorSpawnAndUnload(instance);
        lastActivityNanos.put(area, new AtomicLong(System.nanoTime()));
        MinecraftServer.getInstanceManager().registerInstance(instance);
        try {
            BuildDecorationEntities.loadWorldDecorations(dir, instance);

            EventNode<InstanceEvent> editWatcher = EventNode.type("stella-template-dirty-" + area.id(), EventFilter.INSTANCE);
            editWatcher.setPriority(Integer.MAX_VALUE);
            editWatcher.addListener(PlayerBlockPlaceEvent.class, event -> {
                if (!event.isCancelled()) {
                    touchActivity(area);
                    dirtyAreas.add(area);
                }
            });
            editWatcher.addListener(PlayerBlockBreakEvent.class, event -> {
                if (!event.isCancelled()) {
                    touchActivity(area);
                    dirtyAreas.add(area);
                }
            });
            editWatcher.addListener(InstanceChunkLoadEvent.class, event -> touchActivity(area));
            editWatcher.addListener(AddEntityToInstanceEvent.class, event -> {
                if (event.getEntity() instanceof Player) touchActivity(area);
            });
            editWatcher.addListener(RemoveEntityFromInstanceEvent.class, event -> {
                if (event.getEntity() instanceof Player) touchActivity(area);
            });
            instance.eventNode().addChild(editWatcher);

            String alias = StellaSeedMapTemplates.worldAlias(area);
            String displayName = "ステラシード【" + area.displayName() + "】";
            worlds.registerTemplateWorld(id, alias, dir, instance, spawn, displayName, "STELLA_SEED", false);

            return new WorldDefinition(
                    id,
                    displayName,
                    WorldDefinition.Category.DUNGEON,
                    "worlds/" + alias,
                    "worlds/" + alias,
                    true,
                    false,
                    100,
                    true,
                    true,
                    false,
                    false,
                    spawn,
                    "ステラシード挑戦テンプレート（worlds/" + alias + "）",
                    area.icon());
        } catch (RuntimeException failure) {
            if (instance.isRegistered() || MinecraftServer.getInstanceManager().getInstances().contains(instance)) {
                MinecraftServer.getInstanceManager().unregisterInstance(instance);
            }
            throw failure;
        }
    }

    /**
     * スロット 0 の開始地点付近（チャンク (1..2, 8..9)）の emerald_block を探して安全な着地座標を返し、
     * 走査に使ったプローブチャンクをすべて即座にアンロードして常駐チャンク 0 件に戻す。
     */
    private static Pos resolveEditorSpawnAndUnload(InstanceContainer instance) {
        try {
            List<CompletableFuture<Chunk>> probes = new ArrayList<>(4);
            for (int cx = 1; cx <= 2; cx++) {
                for (int cz = 8; cz <= 9; cz++) {
                    probes.add(instance.loadChunk(cx, cz));
                }
            }
            CompletableFuture.allOf(probes.toArray(CompletableFuture[]::new)).orTimeout(15, TimeUnit.SECONDS).join();
            for (CompletableFuture<Chunk> future : probes) {
                Chunk chunk = future.join();
                if (chunk == null) continue;
                int baseX = chunk.getChunkX() << 4;
                int baseZ = chunk.getChunkZ() << 4;
                for (int sy = chunk.getMinSection(); sy < chunk.getMaxSection(); sy++) {
                    Section section = chunk.getSection(sy);
                    if (section == null || section.blockPalette().isEmpty()) continue;
                    int sectionY = sy << 4;
                    for (int ly = 0; ly < 16; ly++) {
                        int y = sectionY + ly;
                        for (int lx = 0; lx < 16; lx++) {
                            for (int lz = 0; lz < 16; lz++) {
                                if (chunk.getBlock(lx, y, lz).compare(Block.EMERALD_BLOCK)) {
                                    return StellaSeedMapTemplates.standableAbove(instance, baseX + lx, y, baseZ + lz);
                                }
                            }
                        }
                    }
                }
            }
            return DEFAULT_FALLBACK_SPAWN;
        } finally {
            for (Chunk chunk : List.copyOf(instance.getChunks())) {
                try {
                    instance.unloadChunk(chunk);
                } catch (RuntimeException failure) {
                    ServerExceptions.report("StellaSeedTemplateWorlds#unloadProbeChunk", failure);
                }
            }
        }
    }

    private void ensureIdleSweeperStarted() {
        if (!idleSweeperStarted.compareAndSet(false, true)) return;
        var interval = TaskSchedule.seconds(IDLE_SWEEP_INTERVAL_SECONDS);
        idleSweepTask = MinecraftServer.getSchedulerManager()
                .buildTask(this::sweepIdleTemplateChunks)
                .delay(interval)
                .repeat(interval)
                .schedule();
        MinecraftServer.getSchedulerManager().buildShutdownTask(this::onShutdown);
    }

    private void sweepIdleTemplateChunks() {
        if (shuttingDown || mountedAreas.isEmpty()) return;
        long now = System.nanoTime();
        for (StellaSeedArea area : mountedAreas) {
            String id = StellaSeedMapTemplates.worldId(area);
            InstanceContainer inst = worlds.findInstance(id);
            if (inst == null || !inst.isRegistered()) continue;
            if (!inst.getPlayers().isEmpty()) {
                touchActivity(area);
                continue;
            }
            if (inst.getChunks().isEmpty() || inFlightSaves.containsKey(area)) continue;
            if (now - activityNanos(area) < IDLE_EVICT_NANOS) continue;

            CompletableFuture<Void> save = null;
            synchronized (areaSaveLocks.get(area)) {
                if (inFlightSaves.containsKey(area)) continue;
                if (dirtyAreas.remove(area) && !inst.getChunks().isEmpty()) {
                    save = enqueueSaveLocked(area, inst, "StellaSeedTemplateWorlds#idleSave:" + id);
                }
            }
            if (save != null) {
                save.whenComplete((unused, failure) -> {
                    if (failure == null && !shuttingDown) {
                        MinecraftServer.getSchedulerManager()
                                .scheduleNextTick(() -> unloadEntityFreeChunksIfStillIdle(area, inst));
                    }
                });
            } else {
                unloadEntityFreeChunksIfStillIdle(area, inst);
            }
        }
    }

    private void unloadEntityFreeChunksIfStillIdle(StellaSeedArea area, InstanceContainer inst) {
        if (shuttingDown || !inst.isRegistered()) return;
        // WorldTransfer および WorldChunkUnloader と同一モニターで排他し、移動中プリロードのチャンク誤解放を防ぐ。
        synchronized (inst) {
            if (!inst.isRegistered()
                    || !inst.getPlayers().isEmpty()
                    || dirtyAreas.contains(area)
                    || inFlightSaves.containsKey(area)
                    || System.nanoTime() - activityNanos(area) < IDLE_EVICT_NANOS) {
                return;
            }
            for (Chunk chunk : List.copyOf(inst.getChunks())) {
                if (!chunk.isLoaded()) continue;
                int cx = chunk.getChunkX();
                int cz = chunk.getChunkZ();
                if (!inst.getEntityTracker().chunkEntities(cx, cz, EntityTracker.Target.ENTITIES).isEmpty()) {
                    continue;
                }
                inst.unloadChunk(chunk);
            }
        }
    }

    private void onShutdown() {
        shuttingDown = true;
        Task task = idleSweepTask;
        idleSweepTask = null;
        if (task != null) {
            task.cancel();
        }
        for (StellaSeedArea area : List.copyOf(mountedAreas)) {
            if (!dirtyAreas.contains(area) && !inFlightSaves.containsKey(area)) continue;
            try {
                flushAreaToDisk(area);
            } catch (IOException failure) {
                ServerExceptions.report("StellaSeedTemplateWorlds#shutdownFlush:" + area.id(), failure);
            }
        }
    }

    private void touchActivity(StellaSeedArea area) {
        lastActivityNanos.computeIfAbsent(area, ignored -> new AtomicLong()).set(System.nanoTime());
    }

    private long activityNanos(StellaSeedArea area) {
        AtomicLong ts = lastActivityNanos.get(area);
        return ts == null ? 0L : ts.get();
    }

    private int countLoadedChunks(String id) {
        InstanceContainer inst = worlds.findInstance(id);
        return inst == null ? 0 : inst.getChunks().size();
    }
}
