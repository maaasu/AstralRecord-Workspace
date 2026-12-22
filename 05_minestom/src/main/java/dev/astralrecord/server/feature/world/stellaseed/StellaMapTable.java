package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorNode;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** 広場東の測量卓。西端を固定し、模型の間隔を保ったまま最大 9×9 区画まで拡張する。 */
final class StellaMapTable {
    private static final int MAX_RADIUS = 4;
    private static final double STEP = .96;
    private static final double DECK = 1.045;
    private final Predicate<Player> javaTableReady;
    private final Map<Player, Projection> viewers = new IdentityHashMap<>();
    private final Map<View, Projection> projections = new EnumMap<>(View.class);
    private Layout drawing;
    private List<Site> drawn;
    private int radius;
    private boolean dirty = true;

    StellaMapTable() {
        this(player -> false);
    }

    StellaMapTable(Predicate<Player> javaTableReady) {
        this.javaTableReady = javaTableReady;
    }

    synchronized int radius() {
        return radius;
    }

    synchronized Pos center(Pos spawn) {
        return spawn == null ? null : new Pos(3.5 + Math.max(1, radius), spawn.blockY(), .5);
    }

    synchronized boolean covers(Pos spawn, Point point) {
        return radius > 0 && contains(spawn, point, radius);
    }

    static boolean contains(Pos spawn, Point point) {
        return contains(spawn, point, 1);
    }

    private static boolean contains(Pos spawn, Point point, int radius) {
        return spawn != null && point.blockY() == spawn.blockY()
                && onBase(point.blockX() - (3 + radius), point.blockZ(), radius);
    }

    private static boolean onBase(int x, int z, int radius) {
        int edge = radius + 1;
        return Math.abs(x) <= edge && Math.abs(z) <= edge && Math.abs(x) + Math.abs(z) < 2 * edge;
    }

    private static int radiusOf(List<Site> sites) {
        int max = 1;
        for (Site site : sites) max = Math.max(max, Math.max(Math.abs(site.x), Math.abs(site.z)));
        return Math.min(MAX_RADIUS, max);
    }

    private static double scale(int radius) {
        return (2 * radius + 1) / 3.0;
    }

    // 実ブロックの上に置く縮景。中心基準の水平座標、底面の高さと寸法はブロック単位。
    record Piece(Block material, double x, double y, double z, double w, double h, double d, double yaw) {}
    record Site(int x, int z, StellaSeedArea area, boolean cleared) {}
    record Base(int x, int z, Block material) {}

    /** クリック判定も描画済みの各小片を使う。座標は卓の中心を原点とし、縮尺を適用済み。 */
    record Target(int x, int z, double step, List<Piece> pieces) {
        Target {
            pieces = List.copyOf(pieces);
        }
    }

    synchronized List<Target> targets() {
        return drawing == null ? List.of() : drawing.targets;
    }

    synchronized List<Piece> frame() {
        return drawing == null ? List.of() : drawing.frame;
    }

    static List<Base> base(List<Site> sites) {
        List<Base> blocks = new ArrayList<>();
        int radius = radiusOf(sites);
        int edge = radius + 1;
        for (int x = -edge; x <= edge; x++) for (int z = -edge; z <= edge; z++) {
            if (!onBase(x, z, radius)) continue;
            Block material = Block.DARK_PRISMARINE;
            if (Math.abs(x) == edge || Math.abs(z) == edge) {
                // 中央の踏み段だけ青銅にして、四方の立ち位置を黒石の両脇から区別する。
                material = (x == 0 || z == 0) ? Block.WAXED_WEATHERED_CUT_COPPER_SLAB
                        : Block.POLISHED_BLACKSTONE_BRICK_SLAB;
            } else if (x == 0 && z == 0) material = Block.LODESTONE;
            else for (Site s : sites) if (s.x == x && s.z == z) {
                material = s.cleared ? Block.GOLD_BLOCK : s.area.obeliskCore();
                break;
            }
            blocks.add(new Base(x, z, material));
        }
        return blocks;
    }

    synchronized void invalidate() {
        dirty = true;
    }

    synchronized void refresh(Instance instance, Pos spawn, Map<SectorCoord,SectorNode> nodes, long seed) {
        if (spawn == null) return;
        if (dirty) update(instance, spawn, nodes, seed);
        if (drawing == null) return;
        Pos at = center(spawn);
        // 境目を往復しても模型一式を再送し続けないよう、近づく時と離れる時に2ブロックの差を持たせる。
        for (Player player : List.copyOf(viewers.keySet())) {
            if (!nearby(player, instance, at, 22)) forget(player);
        }
        for (Player player : instance.getPlayers()) {
            if (!nearby(player, instance, at, 20)) continue;
            View view = BedrockInventoryBridge.isBedrock(player) ? View.BEDROCK
                    : javaTableReady.test(player) ? View.MODELS : View.BLOCKS;
            var projection = projections.computeIfAbsent(view, key -> project(key, at));
            if (viewers.get(player) == projection) continue;
            forget(player);
            player.sendPackets(projection.spawn);
            viewers.put(player, projection);
        }
    }

    private static boolean nearby(Player player, Instance instance, Pos at, int range) {
        return player.isOnline() && player.getInstance() == instance
                && player.getPosition().distanceSquared(at) <= range * range;
    }

    private void update(Instance instance, Pos spawn, Map<SectorCoord,SectorNode> nodes, long seed) {
        var sites = new ArrayList<Site>();
        for (int z = -MAX_RADIUS; z <= MAX_RADIUS; z++) for (int x = -MAX_RADIUS; x <= MAX_RADIUS; x++) {
            var node = nodes.get(new SectorCoord(x, z));
            if (node != null) sites.add(new Site(x, z, node.area, node.cleared));
        }
        if (sites.equals(drawn)) {
            dirty = false;
            return;
        }
        int next = radiusOf(sites);
        if (next > radius) {
            SectorNode east = nodes.get(new SectorCoord(1, 0));
            if (east == null) return;
            var floor = approach(spawn, east.origin, next);
            // 拡張予定地に人がいれば旧卓と当たり判定を保ち、次の更新で再試行する。
            for (Player player : instance.getPlayers()) {
                var box = player.getBoundingBox();
                if (occupied(spawn, player.getPosition(), box.width(), box.depth(), radius, next, floor)) return;
            }
            for (Footing cell : floor) {
                if (radius == 0 || !onBase(cell.x - 3 - radius, cell.z, radius)) prepare(instance, cell);
            }
        }
        var updated = layout(sites, seed, new ArrayList<>());
        for (Base b : base(sites)) {
            int x = 3 + next + b.x;
            if (!instance.getBlock(x, spawn.blockY(), b.z).compare(b.material)) {
                instance.setBlock(x, spawn.blockY(), b.z, b.material);
            }
        }
        clear();
        radius = next;
        drawing = updated;
        drawn = List.copyOf(sites);
        dirty = false;
    }

    private record Footing(int x, int y, int z, Block material) {}

    /** 卓の両側に一列ずつ歩道を確保し、東の星標の台座直前で既存の道へつなぐ。 */
    private static List<Footing> approach(Pos spawn, Pos east, int radius) {
        var floor = new ArrayList<Footing>();
        int edge = 2 * radius + 4;
        int end = east.blockX() - 3;
        int rise = east.blockY() - spawn.blockY();
        for (int x = 2; x < end; x++) for (int z = -radius-2; z <= radius+2; z++) {
            if (x*x + z*z <= 50) continue; // 広場の床はそのまま使う。
            int across = Math.abs(east.blockZ() - z);
            if (x > edge + 1 && across > 1) continue;
            // 最大時は東縁から台座まで最短2歩。高低差が4段でも外周を曲がって1段ずつ歩ける。
            int steps = x <= edge ? 0 : Math.max(0, Math.abs(rise) - (end - x) - across);
            int y = spawn.blockY() - 1 + Integer.signum(rise) * steps;
            Block top = x > edge && across <= 1 ? (across == 0 ? Block.COARSE_DIRT : Block.GRASS_BLOCK)
                    : (x + z) % 2 == 0 ? Block.STONE_BRICKS : Block.MOSSY_STONE_BRICKS;
            floor.add(new Footing(x, y, z, top));
        }
        return floor;
    }

    private static boolean occupied(Pos spawn, Pos p, double width, double depth,
                                    int previous, int next, List<Footing> floor) {
        int minX = (int)Math.floor(p.x() - width/2), maxX = (int)Math.floor(p.x() + width/2);
        int minZ = (int)Math.floor(p.z() - depth/2), maxZ = (int)Math.floor(p.z() + depth/2);
        for (int x=minX; x<=maxX; x++) for (int z=minZ; z<=maxZ; z++) {
            if (!onBase(x - 3 - next, z, next)) continue;
            // 西端は拡張時も同じ高さの半ブロック。人が乗っていても床を変えない。
            if (previous == 0 || !onBase(x - 3 - previous, z, previous)
                    || (x != 2 && p.y() < spawn.blockY() + 1)) return true;
        }
        for (Footing cell : floor) {
            if (cell.x >= minX && cell.x <= maxX && cell.z >= minZ && cell.z <= maxZ
                    && !(previous > 0 && onBase(cell.x - 3 - previous, cell.z, previous))) return true;
        }
        return false;
    }

    private static void prepare(Instance instance, Footing cell) {
        int x = cell.x, z = cell.z;
        for (int y = cell.y - 1; y > -64; y--) {
            Block below = instance.getBlock(x, y, z);
            if (below.solid() && !below.liquid() && !StellaSeedWorlds.isVegetationOrCanopy(below)) break;
            instance.setBlock(x, y, z, Block.COBBLESTONE);
        }
        instance.setBlock(x, cell.y, z, cell.material);
        for (int y = cell.y + 1; y <= Math.min(319, cell.y + 6); y++)
            if (!instance.getBlock(x, y, z).air()) instance.setBlock(x, y, z, Block.AIR);
    }

    synchronized void forget(Player player) {
        Projection previous = viewers.remove(player);
        if (previous != null && player.isOnline()) player.sendPacket(previous.destroy);
    }

    synchronized void clear() {
        for (Player viewer : List.copyOf(viewers.keySet())) forget(viewer);
        projections.clear();
        drawing = null;
        radius = 0;
        drawn = null;
        dirty = true;
    }

    // Geyser へ渡す下位32ビットはエンティティID。旧縮尺フラグは0に保ち、半径は44〜45ビットに載せる。
    record Marker(double x, double z, int kind, boolean cleared, boolean compact, int direction, int radius) {
        UUID id(int entityId) {
            return new UUID(0x415354535354424CL, Integer.toUnsignedLong(entityId) | (long) kind << 32
                    | (cleared ? 1L << 40 : 0) | (compact ? 1L << 41 : 0) | (long) direction << 42
                    | (long) (radius - 1) << 44);
        }
    }

    private enum View { MODELS, BLOCKS, BEDROCK }
    private record Projection(List<ServerPacket> spawn, DestroyEntitiesPacket destroy) {}

    // 物理 Entity は登録せず、実際に近くにいる閲覧者の版だけ一度組み立てて共有する。
    private Projection project(View view, Pos at) {
        var packets = new ArrayList<ServerPacket>();
        var ids = new ArrayList<Integer>();
        switch (view) {
            case BEDROCK -> {
                for (Marker marker : drawing.markers) {
                    var display = new Entity(EntityType.TEXT_DISPLAY);
                    append(packets, ids, display, marker.id(display.getEntityId()), at.add(marker.x, 0, marker.z));
                }
            }
            case MODELS -> {
                double factor = scale(radius);
                item(packets, ids, at, "table", new Vec(factor,1,factor));
                Vec size = new Vec(STEP,STEP,STEP);
                item(packets, ids, at.add(0,DECK,0), "hub", size);
                for (Site site : drawn) {
                    String name = site.area.id() + (site.cleared ? "_cleared" : "");
                    item(packets, ids, at.add(site.x*STEP, DECK, site.z*STEP), name, size);
                }
                for (Piece link : drawing.links) block(packets, ids, at, link);
            }
            case BLOCKS -> {
                for (Piece piece : drawing.parts) block(packets, ids, at, piece);
            }
        }
        return new Projection(List.copyOf(packets), new DestroyEntitiesPacket(ids));
    }

    private static void item(List<ServerPacket> packets, List<Integer> ids, Pos at, String name, Vec size) {
        var display = new Entity(EntityType.ITEM_DISPLAY);
        display.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setItemStack(ItemStack.of(Material.PAPER)
                    .with(DataComponents.ITEM_MODEL, "astralrecord:stella_map_" + name));
            meta.setScale(size);
            meta.setViewRange(.45f);
            meta.setBrightness(12, 15);
        });
        append(packets, ids, display, display.getUuid(), at);
    }

    private static void block(List<ServerPacket> packets, List<Integer> ids, Pos at, Piece p) {
        Entity display = new Entity(EntityType.BLOCK_DISPLAY);
        display.editEntityMeta(BlockDisplayMeta.class, meta -> {
            meta.setBlockState(p.material);
            meta.setScale(new Vec(p.w, p.h, p.d));
            double c = Math.cos(p.yaw), s = Math.sin(p.yaw);
            meta.setTranslation(new Vec(p.x - (c * p.w + s * p.d) / 2, p.y, p.z - (c * p.d - s * p.w) / 2));
            if (p.yaw != 0) meta.setLeftRotation(new float[]{0, (float)Math.sin(p.yaw/2), 0, (float)Math.cos(p.yaw/2)});
            meta.setViewRange(.45f);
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

    private record Layout(List<Piece> parts, List<Piece> frame, List<Target> targets,
                          List<Marker> markers, List<Piece> links) {}

    static List<Piece> pieces(List<Site> sites, long seed, List<Marker> markers) {
        return layout(sites, seed, markers).parts();
    }

    private static Layout layout(List<Site> sites, long seed, List<Marker> markers) {
        var frame = new ArrayList<Piece>();
        var targets = new ArrayList<Target>();
        rim(frame);
        int radius = radiusOf(sites);
        double factor = scale(radius);
        frame.replaceAll(p -> new Piece(p.material, p.x*factor,p.y,p.z*factor,p.w*factor,p.h,p.d*factor,p.yaw));
        int rimSize = frame.size();
        double step = STEP;
        markers.add(new Marker(0, 0, 0, false, false, 0, radius));
        var all = new LinkedHashMap<SectorCoord, Site>();
        for (Site s : sites) {
            if (Math.abs(s.x) <= radius && Math.abs(s.z) <= radius) all.put(new SectorCoord(s.x, s.z), s);
        }
        all.put(SectorCoord.ORIGIN, new Site(0,0,null,true));
        for (var entry : all.entrySet()) {
            Site from = entry.getValue();
            for (SectorCoord neighbor : entry.getKey().neighbors(seed)) {
                Site to = all.get(neighbor);
                if (to == null || to.z < from.z || to.z == from.z && to.x <= from.x) continue;
                double dx=to.x-from.x, dz=to.z-from.z;
                int direction = dz==0 ? 0 : dx>0 ? 1 : dx==0 ? 2 : 3;
                markers.add(new Marker((from.x+to.x)*step/2, (from.z+to.z)*step/2,
                        from.cleared || to.cleared ? 8 : 9, false, false, direction, radius));
                frame.add(new Piece(from.cleared || to.cleared ? Block.GOLD_BLOCK : Block.EXPOSED_CUT_COPPER,
                        (from.x+to.x)*step/2,DECK,(from.z+to.z)*step/2,
                        step*Math.hypot(dx,dz),.012,.037,-Math.atan2(dz,dx)));
            }
            var model = new ArrayList<Piece>();
            miniature(model, from, step);
            targets.add(new Target(from.x, from.z, step, model));
            int kind = from.area == null ? 1 : switch (from.area) {
                case PLAINS -> 2;
                case FOREST -> 3;
                case DESERT -> 4;
                case SNOW -> 5;
                case RUINS -> 6;
                case CRYSTAL_CAVE -> 7;
            };
            markers.add(new Marker(from.x*step, from.z*step, kind, kind>1 && from.cleared, false, 0, radius));
        }
        var parts = new ArrayList<>(frame);
        for (Target target : targets) parts.addAll(target.pieces());
        return new Layout(List.copyOf(parts), List.copyOf(frame), List.copyOf(targets),
                List.copyOf(markers), List.copyOf(frame.subList(rimSize, frame.size())));
    }

    // 統合版のジオメトリ生成でも盤とピンを個別に取り出す。天面 Y=1.045 が縮尺の基準。
    static void rim(List<Piece> parts) {
        Block brass = Block.GOLD_BLOCK;
        parts.add(new Piece(Block.SCULK, 0,1,0,3.04,.045,3.04,0));
        for (int i=0; i<4; i++) {
            var side = new Side(parts, i * Math.PI / 2);
            // 木口に沿って青緑の帯を回し、上下の真鍮の細縁と中央の留め具を見せる。
            side.add(Block.STRIPPED_DARK_OAK_WOOD,0,.50,1.59,2.92,.50,.18);
            side.add(Block.WARPED_PLANKS,0,.53,1.695,2.90,.12,.05);
            side.add(brass,0,.65,1.698,2.92,.022,.034);
            side.add(Block.EXPOSED_CUT_COPPER,0,.91,1.70,2.90,.084,.06);
            side.add(brass,0,.70,1.698,.28,.18,.05);
            side.add(Block.CYAN_CONCRETE,0,.73,1.74,.17,.12,.05);
            // 濃い木枠に青銅の物差しを埋め、長短の目盛りを金で刻む。
            side.add(Block.DARK_OAK_PLANKS,0,1,1.625,2.92,.082,.21);
            side.add(brass,0,1.045,1.507,2.92,.023,.026);
            side.add(Block.OXIDIZED_CUT_COPPER,0,1.082,1.625,2.92,.014,.115);
            for (int sign : new int[]{-1,1}) {
                side.add(brass,sign*.37,1.096,1.604,.032,.016,.07);
                side.add(brass,sign*.74,1.096,1.625,.046,.021,.112);
                side.add(brass,sign*1.11,1.096,1.604,.032,.016,.07);
                side.add(Block.EXPOSED_CUT_COPPER,sign*1.32,1.096,1.625,.09,.031,.22);
            }
            // 各隅は型押しの柱に段付きの灯座を重ねる。
            side.add(Block.CHISELED_COPPER,1.62,.50,1.62,.32,.59,.32);
            side.add(brass,1.62,1.09,1.62,.36,.048,.36);
            side.add(Block.DARK_PRISMARINE,1.62,1.138,1.62,.282,.072,.282);
            side.add(Block.SEA_LANTERN,1.62,1.21,1.62,.18,.088,.18);
            side.add(brass,0,1.096,1.625,.24,.038,.20);
            if (i==2) {
                // 朱の北針は二段の細い先端を外へ向け、南・東・西と形も変える。
                side.add(Block.RED_TERRACOTTA,0,1.134,1.626,.18,.05,.18);
                side.add(Block.RED_TERRACOTTA,0,1.147,1.75,.09,.035,.12);
            } else {
                side.add(Block.DARK_PRISMARINE,0,1.134,1.625,.14,.032,.11);
            }
        }
    }

    private record Side(List<Piece> pieces, double angle) {
        void add(Block block, double x, double y, double z, double w, double h, double d) {
            double c=Math.cos(angle), s=Math.sin(angle);
            pieces.add(new Piece(block,c*x+s*z,y,c*z-s*x,w,h,d,angle));
        }
    }

    private record Model(List<Piece> pieces, Site site, double unit) {
        void add(Block block, double x,double y,double z,double w,double h,double d) {
            pieces.add(new Piece(block,(site.x*16+x)*unit,1.045+y*unit,(site.z*16+z)*unit,
                    w*unit,h*unit,d*unit,0));
        }
    }

    // 統合版の模型生成と共用。1 区画を 16 とし、中心から 5.5 以内に模型を収めて隣の区画を空ける。
    static void miniature(List<Piece> pieces, Site s, double step) {
        var m = new Model(pieces, s, step/16);
        m.add(Block.DEEPSLATE_TILES,0,0,0,10.2,.72,10.2);
        m.add(s.cleared ? Block.GOLD_BLOCK : Block.OXIDIZED_COPPER,0,.72,0,11,.98,11);
        if (s.area==null) {
            // 携帯星図の赤と水色の針を写した方位盤。広場の灯だけが一番高くなる。
            m.add(Block.CHISELED_POLISHED_BLACKSTONE,0,1.7,0,9.6,1,9.6);
            m.add(Block.CYAN_CONCRETE,0,2.7,0,8.6,.28,8.6);
            m.add(Block.GOLD_BLOCK,0,2.98,0,9,.36,1.1);
            m.add(Block.RED_TERRACOTTA,0,2.98,-3.625,1.6,.65,2.75);
            m.add(Block.DIAMOND_BLOCK,0,2.98,3.625,1.6,.65,2.75);
            m.add(Block.DARK_PRISMARINE,0,3.34,0,4.5,1.1,4.5);
            m.add(Block.GOLD_BLOCK,0,4.44,0,3.8,.72,3.8);
            m.add(Block.SEA_LANTERN,0,5.16,0,2.8,4,2.8);
            m.add(Block.GOLD_BLOCK,0,9.16,0,3.2,.64,3.2);
            m.add(Block.DIAMOND_BLOCK,0,9.8,0,2.3,1.85,2.3);
            m.add(Block.SEA_LANTERN,0,11.65,0,1.25,1.3,1.25);
            return;
        }
        switch (s.area) {
            case PLAINS -> {
                // 丘の鞍部から川が曲がり、東の土手へ小さな木橋を渡す。
                m.add(Block.MOSS_BLOCK,0,1.7,0,9.5,1,9.5);
                m.add(Block.LIME_TERRACOTTA,-1.85,2.7,-1.45,5.6,1.2,6.3);
                m.add(Block.MOSS_BLOCK,-2.25,3.9,-2.1,4.4,1.1,4.3);
                m.add(Block.GRASS_BLOCK,-2.75,5,-2.35,2.8,.75,2.9);
                m.add(Block.GRASS_BLOCK,3.65,2.7,.5,2,1.3,5.8);
                m.add(Block.LIGHT_BLUE_CONCRETE,-1.84,2.7,2.55,5.8,.22,1.62);
                m.add(Block.LIGHT_BLUE_CONCRETE,1.84,2.7,-.67,1.56,.22,8.06);
                m.add(Block.SPRUCE_PLANKS,1.8,2.92,.5,1.7,.54,1.4);
            }
            case FOREST -> {
                // 奥は三段の針葉樹、手前は背の低い広葉樹。枝下の空間を残す。
                m.add(Block.MOSS_BLOCK,0,1.7,0,9.5,1.15,9.5);
                m.add(Block.SPRUCE_WOOD,-2,2.85,-1.4,1.3,2.15,1.3);
                m.add(Block.GREEN_CONCRETE,-2,5,-1.4,4.8,2.15,5.2);
                m.add(Block.MOSS_BLOCK,-2,7.15,-1.4,3.45,2.25,3.5);
                m.add(Block.LIME_TERRACOTTA,-2,9.4,-1.4,1.65,1.7,1.75);
                m.add(Block.SPRUCE_WOOD,2.4,2.85,1.95,1.3,1.9,1.3);
                m.add(Block.LIME_TERRACOTTA,2.4,4.75,1.95,3.9,2.5,4.6);
                m.add(Block.MOSS_BLOCK,2.9,7.25,1.55,2.9,1,3.25);
                m.add(Block.GREEN_TERRACOTTA,-2.95,2.85,3.15,2.5,1.25,2.35);
            }
            case DESERT -> {
                // 異なる高さの赤い卓状台地。淡い堆積層と庇の下に影を作る。
                m.add(Block.SAND,0,1.7,0,9.5,1.1,9.5);
                m.add(Block.RED_SANDSTONE,-1.65,2.8,-1,5.85,1.6,6.5);
                m.add(Block.ORANGE_TERRACOTTA,-2,4.4,-1.65,4.5,2.95,4.8);
                m.add(Block.CUT_SANDSTONE,-2,7.35,-1.65,4.7,.72,5);
                m.add(Block.RED_SANDSTONE,-2,8.07,-1.65,5.2,1.18,5.4);
                m.add(Block.RED_SANDSTONE,3,2.8,1.6,2.5,2.3,4.5);
                m.add(Block.SMOOTH_SANDSTONE,3,5.1,1.6,3.1,.8,5.05);
                m.add(Block.YELLOW_TERRACOTTA,-2.4,2.8,3.5,4.1,.76,2.15);
            }
            case SNOW -> {
                // 青い氷河から二つの雪稜を斜めにずらして立ち上げる。
                m.add(Block.BLUE_ICE,0,1.7,0,9.5,1,9.5);
                m.add(Block.PACKED_ICE,-1.75,2.7,-1.1,5.7,2.6,6.95);
                m.add(Block.LIGHT_BLUE_TERRACOTTA,-2,5.3,-1.5,4.3,2.6,4.55);
                m.add(Block.SNOW_BLOCK,-2,7.9,-1.5,3.35,1.95,3.65);
                m.add(Block.SNOW_BLOCK,-2.3,9.85,-1.75,1.55,1.65,1.8);
                m.add(Block.PACKED_ICE,2.95,2.7,1.4,3.45,3.3,5.5);
                m.add(Block.SNOW_BLOCK,3,6,1.7,2.55,1.5,3.35);
                m.add(Block.SNOW_BLOCK,3.1,7.5,1.55,1.3,1.15,1.65);
                m.add(Block.SNOW_BLOCK,-.85,2.7,3.45,3.72,.88,1.85);
            }
            case RUINS -> {
                // 奥の門柱は梁が半分だけ残り、手前に折れた柱と石段を置く。
                m.add(Block.CRACKED_STONE_BRICKS,0,1.7,0,9.5,1,9.5);
                m.add(Block.STONE_BRICKS,0,2.7,-1.65,8.9,1.1,4.8);
                m.add(Block.STONE_BRICKS,-2.65,3.8,-2,2.25,4.5,2.45);
                m.add(Block.CHISELED_STONE_BRICKS,-2.65,8.3,-2,3.05,1,3.15);
                m.add(Block.POLISHED_TUFF,-1.1,9.3,-2,6.85,1.32,2.95);
                m.add(Block.MOSSY_STONE_BRICKS,2.65,3.8,-2,2.35,3.45,2.55);
                m.add(Block.CHISELED_STONE_BRICKS,2.65,7.25,-2,2.7,.94,2.9);
                m.add(Block.MOSSY_COBBLESTONE,3,2.7,2.9,2.85,1.5,2.6);
                m.add(Block.STONE_BRICKS,-.35,2.7,1.65,3.7,.52,1.75);
            }
            case CRYSTAL_CAVE -> {
                // 三本の結晶を重ねずに並べ、淡い先端と暗い母岩の境を残す。
                m.add(Block.COBBLED_DEEPSLATE,0,1.7,0,9.5,1.15,9.5);
                m.add(Block.AMETHYST_BLOCK,-.45,2.85,-1.4,3.2,6.45,3.4);
                m.add(Block.PURPUR_BLOCK,-.45,9.3,-1.4,2.3,1.6,2.4);
                m.add(Block.CALCITE,-.45,10.9,-1.4,1.15,1.3,1.2);
                m.add(Block.AMETHYST_BLOCK,2.9,2.85,1.45,2.75,4.35,3);
                m.add(Block.PURPUR_BLOCK,2.9,7.2,1.45,1.4,1.55,1.55);
                m.add(Block.BUDDING_AMETHYST,-3.35,2.85,1.75,2.25,2.85,2.65);
                m.add(Block.PURPUR_BLOCK,-3.35,5.7,1.75,1.24,1.05,1.48);
                m.add(Block.AMETHYST_BLOCK,-.35,2.85,2.75,1.8,1.96,2.08);
            }
        }
    }
}
