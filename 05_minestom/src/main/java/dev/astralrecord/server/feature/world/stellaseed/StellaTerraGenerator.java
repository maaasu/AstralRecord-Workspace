package dev.astralrecord.server.feature.world.stellaseed;

import com.dfsek.terra.api.block.entity.BlockEntity;
import com.dfsek.terra.api.block.state.BlockState;
import com.dfsek.terra.api.config.ConfigPack;
import com.dfsek.terra.api.world.ServerWorld;
import com.dfsek.terra.api.world.biome.generation.BiomeProvider;
import com.dfsek.terra.api.world.chunk.generation.ChunkGenerator;
import com.dfsek.terra.api.world.chunk.generation.ProtoChunk;
import com.dfsek.terra.api.world.chunk.generation.ProtoWorld;
import com.dfsek.terra.api.world.chunk.generation.stage.GenerationStage;
import com.dfsek.terra.api.world.info.WorldProperties;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import dev.astralrecord.server.ServerExceptions;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.generator.GenerationUnit;
import net.minestom.server.instance.generator.Generator;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.world.biome.Biome;

/**
 * 解放済みセクター（および外周1チャンク余白）だけを Terra で生成し、それ以外は空のまま保つジェネレータ。
 * 単一の低優先度専用ワーカースレッド（緊急優先キュー＋ペーシング休止）・地表帯限定キャッシュにより、
 * メイン tick スレッドの MSPT スパイクとメモリ肥大を防ぐ。
 */
final class StellaTerraGenerator implements Generator {
    static final int MIN_Y = -64;
    static final int MAX_Y = 320;
    static final int SEA_LEVEL = 63;

    // 歩行・視認に関わる地表帯（海面下 31 〜 標高 224）のみを配列保持し、キャッシュメモリを従来の半分に抑える。
    static final int CACHE_MIN_Y = 32;
    static final int CACHE_MAX_Y = 224;
    private static final int CACHE_HEIGHT = CACHE_MAX_Y - CACHE_MIN_Y;
    private static final int MAX_CHAR_STATE_ID = 0xFFFE;

    // 裏先読み時はチャンク処理ごとに短い休止を入れて CPU・メモリ帯域・GC をメイン tick へ譲る。
    private static final long BACKGROUND_PAUSE_MS = 25L;
    private static final long BACKGROUND_WORK_THRESHOLD_NANOS = TimeUnit.MILLISECONDS.toNanos(2);
    private static final long URGENT_PAUSE_MS = 2L;
    private static final long URGENT_WORK_THRESHOLD_NANOS = TimeUnit.MILLISECONDS.toNanos(8);

    private static final AtomicInteger URGENT_REQUESTS = new AtomicInteger();
    private static final AtomicLong TASK_SEQUENCE = new AtomicLong();
    private static final PriorityBlockingQueue<WorkerTask<?>> WORKER_QUEUE = new PriorityBlockingQueue<>();
    private static final Object PACING_LOCK = new Object();
    private static volatile boolean workerBusy;
    private static final Thread WORKER_THREAD = startWorkerThread();

    private final StellaSeedTerraPlatform platform;
    private final ConfigPack pack;
    private final ChunkGenerator terraGenerator;
    private final BiomeProvider biomeProvider;
    private final WorldProperties props;
    private final int offsetChunkX;
    private final int offsetChunkZ;
    private final RegistryKey<Biome> lockedBiome;
    private final RegistryKey<Biome> openBiome;
    private final BiPredicate<Integer, Integer> chunkAllowed;
    private final Set<Long> generatedChunks;
    private final Predicate<Long> urgentChunk;
    private final BooleanSupplier aborted;
    private final LoadingCache<Long, CachedChunk> chunkCache;
    private final ServerWorld virtualWorld;
    private volatile boolean closed;

    private static final class WorkerTask<T> implements Comparable<WorkerTask<?>> {
        final boolean urgent;
        final long sequence;
        final Supplier<T> action;
        final CompletableFuture<T> future = new CompletableFuture<>();

        WorkerTask(boolean urgent, long sequence, Supplier<T> action) {
            this.urgent = urgent;
            this.sequence = sequence;
            this.action = action;
        }

        @Override
        public int compareTo(WorkerTask<?> other) {
            if (this.urgent != other.urgent) {
                return this.urgent ? -1 : 1;
            }
            return Long.compare(this.sequence, other.sequence);
        }

        void run() {
            try {
                future.complete(action.get());
            } catch (Throwable failure) {
                future.completeExceptionally(failure);
            }
        }
    }

    private static Thread startWorkerThread() {
        Thread thread = new Thread(StellaTerraGenerator::workerLoop, "StellaTerra-Worker");
        thread.setDaemon(true);
        // OS スケジューラ上でメイン tick スレッドより常に優先度を下げ、MSPT への影響を抑える。
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
        return thread;
    }

    private static void workerLoop() {
        while (true) {
            WorkerTask<?> task;
            try {
                task = WORKER_QUEUE.take();
            } catch (InterruptedException ignored) {
                continue;
            }
            workerBusy = true;
            long started = System.nanoTime();
            try {
                task.run();
            } finally {
                workerBusy = false;
            }
            long elapsed = System.nanoTime() - started;
            boolean urgentContext = task.urgent || URGENT_REQUESTS.get() > 0;
            if (!urgentContext && elapsed >= BACKGROUND_WORK_THRESHOLD_NANOS) {
                synchronized (PACING_LOCK) {
                    if (URGENT_REQUESTS.get() == 0 && !hasPendingUrgentTask()) {
                        try {
                            PACING_LOCK.wait(BACKGROUND_PAUSE_MS);
                        } catch (InterruptedException ignored) {
                            Thread.interrupted();
                        }
                    }
                }
            } else if (urgentContext && elapsed >= URGENT_WORK_THRESHOLD_NANOS) {
                try {
                    Thread.sleep(URGENT_PAUSE_MS);
                } catch (InterruptedException ignored) {
                    Thread.interrupted();
                }
            }
        }
    }

    private static boolean hasPendingUrgentTask() {
        WorkerTask<?> head = WORKER_QUEUE.peek();
        return head != null && head.urgent;
    }

    private static <T> T runOnWorker(boolean urgent, Supplier<T> action) {
        if (Thread.currentThread() == WORKER_THREAD) {
            return action.get();
        }
        WorkerTask<T> task = new WorkerTask<>(urgent, TASK_SEQUENCE.incrementAndGet(), action);
        WORKER_QUEUE.offer(task);
        if (urgent) {
            synchronized (PACING_LOCK) {
                PACING_LOCK.notifyAll();
            }
        }
        return task.future.join();
    }

    /**
     * 通常ブロックは char[] (stateId + 1) で保持して GC 参照走査とヒープ消費を抑えつつ、
     * NBT や BlockHandler を持つ特殊ブロック（スポナー等）だけは疎マップで完全保持する。
     */
    private static final class CachedChunk {
        final char[] stateIds = new char[16 * CACHE_HEIGHT * 16];
        Map<Integer, Block> specialBlocks;

        void set(int idx, Block block) {
            if (block == null || block.air()) {
                stateIds[idx] = 0;
                if (specialBlocks != null) specialBlocks.remove(idx);
                return;
            }
            int stateId = block.stateId();
            if (block.hasNbt() || block.handler() != null || stateId < 0 || stateId > MAX_CHAR_STATE_ID) {
                stateIds[idx] = 0;
                if (specialBlocks == null) specialBlocks = new HashMap<>(4);
                specialBlocks.put(idx, block);
            } else {
                stateIds[idx] = (char) (stateId + 1);
                if (specialBlocks != null) specialBlocks.remove(idx);
            }
        }

        BlockState getBlockState(int idx, StellaSeedTerraPlatform platform) {
            if (specialBlocks != null) {
                Block special = specialBlocks.get(idx);
                if (special != null) return StellaSeedTerraPlatform.wrapBlock(special);
            }
            int encoded = stateIds[idx];
            return encoded == 0 ? platform.getWorldHandle().air() : StellaSeedTerraPlatform.wrapStateId(encoded - 1);
        }
    }

    StellaTerraGenerator(
            StellaSeedTerraPlatform platform, ConfigPack pack, ChunkGenerator terraGenerator,
            BiomeProvider biomeProvider, long seed, int offsetChunkX, int offsetChunkZ,
            RegistryKey<Biome> lockedBiome, RegistryKey<Biome> openBiome,
            BiPredicate<Integer, Integer> chunkAllowed, Set<Long> generatedChunks,
            Predicate<Long> urgentChunk, BooleanSupplier aborted) {
        this.platform = platform;
        this.pack = pack;
        this.terraGenerator = terraGenerator;
        this.biomeProvider = biomeProvider;
        this.props = new SimpleWorldProperties(seed);
        this.offsetChunkX = offsetChunkX;
        this.offsetChunkZ = offsetChunkZ;
        this.lockedBiome = lockedBiome;
        this.openBiome = openBiome;
        this.chunkAllowed = chunkAllowed;
        this.generatedChunks = generatedChunks;
        this.urgentChunk = urgentChunk;
        this.aborted = aborted;
        this.chunkCache = Caffeine.newBuilder()
                .maximumSize(256)
                .expireAfterAccess(60, TimeUnit.SECONDS)
                .build(this::generateBaseChunk);
        this.virtualWorld = new VirtualServerWorld();
    }

    /** 緊急性の高い生成処理の開始を宣言する。 */
    static void beginUrgent() {
        URGENT_REQUESTS.incrementAndGet();
        wakeWorker();
    }

    /** バックグラウンド休止中のワーカーを即座に起床させる。 */
    static void wakeWorker() {
        synchronized (PACING_LOCK) {
            PACING_LOCK.notifyAll();
        }
    }

    /** 緊急性の高い生成処理の完了を宣言する。 */
    static void endUrgent() {
        URGENT_REQUESTS.updateAndGet(v -> Math.max(0, v - 1));
    }

    /** 裏の先読みジョブを投入してよい余裕があるか判定する（緊急生成中・ワーカー稼働中は false）。 */
    static boolean hasSpareCapacityForPreload() {
        return URGENT_REQUESTS.get() == 0 && !workerBusy && WORKER_QUEUE.isEmpty();
    }

    static long chunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xffffffffL);
    }

    void close() {
        closed = true;
        chunkCache.invalidateAll();
    }

    private boolean isAborted() {
        return closed || aborted.getAsBoolean();
    }

    @Override
    public void generate(GenerationUnit unit) {
        int cx = unit.absoluteStart().chunkX();
        int cz = unit.absoluteStart().chunkZ();
        boolean allowed = chunkAllowed.test(cx, cz);
        unit.modifier().fillBiome(allowed ? openBiome : lockedBiome);
        if (!allowed || isAborted()) {
            return;
        }
        long key = chunkKey(cx, cz);
        boolean urgent = urgentChunk.test(key) || URGENT_REQUESTS.get() > 0;
        int minY = Math.max(CACHE_MIN_Y, unit.absoluteStart().blockY());
        int maxY = Math.min(CACHE_MAX_Y, unit.absoluteEnd().blockY());
        CachedChunk cached = chunkCache.getIfPresent(key);
        if (cached == null) {
            cached = runOnWorker(urgent, () -> isAborted() ? null : chunkCache.get(key));
        }
        if (cached == null || isAborted()) return;
        generatedChunks.add(key);
        var setter = unit.modifier();
        int baseX = cx << 4;
        int baseZ = cz << 4;
        synchronized (cached) {
            char[] stateIds = cached.stateIds;
            Map<Integer, Block> specials = cached.specialBlocks;
            for (int y = minY; y < maxY; y++) {
                int yBase = (y - CACHE_MIN_Y) << 8;
                for (int z = 0; z < 16; z++) {
                    int wz = baseZ + z;
                    int rowBase = yBase | (z << 4);
                    for (int x = 0; x < 16; x++) {
                        int idx = rowBase | x;
                        Block block = specials == null ? null : specials.get(idx);
                        if (block == null) {
                            int encoded = stateIds[idx];
                            if (encoded == 0) continue;
                            block = Block.fromStateId(encoded - 1);
                        }
                        if (block != null && !block.air()) {
                            setter.setBlock(baseX + x, y, wz, block);
                        }
                    }
                }
            }
        }
        unit.fork(forkSetter -> {
            if (isAborted()) return;
            boolean forkUrgent = urgentChunk.test(key) || URGENT_REQUESTS.get() > 0;
            runOnWorker(forkUrgent, () -> {
                if (isAborted()) return null;
                ProtoWorld protoWorld = new BoundedProtoWorld(cx, cz, forkSetter);
                for (GenerationStage stage : pack.getStages()) {
                    if (isAborted()) return null;
                    try {
                        stage.populate(protoWorld);
                    } catch (RuntimeException failure) {
                        ServerExceptions.report("StellaTerraGenerator#populate(" + cx + "," + cz + ")", failure);
                    }
                }
                return null;
            });
        });
    }

    private CachedChunk generateBaseChunk(long key) {
        int cx = (int) (key >> 32);
        int cz = (int) key;
        CachedChunk cached = new CachedChunk();
        ProtoChunk proto = new ProtoChunk() {
            @Override public int getMaxHeight() { return MAX_Y; }

            @Override
            public void setBlock(int x, int y, int z, BlockState blockState) {
                if (x < 0 || x >= 16 || z < 0 || z >= 16 || y < CACHE_MIN_Y || y >= CACHE_MAX_Y) return;
                cached.set(index(x, y, z), (Block) blockState.getHandle());
            }

            @Override
            public BlockState getBlock(int x, int y, int z) {
                if (x < 0 || x >= 16 || z < 0 || z >= 16 || y >= CACHE_MAX_Y) {
                    return platform.getWorldHandle().air();
                }
                if (y < CACHE_MIN_Y) {
                    return StellaSeedTerraPlatform.wrapBlock(Block.STONE);
                }
                return cached.getBlockState(index(x, y, z), platform);
            }

            @Override public Object getHandle() { return cached; }
        };
        terraGenerator.generateChunkData(proto, props, biomeProvider, cx + offsetChunkX, cz + offsetChunkZ);
        return cached;
    }

    private static int index(int x, int y, int z) {
        return ((y - CACHE_MIN_Y) << 8) | (z << 4) | x;
    }

    private BlockState cachedBlock(int worldX, int worldY, int worldZ) {
        if (worldY >= CACHE_MAX_Y) return platform.getWorldHandle().air();
        if (worldY < CACHE_MIN_Y) return StellaSeedTerraPlatform.wrapBlock(Block.STONE);
        int cx = worldX >> 4;
        int cz = worldZ >> 4;
        CachedChunk cached = chunkCache.get(chunkKey(cx, cz));
        if (cached == null) return platform.getWorldHandle().air();
        synchronized (cached) {
            return cached.getBlockState(index(worldX & 15, worldY, worldZ & 15), platform);
        }
    }

    record SimpleWorldProperties(long seed) implements WorldProperties {
        @Override public long getSeed() { return seed; }
        @Override public int getMaxHeight() { return MAX_Y; }
        @Override public int getMinHeight() { return MIN_Y; }
        @Override public Object getHandle() { return this; }
    }

    static final class ProbeProtoChunk implements ProtoChunk {
        static final int[][] SAMPLE_POINTS = {{8, 8}, {2, 8}, {14, 8}, {8, 2}, {8, 14}};
        private final StellaSeedTerraPlatform platform;
        private final Block[][] columns;

        ProbeProtoChunk(StellaSeedTerraPlatform platform, Block[][] columns) {
            this.platform = platform;
            this.columns = columns;
        }

        private static int sampleIndex(int x, int z) {
            for (int i = 0; i < SAMPLE_POINTS.length; i++) {
                if (SAMPLE_POINTS[i][0] == x && SAMPLE_POINTS[i][1] == z) return i;
            }
            return -1;
        }

        @Override public int getMaxHeight() { return MAX_Y; }

        @Override
        public void setBlock(int x, int y, int z, BlockState blockState) {
            int idx = sampleIndex(x, z);
            if (idx < 0 || y < MIN_Y || y >= MAX_Y) return;
            columns[idx][y - MIN_Y] = (Block) blockState.getHandle();
        }

        @Override
        public BlockState getBlock(int x, int y, int z) {
            int idx = sampleIndex(x, z);
            if (idx < 0 || y < MIN_Y || y >= MAX_Y) return platform.getWorldHandle().air();
            Block b = columns[idx][y - MIN_Y];
            return b == null ? platform.getWorldHandle().air() : StellaSeedTerraPlatform.wrapBlock(b);
        }

        @Override public Object getHandle() { return columns; }
    }

    private final class BoundedProtoWorld implements ProtoWorld {
        private final int centerChunkX;
        private final int centerChunkZ;
        private final Block.Setter setter;

        BoundedProtoWorld(int centerChunkX, int centerChunkZ, Block.Setter setter) {
            this.centerChunkX = centerChunkX;
            this.centerChunkZ = centerChunkZ;
            this.setter = setter;
        }

        @Override public int centerChunkX() { return centerChunkX + offsetChunkX; }
        @Override public int centerChunkZ() { return centerChunkZ + offsetChunkZ; }
        @Override public ServerWorld getWorld() { return virtualWorld; }

        @Override
        public void setBlockState(int x, int y, int z, BlockState data, boolean physics) {
            int localX = x - (offsetChunkX << 4);
            int localZ = z - (offsetChunkZ << 4);
            if (y < CACHE_MIN_Y || y >= CACHE_MAX_Y || !chunkAllowed.test(localX >> 4, localZ >> 4)) {
                return;
            }
            Block block = (Block) data.getHandle();
            setter.setBlock(localX, y, localZ, block);
            CachedChunk cached = chunkCache.getIfPresent(chunkKey(localX >> 4, localZ >> 4));
            if (cached != null) {
                synchronized (cached) {
                    cached.set(index(localX & 15, y, localZ & 15), block);
                }
            }
        }

        @Override
        public BlockState getBlockState(int x, int y, int z) {
            return cachedBlock(x - (offsetChunkX << 4), y, z - (offsetChunkZ << 4));
        }

        @Override
        public com.dfsek.terra.api.entity.Entity spawnEntity(
                double x, double y, double z, com.dfsek.terra.api.entity.EntityType entityType) {
            return noOpEntity(virtualWorld, x, y, z);
        }

        @Override
        public BlockEntity getBlockEntity(int x, int y, int z) {
            return new StellaSeedBlockEntity(
                    x,
                    y,
                    z,
                    () -> (Block) getBlockState(x, y, z).getHandle(),
                    updated -> setBlockState(x, y, z, StellaSeedTerraPlatform.wrapBlock(updated), false));
        }

        @Override public ChunkGenerator getGenerator() { return terraGenerator; }
        @Override public BiomeProvider getBiomeProvider() { return biomeProvider; }
        @Override public ConfigPack getPack() { return pack; }
        @Override public long getSeed() { return props.getSeed(); }
        @Override public int getMaxHeight() { return MAX_Y; }
        @Override public int getMinHeight() { return MIN_Y; }
        @Override public Object getHandle() { return setter; }
    }

    private final class VirtualServerWorld implements ServerWorld {
        @Override public com.dfsek.terra.api.world.chunk.Chunk getChunkAt(int x, int z) { return null; }

        @Override
        public void setBlockState(int x, int y, int z, BlockState data, boolean physics) {
            int localX = x - (offsetChunkX << 4);
            int localZ = z - (offsetChunkZ << 4);
            if (y < CACHE_MIN_Y || y >= CACHE_MAX_Y) return;
            CachedChunk cached = chunkCache.getIfPresent(chunkKey(localX >> 4, localZ >> 4));
            if (cached != null) {
                synchronized (cached) {
                    cached.set(index(localX & 15, y, localZ & 15), (Block) data.getHandle());
                }
            }
        }

        @Override
        public BlockState getBlockState(int x, int y, int z) {
            return cachedBlock(x - (offsetChunkX << 4), y, z - (offsetChunkZ << 4));
        }

        @Override
        public BlockEntity getBlockEntity(int x, int y, int z) {
            return new StellaSeedBlockEntity(
                    x,
                    y,
                    z,
                    () -> (Block) getBlockState(x, y, z).getHandle(),
                    updated -> setBlockState(x, y, z, StellaSeedTerraPlatform.wrapBlock(updated), false));
        }

        @Override
        public com.dfsek.terra.api.entity.Entity spawnEntity(
                double x, double y, double z, com.dfsek.terra.api.entity.EntityType entityType) {
            return noOpEntity(this, x, y, z);
        }

        @Override public ChunkGenerator getGenerator() { return terraGenerator; }
        @Override public BiomeProvider getBiomeProvider() { return biomeProvider; }
        @Override public ConfigPack getPack() { return pack; }
        @Override public long getSeed() { return props.getSeed(); }
        @Override public int getMaxHeight() { return MAX_Y; }
        @Override public int getMinHeight() { return MIN_Y; }
        @Override public Object getHandle() { return this; }
    }

    // Terra の StructureScript が null エンティティの world() を呼んで NPE を量産するため、無害なダミーを返す。
    private static com.dfsek.terra.api.entity.Entity noOpEntity(ServerWorld world, double x, double y, double z) {
        return new com.dfsek.terra.api.entity.Entity() {
            private com.dfsek.seismic.type.vector.Vector3 pos = com.dfsek.seismic.type.vector.Vector3.of(x, y, z);
            private ServerWorld ref = world;
            @Override public com.dfsek.seismic.type.vector.Vector3 position() { return pos; }
            @Override public void position(com.dfsek.seismic.type.vector.Vector3 next) { if (next != null) pos = next; }
            @Override public void world(ServerWorld next) { if (next != null) ref = next; }
            @Override public ServerWorld world() { return ref; }
            @Override public Object getHandle() { return this; }
        };
    }
}
