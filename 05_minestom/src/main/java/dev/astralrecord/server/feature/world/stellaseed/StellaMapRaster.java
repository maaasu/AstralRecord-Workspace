package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.feature.world.stellaseed.StellaMapViewState.ViewSnapshot;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedWorlds.MapNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.Instance;

/** 北固定の128角地図。色番号はMinecraftの地図パレット。 */
final class StellaMapRaster {
    private static final int SIZE = StellaSeedMapTemplates.SLOT_SIZE;
    private static final int INK = 119, SEA = 127, GOLD = 122, LIGHT = 34, RED = 18, JADE = 126;
    private static final int INNER_MIN = 6, INNER_MAX = 121, INNER_SPAN = 116;
    final byte[] pixels = new byte[128 * 128];

    private StellaMapRaster() {
        for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) {
            int edge = Math.min(Math.min(x, 127 - x), Math.min(y, 127 - y));
            set(x, y, edge == 1 || edge == 3 ? 104 : edge == 2 ? GOLD : edge < 5 ? INK :
                    (x % 16 == 0 || y % 16 == 0) ? 124 : SEA);
        }
        for (int i : new int[]{3, 124}) for (int j : new int[]{3, 124}) {
            disc(i, j, 3, INK);
            disc(i, j, 2, GOLD);
            disc(i, j, 1, JADE);
        }
    }

    private boolean clipInner;

    private void set(int x, int y, int color) {
        int lo = clipInner ? INNER_MIN : 0;
        int hi = clipInner ? INNER_MAX : 127;
        if (x >= lo && x <= hi && y >= lo && y <= hi) pixels[y * 128 + x] = (byte) color;
    }

    private void disc(int x, int y, int radius, int color) {
        for (int a = -radius; a <= radius; a++) for (int b = -radius; b <= radius; b++)
            if (a * a + b * b <= radius * radius) set(x + a, y + b, color);
    }

    private void rect(int x, int y, int w, int h, int color) {
        for (int dy = 0; dy < h; dy++) for (int dx = 0; dx < w; dx++) set(x + dx, y + dy, color);
    }

    private void line(int x, int y, int u, int v, int color, boolean dashed) {
        int steps = Math.max(1, Math.max(Math.abs(u - x), Math.abs(v - y)));
        for (int i = 0; i <= steps; i++)
            if (!dashed || i % 4 < 2) set(x + (u - x) * i / steps, y + (v - y) * i / steps, color);
    }

    private void marker(int x, int y, float yaw) {
        double a = Math.toRadians(yaw);
        double sin = Math.sin(a), cos = Math.cos(a);
        for (int i = -6; i <= 6; i++) for (int j = -6; j <= 6; j++) {
            double forward = -sin * i + cos * j, side = Math.abs(cos * i + sin * j);
            if (forward >= Math.max(-4, -2 - side) && forward <= 6.5 - 2 * side) {
                boolean border = forward < Math.max(-3, -1 - side) || forward > 4.8 - 2 * side;
                set(x + i, y + j, border ? INK : forward > 1.2 ? RED : LIGHT);
            }
        }
        line(9, 16, 9, 7, LIGHT, false);
        line(6, 11, 9, 7, RED, false);
        line(12, 11, 9, 7, RED, false);
        line(7, 20, 7, 24, LIGHT, false);
        line(7, 20, 11, 24, LIGHT, false);
        line(11, 20, 11, 24, LIGHT, false);
    }

    private static int areaColor(StellaSeedArea area) {
        if (area == null) return LIGHT;
        return switch (area) {
            case FOREST -> 30;
            case PLAINS -> 78;
            case DESERT -> 62;
            case SNOW -> LIGHT;
            case RUINS -> 70;
            case CRYSTAL_CAVE -> 98;
        };
    }

    static StellaMapRaster atlas(StellaSeedWorlds.MapInfo map, Pos at, List<Pos> party) {
        return atlas(map, null, at, party);
    }

    /** プレイヤーごとの表示倍率・中心に連動して手持ちステラマップを描画する。 */
    static StellaMapRaster atlas(StellaSeedWorlds.MapInfo map, ViewSnapshot view, Pos at, List<Pos> party) {
        var raster = new StellaMapRaster();
        double centerX = view != null ? view.centerX() : at.x() / StellaSeedObelisks.SECTOR_SIZE;
        double centerZ = view != null ? view.centerZ() : at.z() / StellaSeedObelisks.SECTOR_SIZE;
        int span = view != null ? view.effectiveSpan() : 9;
        double pxPerSector = (double) INNER_SPAN / Math.max(5, span);

        var visible = new HashMap<SectorCoord, MapNode>();
        var known = new HashSet<SectorCoord>();
        var preview = new HashSet<SectorCoord>();
        for (var n : map.nodes()) {
            known.add(n.sector());
            if (n.selected()) preview.addAll(n.neighbors());
            double sx = 64 + (n.x() - centerX) * pxPerSector;
            double sz = 64 + (n.z() - centerZ) * pxPerSector;
            if (sx >= INNER_MIN - 4 && sx <= INNER_MAX + 4 && sz >= INNER_MIN - 4 && sz <= INNER_MAX + 4) {
                visible.put(n.sector(), n);
            }
        }

        boolean detailed = pxPerSector >= 9.0;
        raster.clipInner = true;
        if (detailed) {
            for (MapNode n : visible.values()) {
                int x = (int) Math.round(64 + (n.x() - centerX) * pxPerSector);
                int z = (int) Math.round(64 + (n.z() - centerZ) * pxPerSector);
                for (var neighbor : n.neighbors()) {
                    MapNode next = visible.get(neighbor);
                    if (next == null) {
                        int u = (int) Math.round(64 + (neighbor.x() - centerX) * pxPerSector);
                        int v = (int) Math.round(64 + (neighbor.z() - centerZ) * pxPerSector);
                        if (u < INNER_MIN || u > INNER_MAX || v < INNER_MIN || v > INNER_MAX || known.contains(neighbor)) continue;
                        raster.line(x, z, u, v, n.selected() ? GOLD : 124, true);
                        raster.disc(u, v, 2, preview.contains(neighbor) ? GOLD : 124);
                        raster.disc(u, v, 1, INK);
                    } else if (n.z() < next.z() || n.z() == next.z() && n.x() < next.x()) {
                        int u = (int) Math.round(64 + (next.x() - centerX) * pxPerSector);
                        int v = (int) Math.round(64 + (next.z() - centerZ) * pxPerSector);
                        raster.line(x, z, u, v, n.cleared() || next.cleared() ? 9 : 125, false);
                    }
                }
            }
        }

        for (MapNode n : visible.values()) {
            int x = (int) Math.round(64 + (n.x() - centerX) * pxPerSector);
            int z = (int) Math.round(64 + (n.z() - centerZ) * pxPerSector);
            if (x < INNER_MIN || x > INNER_MAX || z < INNER_MIN || z > INNER_MAX) continue;
            int color = areaColor(n.area());
            if (detailed) {
                if (n.selected() || (view != null && n.sector().equals(view.selected()))) raster.disc(x, z, 6, LIGHT);
                raster.disc(x, z, 5, INK);
                raster.disc(x, z, 4, n.cleared() ? GOLD : JADE);
                raster.disc(x, z, 3, INK);
                if (n.area() == null) {
                    raster.line(x - 2, z, x + 2, z, LIGHT, false);
                    raster.line(x, z - 2, x, z + 2, LIGHT, false);
                } else {
                    int shape = switch (n.area()) {
                        case FOREST -> 0b00100_01110_01110_11111_00100;
                        case PLAINS -> 0b00000_01000_11101_11111_00000;
                        case DESERT -> 0b10000_00100_01110_11111_00000;
                        case SNOW -> 0b00100_01110_10101_10001_11111;
                        case RUINS -> 0b11111_01010_01010_01010_11111;
                        case CRYSTAL_CAVE -> 0b00100_01110_11011_01110_00100;
                    };
                    for (int i = 0; i < 25; i++)
                        if ((shape & (1 << (24 - i))) != 0) raster.set(x + i % 5 - 2, z + i / 5 - 2, color);
                    if (n.cleared()) {
                        raster.line(x + 1, z + 3, x + 3, z + 5, GOLD, false);
                        raster.line(x + 3, z + 5, x + 6, z + 2, GOLD, false);
                    }
                }
                if (StellaSectorMeta.hasModifier(n.modifiers())) {
                    raster.set(x + 3, z - 3, GOLD);
                }
            } else {
                // 広域・全体表示: 見やすいカラーピクセルドット（縁で攻略状態を表現）。
                int size = pxPerSector >= 4.0 ? 3 : pxPerSector >= 2.0 ? 2 : 1;
                if (size >= 2) {
                    raster.rect(x - size / 2 - 1, z - size / 2 - 1, size + 2, size + 2,
                            n.area() == null ? LIGHT : n.cleared() ? GOLD : JADE);
                }
                raster.rect(x - size / 2, z - size / 2, size, size, color);
                if (n.selected() || (view != null && n.sector().equals(view.selected()))) {
                    raster.disc(x, z, Math.max(2, size), LIGHT);
                }
            }
        }

        for (Pos friend : party) {
            int fx = (int) Math.round(64 + (friend.x() / StellaSeedObelisks.SECTOR_SIZE - centerX) * pxPerSector);
            int fz = (int) Math.round(64 + (friend.z() / StellaSeedObelisks.SECTOR_SIZE - centerZ) * pxPerSector);
            if (fx >= INNER_MIN && fx <= INNER_MAX && fz >= INNER_MIN && fz <= INNER_MAX) raster.disc(fx, fz, 2, JADE);
        }
        int ax = (int) Math.round(64 + (at.x() / StellaSeedObelisks.SECTOR_SIZE - centerX) * pxPerSector);
        int az = (int) Math.round(64 + (at.z() / StellaSeedObelisks.SECTOR_SIZE - centerZ) * pxPerSector);
        if (ax >= INNER_MIN && ax <= INNER_MAX && az >= INNER_MIN && az <= INNER_MAX) raster.marker(ax, az, at.yaw());
        raster.clipInner = false;
        return raster;
    }

    private static int map(double p) {
        return Math.clamp(6 + Math.round(p * 115 / SIZE), 6, 121);
    }

    /** 探索履歴はプレイヤー・挑戦単位。足跡は身長差のある立体交差では連結しない。 */
    static final class Survey {
        final UUID token;
        final long started;
        private final short[] floor = new short[128 * 128];
        private final ArrayList<Pos> trail = new ArrayList<>();
        private Pos last;
        boolean returning;

        Survey(UUID token) {
            this.token = token;
            started = System.nanoTime();
        }

        void walk(Instance world, Pos pos) {
            if (pos.x() < 0 || pos.z() < 0 || pos.x() >= SIZE || pos.z() >= SIZE) return;
            if (last != null && last.distanceSquared(pos) < 1) return;
            if (last != null && last.distanceSquared(pos) > 12 * 12) trail.clear();
            last = pos;
            final int width = 17;
            int[] queue = new int[width * width], heights = new int[queue.length];
            boolean[] seen = new boolean[queue.length];
            int head = 0, tail = 1;
            queue[0] = queue.length / 2;
            seen[queue[0]] = true;
            heights[queue[0]] = pos.blockY();
            while (head < tail) {
                int index = queue[head++];
                int dx = index % width - 8, dz = index / width - 8, x = pos.blockX() + dx, z = pos.blockZ() + dz;
                if (x < 0 || z < 0 || x >= SIZE || z >= SIZE || dx * dx + dz * dz > 64 || !world.isChunkLoaded(x >> 4, z >> 4)) continue;
                int y = heights[index], level = y;
                if (!standable(world, x, y, z)) {
                    if (standable(world, x, y + 1, z)) level++;
                    else if (standable(world, x, y - 1, z)) level--;
                    else if (standable(world, x, y - 2, z)) level -= 2;
                    else continue;
                }
                floor[map(z) * 128 + map(x)] = (short) (level + 512);
                for (int d = 0; d < 4; d++) {
                    if (d == 0 && dx == -8 || d == 1 && dx == 8) continue;
                    int next = index + switch (d) { case 0 -> -1; case 1 -> 1; case 2 -> -width; default -> width; };
                    if (next < 0 || next >= queue.length || seen[next]) continue;
                    seen[next] = true;
                    heights[next] = level;
                    queue[tail++] = next;
                }
            }
            for (int i = trail.size() - 1; i >= 0; i--) {
                if (trail.get(i).distanceSquared(pos) < 2.25) {
                    trail.subList(i + 1, trail.size()).clear();
                    return;
                }
            }
            if (trail.size() >= SIZE * SIZE) trail.removeFirst();
            trail.add(pos);
        }

        private static boolean standable(Instance world, int x, int y, int z) {
            return y > -64 && y < 319 && world.getBlock(x, y - 1, z).solid()
                    && !world.getBlock(x, y, z).solid() && !world.getBlock(x, y + 1, z).solid();
        }

        Pos next(Pos here, Pos entry) {
            for (int i = trail.size() - 1; i >= 0; i--)
                if (trail.get(i).distanceSquared(here) > 9) return trail.get(i);
            return entry;
        }

        StellaMapRaster draw(StellaSeedChallenges.MapInfo info, Pos pos, List<Pos> party) {
            var raster = new StellaMapRaster();
            for (int i = 0; i < floor.length; i++) if (floor[i] != 0) {
                int diff = floor[i] - 512 - pos.blockY();
                raster.pixels[i] = (byte) (Math.abs(diff) > 3 ? 11 : diff < 0 ? 8 : diff > 0 ? 10 : 9);
            }
            Pos previous = null;
            for (Pos point : trail) {
                if (previous != null) raster.line(map(previous.x()), map(previous.z()), map(point.x()), map(point.z()),
                        Math.abs(point.y() - pos.y()) > 3 ? 104 : returning ? RED : INK, false);
                previous = point;
            }
            if (info.boss() != null && !info.cleared()) {
                var boss = info.boss();
                if (info.bossSpawned()) raster.pin(boss, RED);
                else {
                    double heading = Math.atan2(boss.z() - pos.z(), boss.x() - pos.x());
                    for (int i = 7; i <= 13; i += 3)
                        raster.disc(map(pos.x()) + (int) Math.round(i * Math.cos(heading)),
                                map(pos.z()) + (int) Math.round(i * Math.sin(heading)), 1, RED);
                }
            }
            if (info.entry() != null) raster.pin(info.entry(), GOLD);
            if (info.exit() != null) raster.pin(info.exit(), JADE);
            for (Pos p : party) raster.disc(map(p.x()), map(p.z()), 2, JADE);
            raster.marker(map(pos.x()), map(pos.z()), pos.yaw());
            return raster;
        }
    }

    private void pin(Pos pos, int color) {
        int x = map(pos.x()), z = map(pos.z());
        disc(x, z, 4, INK);
        disc(x, z, 3, color);
        disc(x, z, 1, INK);
    }
}
