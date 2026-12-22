package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.feature.world.stellaseed.StellaMapViewState.ControlAction;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapViewState.Lod;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapViewState.ViewSnapshot;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/**
 * 固定 11×11 ブロックの測量卓。
 * 物理的な卓の寸法と、プレイヤーごとの表示範囲・倍率・LOD・選択状態を完全に分離して管理する。
 */
final class StellaMapTable {
    /** 物理的な測量卓の固定半径（模型台 9×9 + 外枠 1 = 11×11 ブロック）。 */
    static final int FIXED_RADIUS = 4;
    static final int BASE_EDGE = FIXED_RADIUS + 1;
    /** 1× の天板モデルを 11×11 ブロック台に合わせる固定水平倍率。 */
    static final double TABLE_SCALE = (2 * FIXED_RADIUS + 1) / 3.0; // 3.0
    /** 天板（紺色の星図エナメル盤）の上面高さ。全モデルの縮尺基準。 */
    static final double DECK = 1.045;
    /** 有効表示幅（8.64 ブロック四方、天板 9.12 ブロックの内側に余白を残す）。 */
    static final double EFFECTIVE_WIDTH = StellaMapViewState.EFFECTIVE_WIDTH;
    private static final double HALF_CLIP = EFFECTIVE_WIDTH / 2.0;
    private static final double LINE_CLIP = HALF_CLIP + 0.04;
    private static final int MAX_OVERVIEW_GRID = 21;
    private static final int MAX_CLUSTER_TARGETS = 260;
    private static final int MAX_FRONTIER_PINS = 64;
    private static final int MAX_FRONTIER_PINS_MEDIUM = 28;
    private static final int MAX_LINES_MEDIUM = 180;
    private static final int INTERP_TICKS = 4;
    private static final int UNLOCK_ANIM_TICKS = 10;
    private static final long UNLOCK_ANIM_NANOS = TimeUnit.SECONDS.toNanos(2);

    // Geyser 拡張 v3 のエンティティ種別番号（0..33）。
    static final int KIND_TABLE = 0;
    static final int KIND_HUB = 1;
    static final int KIND_AREA_BASE = 2;      // 2..7: 6地形 高精細
    static final int KIND_ROUTE_GOLD = 8;
    static final int KIND_ROUTE_COPPER = 9;
    static final int KIND_LOD_BASE = 10;      // 10..15: 6地形 簡易
    static final int KIND_PLAYER_ARROW = 16;
    static final int KIND_SELECTED_RING = 17;
    static final int KIND_FRONTIER_PIN = 18;
    static final int KIND_DOT_BASE = 19;      // 19..24: 6地形 広域ドット
    static final int KIND_CLUSTER = 25;
    static final int KIND_CONTROL_BASE = 26;  // 26..33: 8 操作部品

    private static final List<Control> CONTROLS = buildControls();
    private static final List<Piece> STATIC_FRAME_PIECES = buildStaticFramePieces();

    private final Predicate<Player> javaTableReady;
    private final Predicate<Player> bedrockTableV3Ready;
    private final Map<Player, ViewerState> viewers = new IdentityHashMap<>();
    private final Map<SectorCoord, Long> recentUnlocks = new HashMap<>();
    private List<Site> allSites = List.of();
    private Map<SectorCoord, Site> siteMap = Map.of();
    private Set<SectorCoord> unlockedCoords = Set.of();
    private boolean basePlaced;
    private boolean dirty = true;
    private long dataVersion = 1L;
    private long lastSeed;

    StellaMapTable() {
        this(player -> false, player -> false);
    }

    StellaMapTable(Predicate<Player> javaTableReady) {
        this(javaTableReady, player -> false);
    }

    StellaMapTable(Predicate<Player> javaTableReady, Predicate<Player> bedrockTableV3Ready) {
        this.javaTableReady = javaTableReady;
        this.bedrockTableV3Ready = bedrockTableV3Ready;
    }

    /** 固定 11×11 測量卓の物理中心。 */
    static Pos tableCenter(Pos spawn) {
        return spawn == null ? null : new Pos(3.5 + FIXED_RADIUS, spawn.blockY(), 0.5);
    }

    synchronized Pos center(Pos spawn) {
        return tableCenter(spawn);
    }

    synchronized int radius() {
        return basePlaced ? FIXED_RADIUS : 0;
    }

    synchronized boolean covers(Pos spawn, Point point) {
        return contains(spawn, point);
    }

    static boolean contains(Pos spawn, Point point) {
        return spawn != null && point.blockY() == spawn.blockY()
                && onBase(point.blockX() - (3 + FIXED_RADIUS), point.blockZ());
    }

    private static boolean onBase(int x, int z) {
        return Math.abs(x) <= BASE_EDGE && Math.abs(z) <= BASE_EDGE
                && Math.abs(x) + Math.abs(z) < 2 * BASE_EDGE;
    }

    // 中心基準の水平座標、底面の高さと寸法はブロック単位。
    record Piece(Block material, double x, double y, double z, double w, double h, double d, double yaw) {}

    record Site(int x, int z, StellaSeedArea area, boolean cleared, List<StellaSectorMeta.Modifier> modifiers) {
        Site(int x, int z, StellaSeedArea area, boolean cleared) {
            this(x, z, area, cleared, List.of());
        }
        Site {
            modifiers = modifiers == null ? List.of() : List.copyOf(modifiers);
        }
        SectorCoord coord() { return new SectorCoord(x, z); }
    }

    record Base(int x, int z, Block material) {}

    /** 外枠の立体操作部品（描画とクリック判定が完全に一致）。 */
    record Control(ControlAction action, double x, double z, List<Piece> pieces) {
        Control {
            pieces = List.copyOf(pieces);
        }
    }

    /**
     * クリック判定対象。単一星標または広域表示の集合クラスタの両方を表現する。
     * 座標は卓の中心を原点とし、表示倍率を適用済み。
     */
    record Target(
            int x,
            int z,
            double localX,
            double localZ,
            double step,
            boolean hub,
            List<SectorCoord> cluster,
            List<Piece> pieces) {
        Target {
            cluster = cluster == null ? List.of() : List.copyOf(cluster);
            pieces = pieces == null ? List.of() : List.copyOf(pieces);
        }
        boolean isCluster() { return cluster.size() > 1; }
        SectorCoord sector() { return new SectorCoord(x, z); }
    }

    static List<Control> controls() { return CONTROLS; }
    static List<Piece> staticFramePieces() { return STATIC_FRAME_PIECES; }

    synchronized List<Piece> frame() { return STATIC_FRAME_PIECES; }

    synchronized List<Target> targets(Player player) {
        ViewerState state = viewers.get(player);
        return state == null || state.layout == null ? List.of() : state.layout.targets;
    }

    synchronized ViewSnapshot viewSnapshot(Player player) {
        ViewerState state = viewers.get(player);
        return state == null ? null : state.snapshot;
    }

    /** 固定 11×11 の実ブロック土台を返す。開拓状態に依存せず常に同一サイズ。 */
    static List<Base> base() {
        List<Base> blocks = new ArrayList<>();
        for (int x = -BASE_EDGE; x <= BASE_EDGE; x++) {
            for (int z = -BASE_EDGE; z <= BASE_EDGE; z++) {
                if (!onBase(x, z)) continue;
                Block material = Block.DARK_PRISMARINE;
                if (Math.abs(x) == BASE_EDGE || Math.abs(z) == BASE_EDGE) {
                    material = (x == 0 || z == 0) ? Block.WAXED_WEATHERED_CUT_COPPER_SLAB
                            : Block.POLISHED_BLACKSTONE_BRICK_SLAB;
                } else if (x == 0 && z == 0) {
                    material = Block.LODESTONE;
                } else if (Math.abs(x) == 4 && Math.abs(z) == 4) {
                    material = Block.CHISELED_COPPER;
                }
                blocks.add(new Base(x, z, material));
            }
        }
        return blocks;
    }

    synchronized void invalidate() {
        dirty = true;
    }

    /** 新規解放セクターを登録し、解放演出（接続線伸長＋模型出現）を短時間だけ表示する。 */
    synchronized void notifyUnlocked(Iterable<SectorCoord> sectors) {
        long now = System.nanoTime();
        for (SectorCoord s : sectors) {
            if (s != null && !SectorCoord.ORIGIN.equals(s)) {
                recentUnlocks.put(s, now);
            }
        }
        dirty = true;
    }

    /** サーバー内の全開拓メタデータを反映し、近くにいる閲覧者ごとの投影を差分更新する。 */
    synchronized void updateData(List<Site> sites, long seed) {
        this.lastSeed = seed;
        this.allSites = List.copyOf(sites);
        var map = new LinkedHashMap<SectorCoord, Site>(sites.size() + 1);
        var coords = new HashSet<SectorCoord>(sites.size() + 1);
        map.put(SectorCoord.ORIGIN, new Site(0, 0, null, true));
        coords.add(SectorCoord.ORIGIN);
        for (Site s : sites) {
            SectorCoord c = s.coord();
            map.put(c, s);
            coords.add(c);
        }
        this.siteMap = map;
        this.unlockedCoords = coords;
        this.dataVersion++;
        this.dirty = false;
    }

    synchronized void ensureBasePlaced(Instance instance, Pos spawn, Pos eastObeliskPos) {
        if (spawn == null || basePlaced) return;
        if (eastObeliskPos != null) {
            var floor = approach(spawn, eastObeliskPos);
            for (Footing cell : floor) {
                prepare(instance, cell);
            }
        }
        for (Base b : base()) {
            int x = 3 + FIXED_RADIUS + b.x;
            if (!instance.getBlock(x, spawn.blockY(), b.z).compare(b.material)) {
                instance.setBlock(x, spawn.blockY(), b.z, b.material);
            }
        }
        basePlaced = true;
    }

    /** 閲覧者ごとに独立した ViewSnapshot で描画を差分更新する。 */
    synchronized void refreshViewer(
            Player player, Instance instance, Pos spawn, ViewSnapshot snapshot,
            SectorCoord playerSector, float playerYaw, long seed) {
        if (spawn == null || !player.isOnline() || player.getInstance() != instance) return;
        Pos at = tableCenter(spawn);
        if (!nearby(player, instance, at, 22)) {
            forget(player);
            return;
        }
        if (!nearby(player, instance, at, 20) && !viewers.containsKey(player)) return;
        this.lastSeed = seed;
        long now = System.nanoTime();
        recentUnlocks.entrySet().removeIf(e -> now - e.getValue() > UNLOCK_ANIM_NANOS);

        ViewMode mode = resolveViewMode(player);
        ViewerState state = viewers.get(player);
        if (state == null || state.mode != mode) {
            forget(player);
            state = new ViewerState(mode);
            List<ServerPacket> spawnFrame = new ArrayList<>();
            buildStaticFramePackets(mode, at, spawnFrame, state.frameIds);
            player.sendPackets(spawnFrame);
            viewers.put(player, state);
        }

        // データ・表示状態・現在地・向き・解放演出の状態が変わったときだけ差分を計算して送信。
        int yawQ = quantizeYaw(playerYaw);
        boolean animating = !recentUnlocks.isEmpty();
        boolean unchanged = state.layout != null
                && state.dataVersion == dataVersion
                && state.viewSeq == snapshot.seq()
                && state.playerSector.equals(playerSector)
                && state.playerYawQ == yawQ
                && !animating
                && !state.hadAnimation;
        if (unchanged) return;

        ViewerLayout nextLayout = buildLayout(
                allSites, siteMap, unlockedCoords, seed, snapshot, playerSector, playerYaw, recentUnlocks, now);
        applyDiff(player, at, state, nextLayout, animating);
        state.layout = nextLayout;
        state.snapshot = snapshot;
        state.dataVersion = dataVersion;
        state.viewSeq = snapshot.seq();
        state.playerSector = playerSector;
        state.playerYawQ = yawQ;
        state.hadAnimation = animating;
    }

    synchronized void pruneDistant(Instance instance, Pos spawn) {
        if (spawn == null) return;
        Pos at = tableCenter(spawn);
        for (Player player : List.copyOf(viewers.keySet())) {
            if (!nearby(player, instance, at, 22)) forget(player);
        }
    }

    private ViewMode resolveViewMode(Player player) {
        if (BedrockInventoryBridge.isBedrock(player)) {
            return bedrockTableV3Ready.test(player) ? ViewMode.BEDROCK_V3 : ViewMode.BEDROCK_NONE;
        }
        return javaTableReady.test(player) ? ViewMode.JAVA_MODELS : ViewMode.JAVA_BLOCKS;
    }

    private static boolean nearby(Player player, Instance instance, Pos at, int range) {
        return player.isOnline() && player.getInstance() == instance
                && player.getPosition().distanceSquared(at) <= range * range;
    }

    private record Footing(int x, int y, int z, Block material) {}

    /** 固定 11×11 測量卓の東縁から東の星標台座直前までの歩道を整地する。 */
    private static List<Footing> approach(Pos spawn, Pos east) {
        var floor = new ArrayList<Footing>();
        int edge = 2 * FIXED_RADIUS + 4; // 12
        int end = east.blockX() - 3;
        int rise = east.blockY() - spawn.blockY();
        for (int x = 2; x < end; x++) {
            for (int z = -FIXED_RADIUS - 2; z <= FIXED_RADIUS + 2; z++) {
                if (x * x + z * z <= 50) continue; // 初期広場の床は維持。
                int across = Math.abs(east.blockZ() - z);
                if (x > edge + 1 && across > 1) continue;
                int steps = x <= edge ? 0 : Math.max(0, Math.abs(rise) - (end - x) - across);
                int y = spawn.blockY() - 1 + Integer.signum(rise) * steps;
                Block top = x > edge && across <= 1 ? (across == 0 ? Block.COARSE_DIRT : Block.GRASS_BLOCK)
                        : (x + z) % 2 == 0 ? Block.STONE_BRICKS : Block.MOSSY_STONE_BRICKS;
                floor.add(new Footing(x, y, z, top));
            }
        }
        return floor;
    }

    private static void prepare(Instance instance, Footing cell) {
        int x = cell.x, z = cell.z;
        for (int y = cell.y - 1; y > -64; y--) {
            Block below = instance.getBlock(x, y, z);
            if (below.solid() && !below.liquid() && !StellaSeedWorlds.isVegetationOrCanopy(below)) break;
            instance.setBlock(x, y, z, Block.COBBLESTONE);
        }
        instance.setBlock(x, cell.y, z, cell.material);
        for (int y = cell.y + 1; y <= Math.min(319, cell.y + 6); y++) {
            if (!instance.getBlock(x, y, z).air()) instance.setBlock(x, y, z, Block.AIR);
        }
    }

    synchronized void forget(Player player) {
        ViewerState previous = viewers.remove(player);
        if (previous == null || !player.isOnline()) return;
        List<Integer> destroy = new ArrayList<>(previous.frameIds);
        for (RenderedEntity entity : previous.dynamic.values()) {
            destroy.addAll(entity.entityIds);
        }
        if (!destroy.isEmpty()) player.sendPacket(new DestroyEntitiesPacket(destroy));
    }

    synchronized void clear() {
        for (Player viewer : List.copyOf(viewers.keySet())) forget(viewer);
        recentUnlocks.clear();
        allSites = List.of();
        siteMap = Map.of();
        unlockedCoords = Set.of();
        basePlaced = false;
        dirty = true;
    }

    // -------------------------------------------------------------------------
    // Geyser v3 互換マーカー UUID エンコーディング
    // MSB: 0x415354535354424CL
    // LSB (v3, bit 63 = 1):
    //   0..31 : entityId
    //   32..39: kind (0..33)
    //   40    : cleared (0/1)
    //   41    : secondary (mixed cluster / highlighted)
    //   42..43: variant (0..3)
    //   44..53: scaleQ (0..1023, scale = scaleQ / 256.0)
    //   54..62: yawQ (0..511, angle = yawQ * 360.0 / 512.0)
    //   63    : 1 (v3 marker flag)
    // -------------------------------------------------------------------------
    static final long MARKER_MSB = 0x415354535354424CL;

    record Marker(double x, double y, double z, int kind, boolean cleared, boolean secondary,
                  int variant, double scale, double yawDeg) {
        UUID idV3(int entityId) {
            int scaleQ = Math.clamp((int) Math.round(scale * 256.0), 1, 1023);
            int yawQ = quantizeYaw((float) yawDeg);
            long lsb = Integer.toUnsignedLong(entityId)
                    | ((long) (kind & 0xFF) << 32)
                    | (cleared ? 1L << 40 : 0L)
                    | (secondary ? 1L << 41 : 0L)
                    | ((long) (variant & 3) << 42)
                    | ((long) scaleQ << 44)
                    | ((long) (yawQ & 0x1FF) << 54)
                    | (1L << 63);
            return new UUID(MARKER_MSB, lsb);
        }
    }

    private static int quantizeYaw(float yawDeg) {
        double normalized = ((yawDeg % 360.0) + 360.0) % 360.0;
        return ((int) Math.round(normalized * 512.0 / 360.0)) & 0x1FF;
    }

    private enum ViewMode { JAVA_MODELS, JAVA_BLOCKS, BEDROCK_V3, BEDROCK_NONE }

    record RenderKey(String kind, int a, int b, int c, int d) {
        RenderKey(String kind, int a, int b) {
            this(kind, a, b, 0, 0);
        }
    }

    private record EdgeKey(int x0, int z0, int x1, int z1) {}

    record DrawItem(
            RenderKey key,
            double x, double y, double z,
            double scaleX, double scaleY, double scaleZ,
            double yawRad,
            String javaModel,
            Marker bedrockMarker,
            List<Piece> fallbackPieces,
            boolean interpolate,
            boolean animateUnlock) {}

    private static final class RenderedEntity {
        final List<Integer> entityIds;
        final Entity primary;
        final String fingerprint;

        RenderedEntity(List<Integer> entityIds, Entity primary, String fingerprint) {
            this.entityIds = entityIds;
            this.primary = primary;
            this.fingerprint = fingerprint;
        }
    }

    private static final class ViewerState {
        final ViewMode mode;
        final List<Integer> frameIds = new ArrayList<>();
        final Map<RenderKey, RenderedEntity> dynamic = new LinkedHashMap<>();
        ViewerLayout layout;
        ViewSnapshot snapshot;
        long dataVersion;
        long viewSeq;
        SectorCoord playerSector = SectorCoord.ORIGIN;
        int playerYawQ;
        boolean hadAnimation;

        ViewerState(ViewMode mode) {
            this.mode = mode;
        }
    }

    record ViewerLayout(List<Target> targets, List<DrawItem> items) {}

    private void buildStaticFramePackets(ViewMode mode, Pos at, List<ServerPacket> packets, List<Integer> ids) {
        switch (mode) {
            case BEDROCK_NONE -> { }
            case BEDROCK_V3 -> {
                var table = new Entity(EntityType.TEXT_DISPLAY);
                Marker m = new Marker(0, 0, 0, KIND_TABLE, false, false, 0, TABLE_SCALE, 0);
                append(packets, ids, table, m.idV3(table.getEntityId()), at);
                for (Control ctrl : CONTROLS) {
                    var entity = new Entity(EntityType.TEXT_DISPLAY);
                    int kind = KIND_CONTROL_BASE + ctrl.action.ordinal();
                    Marker cm = new Marker(ctrl.x, 0, ctrl.z, kind, false, false, 0, 1.0, 0);
                    append(packets, ids, entity, cm.idV3(entity.getEntityId()), at.add(ctrl.x, 0, ctrl.z));
                }
            }
            case JAVA_MODELS -> {
                item(packets, ids, at, "table", new Vec(TABLE_SCALE, 1, TABLE_SCALE), 0, 0);
                for (Control ctrl : CONTROLS) {
                    item(packets, ids, at.add(ctrl.x, DECK, ctrl.z), "ctrl_" + ctrl.action.id(), Vec.ONE, 0, 0);
                }
            }
            case JAVA_BLOCKS -> {
                for (Piece p : STATIC_FRAME_PIECES) block(packets, ids, at, p, 0);
            }
        }
    }

    private void applyDiff(Player player, Pos at, ViewerState state, ViewerLayout next, boolean animating) {
        if (state.mode == ViewMode.BEDROCK_NONE) return;
        var nextKeys = new HashMap<RenderKey, DrawItem>(next.items.size());
        for (DrawItem item : next.items) nextKeys.put(item.key, item);

        var destroyIds = new ArrayList<Integer>();
        var packets = new ArrayList<ServerPacket>();

        // 1) 不要になったエンティティを削除。
        var iter = state.dynamic.entrySet().iterator();
        while (iter.hasNext()) {
            var entry = iter.next();
            if (!nextKeys.containsKey(entry.getKey())) {
                destroyIds.addAll(entry.getValue().entityIds);
                iter.remove();
            }
        }
        if (!destroyIds.isEmpty()) packets.add(new DestroyEntitiesPacket(destroyIds));

        // 2) 新規・更新分を差分適用。
        for (DrawItem draw : next.items) {
            String fp = fingerprint(draw, state.mode);
            RenderedEntity prev = state.dynamic.get(draw.key);
            if (prev != null && prev.fingerprint.equals(fp)) continue;

            if (prev != null && state.mode == ViewMode.JAVA_MODELS && prev.primary != null
                    && draw.javaModel != null && canTransformUpdate(prev.fingerprint, fp)) {
                // 既存の ItemDisplay を補間付きで滑らかに移動・拡縮する。
                Entity e = prev.primary;
                Pos targetPos = at.add(draw.x, draw.y, draw.z);
                packets.add(new EntityTeleportPacket(e.getEntityId(), targetPos, Vec.ZERO, 0, false));
                e.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setScale(new Vec(draw.scaleX, draw.scaleY, draw.scaleZ));
                    meta.setLeftRotation(yawQuat(draw.yawRad));
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(animating ? UNLOCK_ANIM_TICKS : INTERP_TICKS);
                });
                packets.add(e.getMetadataPacket());
                state.dynamic.put(draw.key, new RenderedEntity(prev.entityIds, e, fp));
                continue;
            }

            if (prev != null) {
                packets.add(new DestroyEntitiesPacket(prev.entityIds));
            }
            var spawnedIds = new ArrayList<Integer>();
            Entity primary = spawnItem(state.mode, at, draw, packets, spawnedIds);
            state.dynamic.put(draw.key, new RenderedEntity(spawnedIds, primary, fp));
        }

        if (!packets.isEmpty()) player.sendPackets(packets);
    }

    private static boolean canTransformUpdate(String prevFp, String nextFp) {
        int a = prevFp.indexOf('|');
        int b = nextFp.indexOf('|');
        return a > 0 && a == b && prevFp.regionMatches(0, nextFp, 0, a);
    }

    private static String fingerprint(DrawItem d, ViewMode mode) {
        String id = mode == ViewMode.BEDROCK_V3
                ? (d.bedrockMarker.kind + ":" + d.bedrockMarker.cleared + ":" + d.bedrockMarker.secondary + ":" + d.bedrockMarker.variant)
                : (d.javaModel != null ? d.javaModel : "blk");
        return id + "|" + Math.round(d.x * 1000) + "," + Math.round(d.y * 1000) + "," + Math.round(d.z * 1000)
                + ":" + Math.round(d.scaleX * 1000) + "," + Math.round(d.scaleY * 1000) + "," + Math.round(d.scaleZ * 1000)
                + ":" + Math.round(Math.toDegrees(d.yawRad));
    }

    private static Entity spawnItem(ViewMode mode, Pos at, DrawItem d, List<ServerPacket> packets, List<Integer> ids) {
        switch (mode) {
            case BEDROCK_V3 -> {
                var e = new Entity(EntityType.TEXT_DISPLAY);
                Marker m = d.bedrockMarker;
                append(packets, ids, e, m.idV3(e.getEntityId()), at.add(m.x, m.y, m.z));
                return e;
            }
            case JAVA_MODELS -> {
                if (d.javaModel != null) {
                    return item(packets, ids, at.add(d.x, d.y, d.z), d.javaModel,
                            new Vec(d.scaleX, d.scaleY, d.scaleZ), d.yawRad,
                            d.animateUnlock ? UNLOCK_ANIM_TICKS : 0);
                }
                for (Piece p : d.fallbackPieces) block(packets, ids, at, p, 0);
                return null;
            }
            case JAVA_BLOCKS -> {
                for (Piece p : d.fallbackPieces) block(packets, ids, at, p, 0);
                return null;
            }
            default -> {
                return null;
            }
        }
    }

    private static float[] yawQuat(double yawRad) {
        return new float[]{0f, (float) Math.sin(yawRad / 2.0), 0f, (float) Math.cos(yawRad / 2.0)};
    }

    private static Entity item(List<ServerPacket> packets, List<Integer> ids, Pos at, String name,
                               Vec size, double yawRad, int interpTicks) {
        var display = new Entity(EntityType.ITEM_DISPLAY);
        display.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setItemStack(ItemStack.of(Material.PAPER)
                    .with(DataComponents.ITEM_MODEL, "astralrecord:stella_map_" + name));
            meta.setScale(size);
            if (yawRad != 0) meta.setLeftRotation(yawQuat(yawRad));
            if (interpTicks > 0) meta.setTransformationInterpolationDuration(interpTicks);
            meta.setViewRange(.55f);
            meta.setBrightness(12, 15);
        });
        append(packets, ids, display, display.getUuid(), at);
        return display;
    }

    private static void block(List<ServerPacket> packets, List<Integer> ids, Pos at, Piece p, int interpTicks) {
        Entity display = new Entity(EntityType.BLOCK_DISPLAY);
        display.editEntityMeta(BlockDisplayMeta.class, meta -> {
            meta.setBlockState(p.material);
            meta.setScale(new Vec(p.w, p.h, p.d));
            double c = Math.cos(p.yaw), s = Math.sin(p.yaw);
            meta.setTranslation(new Vec(p.x - (c * p.w + s * p.d) / 2, p.y, p.z - (c * p.d - s * p.w) / 2));
            if (p.yaw != 0) meta.setLeftRotation(yawQuat(p.yaw));
            if (interpTicks > 0) meta.setTransformationInterpolationDuration(interpTicks);
            meta.setViewRange(.55f);
            meta.setBrightness(12, 15);
        });
        append(packets, ids, display, display.getUuid(), at);
    }

    private static void append(List<ServerPacket> packets, List<Integer> ids, Entity display, UUID id, Pos at) {
        display.setNoGravity(true);
        ids.add(display.getEntityId());
        packets.add(new SpawnEntityPacket(display.getEntityId(), id, display.getEntityType(), at, 0, 0, Vec.ZERO));
        packets.add(display.getMetadataPacket());
    }

    // =========================================================================
    // レイアウト構築（描画・クリック判定・プレビューが完全に同じ投影を共用）
    // =========================================================================
    static ViewerLayout buildLayout(
            List<Site> allSites,
            Map<SectorCoord, Site> siteMap,
            Set<SectorCoord> unlockedCoords,
            long seed,
            ViewSnapshot snap,
            SectorCoord playerSector,
            float playerYaw,
            Map<SectorCoord, Long> recentUnlocks,
            long nowNanos) {
        var targets = new ArrayList<Target>();
        var items = new ArrayList<DrawItem>();
        double step = snap.step();
        Lod lod = snap.lod();

        // 1) 表示範囲内のサイトを抽出。
        var visible = new ArrayList<Site>();
        for (Site s : siteMap.values()) {
            if (snap.inBounds(s.x, s.z, 0.35)) visible.add(s);
        }

        // 2) LOD に応じた描画（OVERVIEW または過密時は空間クラスタリング）。
        boolean clusterMode = lod == Lod.OVERVIEW && (snap.effectiveSpan() > MAX_OVERVIEW_GRID || visible.size() > MAX_CLUSTER_TARGETS);
        if (clusterMode) {
            buildOverviewClusters(visible, snap, targets, items);
        } else {
            buildIndividualLayout(visible, siteMap, unlockedCoords, seed, snap, lod, recentUnlocks, nowNanos, targets, items);
        }

        // 3) 選択中の目的地マーカー（表示範囲内のときのみ）。
        if (snap.selected() != null && snap.inBounds(snap.selected().x(), snap.selected().z(), 0.25)) {
            double sx = snap.localX(snap.selected().x());
            double sz = snap.localZ(snap.selected().z());
            double markerScale = Math.max(0.24, Math.min(1.4, step));
            var ring = ringPieces(sx, sz, markerScale, Block.GOLD_BLOCK, DECK + 0.015);
            items.add(new DrawItem(
                    new RenderKey("sel", 0, 0), sx, DECK, sz,
                    markerScale, Math.max(0.6, markerScale), markerScale, 0,
                    "marker_selected",
                    new Marker(sx, 0, sz, KIND_SELECTED_RING, true, true, 0, markerScale, 0),
                    ring, true, false));
        }

        // 4) 現在地と向きの矢印マーカー（表示範囲内のときのみ）。
        if (playerSector != null && snap.inBounds(playerSector.x(), playerSector.z(), 0.25)) {
            double px = snap.localX(playerSector.x());
            double pz = snap.localZ(playerSector.z());
            double arrowScale = Math.max(0.26, Math.min(1.0, step * 0.72));
            // Minecraft yaw: 0=南(+Z), 90=西(-X), 180=北(-Z), -90=東(+X)
            double arrowYawRad = -Math.toRadians(playerYaw);
            double arrowY = DECK + Math.max(0.22, step * 0.52);
            var arrowPieces = playerArrowPieces(px, arrowY, pz, arrowScale, arrowYawRad);
            items.add(new DrawItem(
                    new RenderKey("me", 0, 0), px, arrowY, pz,
                    arrowScale, arrowScale, arrowScale, arrowYawRad,
                    "marker_player",
                    new Marker(px, arrowY - DECK, pz, KIND_PLAYER_ARROW, false, false, 0, arrowScale, playerYaw),
                    arrowPieces, true, false));
        }

        return new ViewerLayout(List.copyOf(targets), List.copyOf(items));
    }

    private static void buildIndividualLayout(
            List<Site> visible,
            Map<SectorCoord, Site> siteMap,
            Set<SectorCoord> unlockedCoords,
            long seed,
            ViewSnapshot snap,
            Lod lod,
            Map<SectorCoord, Long> recentUnlocks,
            long nowNanos,
            List<Target> targets,
            List<DrawItem> items) {
        double step = snap.step();
        boolean isHigh = lod == Lod.HIGH;
        boolean isOverview = lod == Lod.OVERVIEW;

        // 接続線を先に描く（クリップして枠の外へはみ出させない）。
        var drawnEdges = new HashSet<EdgeKey>();
        int lineCount = 0;
        boolean skipDiagonals = !isHigh && visible.size() > 60;
        for (Site from : visible) {
            if (!isHigh && lineCount >= MAX_LINES_MEDIUM) break;
            SectorCoord fromCoord = from.coord();
            for (SectorCoord neighbor : fromCoord.neighbors(seed)) {
                if (!isHigh && lineCount >= MAX_LINES_MEDIUM) break;
                if (skipDiagonals && from.x != neighbor.x() && from.z != neighbor.z()) continue;
                Site to = siteMap.get(neighbor);
                if (to == null) continue;
                int x0 = from.x, z0 = from.z, x1 = to.x, z1 = to.z;
                if (z1 < z0 || (z1 == z0 && x1 <= x0)) continue;
                if (!drawnEdges.add(new EdgeKey(x0, z0, x1, z1))) continue;

                double lx0 = snap.localX(x0), lz0 = snap.localZ(z0);
                double lx1 = snap.localX(x1), lz1 = snap.localZ(z1);
                double[] clipped = clipSegment(lx0, lz0, lx1, lz1, LINE_CLIP);
                if (clipped == null) continue;

                double mx = (clipped[0] + clipped[2]) / 2.0;
                double mz = (clipped[1] + clipped[3]) / 2.0;
                double len = Math.hypot(clipped[2] - clipped[0], clipped[3] - clipped[1]);
                if (len < 0.02) continue;
                double angle = -Math.atan2(clipped[3] - clipped[1], clipped[2] - clipped[0]);
                double thickness = Math.max(0.018, step * 0.038);
                boolean gold = from.cleared || to.cleared;
                boolean unlockAnim = recentUnlocks.containsKey(fromCoord) || recentUnlocks.containsKey(neighbor);
                double lineScale = unlockAnim ? Math.max(0.15, animProgress(recentUnlocks, fromCoord, neighbor, nowNanos)) : 1.0;

                Block mat = gold ? Block.GOLD_BLOCK : Block.EXPOSED_CUT_COPPER;
                var piece = new Piece(mat, mx, DECK + 0.002, mz, len * lineScale, 0.012, thickness, angle);
                int kind = gold ? KIND_ROUTE_GOLD : KIND_ROUTE_COPPER;
                items.add(new DrawItem(
                        new RenderKey("line", x0, z0, x1, z1),
                        mx, DECK, mz, len * lineScale, 1, Math.max(0.5, thickness / 0.037), angle,
                        null,
                        // Bedrock 側は上から見て時計回りが正のため、Java の左回転角を反転する。
                        new Marker(mx, 0, mz, kind, gold, unlockAnim, 0, len * lineScale, Math.toDegrees(-angle)),
                        List.of(piece), true, unlockAnim));
                lineCount++;
            }
        }

        // 開拓可能な最前線ピン（隣接する未解放区画を識別）。
        if (!isOverview) {
            int maxPins = isHigh ? MAX_FRONTIER_PINS : MAX_FRONTIER_PINS_MEDIUM;
            var frontierSeen = new HashSet<SectorCoord>();
            for (Site from : visible) {
                if (frontierSeen.size() >= maxPins) break;
                for (SectorCoord neighbor : from.coord().neighbors(seed)) {
                    if (unlockedCoords.contains(neighbor) || !frontierSeen.add(neighbor)) continue;
                    if (!snap.inBounds(neighbor.x(), neighbor.z(), 0.0)) continue;
                    double fx = snap.localX(neighbor.x());
                    double fz = snap.localZ(neighbor.z());
                    double pinScale = Math.max(0.18, step * 0.32);
                    var pinPieces = frontierPieces(fx, fz, pinScale);
                    items.add(new DrawItem(
                            new RenderKey("fr", neighbor.x(), neighbor.z()),
                            fx, DECK, fz, pinScale, pinScale, pinScale, 0,
                            "marker_frontier",
                            new Marker(fx, 0, fz, KIND_FRONTIER_PIN, false, false, 0, pinScale, 0),
                            pinPieces, false, false));
                    if (frontierSeen.size() >= maxPins) break;
                }
            }
        }

        // 各エリア模型（HIGH: 高精細 / MEDIUM: 簡易 / OVERVIEW: ドット）。
        for (Site s : visible) {
            double lx = snap.localX(s.x);
            double lz = snap.localZ(s.z);
            if (Math.abs(lx) > HALF_CLIP + 0.02 || Math.abs(lz) > HALF_CLIP + 0.02) continue;
            boolean isHub = s.area == null;
            boolean isSelected = snap.selected() != null && snap.selected().x() == s.x && snap.selected().z() == s.z;
            boolean hasMod = StellaSectorMeta.hasModifier(s.modifiers);
            Long unlockAt = recentUnlocks.get(s.coord());
            double animScale = unlockAt == null ? 1.0 : Math.max(0.2, animProgress(nowNanos - unlockAt));

            var pieces = new ArrayList<Piece>();
            String modelName;
            int bedrockKind;
            double drawScale = step * animScale;
            if (isHub) {
                miniatureAt(pieces, s, lx, lz, step * animScale);
                modelName = "hub";
                bedrockKind = KIND_HUB;
            } else if (isHigh) {
                miniatureAt(pieces, s, lx, lz, step * animScale);
                modelName = s.area.id() + (s.cleared ? "_cleared" : "");
                bedrockKind = KIND_AREA_BASE + areaIndex(s.area);
            } else if (!isOverview) {
                miniatureLodAt(pieces, s, lx, lz, step * animScale);
                modelName = s.area.id() + "_lod" + (s.cleared ? "_cleared" : "");
                bedrockKind = KIND_LOD_BASE + areaIndex(s.area);
            } else {
                double dotScale = step * 0.85;
                dotMarkerAt(pieces, s.area, lx, lz, dotScale, s.cleared, hasMod);
                modelName = null;
                bedrockKind = KIND_DOT_BASE + areaIndex(s.area);
                drawScale = dotScale;
            }

            targets.add(new Target(s.x, s.z, lx, lz, step, isHub, List.of(s.coord()), pieces));
            items.add(new DrawItem(
                    new RenderKey("s", s.x, s.z),
                    lx, DECK, lz,
                    drawScale, drawScale, drawScale, 0,
                    modelName,
                    new Marker(lx, 0, lz, bedrockKind, isHub || s.cleared, isSelected || hasMod, 0, drawScale, 0),
                    pieces, true, unlockAt != null));
        }
    }

    /** 大規模開拓時（31×31超・全体表示）の空間クラスタリング。表示数を一定上限内に抑える。 */
    private static void buildOverviewClusters(
            List<Site> visible, ViewSnapshot snap, List<Target> targets, List<DrawItem> items) {
        double cellWorldSize = EFFECTIVE_WIDTH / MAX_OVERVIEW_GRID;
        double cellSectorSpan = snap.effectiveSpan() / (double) MAX_OVERVIEW_GRID;
        var buckets = new LinkedHashMap<Long, List<Site>>();
        for (Site s : visible) {
            double lx = snap.localX(s.x);
            double lz = snap.localZ(s.z);
            if (Math.abs(lx) > HALF_CLIP + 0.05 || Math.abs(lz) > HALF_CLIP + 0.05) continue;
            int gx = Math.clamp((int) Math.floor((lx + HALF_CLIP) / cellWorldSize), 0, MAX_OVERVIEW_GRID - 1);
            int gz = Math.clamp((int) Math.floor((lz + HALF_CLIP) / cellWorldSize), 0, MAX_OVERVIEW_GRID - 1);
            buckets.computeIfAbsent((((long) gx) << 32) | (gz & 0xFFFFFFFFL), k -> new ArrayList<>()).add(s);
        }

        int count = 0;
        for (var entry : buckets.entrySet()) {
            if (count++ >= MAX_CLUSTER_TARGETS) break;
            List<Site> group = entry.getValue();
            if (group.size() == 1) {
                Site s = group.getFirst();
                double lx = snap.localX(s.x);
                double lz = snap.localZ(s.z);
                double markerSize = Math.max(0.16, cellWorldSize * 0.84);
                var pieces = new ArrayList<Piece>();
                dotMarkerAt(pieces, s.area, lx, lz, markerSize, s.cleared, StellaSectorMeta.hasModifier(s.modifiers));
                targets.add(new Target(s.x, s.z, lx, lz, markerSize, s.area == null, List.of(s.coord()), pieces));
                int kind = s.area == null ? KIND_HUB : KIND_DOT_BASE + areaIndex(s.area);
                items.add(new DrawItem(
                        new RenderKey("d", s.x, s.z),
                        lx, DECK, lz, markerSize, markerSize, markerSize, 0,
                        null,
                        new Marker(lx, 0, lz, kind, s.cleared, false, 0, markerSize, 0),
                        pieces, false, false));
                continue;
            }
            // 複数区画の集合クラスタ（クリックするとその位置を拡大表示）。
            double avgX = 0, avgZ = 0;
            int clearedCount = 0;
            boolean hasHub = false;
            boolean hasMod = false;
            var coords = new ArrayList<SectorCoord>(group.size());
            var areaCounts = new int[StellaSeedArea.values().length];
            for (Site s : group) {
                avgX += s.x;
                avgZ += s.z;
                if (s.cleared) clearedCount++;
                if (s.area == null) hasHub = true;
                else areaCounts[areaIndex(s.area)]++;
                if (StellaSectorMeta.hasModifier(s.modifiers)) hasMod = true;
                coords.add(s.coord());
            }
            avgX /= group.size();
            avgZ /= group.size();
            double lx = snap.localX(avgX);
            double lz = snap.localZ(avgZ);
            boolean allCleared = clearedCount == group.size();
            boolean mixed = clearedCount > 0 && !allCleared;
            int tier = group.size() >= 16 ? 2 : group.size() >= 5 ? 1 : 0;
            StellaSeedArea dominant = null;
            int best = 0;
            for (int i = 0; i < areaCounts.length; i++) {
                if (areaCounts[i] > best) {
                    best = areaCounts[i];
                    dominant = StellaSeedArea.values()[i];
                }
            }
            double w = cellWorldSize * 0.90;
            double h = 0.08 + tier * 0.065;
            var pieces = new ArrayList<Piece>(3);
            Block rim = hasHub ? Block.DIAMOND_BLOCK : allCleared ? Block.GOLD_BLOCK
                    : mixed ? Block.EXPOSED_CUT_COPPER : Block.OXIDIZED_COPPER;
            Block body = hasHub ? Block.SEA_LANTERN : dominant == null ? Block.DARK_PRISMARINE : areaDotBlock(dominant);
            pieces.add(new Piece(rim, lx, DECK, lz, w, 0.032, w, 0));
            pieces.add(new Piece(body, lx, DECK + 0.032, lz, w * 0.78, h, w * 0.78, 0));
            if (hasMod || hasHub) {
                pieces.add(new Piece(hasHub ? Block.GOLD_BLOCK : Block.AMETHYST_BLOCK,
                        lx, DECK + 0.032 + h, lz, w * 0.36, 0.045, w * 0.36, 0));
            }
            int cx = (int) Math.round(avgX);
            int cz = (int) Math.round(avgZ);
            targets.add(new Target(cx, cz, lx, lz, Math.max(w, cellSectorSpan * snap.step()), hasHub, coords, pieces));
            int gx = (int) (entry.getKey() >>> 32);
            int gz = entry.getKey().intValue();
            items.add(new DrawItem(
                    new RenderKey("cl", gx, gz),
                    lx, DECK, lz, w, 1.0, w, 0,
                    null,
                    new Marker(lx, 0, lz, KIND_CLUSTER, allCleared, mixed || hasMod, tier, w, 0),
                    pieces, false, false));
        }
    }

    private static double animProgress(Map<SectorCoord, Long> unlocks, SectorCoord a, SectorCoord b, long now) {
        Long ta = unlocks.get(a);
        Long tb = unlocks.get(b);
        long t = ta == null ? (tb == null ? now : tb) : (tb == null ? ta : Math.max(ta, tb));
        return animProgress(now - t);
    }

    private static double animProgress(long elapsedNanos) {
        double p = Math.clamp(elapsedNanos / (double) UNLOCK_ANIM_NANOS, 0.0, 1.0);
        // ease-out cubic
        return 1.0 - Math.pow(1.0 - p, 3.0);
    }

    /** Liang–Barsky 線分クリップ（[-limit, +limit] の正方形内に収める）。 */
    static double[] clipSegment(double x0, double z0, double x1, double z1, double limit) {
        double dx = x1 - x0, dz = z1 - z0;
        double t0 = 0.0, t1 = 1.0;
        double[] p = {-dx, dx, -dz, dz};
        double[] q = {x0 + limit, limit - x0, z0 + limit, limit - z0};
        for (int i = 0; i < 4; i++) {
            if (Math.abs(p[i]) < 1e-9) {
                if (q[i] < 0) return null;
            } else {
                double r = q[i] / p[i];
                if (p[i] < 0) {
                    if (r > t1) return null;
                    if (r > t0) t0 = r;
                } else {
                    if (r < t0) return null;
                    if (r < t1) t1 = r;
                }
            }
        }
        return new double[]{x0 + t0 * dx, z0 + t0 * dz, x0 + t1 * dx, z0 + t1 * dz};
    }

    private static int areaIndex(StellaSeedArea area) {
        return switch (area) {
            case PLAINS -> 0;
            case FOREST -> 1;
            case DESERT -> 2;
            case SNOW -> 3;
            case RUINS -> 4;
            case CRYSTAL_CAVE -> 5;
        };
    }

    private static Block areaDotBlock(StellaSeedArea area) {
        return switch (area) {
            case PLAINS -> Block.MOSS_BLOCK;
            case FOREST -> Block.GREEN_CONCRETE;
            case DESERT -> Block.RED_SANDSTONE;
            case SNOW -> Block.SNOW_BLOCK;
            case RUINS -> Block.STONE_BRICKS;
            case CRYSTAL_CAVE -> Block.AMETHYST_BLOCK;
        };
    }

    // =========================================================================
    // 共有モデル造形（天面 Y=1.045 基準・Java/Bedrock 両版で完全共用）
    // =========================================================================
    private static List<Piece> buildStaticFramePieces() {
        var list = new ArrayList<Piece>();
        rim(list);
        list.replaceAll(p -> new Piece(p.material, p.x * TABLE_SCALE, p.y, p.z * TABLE_SCALE,
                p.w * TABLE_SCALE, p.h, p.d * TABLE_SCALE, p.yaw));
        for (Control c : CONTROLS) list.addAll(c.pieces);
        return List.copyOf(list);
    }

    /** 固定 11×11 卓の外枠に配置する 8 つの真鍮・銅・宝石の操作部品。 */
    private static List<Control> buildControls() {
        var list = new ArrayList<Control>(8);
        // 四辺の方角移動ボタン（真鍮の方位タブ＋矢印先端）。
        list.add(compassButton(ControlAction.PAN_NORTH, 0, -4.875, Math.PI, Block.RED_TERRACOTTA));
        list.add(compassButton(ControlAction.PAN_SOUTH, 0, 4.875, 0, Block.DARK_PRISMARINE));
        list.add(compassButton(ControlAction.PAN_EAST, 4.875, 0, Math.PI / 2, Block.DARK_PRISMARINE));
        list.add(compassButton(ControlAction.PAN_WEST, -4.875, 0, -Math.PI / 2, Block.DARK_PRISMARINE));

        // 広場正面（西縁）に並ぶ 4 つの測量器具ダイヤル（拡大・縮小・全体表示・現在地）。
        list.add(dialButton(ControlAction.FIT_ALL, -4.875, -3.10, Block.GOLD_BLOCK, Block.DIAMOND_BLOCK, 0.44));
        list.add(dialButton(ControlAction.ZOOM_IN, -4.875, -1.65, Block.GOLD_BLOCK, Block.SEA_LANTERN, 0.40));
        list.add(dialButton(ControlAction.ZOOM_OUT, -4.875, 1.65, Block.EXPOSED_CUT_COPPER, Block.OXIDIZED_COPPER, 0.40));
        list.add(dialButton(ControlAction.HOME, -4.875, 3.10, Block.GOLD_BLOCK, Block.RED_TERRACOTTA, 0.42));
        return List.copyOf(list);
    }

    private static Control compassButton(ControlAction action, double cx, double cz, double yaw, Block tip) {
        var parts = new ArrayList<Piece>(4);
        double c = Math.cos(yaw), s = Math.sin(yaw);
        parts.add(new Piece(Block.CHISELED_COPPER, cx, 1.096, cz, 0.56, 0.045, 0.52, yaw));
        parts.add(new Piece(Block.GOLD_BLOCK, cx, 1.141, cz, 0.44, 0.036, 0.36, yaw));
        double tx = cx + s * 0.24, tz = cz + c * 0.24;
        parts.add(new Piece(tip, tx, 1.158, tz, 0.24, 0.055, 0.22, yaw));
        parts.add(new Piece(Block.SEA_LANTERN, cx, 1.177, cz, 0.14, 0.035, 0.14, yaw));
        return new Control(action, cx, cz, parts);
    }

    private static Control dialButton(ControlAction action, double cx, double cz, Block bezel, Block gem, double size) {
        var parts = new ArrayList<Piece>(5);
        parts.add(new Piece(Block.STRIPPED_DARK_OAK_WOOD, cx, 1.096, cz, size * 1.25, 0.038, size * 1.25, 0));
        parts.add(new Piece(bezel, cx, 1.134, cz, size, 0.042, size, 0));
        parts.add(new Piece(Block.DARK_PRISMARINE, cx, 1.176, cz, size * 0.72, 0.034, size * 0.72, Math.PI / 4));
        parts.add(new Piece(gem, cx, 1.21, cz, size * 0.44, 0.068, size * 0.44, 0));
        if (action == ControlAction.ZOOM_IN) {
            parts.add(new Piece(Block.GOLD_BLOCK, cx, 1.28, cz, 0.08, 0.04, 0.24, 0));
            parts.add(new Piece(Block.GOLD_BLOCK, cx, 1.28, cz, 0.24, 0.04, 0.08, 0));
        } else if (action == ControlAction.ZOOM_OUT) {
            parts.add(new Piece(Block.GOLD_BLOCK, cx, 1.28, cz, 0.08, 0.04, 0.24, 0));
        }
        return new Control(action, cx, cz, parts);
    }

    /** 各操作部品の原寸モデル（Java/Bedrock 生成器が共用）。 */
    static List<Piece> controlLocalPieces(ControlAction action) {
        for (Control c : CONTROLS) {
            if (c.action == action) {
                var out = new ArrayList<Piece>(c.pieces.size());
                for (Piece p : c.pieces) {
                    out.add(new Piece(p.material, p.x - c.x, p.y, p.z - c.z, p.w, p.h, p.d, p.yaw));
                }
                return out;
            }
        }
        return List.of();
    }

    // 統合版のジオメトリ生成でも盤とピンを個別に取り出す。天面 Y=1.045 が縮尺の基準。
    static void rim(List<Piece> parts) {
        Block brass = Block.GOLD_BLOCK;
        parts.add(new Piece(Block.SCULK, 0, 1, 0, 3.04, .045, 3.04, 0));
        for (int i = 0; i < 4; i++) {
            var side = new Side(parts, i * Math.PI / 2);
            // 木口に沿って青緑の帯を回し、上下の真鍮の細縁と中央の留め具を見せる。
            side.add(Block.STRIPPED_DARK_OAK_WOOD, 0, .50, 1.59, 2.92, .50, .18);
            side.add(Block.WARPED_PLANKS, 0, .53, 1.695, 2.90, .12, .05);
            side.add(brass, 0, .65, 1.698, 2.92, .022, .034);
            side.add(Block.EXPOSED_CUT_COPPER, 0, .91, 1.70, 2.90, .084, .06);
            side.add(brass, 0, .70, 1.698, .28, .18, .05);
            side.add(Block.CYAN_CONCRETE, 0, .73, 1.74, .17, .12, .05);
            // 濃い木枠に青銅の物差しを埋め、長短の目盛りを金で刻む。
            side.add(Block.DARK_OAK_PLANKS, 0, 1, 1.625, 2.92, .082, .21);
            side.add(brass, 0, 1.045, 1.507, 2.92, .023, .026);
            side.add(Block.OXIDIZED_CUT_COPPER, 0, 1.082, 1.625, 2.92, .014, .115);
            for (int sign : new int[]{-1, 1}) {
                side.add(brass, sign * .37, 1.096, 1.604, .032, .016, .07);
                side.add(brass, sign * .74, 1.096, 1.625, .046, .021, .112);
                side.add(brass, sign * 1.11, 1.096, 1.604, .032, .016, .07);
                side.add(Block.EXPOSED_CUT_COPPER, sign * 1.32, 1.096, 1.625, .09, .031, .22);
            }
            // 各隅は型押しの柱に段付きの灯座を重ねる（各辺中央は外枠操作部品用に空ける）。
            side.add(Block.CHISELED_COPPER, 1.62, .50, 1.62, .32, .59, .32);
            side.add(brass, 1.62, 1.09, 1.62, .36, .048, .36);
            side.add(Block.DARK_PRISMARINE, 1.62, 1.138, 1.62, .282, .072, .282);
            side.add(Block.SEA_LANTERN, 1.62, 1.21, 1.62, .18, .088, .18);
        }
    }

    private record Side(List<Piece> pieces, double angle) {
        void add(Block block, double x, double y, double z, double w, double h, double d) {
            double c = Math.cos(angle), s = Math.sin(angle);
            pieces.add(new Piece(block, c * x + s * z, y, c * z - s * x, w, h, d, angle));
        }
    }

    private record Model(List<Piece> pieces, double ox, double oz, double unit) {
        void add(Block block, double x, double y, double z, double w, double h, double d) {
            pieces.add(new Piece(block, ox + x * unit, DECK + y * unit, oz + z * unit,
                    w * unit, h * unit, d * unit, 0));
        }
    }

    /** 統合版の模型生成と互換のヘルパー（原点基準）。 */
    static void miniature(List<Piece> pieces, Site s, double step) {
        miniatureAt(pieces, s, s.x * step, s.z * step, step);
    }

    /** HIGH LOD: 地形・装飾・攻略状態を詳細に表す立体模型。 */
    static void miniatureAt(List<Piece> pieces, Site s, double ox, double oz, double step) {
        var m = new Model(pieces, ox, oz, step / 16.0);
        m.add(Block.DEEPSLATE_TILES, 0, 0, 0, 10.2, .72, 10.2);
        m.add(s.cleared ? Block.GOLD_BLOCK : Block.OXIDIZED_COPPER, 0, .72, 0, 11, .98, 11);
        if (s.area == null) {
            m.add(Block.CHISELED_POLISHED_BLACKSTONE, 0, 1.7, 0, 9.6, 1, 9.6);
            m.add(Block.CYAN_CONCRETE, 0, 2.7, 0, 8.6, .28, 8.6);
            m.add(Block.GOLD_BLOCK, 0, 2.98, 0, 9, .36, 1.1);
            m.add(Block.RED_TERRACOTTA, 0, 2.98, -3.625, 1.6, .65, 2.75);
            m.add(Block.DIAMOND_BLOCK, 0, 2.98, 3.625, 1.6, .65, 2.75);
            m.add(Block.DARK_PRISMARINE, 0, 3.34, 0, 4.5, 1.1, 4.5);
            m.add(Block.GOLD_BLOCK, 0, 4.44, 0, 3.8, .72, 3.8);
            m.add(Block.SEA_LANTERN, 0, 5.16, 0, 2.8, 4, 2.8);
            m.add(Block.GOLD_BLOCK, 0, 9.16, 0, 3.2, .64, 3.2);
            m.add(Block.DIAMOND_BLOCK, 0, 9.8, 0, 2.3, 1.85, 2.3);
            m.add(Block.SEA_LANTERN, 0, 11.65, 0, 1.25, 1.3, 1.25);
            return;
        }
        switch (s.area) {
            case PLAINS -> {
                m.add(Block.MOSS_BLOCK, 0, 1.7, 0, 9.5, 1, 9.5);
                m.add(Block.LIME_TERRACOTTA, -1.85, 2.7, -1.45, 5.6, 1.2, 6.3);
                m.add(Block.MOSS_BLOCK, -2.25, 3.9, -2.1, 4.4, 1.1, 4.3);
                m.add(Block.GRASS_BLOCK, -2.75, 5, -2.35, 2.8, .75, 2.9);
                m.add(Block.GRASS_BLOCK, 3.65, 2.7, .5, 2, 1.3, 5.8);
                m.add(Block.LIGHT_BLUE_CONCRETE, -1.84, 2.7, 2.55, 5.8, .22, 1.62);
                m.add(Block.LIGHT_BLUE_CONCRETE, 1.84, 2.7, -.67, 1.56, .22, 8.06);
                m.add(Block.SPRUCE_PLANKS, 1.8, 2.92, .5, 1.7, .54, 1.4);
            }
            case FOREST -> {
                m.add(Block.MOSS_BLOCK, 0, 1.7, 0, 9.5, 1.15, 9.5);
                m.add(Block.SPRUCE_WOOD, -2, 2.85, -1.4, 1.3, 2.15, 1.3);
                m.add(Block.GREEN_CONCRETE, -2, 5, -1.4, 4.8, 2.15, 5.2);
                m.add(Block.MOSS_BLOCK, -2, 7.15, -1.4, 3.45, 2.25, 3.5);
                m.add(Block.LIME_TERRACOTTA, -2, 9.4, -1.4, 1.65, 1.7, 1.75);
                m.add(Block.SPRUCE_WOOD, 2.4, 2.85, 1.95, 1.3, 1.9, 1.3);
                m.add(Block.LIME_TERRACOTTA, 2.4, 4.75, 1.95, 3.9, 2.5, 4.6);
                m.add(Block.MOSS_BLOCK, 2.9, 7.25, 1.55, 2.9, 1, 3.25);
                m.add(Block.GREEN_TERRACOTTA, -2.95, 2.85, 3.15, 2.5, 1.25, 2.35);
            }
            case DESERT -> {
                m.add(Block.SAND, 0, 1.7, 0, 9.5, 1.1, 9.5);
                m.add(Block.RED_SANDSTONE, -1.65, 2.8, -1, 5.85, 1.6, 6.5);
                m.add(Block.ORANGE_TERRACOTTA, -2, 4.4, -1.65, 4.5, 2.95, 4.8);
                m.add(Block.CUT_SANDSTONE, -2, 7.35, -1.65, 4.7, .72, 5);
                m.add(Block.RED_SANDSTONE, -2, 8.07, -1.65, 5.2, 1.18, 5.4);
                m.add(Block.RED_SANDSTONE, 3, 2.8, 1.6, 2.5, 2.3, 4.5);
                m.add(Block.SMOOTH_SANDSTONE, 3, 5.1, 1.6, 3.1, .8, 5.05);
                m.add(Block.YELLOW_TERRACOTTA, -2.4, 2.8, 3.5, 4.1, .76, 2.15);
            }
            case SNOW -> {
                m.add(Block.BLUE_ICE, 0, 1.7, 0, 9.5, 1, 9.5);
                m.add(Block.PACKED_ICE, -1.75, 2.7, -1.1, 5.7, 2.6, 6.95);
                m.add(Block.LIGHT_BLUE_TERRACOTTA, -2, 5.3, -1.5, 4.3, 2.6, 4.55);
                m.add(Block.SNOW_BLOCK, -2, 7.9, -1.5, 3.35, 1.95, 3.65);
                m.add(Block.SNOW_BLOCK, -2.3, 9.85, -1.75, 1.55, 1.65, 1.8);
                m.add(Block.PACKED_ICE, 2.95, 2.7, 1.4, 3.45, 3.3, 5.5);
                m.add(Block.SNOW_BLOCK, 3, 6, 1.7, 2.55, 1.5, 3.35);
                m.add(Block.SNOW_BLOCK, 3.1, 7.5, 1.55, 1.3, 1.15, 1.65);
                m.add(Block.SNOW_BLOCK, -.85, 2.7, 3.45, 3.72, .88, 1.85);
            }
            case RUINS -> {
                m.add(Block.CRACKED_STONE_BRICKS, 0, 1.7, 0, 9.5, 1, 9.5);
                m.add(Block.STONE_BRICKS, 0, 2.7, -1.65, 8.9, 1.1, 4.8);
                m.add(Block.STONE_BRICKS, -2.65, 3.8, -2, 2.25, 4.5, 2.45);
                m.add(Block.CHISELED_STONE_BRICKS, -2.65, 8.3, -2, 3.05, 1, 3.15);
                m.add(Block.POLISHED_TUFF, -1.1, 9.3, -2, 6.85, 1.32, 2.95);
                m.add(Block.MOSSY_STONE_BRICKS, 2.65, 3.8, -2, 2.35, 3.45, 2.55);
                m.add(Block.CHISELED_STONE_BRICKS, 2.65, 7.25, -2, 2.7, .94, 2.9);
                m.add(Block.MOSSY_COBBLESTONE, 3, 2.7, 2.9, 2.85, 1.5, 2.6);
                m.add(Block.STONE_BRICKS, -.35, 2.7, 1.65, 3.7, .52, 1.75);
            }
            case CRYSTAL_CAVE -> {
                m.add(Block.COBBLED_DEEPSLATE, 0, 1.7, 0, 9.5, 1.15, 9.5);
                m.add(Block.AMETHYST_BLOCK, -.45, 2.85, -1.4, 3.2, 6.45, 3.4);
                m.add(Block.PURPUR_BLOCK, -.45, 9.3, -1.4, 2.3, 1.6, 2.4);
                m.add(Block.CALCITE, -.45, 10.9, -1.4, 1.15, 1.3, 1.2);
                m.add(Block.AMETHYST_BLOCK, 2.9, 2.85, 1.45, 2.75, 4.35, 3);
                m.add(Block.PURPUR_BLOCK, 2.9, 7.2, 1.45, 1.4, 1.55, 1.55);
                m.add(Block.BUDDING_AMETHYST, -3.35, 2.85, 1.75, 2.25, 2.85, 2.65);
                m.add(Block.PURPUR_BLOCK, -3.35, 5.7, 1.75, 1.24, 1.05, 1.48);
                m.add(Block.AMETHYST_BLOCK, -.35, 2.85, 2.75, 1.8, 1.96, 2.08);
            }
        }
        if (StellaSectorMeta.hasModifier(s.modifiers)) {
            // 将来の特殊効果・希少エリア用の上部アクセント（通常エリアには出ない）。
            m.add(Block.SEA_LANTERN, 3.4, 2.9, -3.4, 1.6, 1.6, 1.6);
        }
    }

    /** MEDIUM LOD（15×15 / 21×21）: 少ない部品で地形の特徴と攻略状態を判別できる小型模型。 */
    static void miniatureLod(List<Piece> pieces, Site s, double step) {
        miniatureLodAt(pieces, s, s.x * step, s.z * step, step);
    }

    static void miniatureLodAt(List<Piece> pieces, Site s, double ox, double oz, double step) {
        var m = new Model(pieces, ox, oz, step / 16.0);
        m.add(s.cleared ? Block.GOLD_BLOCK : Block.OXIDIZED_COPPER, 0, 0, 0, 12.2, 1.5, 12.2);
        if (s.area == null) {
            m.add(Block.CYAN_CONCRETE, 0, 1.5, 0, 9.6, 1.8, 9.6);
            m.add(Block.SEA_LANTERN, 0, 3.3, 0, 4.2, 7.2, 4.2);
            return;
        }
        switch (s.area) {
            case PLAINS -> {
                m.add(Block.MOSS_BLOCK, 0, 1.5, 0, 10.2, 2.0, 10.2);
                m.add(Block.GRASS_BLOCK, -1.6, 3.5, -1.4, 5.4, 2.2, 5.4);
            }
            case FOREST -> {
                m.add(Block.MOSS_BLOCK, 0, 1.5, 0, 10.2, 1.6, 10.2);
                m.add(Block.GREEN_CONCRETE, 0, 3.1, 0, 6.2, 6.2, 6.2);
            }
            case DESERT -> {
                m.add(Block.SAND, 0, 1.5, 0, 10.2, 1.6, 10.2);
                m.add(Block.RED_SANDSTONE, -1.2, 3.1, -1.0, 6.8, 5.2, 6.8);
            }
            case SNOW -> {
                m.add(Block.PACKED_ICE, 0, 1.5, 0, 10.2, 2.2, 10.2);
                m.add(Block.SNOW_BLOCK, -1.0, 3.7, -1.0, 5.6, 5.4, 5.6);
            }
            case RUINS -> {
                m.add(Block.CRACKED_STONE_BRICKS, 0, 1.5, 0, 10.2, 1.8, 10.2);
                m.add(Block.STONE_BRICKS, 0, 3.3, -1.5, 8.2, 5.0, 3.6);
            }
            case CRYSTAL_CAVE -> {
                m.add(Block.COBBLED_DEEPSLATE, 0, 1.5, 0, 10.2, 1.6, 10.2);
                m.add(Block.AMETHYST_BLOCK, 0, 3.1, 0, 4.6, 7.6, 4.6);
            }
        }
    }

    /** OVERVIEW LOD: 地形色と攻略枠を一目で識別できる平型ドットマーカー。 */
    private static void dotMarkerAt(List<Piece> pieces, StellaSeedArea area, double ox, double oz,
                                    double size, boolean cleared, boolean hasMod) {
        Block rim = area == null ? Block.DIAMOND_BLOCK : cleared ? Block.GOLD_BLOCK : Block.OXIDIZED_COPPER;
        Block core = area == null ? Block.SEA_LANTERN : areaDotBlock(area);
        double rimH = 0.030;
        double coreH = area == null ? 0.095 : cleared ? 0.062 : 0.048;
        pieces.add(new Piece(rim, ox, DECK, oz, size, rimH, size, 0));
        pieces.add(new Piece(core, ox, DECK + rimH, oz, size * 0.72, coreH, size * 0.72, 0));
        if (hasMod) {
            pieces.add(new Piece(Block.SEA_LANTERN, ox, DECK + rimH + coreH, oz, size * 0.34, 0.04, size * 0.34, 0));
        }
    }

    private static List<Piece> ringPieces(double cx, double cz, double scale, Block mat, double y) {
        double outer = 0.48 * scale;
        double thick = Math.max(0.03, 0.06 * scale);
        return List.of(
                new Piece(mat, cx, y, cz - outer, outer * 2 + thick, 0.04, thick, 0),
                new Piece(mat, cx, y, cz + outer, outer * 2 + thick, 0.04, thick, 0),
                new Piece(mat, cx - outer, y, cz, thick, 0.04, outer * 2 - thick, 0),
                new Piece(mat, cx + outer, y, cz, thick, 0.04, outer * 2 - thick, 0));
    }

    private static List<Piece> playerArrowPieces(double cx, double y, double cz, double scale, double yawRad) {
        double c = Math.cos(yawRad), s = Math.sin(yawRad);
        double shaftW = 0.14 * scale, shaftL = 0.36 * scale;
        double headW = 0.34 * scale, headL = 0.18 * scale;
        double offset = 0.22 * scale;
        return List.of(
                new Piece(Block.SEA_LANTERN, cx, y, cz, shaftW, 0.05, shaftL, yawRad),
                new Piece(Block.RED_TERRACOTTA, cx + s * offset, y + 0.01, cz + c * offset, headW, 0.06, headL, yawRad));
    }

    private static List<Piece> frontierPieces(double cx, double cz, double scale) {
        return List.of(new Piece(Block.CYAN_CONCRETE, cx, DECK + 0.008, cz, scale, 0.04, scale, Math.PI / 4));
    }

    /** Java/Bedrock マーカーモデル（原寸）。 */
    static List<Piece> markerLocalPieces(String name) {
        return switch (name) {
            case "marker_selected" -> ringPieces(0, 0, 1.0, Block.GOLD_BLOCK, DECK + 0.015);
            case "marker_player" -> playerArrowPieces(0, DECK + 0.02, 0, 1.0, 0);
            case "marker_frontier" -> frontierPieces(0, 0, 1.0);
            default -> List.of();
        };
    }
}
