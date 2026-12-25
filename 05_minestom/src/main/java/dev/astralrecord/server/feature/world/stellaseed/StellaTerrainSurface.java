package dev.astralrecord.server.feature.world.stellaseed;

import com.dfsek.terra.api.world.biome.generation.BiomeProvider;
import com.dfsek.terra.api.world.chunk.generation.ChunkGenerator;
import com.dfsek.terra.api.world.chunk.generation.ProtoChunk;
import com.dfsek.terra.api.world.info.WorldProperties;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/**
 * ステラシード空間の初期広場整地、地表探索、陸地オフセット決定、地下落下検知、
 * および未解放境界パーティクル送出を担う地形ユーティリティ。
 */
final class StellaTerrainSurface {
    static final int MIN_Y = -64;
    static final int MAX_Y = 320;
    static final int SEA_LEVEL = 63;

    private StellaTerrainSurface() {}

    /** (0, 0) が海や急崖にならないよう、チャンク内 5 点の陸地・平坦度を評価してオフセットを決定的に探索する。 */
    static int[] findDryLandOffset(
            StellaSeedTerraPlatform platform,
            ChunkGenerator generator,
            BiomeProvider biomeProvider,
            long seed,
            BooleanSupplier aborted) {
        WorldProperties props = new StellaTerraGenerator.SimpleWorldProperties(seed);
        Block[][] columns = new Block[StellaTerraGenerator.ProbeProtoChunk.SAMPLE_POINTS.length][MAX_Y - MIN_Y];
        ProtoChunk probe = new StellaTerraGenerator.ProbeProtoChunk(platform, columns);
        int[] bestOffset = {0, 0};
        int bestScore = Integer.MAX_VALUE;
        int bestDryCount = 0;
        for (int attempt = 0; attempt < 25; attempt++) {
            if (aborted.getAsBoolean()) return bestOffset;
            int offsetX = attempt == 0 ? 0 : ((attempt % 5) - 2) * 16;
            int offsetZ = attempt == 0 ? 0 : ((attempt / 5) - 2) * 16;
            for (Block[] col : columns) Arrays.fill(col, Block.AIR);
            StellaTerraGenerator.runOnWorker(true, () -> {
                if (!aborted.getAsBoolean()) {
                    generator.generateChunkData(probe, props, biomeProvider, offsetX, offsetZ);
                }
                return null;
            });
            if (aborted.getAsBoolean()) return bestOffset;

            int dryCount = 0;
            int minY = MAX_Y;
            int maxY = MIN_Y;
            for (Block[] col : columns) {
                for (int y = MAX_Y - 1; y >= SEA_LEVEL; y--) {
                    Block block = col[y - MIN_Y];
                    if (block.air()) continue;
                    if (block.solid() && !block.liquid() && !block.compare(Block.WATER) && !block.compare(Block.LAVA)) {
                        dryCount++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                    break;
                }
            }
            if (dryCount == columns.length) {
                int relief = maxY - minY;
                if (relief <= 6) {
                    return new int[] {offsetX, offsetZ};
                }
                if (relief < bestScore) {
                    bestScore = relief;
                    bestOffset = new int[] {offsetX, offsetZ};
                }
            } else if (bestScore == Integer.MAX_VALUE && dryCount > bestDryCount) {
                bestDryCount = dryCount;
                bestOffset = new int[] {offsetX, offsetZ};
            }
        }
        return bestOffset;
    }

    /** 草・花・雪レイヤー・葉・原木など地表本体ではない植生・樹冠ブロックかを判定する。 */
    static boolean isVegetationOrCanopy(Block block) {
        if (block == null || block.air() || !block.solid()) return true;
        if (block.compare(Block.SNOW) || block.compare(Block.MOSS_CARPET)
                || block.compare(Block.BAMBOO) || block.compare(Block.SHROOMLIGHT)
                || block.compare(Block.MANGROVE_ROOTS) || block.compare(Block.MUDDY_MANGROVE_ROOTS)) {
            return true;
        }
        String name = block.key().value();
        return name.endsWith("_leaves") || name.endsWith("_log") || name.endsWith("_wood")
                || name.endsWith("_stem") || name.endsWith("_hyphae") || name.endsWith("_wart_block")
                || name.endsWith("_mushroom_block") || name.equals("mushroom_stem")
                || name.contains("azalea") || name.contains("bee_nest");
    }

    /**
     * 青空直下の最上位地表高さを返す。
     * 草・花・雪レイヤー・木の葉や幹は読み飛ばし、最初に当たった自然地面ブロックで必ず停止する。
     */
    static int findOpenSkySurfaceY(Instance instance, int x, int z) {
        for (int y = MAX_Y - 10; y >= SEA_LEVEL - 4; y--) {
            Block block = instance.getBlock(x, y, z);
            if (block.air()) continue;
            if (block.liquid()) {
                return Math.max(SEA_LEVEL + 1, y + 1);
            }
            if (isVegetationOrCanopy(block)) continue;
            return y + 1;
        }
        return SEA_LEVEL + 2;
    }

    /**
     * スポーン地点 (0, 0) と帰還ゲート (0, -5) を同一高さで収める半径 7 の安全な初期広場を整地する。
     * 上空は青空まで完全クリアし、下方向は基礎柱を伸ばして浮きを防止、外縁は歩ける段差へならす。
     */
    static void buildOriginHubPlaza(Instance instance, int floorY) {
        for (int dx = -9; dx <= 9; dx++) {
            for (int dz = -9; dz <= 9; dz++) {
                int distSq = dx * dx + dz * dz;
                if (distSq > 90) continue;
                if (!instance.isChunkLoaded(dx >> 4, dz >> 4)) continue;

                if (distSq <= 50) {
                    // 広場本体（半径7）: 同じ高さの床＋下方向基礎＋青空までの完全クリア。
                    Block floor;
                    if (distSq <= 4 || (dx == 0 && Math.abs(dz + 5) <= 1)) {
                        floor = Block.POLISHED_DEEPSLATE;
                    } else if ((Math.abs(dx) == 5 && dz == 0) || (dx == 0 && Math.abs(dz) == 5)) {
                        floor = Block.SEA_LANTERN;
                    } else if (((dx + dz) & 1) == 0) {
                        floor = Block.STONE_BRICKS;
                    } else {
                        floor = Block.MOSSY_STONE_BRICKS;
                    }
                    instance.setBlock(dx, floorY, dz, floor);
                    for (int down = 1; down <= 20; down++) {
                        int y = floorY - down;
                        if (y < MIN_Y + 2) break;
                        Block below = instance.getBlock(dx, y, dz);
                        if (below.solid() && !below.liquid()) break;
                        instance.setBlock(dx, y, dz, (down <= 2) ? Block.STONE_BRICKS : Block.COBBLESTONE);
                    }
                    for (int y = floorY + 1; y < MAX_Y - 1; y++) {
                        if (!instance.getBlock(dx, y, dz).air()) {
                            instance.setBlock(dx, y, dz, Block.AIR);
                        }
                    }
                } else {
                    // 外縁リング（半径 7〜9.5）: 頭上の木・崖壁を取り払い四方へスムーズに歩けるようにする。
                    for (int dy = 1; dy <= 6; dy++) {
                        int y = floorY + dy;
                        if (y >= MAX_Y - 1) break;
                        if (!instance.getBlock(dx, y, dz).air()) {
                            instance.setBlock(dx, y, dz, Block.AIR);
                        }
                    }
                    // 広場すぐ外が深い落ち込みになっている場合は 1 段低いステップを敷いて落下を防ぐ。
                    Block belowEdge = instance.getBlock(dx, floorY - 1, dz);
                    if (belowEdge.air() || belowEdge.liquid() || !belowEdge.solid()) {
                        instance.setBlock(dx, floorY - 1, dz, Block.MOSSY_STONE_BRICKS);
                        for (int down = 2; down <= 12; down++) {
                            int y = floorY - down;
                            if (y < MIN_Y + 2) break;
                            Block b = instance.getBlock(dx, y, dz);
                            if (b.solid() && !b.liquid()) break;
                            instance.setBlock(dx, y, dz, Block.COBBLESTONE);
                        }
                    }
                }
            }
        }
    }

    static boolean isSafeLanding(Instance instance, Pos pos) {
        return instance.isChunkLoaded(pos.chunkX(), pos.chunkZ())
                && instance.getBlock(pos.sub(0, 1, 0)).solid()
                && !instance.getBlock(pos).solid()
                && !instance.getBlock(pos.add(0, 1, 0)).solid();
    }

    /** 深い縦穴・地下洞窟へ落ち込んで自力脱出できない状態かを判定する（クリエイティブ／スペクテイターは除外）。 */
    static boolean isTrappedUnderground(Pos spawn, InstanceContainer instance, Player player, Pos pos) {
        GameMode mode = player.getGameMode();
        if (mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR) return false;
        if (pos.y() < MIN_Y + 4) return true;
        if (pos.y() < SEA_LEVEL - 14) return true;
        if (spawn == null || instance == null) return false;
        if (pos.y() >= spawn.y() - 18.0) return false;
        int bx = pos.blockX();
        int by = pos.blockY();
        int bz = pos.blockZ();
        if (!instance.isChunkLoaded(bx >> 4, bz >> 4)) return false;
        int solidCeilingCount = 0;
        for (int dy = 3; dy <= 28; dy++) {
            int checkY = by + dy;
            if (checkY >= MAX_Y - 1) break;
            Block overhead = instance.getBlock(bx, checkY, bz);
            if (!overhead.air() && overhead.solid() && !overhead.liquid() && !isVegetationOrCanopy(overhead)) {
                if (++solidCeilingCount >= 2) return true;
            }
        }
        return false;
    }

    /** 未解放境界の 5 ブロック以内へ近づいたプレイヤーへ控えめな境界パーティクルを表示する。 */
    static void emitNearBoundaryParticles(Set<SectorCoord> unlockedSectors, Player player) {
        Pos pos = player.getPosition();
        SectorCoord sector = SectorCoord.ofBlock(pos.blockX(), pos.blockZ());
        if (!unlockedSectors.contains(sector)) return;
        List<ServerPacket> packets = null;
        double eastEdge = sector.maxBlockX() + 1.0;
        double westEdge = sector.minBlockX();
        double southEdge = sector.maxBlockZ() + 1.0;
        double northEdge = sector.minBlockZ();
        if (eastEdge - pos.x() <= 5.0 && !unlockedSectors.contains(new SectorCoord(sector.x() + 1, sector.z()))) {
            packets = addParticle(packets, new ParticlePacket(Particle.END_ROD,
                    new Pos(eastEdge, pos.y() + 1.4, pos.z()), new Vec(0.08, 1.2, 1.6), 0.01f, 3));
        }
        if (pos.x() - westEdge <= 5.0 && !unlockedSectors.contains(new SectorCoord(sector.x() - 1, sector.z()))) {
            packets = addParticle(packets, new ParticlePacket(Particle.END_ROD,
                    new Pos(westEdge, pos.y() + 1.4, pos.z()), new Vec(0.08, 1.2, 1.6), 0.01f, 3));
        }
        if (southEdge - pos.z() <= 5.0 && !unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() + 1))) {
            packets = addParticle(packets, new ParticlePacket(Particle.END_ROD,
                    new Pos(pos.x(), pos.y() + 1.4, southEdge), new Vec(1.6, 1.2, 0.08), 0.01f, 3));
        }
        if (pos.z() - northEdge <= 5.0 && !unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() - 1))) {
            packets = addParticle(packets, new ParticlePacket(Particle.END_ROD,
                    new Pos(pos.x(), pos.y() + 1.4, northEdge), new Vec(1.6, 1.2, 0.08), 0.01f, 3));
        }
        if (packets != null) player.sendPackets(packets);
    }

    private static List<ServerPacket> addParticle(List<ServerPacket> list, ServerPacket packet) {
        if (list == null) list = new ArrayList<>(2);
        list.add(packet);
        return list;
    }

    /** Terra 内部のバイオームチャンクキャッシュ局所性を高めるため、4x4 セクターブロック単位で並べる。 */
    static void sortSpatially(List<SectorCoord> sectors) {
        sectors.sort(Comparator.comparingInt((SectorCoord s) -> s.x() >> 2)
                .thenComparingInt(s -> s.z() >> 2)
                .thenComparingInt(SectorCoord::z)
                .thenComparingInt(SectorCoord::x));
    }
}
