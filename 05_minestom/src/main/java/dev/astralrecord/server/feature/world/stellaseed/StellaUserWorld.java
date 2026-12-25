package dev.astralrecord.server.feature.world.stellaseed;

import com.dfsek.terra.api.world.biome.generation.BiomeProvider;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorNode;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedWorlds.MapInfo;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedWorlds.MapNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;

/**
 * 1 所有者分のステラシード個人空間ランタイム状態（インスタンス・星標・測量卓・地図スナップショット・区画境界判定）。
 */
final class StellaUserWorld {
    // 区画間隔を変更しても保存済みの星標が別の種類に変わらないよう、地形分類のサンプル位置だけは従来どおり。
    private static final int AREA_SAMPLE_STRIDE = 48;

    private final StellaMapViewState.Store viewStore;
    private final BiConsumer<StellaUserWorld, Collection<SectorCoord>> onMissingAreas;

    final StellaMapTable table;
    volatile Entity tableReceiver;
    final Map<UUID, List<ChallengeHud.Row>> tableHints = new ConcurrentHashMap<>();
    final UUID ownerUserId;
    volatile String ownerName;
    final long generation;
    final long seed;
    final Set<SectorCoord> unlockedSectors = ConcurrentHashMap.newKeySet();
    final Set<SectorCoord> clearedSectors = ConcurrentHashMap.newKeySet();
    final Set<Long> generatedChunks = ConcurrentHashMap.newKeySet();
    final Set<Long> urgentChunks = ConcurrentHashMap.newKeySet();
    final Set<SectorCoord> urgentSectors = ConcurrentHashMap.newKeySet();
    final Set<Long> loadingEmptyChunks = ConcurrentHashMap.newKeySet();
    final Set<Long> loadingMarginChunks = ConcurrentHashMap.newKeySet();
    final Map<Long, Long> marginRetryAfter = new ConcurrentHashMap<>();
    final Map<SectorCoord, SectorNode> obelisks = new ConcurrentHashMap<>();
    final Map<SectorCoord, CompletableFuture<SectorNode>> inFlightLoads = new ConcurrentHashMap<>();
    final Map<SectorCoord, Long> loadRetryAfter = new ConcurrentHashMap<>();
    final Map<SectorCoord, StellaSeedArea> sectorAreas = new ConcurrentHashMap<>();
    final Set<SectorCoord> resolvingAreas = ConcurrentHashMap.newKeySet();
    final Map<SectorCoord, List<StellaSectorMeta.Modifier>> sectorModifiers = new ConcurrentHashMap<>();
    final Map<UUID, SectorCoord> destinations = new ConcurrentHashMap<>();
    private final Map<UUID, MapInfo> markedMaps = new HashMap<>();
    private MapInfo sharedMap;
    private StellaMapViewState.Bounds cachedBounds = StellaMapViewState.Bounds.EMPTY;
    private boolean boundsDirty = true;
    private boolean tableDataDirty = true;
    final StellaBarrierController barriers = new StellaBarrierController();
    final Set<SectorCoord> activeObeliskSectors = ConcurrentHashMap.newKeySet();
    final AtomicLong unlockedVersion = new AtomicLong();
    final AtomicLong progressMutationSeq = new AtomicLong();
    volatile long preparedTableSeq;
    volatile long lastPruneNanos = System.nanoTime();
    final CompletableFuture<Void> readyFuture = new CompletableFuture<>();
    final AtomicInteger completedChunks = new AtomicInteger();
    final AtomicInteger totalInitialChunks = new AtomicInteger();
    volatile int progressPercent = 5;
    volatile String phaseLabel = "準備中...";
    volatile boolean ready;
    volatile boolean disposed;
    volatile long lastOccupiedNanos = System.nanoTime();
    volatile BiomeProvider biomeProvider;
    volatile int offsetChunkX;
    volatile int offsetChunkZ;
    volatile StellaTerraGenerator generator;
    volatile InstanceContainer instance;
    volatile Pos spawn;
    volatile StellaHubReturnPortal returnPortal;
    volatile Worlds.DynamicNpc shopNpc;

    StellaUserWorld(
            UUID ownerUserId,
            String ownerName,
            long generation,
            long seed,
            Set<SectorCoord> initialUnlocked,
            Set<SectorCoord> initialCleared,
            Map<SectorCoord, StellaSeedArea> initialAreas,
            StellaMapViewState.Store viewStore,
            Predicate<Player> tablePackReady,
            Predicate<Player> bedrockTableV3Ready,
            BiConsumer<StellaUserWorld, Collection<SectorCoord>> onMissingAreas) {
        this.ownerUserId = ownerUserId;
        this.ownerName = ownerName;
        this.generation = generation;
        this.seed = seed;
        this.viewStore = viewStore;
        this.table = new StellaMapTable(tablePackReady, bedrockTableV3Ready);
        this.onMissingAreas = onMissingAreas;
        this.unlockedSectors.addAll(initialUnlocked);
        this.clearedSectors.addAll(initialCleared);
        if (initialAreas != null && !initialAreas.isEmpty()) {
            for (var entry : initialAreas.entrySet()) {
                if (initialUnlocked.contains(entry.getKey())
                        && !SectorCoord.ORIGIN.equals(entry.getKey())
                        && entry.getValue() != null) {
                    this.sectorAreas.put(entry.getKey(), entry.getValue());
                }
            }
        }
    }

    SectorCoord location(Pos pos) {
        return table.covers(spawn, pos.withY(spawn.y()))
                ? SectorCoord.ORIGIN
                : SectorCoord.ofBlock(pos.blockX(), pos.blockZ());
    }

    synchronized StellaMapViewState.Bounds bounds() {
        if (boundsDirty) {
            cachedBounds = StellaMapViewState.Bounds.of(unlockedSectors);
            boundsDirty = false;
        }
        return cachedBounds;
    }

    boolean hasResolvedArea(SectorCoord sector) {
        return SectorCoord.ORIGIN.equals(sector)
                || obelisks.containsKey(sector)
                || sectorAreas.containsKey(sector);
    }

    /** バックグラウンド用: 未キャッシュの区画も Terra バイオームから確定して記憶する（マップロック外で計算）。 */
    StellaSeedArea resolveArea(SectorCoord sector) {
        if (SectorCoord.ORIGIN.equals(sector)) return null;
        SectorNode loaded = obelisks.get(sector);
        if (loaded != null) {
            sectorAreas.putIfAbsent(sector, loaded.area);
            return loaded.area;
        }
        StellaSeedArea cached = sectorAreas.get(sector);
        if (cached != null) return cached;
        BiomeProvider bp = biomeProvider;
        int wx = sector.x() * AREA_SAMPLE_STRIDE + (offsetChunkX << 4);
        int wz = sector.z() * AREA_SAMPLE_STRIDE + (offsetChunkZ << 4);
        StellaSeedArea resolved = StellaSeedArea.resolveForSector(
                bp, seed, wx, wz, StellaTerrainSurface.SEA_LEVEL, sector.x(), sector.z());
        StellaSeedArea prev = sectorAreas.putIfAbsent(sector, resolved);
        return prev != null ? prev : resolved;
    }

    /**
     * メイン tick スレッド用: キャッシュ済みの地形種別を即座に返す。
     * 万一未計算でも tick スレッドでは Terra バイオーム計算を行わず、裏スレッドへ予約して仮値を返す。
     */
    StellaSeedArea areaOfNonBlocking(SectorCoord sector) {
        if (SectorCoord.ORIGIN.equals(sector)) return null;
        SectorNode loaded = obelisks.get(sector);
        if (loaded != null) return loaded.area;
        StellaSeedArea cached = sectorAreas.get(sector);
        if (cached != null) return cached;
        StellaSeedArea special = StellaSeedArea.specialAreaOrNull(seed, sector.x(), sector.z());
        if (special != null) {
            sectorAreas.putIfAbsent(sector, special);
            return special;
        }
        onMissingAreas.accept(this, List.of(sector));
        return StellaSeedArea.PLAINS;
    }

    /** ロード中（バックグラウンド）に未キャッシュの解放済み区画をまとめて事前解決する。 */
    void precomputeMissingAreas(Collection<SectorCoord> sectors, BooleanSupplier aborted) {
        List<SectorCoord> missing = new ArrayList<>();
        for (SectorCoord s : sectors) {
            if (s == null || SectorCoord.ORIGIN.equals(s) || hasResolvedArea(s)) continue;
            missing.add(s);
        }
        if (missing.isEmpty()) return;
        StellaTerrainSurface.sortSpatially(missing);
        phaseLabel = "開拓エリア情報を整理中...";
        int total = missing.size();
        for (int i = 0; i < total; i++) {
            if (aborted.getAsBoolean()) return;
            resolveArea(missing.get(i));
            progressPercent = Math.min(99, 96 + ((i + 1) * 3 / total));
        }
    }

    StellaMapViewState viewOf(UUID viewerId) {
        return viewStore.getOrCreate(ownerUserId, viewerId, seed, unlockedSectors, bounds());
    }

    synchronized void ensureTableData() {
        if (!tableDataDirty) return;
        var sites = new ArrayList<StellaMapTable.Site>(unlockedSectors.size() + 1);
        sites.add(new StellaMapTable.Site(
                0, 0, null, true, sectorModifiers.getOrDefault(SectorCoord.ORIGIN, List.of())));
        List<SectorCoord> unresolved = null;
        for (SectorCoord s : unlockedSectors) {
            if (SectorCoord.ORIGIN.equals(s)) continue;
            StellaSeedArea area = cachedOrSpecialArea(s);
            if (area == null) {
                if (unresolved == null) unresolved = new ArrayList<>();
                unresolved.add(s);
                area = StellaSeedArea.PLAINS;
            }
            sites.add(new StellaMapTable.Site(
                    s.x(), s.z(), area, clearedSectors.contains(s),
                    sectorModifiers.getOrDefault(s, List.of())));
        }
        table.updateData(sites, seed);
        tableDataDirty = false;
        if (unresolved != null) {
            onMissingAreas.accept(this, unresolved);
        }
    }

    private StellaSeedArea cachedOrSpecialArea(SectorCoord sector) {
        SectorNode loaded = obelisks.get(sector);
        if (loaded != null) return loaded.area;
        StellaSeedArea cached = sectorAreas.get(sector);
        if (cached != null) return cached;
        StellaSeedArea special = StellaSeedArea.specialAreaOrNull(seed, sector.x(), sector.z());
        if (special != null) {
            sectorAreas.putIfAbsent(sector, special);
            return special;
        }
        return null;
    }

    void refreshTable() {
        SectorNode east = obelisks.get(new SectorCoord(1, 0));
        table.ensureBasePlaced(instance, spawn, east == null ? null : east.origin);
        table.pruneDistant(instance, spawn);
        Pos center = table.center(spawn);
        boolean anyNear = false;
        if (center != null) {
            for (Player player : instance.getPlayers()) {
                if (player.getPosition().distanceSquared(center) <= 22 * 22) {
                    anyNear = true;
                    break;
                }
            }
        }
        if (anyNear) {
            ensureTableData();
            for (Player player : instance.getPlayers()) {
                if (player.getPosition().distanceSquared(center) <= 22 * 22) {
                    refreshViewerTable(player);
                }
            }
        }
        if (table.radius() > 0 && (tableReceiver == null || tableReceiver.isRemoved())) {
            tableReceiver = StellaTableAim.mount(instance, center);
        }
    }

    void refreshViewerTable(Player player) {
        if (disposed || spawn == null || instance == null) return;
        ensureTableData();
        StellaMapViewState.ViewSnapshot snap = viewOf(player.getUuid()).snapshot(bounds());
        SectorCoord here = location(player.getPosition());
        table.refreshViewer(player, instance, spawn, snap, here, player.getPosition().yaw(), seed);
    }

    void clearTable() {
        table.clear();
        tableHints.clear();
        if (tableReceiver != null) {
            tableReceiver.remove();
            tableReceiver = null;
        }
    }

    synchronized void invalidateMap() {
        table.invalidate();
        tableDataDirty = true;
        boundsDirty = true;
        sharedMap = null;
        markedMaps.clear();
        unlockedVersion.incrementAndGet();
    }

    synchronized void setDestination(UUID playerId, SectorCoord goal) {
        if (goal == null) destinations.remove(playerId);
        else destinations.put(playerId, goal);
        markedMaps.remove(playerId);
    }

    synchronized MapInfo mapInfo(UUID playerId) {
        // 全解放済み区画を（未読込の遠方も含めて）メタデータのみで即座に構築する。
        if (sharedMap == null || !sharedMap.name().equals(ownerName)) {
            List<MapNode> nodes = new ArrayList<>(unlockedSectors.size() + 1);
            Pos hubPos = spawn == null ? Pos.ZERO : spawn;
            nodes.add(new MapNode(0, 0, hubPos, null, true, false,
                    SectorCoord.ORIGIN.neighbors(seed),
                    sectorModifiers.getOrDefault(SectorCoord.ORIGIN, List.of())));
            List<SectorCoord> sorted = new ArrayList<>(unlockedSectors);
            sorted.remove(SectorCoord.ORIGIN);
            sorted.sort(Comparator.comparingInt(SectorCoord::z).thenComparingInt(SectorCoord::x));
            List<SectorCoord> unresolved = null;
            for (SectorCoord s : sorted) {
                SectorNode loaded = obelisks.get(s);
                Pos pos = loaded != null
                        ? loaded.origin
                        : new Pos(s.centerBlockX() + 0.5, hubPos.y(), s.centerBlockZ() + 0.5);
                StellaSeedArea area = cachedOrSpecialArea(s);
                if (area == null) {
                    if (unresolved == null) unresolved = new ArrayList<>();
                    unresolved.add(s);
                    area = StellaSeedArea.PLAINS;
                }
                nodes.add(new MapNode(s.x(), s.z(), pos, area, clearedSectors.contains(s), false,
                        s.neighbors(seed), sectorModifiers.getOrDefault(s, List.of())));
            }
            sharedMap = new MapInfo(ownerUserId, ownerName, List.copyOf(nodes));
            markedMaps.clear();
            if (unresolved != null) {
                onMissingAreas.accept(this, unresolved);
            }
        }
        SectorCoord goal = destinations.get(playerId);
        if (goal == null) return sharedMap;
        return markedMaps.computeIfAbsent(playerId, ignored -> new MapInfo(ownerUserId, ownerName,
                sharedMap.nodes().stream()
                        .map(n -> n.x() == goal.x() && n.z() == goal.z()
                                ? new MapNode(n.x(), n.z(), n.position(), n.area(), n.cleared(), true, n.neighbors(), n.modifiers())
                                : n)
                        .toList()));
    }

    /** O(1): 指定チャンク（±1 チャンク余白込み）と重なる解放済みセクターがあるか判定する。 */
    boolean isChunkAllowed(int cx, int cz) {
        int minBx = (cx - 1) << 4;
        int maxBx = ((cx + 1) << 4) + 15;
        int minBz = (cz - 1) << 4;
        int maxBz = ((cz + 1) << 4) + 15;
        SectorCoord min = SectorCoord.ofBlock(minBx, minBz);
        SectorCoord max = SectorCoord.ofBlock(maxBx, maxBz);
        for (int sx = min.x(); sx <= max.x(); sx++) {
            for (int sz = min.z(); sz <= max.z(); sz++) {
                if (unlockedSectors.contains(new SectorCoord(sx, sz))) return true;
            }
        }
        return false;
    }

    boolean isUrgentChunk(long ck) {
        if (urgentChunks.contains(ck)) return true;
        if (urgentSectors.isEmpty()) return false;
        int cx = (int) (ck >> 32);
        int cz = (int) ck;
        for (SectorCoord sector : urgentSectors) {
            if (cx >= sector.minChunkX() && cx <= sector.maxChunkX()
                    && cz >= sector.minChunkZ() && cz <= sector.maxChunkZ()) {
                return true;
            }
        }
        return false;
    }

    /** 初回生成対象となる原点＋隣接セクター（|x|,|z| <= 1）を返す。 */
    List<SectorCoord> initialSectors() {
        List<SectorCoord> sectors = new ArrayList<>();
        for (SectorCoord sector : unlockedSectors) {
            if (Math.abs(sector.x()) <= 1 && Math.abs(sector.z()) <= 1) {
                sectors.add(sector);
            }
        }
        return sectors;
    }

    /** 初回生成時は広場と直近セクター本体（最大 16 チャンク）だけを原点に近い順で先読みする。 */
    List<Long> requiredInitialChunks(Collection<SectorCoord> sectors) {
        Set<Long> unique = new HashSet<>();
        // 原点広場（半径 9 ブロック）の 4 チャンクは必ず含める。
        for (int cx = -1; cx <= 0; cx++) {
            for (int cz = -1; cz <= 0; cz++) {
                unique.add(StellaTerraGenerator.chunkKey(cx, cz));
            }
        }
        for (SectorCoord sector : sectors) {
            for (int cx = sector.minChunkX(); cx <= sector.maxChunkX(); cx++) {
                for (int cz = sector.minChunkZ(); cz <= sector.maxChunkZ(); cz++) {
                    unique.add(StellaTerraGenerator.chunkKey(cx, cz));
                }
            }
        }
        List<Long> ordered = new ArrayList<>(unique);
        ordered.sort(Comparator.comparingInt((Long ck) -> {
            long raw = ck;
            int cx = (int) (raw >> 32);
            int cz = (int) raw;
            return cx * cx + cz * cz;
        }).thenComparingInt(ck -> (int) (ck >> 32)).thenComparingInt(ck -> (int) ck.longValue()));
        return ordered;
    }

    /** O(1): 座標の周囲 margin 内に解放済み区画が含まれるか判定する。 */
    boolean isWithinUnlockedWithMargin(double x, double z, double margin) {
        int minBx = (int) Math.floor(x - margin);
        int maxBx = (int) Math.floor(x + margin);
        int minBz = (int) Math.floor(z - margin);
        int maxBz = (int) Math.floor(z + margin);
        SectorCoord min = SectorCoord.ofBlock(minBx, minBz);
        SectorCoord max = SectorCoord.ofBlock(maxBx, maxBz);
        for (int sx = min.x(); sx <= max.x(); sx++) {
            for (int sz = min.z(); sz <= max.z(); sz++) {
                if (unlockedSectors.contains(new SectorCoord(sx, sz))) return true;
            }
        }
        return false;
    }

    boolean isTouchingLockedEdge(double x, double z, double threshold) {
        SectorCoord sector = SectorCoord.ofBlock((int) Math.floor(x), (int) Math.floor(z));
        if (!unlockedSectors.contains(sector)) return true;
        double eastEdge = sector.maxBlockX() + 1.0;
        double westEdge = sector.minBlockX();
        double southEdge = sector.maxBlockZ() + 1.0;
        double northEdge = sector.minBlockZ();
        if (eastEdge - x <= threshold && !unlockedSectors.contains(new SectorCoord(sector.x() + 1, sector.z()))) {
            return true;
        }
        if (x - westEdge <= threshold && !unlockedSectors.contains(new SectorCoord(sector.x() - 1, sector.z()))) {
            return true;
        }
        if (southEdge - z <= threshold && !unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() + 1))) {
            return true;
        }
        return z - northEdge <= threshold && !unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() - 1));
    }

    Pos clampToNearestUnlocked(Pos pos) {
        double bestDistSq = Double.MAX_VALUE;
        double bestX = 0.5;
        double bestZ = 0.5;
        for (SectorCoord sector : unlockedSectors) {
            double minX = sector.minBlockX() + 0.5;
            double maxX = sector.maxBlockX() + 0.5;
            double minZ = sector.minBlockZ() + 0.5;
            double maxZ = sector.maxBlockZ() + 0.5;
            double cx = Math.max(minX, Math.min(maxX, pos.x()));
            double cz = Math.max(minZ, Math.min(maxZ, pos.z()));
            double dx = pos.x() - cx;
            double dz = pos.z() - cz;
            double distSq = dx * dx + dz * dz;
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                bestX = cx;
                bestZ = cz;
            }
        }
        return pos.withX(bestX).withZ(bestZ);
    }
}
