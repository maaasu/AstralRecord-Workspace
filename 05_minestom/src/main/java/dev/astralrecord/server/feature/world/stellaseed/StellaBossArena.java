package dev.astralrecord.server.feature.world.stellaseed;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minestom.server.color.Color;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/**
 * ステラシード挑戦マップのボスフィールド円形バリア封鎖・復元と、
 * アリーナ内外判定・合流座標および地表探索ユーティリティを担う補助クラス。
 */
final class StellaBossArena {
    // ボスフィールド（全バイオーム半径 16〜18m 程度）の内側へ入った時点で起動し、外周バリアで封鎖する。
    static final int ARENA_RADIUS = 17;
    static final int ARENA_RADIUS_SQUARED = ARENA_RADIUS * ARENA_RADIUS;
    static final double BOSS_LIMIT = ARENA_RADIUS - 1.0;
    static final double ENTRY_RADIUS = 14.0;
    static final double OUTER_WARP_RADIUS = ARENA_RADIUS + 3.0;
    static final double TRIGGER_RADIUS_SQUARED = 15.0 * 15.0;
    private static final int WALL_BELOW = 5;
    private static final int WALL_HEIGHT = 12;
    static final double MIN_Y_OFFSET = -6.0;
    static final double MAX_Y_OFFSET = WALL_HEIGHT - 1.0;
    private static final int RING_PARTICLE_POINTS = 16;
    private static final double RING_PARTICLE_RANGE_SQ = 48.0 * 48.0;

    private final Set<BlockVec> placedAirBarriers = new HashSet<>();
    private final Map<BlockVec, Block> savedNonAirBlocks = new HashMap<>();
    private volatile Pos center;
    private volatile boolean sealed;

    synchronized void seal(InstanceContainer instance, Pos bossPos) {
        if (sealed || instance == null || bossPos == null) return;
        sealed = true;
        center = bossPos;
        int cx = bossPos.blockX();
        int cz = bossPos.blockZ();
        int floorY = bossPos.blockY() - 1;
        int minY = Math.max(-60, floorY - WALL_BELOW);
        int maxY = Math.min(316, floorY + WALL_HEIGHT);
        int r = ARENA_RADIUS;
        int rSq = r * r;

        for (int dx = -r - 1; dx <= r + 1; dx++) {
            for (int dz = -r - 1; dz <= r + 1; dz++) {
                int x = cx + dx;
                int z = cz + dz;
                if (!instance.isChunkLoaded(x >> 4, z >> 4)) continue;
                boolean inside = (dx * dx + dz * dz) < rSq;
                if (inside) {
                    placeBarrier(instance, x, maxY, z);
                } else if (hasInsideNeighbor8(dx, dz, rSq)) {
                    for (int y = minY; y <= maxY; y++) {
                        placeBarrier(instance, x, y, z);
                    }
                }
            }
        }
        emitBurst(instance, bossPos);
    }

    synchronized void unseal(InstanceContainer instance) {
        if (!sealed) return;
        sealed = false;
        center = null;
        if (instance != null) {
            for (BlockVec bv : placedAirBarriers) {
                if (instance.isChunkLoaded(bv) && instance.getBlock(bv).compare(Block.BARRIER)) {
                    instance.setBlock(bv, Block.AIR);
                }
            }
            for (Map.Entry<BlockVec, Block> entry : savedNonAirBlocks.entrySet()) {
                BlockVec bv = entry.getKey();
                if (instance.isChunkLoaded(bv) && instance.getBlock(bv).compare(Block.BARRIER)) {
                    instance.setBlock(bv, entry.getValue());
                }
            }
        }
        placedAirBarriers.clear();
        savedNonAirBlocks.clear();
    }

    void emitRing(List<Player> players, int tick) {
        Pos c = center;
        if (!sealed || c == null || players.isEmpty()) return;
        double phase = (tick * 0.04) % (Math.PI * 2.0);
        Particle dust = Particle.DUST.withProperties(new Color(0xC084FC), 0.9f);
        List<Player> nearby = new ArrayList<>();
        for (Player player : players) {
            if (player.isOnline() && horizontalDistanceSquared(player.getPosition(), c) <= RING_PARTICLE_RANGE_SQ) {
                nearby.add(player);
            }
        }
        if (nearby.isEmpty()) return;
        double baseY = c.y() + 1.0;
        for (int i = 0; i < RING_PARTICLE_POINTS; i++) {
            double angle = phase + (Math.PI * 2.0 * i) / RING_PARTICLE_POINTS;
            double px = c.x() + Math.cos(angle) * ARENA_RADIUS;
            double pz = c.z() + Math.sin(angle) * ARENA_RADIUS;
            ServerPacket packet = new ParticlePacket(dust, false, false, px, baseY, pz, 0.12f, 0.45f, 0.12f, 0.0f, 1);
            for (Player player : nearby) {
                player.sendPacket(packet);
            }
        }
    }

    private void placeBarrier(InstanceContainer instance, int x, int y, int z) {
        Block current = instance.getBlock(x, y, z);
        if (current.compare(Block.BARRIER)) return;
        BlockVec bv = new BlockVec(x, y, z);
        if (current.air()) {
            instance.setBlock(x, y, z, Block.BARRIER);
            placedAirBarriers.add(bv);
        } else if (!current.solid() || current.liquid()) {
            savedNonAirBlocks.put(bv, current);
            instance.setBlock(x, y, z, Block.BARRIER);
        }
    }

    private static boolean hasInsideNeighbor8(int dx, int dz, int rSq) {
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                if (ox == 0 && oz == 0) continue;
                int nx = dx + ox;
                int nz = dz + oz;
                if (nx * nx + nz * nz < rSq) return true;
            }
        }
        return false;
    }

    private static void emitBurst(InstanceContainer instance, Pos c) {
        Collection<Player> viewers = instance.getPlayers();
        if (viewers.isEmpty()) return;
        Particle dust = Particle.DUST.withProperties(new Color(0xC084FC), 1.3f);
        for (int i = 0; i < 32; i++) {
            double angle = (Math.PI * 2.0 * i) / 32.0;
            double px = c.x() + Math.cos(angle) * ARENA_RADIUS;
            double pz = c.z() + Math.sin(angle) * ARENA_RADIUS;
            ServerPacket packet = new ParticlePacket(dust, false, false, px, c.y() + 1.2, pz, 0.1f, 0.9f, 0.1f, 0.0f, 2);
            for (Player viewer : viewers) {
                if (viewer.isOnline() && horizontalDistanceSquared(viewer.getPosition(), c) <= RING_PARTICLE_RANGE_SQ) {
                    viewer.sendPacket(packet);
                }
            }
        }
    }

    static boolean isWithinBossTrigger(Pos center, Pos pos) {
        return horizontalDistanceSquared(pos, center) <= TRIGGER_RADIUS_SQUARED
                && pos.y() >= center.y() + MIN_Y_OFFSET
                && pos.y() <= center.y() + 8.0;
    }

    /** バリア壁生成と同一の離散円判定で、隅の誤押し戻しと外周の死角を防ぐ。 */
    static boolean isInsideArenaColumn(Pos center, Pos pos) {
        int dx = pos.blockX() - center.blockX();
        int dz = pos.blockZ() - center.blockZ();
        return dx * dx + dz * dz < ARENA_RADIUS_SQUARED;
    }

    static boolean isInsideBossArena(Pos center, Pos pos) {
        return isInsideArenaColumn(center, pos)
                && pos.y() >= center.y() + MIN_Y_OFFSET
                && pos.y() <= center.y() + MAX_Y_OFFSET;
    }

    static boolean isOutOfBossArena(Pos center, Pos pos) {
        return !isInsideBossArena(center, pos);
    }

    static boolean isWithinBossWarpHeight(Pos center, Pos pos) {
        return pos.y() >= center.y() + MIN_Y_OFFSET
                && pos.y() <= center.y() + MAX_Y_OFFSET;
    }

    static Pos findBossEntryPortalPos(InstanceContainer instance, Pos startPos) {
        Pos first = findNearbyGround(instance, startPos.add(3.5, 0.0, 0.0), null);
        if (first != null) return first;
        Pos second = findNearbyGround(instance, startPos.add(-3.5, 0.0, 0.0), null);
        if (second != null) return second;
        return findNearbyGround(instance, startPos.add(0.0, 0.0, 3.5), startPos);
    }

    static Pos findBossEntryPos(Instance instance, Pos bossPos, Pos startPos, Pos fromPos) {
        if (bossPos == null) return startPos != null ? startPos : Pos.ZERO;
        Pos dirSource = (fromPos != null && horizontalDistanceSquared(fromPos, bossPos) >= 1.0)
                ? fromPos
                : (startPos != null && horizontalDistanceSquared(startPos, bossPos) >= 1.0
                        ? startPos
                        : bossPos.add(0.0, 0.0, -1.0));
        double dx = dirSource.x() - bossPos.x();
        double dz = dirSource.z() - bossPos.z();
        double len = Math.hypot(dx, dz);
        double ux = len > 1e-4 ? dx / len : 0.0;
        double uz = len > 1e-4 ? dz / len : -1.0;
        double[] candidateRadii = {ENTRY_RADIUS, 12.0, 9.0, 5.0};
        for (double radius : candidateRadii) {
            Pos raw = new Pos(bossPos.x() + ux * radius, bossPos.y(), bossPos.z() + uz * radius);
            Pos grounded = findNearbyGround(instance, raw, null);
            if (grounded != null && !isOutOfBossArena(bossPos, grounded)) {
                return faceToward(grounded, bossPos);
            }
        }
        return faceToward(bossPos, bossPos.add(-ux, 0.0, -uz));
    }

    static Pos clampInsideArenaPos(Instance instance, Pos bossPos, Pos startPos, Pos current) {
        Pos clamped = clampToArenaPos(instance, bossPos, current, ENTRY_RADIUS, false);
        return clamped != null ? clamped : findBossEntryPos(instance, bossPos, startPos, current).withView(current.yaw(), current.pitch());
    }

    static Pos clampBossInsideArenaPos(Instance instance, Pos bossPos, Pos current) {
        Pos clamped = clampToArenaPos(instance, bossPos, current, BOSS_LIMIT - 1.5, true);
        return clamped != null ? clamped : bossPos.withView(current.yaw(), current.pitch());
    }

    private static Pos clampToArenaPos(
            Instance instance, Pos center, Pos current, double maxRadius, boolean checkBossLimit) {
        if (center == null) return current;
        double dx = current.x() - center.x();
        double dz = current.z() - center.z();
        double len = Math.hypot(dx, dz);
        double ux = len > 1e-4 ? dx / len : 0.0;
        double uz = len > 1e-4 ? dz / len : 1.0;
        double targetRadius = Math.min(len, maxRadius);
        Pos raw = new Pos(center.x() + ux * targetRadius, center.y(), center.z() + uz * targetRadius, current.yaw(), current.pitch());
        Pos grounded = findNearbyGround(instance, raw, null);
        if (grounded == null) return null;
        boolean inside = checkBossLimit
                ? horizontalDistanceSquared(grounded, center) <= BOSS_LIMIT * BOSS_LIMIT
                : !isOutOfBossArena(center, grounded);
        return inside ? grounded.withView(current.yaw(), current.pitch()) : null;
    }

    static Pos findNearbyGround(Instance instance, Pos desired, Pos fallback) {
        if (instance == null) return fallback;
        int bx = desired.blockX();
        int bz = desired.blockZ();
        if (!instance.isChunkLoaded(bx >> 4, bz >> 4)) return fallback;
        int baseY = desired.blockY();
        // 二層洞窟や樹冠・高架橋の下で上階へ飛び移らないよう、同一階層付近（±4m）を優先探索する。
        for (int dy = 0; dy <= 4; dy++) {
            int[] offsets = dy == 0 ? new int[] {0} : new int[] {-dy, dy};
            for (int offset : offsets) {
                int y = baseY + offset;
                if (y < -60 || y > 314) continue;
                var floor = instance.getBlock(bx, y - 1, bz);
                var feet = instance.getBlock(bx, y, bz);
                var head = instance.getBlock(bx, y + 1, bz);
                if (floor.solid() && !floor.liquid()
                        && !feet.solid() && !feet.liquid()
                        && !head.solid() && !head.liquid()) {
                    return new Pos(bx + 0.5, y, bz + 0.5, desired.yaw(), 0f);
                }
            }
        }
        return fallback;
    }

    static String cardinalDirection(double dx, double dz) {
        double angle = Math.toDegrees(Math.atan2(dz, dx));
        // Minecraft: +X=東, -X=西, +Z=南, -Z=北
        if (angle >= -22.5 && angle < 22.5) return "東";
        if (angle >= 22.5 && angle < 67.5) return "南東";
        if (angle >= 67.5 && angle < 112.5) return "南";
        if (angle >= 112.5 && angle < 157.5) return "南西";
        if (angle >= 157.5 || angle < -157.5) return "西";
        if (angle >= -157.5 && angle < -112.5) return "北西";
        if (angle >= -112.5 && angle < -67.5) return "北";
        return "北東";
    }

    static double horizontalDistanceSquared(Pos a, Pos b) {
        double dx = a.x() - b.x();
        double dz = a.z() - b.z();
        return dx * dx + dz * dz;
    }

    private static Pos faceToward(Pos origin, Pos target) {
        float yaw = (float) Math.toDegrees(Math.atan2(-(target.x() - origin.x()), target.z() - origin.z()));
        return origin.withView(yaw, 0f);
    }
}
