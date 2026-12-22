package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;

/**
 * ステラシードの未解放外周バリア（実体 BARRIER）と統合版向け可視フェイク壁を管理するコントローラ。
 * 実行時のバリア更新を 1 tick あたり一定列数へ分割適用し、解放直後の MSPT スパイクを防ぐ。
 */
final class StellaBarrierController {
    private static final int BEDROCK_WALL_LOCAL_SPAN = 14;
    private static final int BEDROCK_WALL_HEIGHT = 7;
    private static final int URGENT_PLAYER_RADIUS = 24;
    private static final int MAX_COLUMNS_PER_TICK = 96;

    private record BedrockWallCursor(int blockX, int blockY, int blockZ, long unlockedVersion) {}

    private final Set<Long> sealedColumns = ConcurrentHashMap.newKeySet();
    private final Map<BlockVec, Block> sealedNonAirBlocks = new ConcurrentHashMap<>();
    private final LinkedHashMap<Long, Boolean> pendingTargets = new LinkedHashMap<>();
    private final Map<UUID, Set<BlockVec>> bedrockFakeWalls = new ConcurrentHashMap<>();
    private final Map<UUID, BedrockWallCursor> bedrockCursors = new ConcurrentHashMap<>();

    /** 初回ワールド生成時など、プレイヤー入場前に全対象列を即時同期する。 */
    synchronized void syncImmediate(
            InstanceContainer instance, Set<SectorCoord> unlockedSectors,
            Pos spawn, Collection<SectorCoord> focus) {
        if (instance == null || focus == null || focus.isEmpty()) return;
        Set<Long> desiredColumns = new HashSet<>();
        Set<Long> touchedColumns = new HashSet<>();
        collectBoundaryColumns(instance, unlockedSectors, focus, desiredColumns, touchedColumns);
        int minWallY = minWallY();
        int maxWallY = maxWallY(spawn);
        for (long colKey : touchedColumns) {
            boolean wantSeal = desiredColumns.contains(colKey);
            pendingTargets.remove(colKey);
            if (wantSeal != sealedColumns.contains(colKey)) {
                applyColumn(instance, colKey, wantSeal, minWallY, maxWallY);
            }
        }
    }

    /**
     * 実行中の解放・読込時に差分列をキューへ積む。
     * オンラインのプレイヤー近傍（24ブロック以内）の列だけは即時適用し、歩行中の引っ掛かりを防ぐ。
     */
    synchronized void enqueueSync(
            InstanceContainer instance, Set<SectorCoord> unlockedSectors,
            Pos spawn, Collection<SectorCoord> focus, Collection<Player> players) {
        if (instance == null || focus == null || focus.isEmpty()) return;
        Set<Long> desiredColumns = new HashSet<>();
        Set<Long> touchedColumns = new HashSet<>();
        collectBoundaryColumns(instance, unlockedSectors, focus, desiredColumns, touchedColumns);
        if (touchedColumns.isEmpty()) return;
        int minWallY = minWallY();
        int maxWallY = maxWallY(spawn);
        for (long colKey : touchedColumns) {
            boolean wantSeal = desiredColumns.contains(colKey);
            int x = (int) (colKey >> 32);
            int z = (int) colKey;
            if (isNearAnyPlayer(players, x, z, URGENT_PLAYER_RADIUS)) {
                pendingTargets.remove(colKey);
                if (wantSeal != sealedColumns.contains(colKey)) {
                    applyColumn(instance, colKey, wantSeal, minWallY, maxWallY);
                }
            } else if (wantSeal != sealedColumns.contains(colKey)) {
                pendingTargets.put(colKey, wantSeal);
            } else {
                pendingTargets.remove(colKey);
            }
        }
    }

    /** 毎 tick 一定列数だけキューから取り出して実体 BARRIER を更新する。 */
    synchronized void drainBudget(InstanceContainer instance, Pos spawn) {
        if (instance == null || pendingTargets.isEmpty()) return;
        int minWallY = minWallY();
        int maxWallY = maxWallY(spawn);
        int budget = MAX_COLUMNS_PER_TICK;
        Iterator<Map.Entry<Long, Boolean>> it = pendingTargets.entrySet().iterator();
        while (budget-- > 0 && it.hasNext()) {
            Map.Entry<Long, Boolean> entry = it.next();
            it.remove();
            applyColumn(instance, entry.getKey(), entry.getValue(), minWallY, maxWallY);
        }
    }

    /** チャンクがアンロードされた際、そのチャンクに属するバリア追跡データを解放してメモリ肥大を防ぐ。 */
    synchronized void onChunkUnloaded(int cx, int cz) {
        sealedColumns.removeIf(colKey -> isColumnInChunk(colKey, cx, cz));
        sealedNonAirBlocks.keySet().removeIf(bv -> (bv.blockX() >> 4) == cx && (bv.blockZ() >> 4) == cz);
        pendingTargets.keySet().removeIf(colKey -> isColumnInChunk(colKey, cx, cz));
    }

    private static boolean isColumnInChunk(long colKey, int cx, int cz) {
        return (((int) (colKey >> 32)) >> 4) == cx && (((int) colKey) >> 4) == cz;
    }

    /** 統合版プレイヤー近傍の未解放境界へ半透明ガラスのフェイク壁を差分送信する（移動・解放変化時のみ再計算）。 */
    void syncBedrockFakeWall(
            InstanceContainer instance, Set<SectorCoord> unlockedSectors,
            long unlockedVersion, Player player, boolean force) {
        if (instance == null || player == null) return;
        Pos pos = player.getPosition();
        int px = pos.blockX();
        int py = pos.blockY();
        int pz = pos.blockZ();
        BedrockWallCursor nextCursor = new BedrockWallCursor(px, py, pz, unlockedVersion);
        if (!force && nextCursor.equals(bedrockCursors.get(player.getUuid()))) {
            return;
        }
        bedrockCursors.put(player.getUuid(), nextCursor);

        int baseY = Math.max(StellaTerraGenerator.MIN_Y + 1, py - 1);
        Set<BlockVec> desired = new HashSet<>();
        int maxDist = BEDROCK_WALL_LOCAL_SPAN + 4;

        SectorCoord minSec = SectorCoord.ofBlock(px - maxDist, pz - maxDist);
        SectorCoord maxSec = SectorCoord.ofBlock(px + maxDist, pz + maxDist);
        for (int sx = minSec.x(); sx <= maxSec.x(); sx++) {
            for (int sz = minSec.z(); sz <= maxSec.z(); sz++) {
                SectorCoord sector = new SectorCoord(sx, sz);
                if (!unlockedSectors.contains(sector)) continue;
                int minX = sector.minBlockX();
                int maxX = sector.maxBlockX();
                int minZ = sector.minBlockZ();
                int maxZ = sector.maxBlockZ();
                if (!unlockedSectors.contains(new SectorCoord(sector.x() + 1, sector.z()))
                        && Math.abs((maxX + 1) - px) <= maxDist) {
                    collectWallColumn(unlockedSectors, instance, maxX + 1,
                            Math.max(minZ - 1, pz - BEDROCK_WALL_LOCAL_SPAN),
                            Math.min(maxZ + 1, pz + BEDROCK_WALL_LOCAL_SPAN), true, baseY, desired);
                }
                if (!unlockedSectors.contains(new SectorCoord(sector.x() - 1, sector.z()))
                        && Math.abs((minX - 1) - px) <= maxDist) {
                    collectWallColumn(unlockedSectors, instance, minX - 1,
                            Math.max(minZ - 1, pz - BEDROCK_WALL_LOCAL_SPAN),
                            Math.min(maxZ + 1, pz + BEDROCK_WALL_LOCAL_SPAN), true, baseY, desired);
                }
                if (!unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() + 1))
                        && Math.abs((maxZ + 1) - pz) <= maxDist) {
                    collectWallColumn(unlockedSectors, instance, maxZ + 1,
                            Math.max(minX - 1, px - BEDROCK_WALL_LOCAL_SPAN),
                            Math.min(maxX + 1, px + BEDROCK_WALL_LOCAL_SPAN), false, baseY, desired);
                }
                if (!unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() - 1))
                        && Math.abs((minZ - 1) - pz) <= maxDist) {
                    collectWallColumn(unlockedSectors, instance, minZ - 1,
                            Math.max(minX - 1, px - BEDROCK_WALL_LOCAL_SPAN),
                            Math.min(maxX + 1, px + BEDROCK_WALL_LOCAL_SPAN), false, baseY, desired);
                }
            }
        }

        Set<BlockVec> previous = bedrockFakeWalls.computeIfAbsent(player.getUuid(), ignored -> new HashSet<>());
        List<ServerPacket> packets = new ArrayList<>();
        for (BlockVec old : previous) {
            if (!desired.contains(old) && instance.isChunkLoaded(old)) {
                packets.add(new BlockChangePacket(old, instance.getBlock(old)));
            }
        }
        for (BlockVec next : desired) {
            if (!previous.contains(next)) {
                Block fake = ((next.blockX() + next.blockY() + next.blockZ()) & 1) == 0
                        ? Block.CYAN_STAINED_GLASS
                        : Block.LIGHT_BLUE_STAINED_GLASS;
                packets.add(new BlockChangePacket(next, fake));
            }
        }
        previous.clear();
        previous.addAll(desired);
        if (!packets.isEmpty()) {
            player.sendPackets(packets);
        }
    }

    void forgetPlayer(UUID playerId) {
        bedrockFakeWalls.remove(playerId);
        bedrockCursors.remove(playerId);
    }

    synchronized void clearAll() {
        sealedColumns.clear();
        sealedNonAirBlocks.clear();
        pendingTargets.clear();
        bedrockFakeWalls.clear();
        bedrockCursors.clear();
    }

    private static void collectBoundaryColumns(
            InstanceContainer instance, Set<SectorCoord> unlockedSectors, Collection<SectorCoord> focus,
            Set<Long> desiredColumns, Set<Long> touchedColumns) {
        Set<SectorCoord> scope = new HashSet<>(focus.size() * 2);
        for (SectorCoord s : focus) {
            scope.add(s);
            for (SectorCoord n : s.cardinalNeighbors()) {
                if (unlockedSectors.contains(n)) scope.add(n);
            }
        }
        for (SectorCoord sector : scope) {
            if (!instance.isChunkLoaded(sector.centerBlockX() >> 4, sector.centerBlockZ() >> 4)) continue;
            int minX = sector.minBlockX();
            int maxX = sector.maxBlockX();
            int minZ = sector.minBlockZ();
            int maxZ = sector.maxBlockZ();
            boolean lockEast = !unlockedSectors.contains(new SectorCoord(sector.x() + 1, sector.z()));
            boolean lockWest = !unlockedSectors.contains(new SectorCoord(sector.x() - 1, sector.z()));
            boolean lockSouth = !unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() + 1));
            boolean lockNorth = !unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() - 1));
            for (int z = minZ - 1; z <= maxZ + 1; z++) {
                long e = columnKey(maxX + 1, z);
                touchedColumns.add(e);
                if (lockEast && !isUnlockedBlock(unlockedSectors, maxX + 1, z)) desiredColumns.add(e);
                long w = columnKey(minX - 1, z);
                touchedColumns.add(w);
                if (lockWest && !isUnlockedBlock(unlockedSectors, minX - 1, z)) desiredColumns.add(w);
            }
            for (int x = minX - 1; x <= maxX + 1; x++) {
                long s = columnKey(x, maxZ + 1);
                touchedColumns.add(s);
                if (lockSouth && !isUnlockedBlock(unlockedSectors, x, maxZ + 1)) desiredColumns.add(s);
                long n = columnKey(x, minZ - 1);
                touchedColumns.add(n);
                if (lockNorth && !isUnlockedBlock(unlockedSectors, x, minZ - 1)) desiredColumns.add(n);
            }
        }
    }

    private void applyColumn(InstanceContainer instance, long colKey, boolean seal, int minWallY, int maxWallY) {
        int x = (int) (colKey >> 32);
        int z = (int) colKey;
        Chunk chunk = instance.getChunk(x >> 4, z >> 4);
        if (chunk == null) return;
        if (!seal) {
            if (!sealedColumns.remove(colKey)) return;
            for (int y = minWallY; y < maxWallY; y++) {
                BlockVec bv = new BlockVec(x, y, z);
                Block savedNonAir = sealedNonAirBlocks.remove(bv);
                if (instance.getBlock(x, y, z).compare(Block.BARRIER)) {
                    instance.setBlock(x, y, z, savedNonAir != null ? savedNonAir : Block.AIR);
                }
            }
        } else {
            if (!sealedColumns.add(colKey)) return;
            for (int y = minWallY; y < maxWallY; y++) {
                Block current = instance.getBlock(x, y, z);
                if (current.compare(Block.BARRIER)) continue;
                if (current.air()) {
                    instance.setBlock(x, y, z, Block.BARRIER);
                } else if (!current.solid() || current.liquid()) {
                    sealedNonAirBlocks.put(new BlockVec(x, y, z), current);
                    instance.setBlock(x, y, z, Block.BARRIER);
                }
            }
        }
    }

    private static void collectWallColumn(
            Set<SectorCoord> unlockedSectors, Instance instance, int fixedCoord, int start, int end,
            boolean fixedIsX, int baseY, Set<BlockVec> out) {
        for (int along = start; along <= end; along++) {
            int x = fixedIsX ? fixedCoord : along;
            int z = fixedIsX ? along : fixedCoord;
            if (isUnlockedBlock(unlockedSectors, x, z)) continue;
            if (!instance.isChunkLoaded(x >> 4, z >> 4)) continue;
            for (int dy = 0; dy < BEDROCK_WALL_HEIGHT; dy++) {
                int y = baseY + dy;
                if (y < StellaTerraGenerator.MIN_Y || y >= StellaTerraGenerator.MAX_Y) continue;
                Block current = instance.getBlock(x, y, z);
                if (current.air() || current.compare(Block.BARRIER)) {
                    out.add(new BlockVec(x, y, z));
                }
            }
        }
    }

    private static boolean isUnlockedBlock(Set<SectorCoord> unlockedSectors, int bx, int bz) {
        return unlockedSectors.contains(SectorCoord.ofBlock(bx, bz));
    }

    private static boolean isNearAnyPlayer(Collection<Player> players, int x, int z, int radius) {
        if (players == null || players.isEmpty()) return false;
        for (Player p : players) {
            if (!p.isOnline()) continue;
            Pos pos = p.getPosition();
            if (Math.abs(pos.blockX() - x) <= radius && Math.abs(pos.blockZ() - z) <= radius) {
                return true;
            }
        }
        return false;
    }

    private static int minWallY() {
        return Math.max(StellaTerraGenerator.MIN_Y, StellaTerraGenerator.SEA_LEVEL - 12);
    }

    private static int maxWallY(Pos spawn) {
        int baseSpawnY = spawn == null ? StellaTerraGenerator.SEA_LEVEL + 8 : spawn.blockY();
        return Math.min(StellaTerraGenerator.MAX_Y, baseSpawnY + 48);
    }

    private static long columnKey(int x, int z) {
        return (((long) x) << 32) | (z & 0xffffffffL);
    }
}
