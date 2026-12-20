package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import java.util.Iterator;
import java.util.List;
import java.util.WeakHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.EntityTracker;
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
    private static final long IDLE_TICKS_BEFORE_UNLOAD = 60L * PERIOD_TICKS;
    private static final int MAX_CHUNKS_PER_TICK = 128;
    private static final int MAX_UNLOADS_PER_TICK = 2;
    private static final int MAX_UNLOADS_PER_PERIOD = 32;
    private static final long SWEEP_BUDGET_NANOS = 1_000_000L;
    private static final int SPAWN_KEEP_RADIUS = 2;
    private static final PerfSection PERF_UNLOAD = Perf.section("world.chunk_unload");

    private final Supplier<List<Worlds.ManagedWorld>> managedWorlds;
    private final WorldChunkRecovery recovery = new WorldChunkRecovery();
    // チャンクの再読込時に古いアイドル時刻を引き継がない。外部から解放された個体も保持しない。
    private final Map<Chunk, Long> idleSince = new WeakHashMap<>();
    private final Map<InstanceContainer, Set<Long>> dirtyChunks = new ConcurrentHashMap<>();
    private final EventNode<Event> events = EventNode.all("world-chunk-unloader");
    private Task task;
    private long tick;
    private long nextPass;
    private int remainingUnloads;
    private Iterator<Worlds.ManagedWorld> pendingWorlds;
    private Iterator<Chunk> pendingChunks;
    private Worlds.ManagedWorld scanningWorld;
    private int spawnChunkX;
    private int spawnChunkZ;
    private boolean closed;

    public WorldChunkUnloader(Worlds worlds) {
        this(worlds::managedWorlds);
    }

    WorldChunkUnloader(Supplier<List<Worlds.ManagedWorld>> managedWorlds) {
        this.managedWorlds = Objects.requireNonNull(managedWorlds);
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
                PERF_UNLOAD.wrap(this::sweep), TaskSchedule.tick(PERIOD_TICKS), TaskSchedule.tick(1));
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
        pendingWorlds = null;
        pendingChunks = null;
        scanningWorld = null;
        idleSince.clear();
        dirtyChunks.clear();
        recovery.clear();
    }

    private void markDirty(InstanceContainer instance, Point blockPos) {
        long index = CoordConversion.chunkIndex(
                CoordConversion.globalToChunk(blockPos.blockX()),
                CoordConversion.globalToChunk(blockPos.blockZ()));
        dirtyChunks.computeIfAbsent(instance, ignored -> ConcurrentHashMap.newKeySet()).add(index);
    }

    private synchronized void sweep() {
        if (closed) return;
        tick++;
        recovery.tick(tick, managedWorlds);
        if ((tick - 1) % PERIOD_TICKS == 0) remainingUnloads = MAX_UNLOADS_PER_PERIOD;
        if (remainingUnloads == 0) return;
        if (pendingWorlds == null) {
            if (tick < nextPass) return;
            nextPass = tick + PERIOD_TICKS;
            pendingWorlds = managedWorlds.get().iterator();
        }

        int unloaded = 0;
        long started = System.nanoTime();
        for (int checked = 0; checked < MAX_CHUNKS_PER_TICK; checked++) {
            // 途中で処理を中断する目安。単体の解放やロック待ちに 1ms を保証するものではない。
            if (checked > 0 && System.nanoTime() - started >= SWEEP_BUDGET_NANOS) return;
            if (pendingChunks == null || !pendingChunks.hasNext() || !scanningWorld.instance().isRegistered()) {
                if (!pendingWorlds.hasNext()) {
                    pendingWorlds = null;
                    pendingChunks = null;
                    scanningWorld = null;
                    return;
                }
                scanningWorld = pendingWorlds.next();
                Pos spawn = scanningWorld.spawn();
                spawnChunkX = CoordConversion.globalToChunk(spawn.blockX());
                spawnChunkZ = CoordConversion.globalToChunk(spawn.blockZ());
                // Minestom のチャンクマップは並行イテレーターを返す。全件コピーはせず次のtickで続ける。
                pendingChunks = scanningWorld.instance().getChunks().iterator();
                continue;
            }
            Chunk chunk = pendingChunks.next();
            if (inspect(scanningWorld.instance(), chunk)) {
                unloaded++;
                remainingUnloads--;
                // 解放できる候補を読み飛ばさず、次のtick/周期に巡回を続ける。
                if (unloaded >= MAX_UNLOADS_PER_TICK || remainingUnloads == 0) return;
            }
        }
    }

    private boolean inspect(InstanceContainer instance, Chunk chunk) {
        if (!chunk.isLoaded()) return false;
        int cx = chunk.getChunkX();
        int cz = chunk.getChunkZ();
        long key = CoordConversion.chunkIndex(cx, cz);
        if (isProtected(instance, cx, cz, key)) {
            idleSince.remove(chunk);
            return false;
        }
        Long firstIdle = idleSince.putIfAbsent(chunk, tick);
        if (firstIdle == null || tick - firstIdle < IDLE_TICKS_BEFORE_UNLOAD) return false;

        // WorldTransfer の事前読込と同じモニターで同期し、解放直前に保護条件を再確認する。
        synchronized (instance) {
            if (!chunk.isLoaded() || instance.getChunk(cx, cz) != chunk || isProtected(instance, cx, cz, key)) {
                idleSince.remove(chunk);
                return false;
            }
            instance.unloadChunk(chunk);
            idleSince.remove(chunk);
            return true;
        }
    }

    private boolean isProtected(InstanceContainer instance, int cx, int cz, long key) {
        if (Math.abs(cx - spawnChunkX) <= SPAWN_KEEP_RADIUS && Math.abs(cz - spawnChunkZ) <= SPAWN_KEEP_RADIUS) {
            return true;
        }
        // getViewers() の範囲は移動差分の計算に使う有効視距離より狭い。外周も含めて毎回現在地で判定する。
        for (Player player : instance.getPlayers()) {
            if (inView(player, cx, cz)) return true;
        }
        if (!instance.getEntityTracker().chunkEntities(cx, cz, EntityTracker.Target.ENTITIES).isEmpty()) return true;
        Set<Long> dirty = dirtyChunks.get(instance);
        return dirty != null && dirty.contains(key);
    }

    static boolean inView(Player player, int cx, int cz) {
        var position = player.getPosition();
        int radius = player.effectiveViewDistance();
        return Math.abs(cx - position.chunkX()) <= radius && Math.abs(cz - position.chunkZ()) <= radius;
    }
}
