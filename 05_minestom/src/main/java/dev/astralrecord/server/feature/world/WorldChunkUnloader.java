package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/**
 * 通常ワールドで閲覧者もエンティティもない未使用チャンクを段階的に解放し、
 * チャンク数とヒープ使用量の際限ない増加によるティック負荷悪化を防ぐ。
 *
 * <p>スポーン地点の周辺チャンク、エンティティ（NPC・表示物・Mob 等）を含むチャンク、
 * およびプレイヤーがブロックを編集した未保存チャンクは自動解放の対象外とする。
 */
public final class WorldChunkUnloader implements AutoCloseable {
    private static final int PERIOD_TICKS = 20;
    private static final long IDLE_CYCLES_BEFORE_UNLOAD = 60L;
    private static final int MAX_UNLOADS_PER_CYCLE = 32;
    private static final int SPAWN_KEEP_RADIUS = 2;
    private static final PerfSection PERF_UNLOAD = Perf.section("world.chunk_unload");

    private final Worlds worlds;
    private final Map<InstanceContainer, Map<Long, Long>> idleSince = new IdentityHashMap<>();
    private final Map<InstanceContainer, Set<Long>> dirtyChunks = new ConcurrentHashMap<>();
    private final EventNode<Event> events = EventNode.all("world-chunk-unloader");
    private Task task;
    private long cycle;
    private boolean closed;

    public WorldChunkUnloader(Worlds worlds) {
        this.worlds = Objects.requireNonNull(worlds);
    }

    public synchronized void start() {
        if (closed || task != null) return;
        // ブロック保護・建築ワンド等のキャンセル判定より後に監視し、実際に反映された編集だけを dirty 保護する。
        events.setPriority(Integer.MAX_VALUE);
        events.addListener(PlayerBlockPlaceEvent.class, event -> {
            if (!event.isCancelled() && event.getInstance() instanceof InstanceContainer container) {
                markDirty(container, event.getBlockPosition());
            }
        });
        events.addListener(PlayerBlockBreakEvent.class, event -> {
            if (!event.isCancelled() && event.getInstance() instanceof InstanceContainer container) {
                markDirty(container, event.getBlockPosition());
            }
        });
        MinecraftServer.getGlobalEventHandler().addChild(events);
        task = MinecraftServer.getSchedulerManager().scheduleTask(
                PERF_UNLOAD.wrap(this::sweep), TaskSchedule.tick(PERIOD_TICKS), TaskSchedule.tick(PERIOD_TICKS));
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (task != null) {
            task.cancel();
            task = null;
        }
        MinecraftServer.getGlobalEventHandler().removeChild(events);
        idleSince.clear();
        dirtyChunks.clear();
    }

    private void markDirty(InstanceContainer instance, Point blockPos) {
        long index = CoordConversion.chunkIndex(
                CoordConversion.globalToChunk(blockPos.blockX()),
                CoordConversion.globalToChunk(blockPos.blockZ()));
        dirtyChunks.computeIfAbsent(instance, ignored -> ConcurrentHashMap.newKeySet()).add(index);
    }

    private synchronized void sweep() {
        if (closed) return;
        cycle++;
        int remainingBudget = MAX_UNLOADS_PER_CYCLE;
        var activeInstances = new HashSet<InstanceContainer>();

        for (Worlds.ManagedWorld world : worlds.managedWorlds()) {
            InstanceContainer instance = world.instance();
            activeInstances.add(instance);
            Pos spawn = world.spawn();
            int spawnChunkX = CoordConversion.globalToChunk(spawn.blockX());
            int spawnChunkZ = CoordConversion.globalToChunk(spawn.blockZ());
            Set<Long> dirty = dirtyChunks.get(instance);
            Map<Long, Long> tracked = idleSince.computeIfAbsent(instance, ignored -> new HashMap<>());

            var loadedKeys = new HashSet<Long>();
            for (Chunk chunk : instance.getChunks()) {
                if (!chunk.isLoaded()) continue;
                int cx = chunk.getChunkX();
                int cz = chunk.getChunkZ();
                long key = CoordConversion.chunkIndex(cx, cz);
                loadedKeys.add(key);

                if (isProtected(instance, chunk, cx, cz, spawnChunkX, spawnChunkZ, dirty, key)) {
                    tracked.remove(key);
                    continue;
                }
                Long firstIdle = tracked.putIfAbsent(key, cycle);
                if (firstIdle == null || cycle - firstIdle < IDLE_CYCLES_BEFORE_UNLOAD || remainingBudget <= 0) {
                    continue;
                }
                // WorldTransfer の事前読込と同じモニターで同期し、移動直前のチャンクを解放しない。
                synchronized (instance) {
                    if (!chunk.isLoaded() || isProtected(instance, chunk, cx, cz, spawnChunkX, spawnChunkZ, dirty, key)) {
                        tracked.remove(key);
                        continue;
                    }
                    instance.unloadChunk(chunk);
                    tracked.remove(key);
                    loadedKeys.remove(key);
                    remainingBudget--;
                }
            }
            tracked.keySet().retainAll(loadedKeys);
        }
        idleSince.keySet().retainAll(activeInstances);
    }

    private static boolean isProtected(InstanceContainer instance, Chunk chunk, int cx, int cz,
                                       int spawnChunkX, int spawnChunkZ, Set<Long> dirty, long key) {
        if (!chunk.getViewers().isEmpty()) return true;
        if (!instance.getChunkEntities(chunk).isEmpty()) return true;
        if (Math.abs(cx - spawnChunkX) <= SPAWN_KEEP_RADIUS && Math.abs(cz - spawnChunkZ) <= SPAWN_KEEP_RADIUS) {
            return true;
        }
        return dirty != null && dirty.contains(key);
    }
}
