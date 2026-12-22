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
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiPredicate;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.generator.GenerationUnit;
import net.minestom.server.instance.generator.Generator;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.world.biome.Biome;

/**
 * 解放済みセクター（および外周1チャンク余白）だけを Terra で生成し、それ以外は空のまま保つジェネレータ。
 * 同時実行数の上限固定・地表帯限定キャッシュ・緊急生成優先フラグにより、MSPT スパイクとメモリ肥大を防ぐ。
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

    // サーバー全体で同時 Terra チャンク生成数を上限固定し、メイン tick スレッドの CPU 枯渇（MSPT スパイク）を防ぐ。
    private static final int MAX_CONCURRENT_TERRA =
            Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() / 4));
    private static final Semaphore TERRA_PERMITS = new Semaphore(MAX_CONCURRENT_TERRA);
    private static final AtomicInteger URGENT_REQUESTS = new AtomicInteger();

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
    private final LoadingCache<Long, CachedChunk> chunkCache;
    private final ServerWorld virtualWorld;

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

        Block get(int idx) {
            if (specialBlocks != null) {
                Block special = specialBlocks.get(idx);
                if (special != null) return special;
            }
            int encoded = stateIds[idx];
            return encoded == 0 ? null : Block.fromStateId(encoded - 1);
        }
    }

    StellaTerraGenerator(
            StellaSeedTerraPlatform platform, ConfigPack pack, ChunkGenerator terraGenerator,
            BiomeProvider biomeProvider, long seed, int offsetChunkX, int offsetChunkZ,
            RegistryKey<Biome> lockedBiome, RegistryKey<Biome> openBiome,
            BiPredicate<Integer, Integer> chunkAllowed, Set<Long> generatedChunks) {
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
        this.chunkCache = Caffeine.newBuilder()
                .maximumSize(128)
                .expireAfterAccess(20, TimeUnit.SECONDS)
                .build(this::generateBaseChunk);
        this.virtualWorld = new VirtualServerWorld();
    }

    /** ファストトラベルや初回生成など緊急性の高い生成処理の開始を宣言する。 */
    static void beginUrgent() {
        URGENT_REQUESTS.incrementAndGet();
    }

    /** 緊急性の高い生成処理の完了を宣言する。 */
    static void endUrgent() {
        URGENT_REQUESTS.updateAndGet(v -> Math.max(0, v - 1));
    }

    /** 裏の先読みジョブを投入してよい余裕があるか判定する（緊急生成中・枠埋まり中は false）。 */
    static boolean hasSpareCapacityForPreload() {
        return URGENT_REQUESTS.get() == 0 && TERRA_PERMITS.availablePermits() > 0;
    }

    static long chunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xffffffffL);
    }

    void clearCache() {
        chunkCache.invalidateAll();
    }

    @Override
    public void generate(GenerationUnit unit) {
        int cx = unit.absoluteStart().chunkX();
        int cz = unit.absoluteStart().chunkZ();
        boolean allowed = chunkAllowed.test(cx, cz);
        unit.modifier().fillBiome(allowed ? openBiome : lockedBiome);
        if (!allowed) {
            return;
        }
        long key = chunkKey(cx, cz);
        generatedChunks.add(key);
        int minY = Math.max(CACHE_MIN_Y, unit.absoluteStart().blockY());
        int maxY = Math.min(CACHE_MAX_Y, unit.absoluteEnd().blockY());
        CachedChunk cached = chunkCache.getIfPresent(key);
        if (cached == null) {
            TERRA_PERMITS.acquireUninterruptibly();
            try {
                cached = chunkCache.get(key);
            } finally {
                TERRA_PERMITS.release();
            }
        }
        if (cached == null) return;
        var setter = unit.modifier();
        int baseX = cx << 4;
        int baseZ = cz << 4;
        synchronized (cached) {
            for (int x = 0; x < 16; x++) {
                int wx = baseX + x;
                for (int z = 0; z < 16; z++) {
                    int wz = baseZ + z;
                    for (int y = minY; y < maxY; y++) {
                        Block block = cached.get(index(x, y, z));
                        if (block != null && !block.air()) {
                            setter.setBlock(wx, y, wz, block);
                        }
                    }
                }
            }
        }
        unit.fork(forkSetter -> {
            TERRA_PERMITS.acquireUninterruptibly();
            try {
                ProtoWorld protoWorld = new BoundedProtoWorld(cx, cz, forkSetter);
                for (GenerationStage stage : pack.getStages()) {
                    try {
                        stage.populate(protoWorld);
                    } catch (RuntimeException failure) {
                        ServerExceptions.report("StellaTerraGenerator#populate(" + cx + "," + cz + ")", failure);
                    }
                }
            } finally {
                TERRA_PERMITS.release();
            }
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
                Block b = cached.get(index(x, y, z));
                return b == null ? platform.getWorldHandle().air() : StellaSeedTerraPlatform.wrapBlock(b);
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
        Block b;
        synchronized (cached) {
            b = cached.get(index(worldX & 15, worldY, worldZ & 15));
        }
        return b == null ? platform.getWorldHandle().air() : StellaSeedTerraPlatform.wrapBlock(b);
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
