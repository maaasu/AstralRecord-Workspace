package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorNode;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** 広場東の測量卓。実ブロックも周囲8区画の地図として読み取れるようにする。 */
final class StellaMapTable {
    private static final int EAST = 4;
    private final List<Entity> relief = new ArrayList<>();
    private List<Target> targets = List.of();
    private List<Piece> frame = List.of();
    private List<Site> drawn;
    private boolean dirty = true;

    static boolean contains(Pos spawn, Point point) {
        if (spawn == null || point.blockY() != spawn.blockY()) return false;
        int x = Math.abs(point.blockX() - EAST), z = Math.abs(point.blockZ());
        return x <= 2 && z <= 2 && x + z <= 3;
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
        return targets;
    }

    synchronized List<Piece> frame() {
        return frame;
    }

    static List<Base> base(List<Site> sites) {
        List<Base> blocks = new ArrayList<>();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            if (Math.abs(x) + Math.abs(z) > 3) continue;
            Block material = Block.DARK_PRISMARINE;
            if (Math.abs(x) == 2 || Math.abs(z) == 2) {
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
        if (spawn == null || !dirty) return;
        var sites = new ArrayList<Site>();
        for (int z = -2; z <= 2; z++) for (int x = -2; x <= 2; x++) {
            var node = nodes.get(new SectorCoord(x, z));
            if (node != null) sites.add(new Site(x, z, node.area, node.cleared));
        }
        if (sites.equals(drawn)) {
            dirty = false;
            return;
        }
        clear();
        for (Base b : base(sites)) instance.setBlock(EAST + b.x, spawn.blockY(), b.z, b.material);
        Pos center = new Pos(EAST + .5, spawn.blockY(), .5);
        var markers = new ArrayList<Marker>();
        var layout = layout(sites, seed, markers);
        for (Piece p : layout.parts()) {
            Entity display = new Entity(EntityType.BLOCK_DISPLAY);
            display.setNoGravity(true);
            display.setHasPhysics(false);
            display.updateViewableRule(player -> !BedrockInventoryBridge.isBedrock(player));
            display.editEntityMeta(BlockDisplayMeta.class, meta -> {
                meta.setBlockState(p.material);
                meta.setScale(new Vec(p.w, p.h, p.d));
                double c = Math.cos(p.yaw), s = Math.sin(p.yaw);
                meta.setTranslation(new Vec(p.x - (c * p.w + s * p.d) / 2, p.y, p.z - (c * p.d - s * p.w) / 2));
                if (p.yaw != 0) meta.setLeftRotation(new float[]{0, (float)Math.sin(p.yaw/2), 0, (float)Math.cos(p.yaw/2)});
                meta.setViewRange(.45f);
                meta.setBrightness(12, 15);
            });
            relief.add(display);
            ServerExceptions.observe("StellaMapTable#relief", display.setInstance(instance, center));
        }
        for (var marker : markers) {
            var display = new BedrockPiece(marker);
            display.setNoGravity(true);
            display.setHasPhysics(false);
            display.updateViewableRule(BedrockInventoryBridge::isBedrock);
            relief.add(display);
            ServerExceptions.observe("StellaMapTable#bedrock", display.setInstance(instance, center.add(marker.x, 0, marker.z)));
        }
        frame = layout.frame();
        targets = layout.targets();
        drawn = List.copyOf(sites);
        dirty = false;
    }

    synchronized void clear() {
        for (var display : relief) if (!display.isRemoved()) display.remove();
        relief.clear();
        frame = List.of();
        targets = List.of();
        drawn = null;
        dirty = true;
    }

    // Geyser側の測量卓と共有。下位32ビットは表示ごとに一意のエンティティID。
    record Marker(double x, double z, int kind, boolean cleared, boolean compact, int direction) {
        UUID id(int entityId) {
            return new UUID(0x415354535354424CL, Integer.toUnsignedLong(entityId) | (long) kind << 32
                    | (cleared ? 1L << 40 : 0) | (compact ? 1L << 41 : 0) | (long) direction << 42);
        }
    }

    private static final class BedrockPiece extends Entity {
        private final Marker marker;

        BedrockPiece(Marker marker) {
            super(EntityType.TEXT_DISPLAY);
            this.marker = marker;
        }

        @Override protected SpawnEntityPacket getSpawnPacket() {
            var packet = super.getSpawnPacket();
            return new SpawnEntityPacket(packet.entityId(), marker.id(packet.entityId()), packet.type(),
                    packet.position(), packet.headRot(), packet.data(), packet.velocity());
        }
    }

    private record Layout(List<Piece> parts, List<Piece> frame, List<Target> targets) {}

    static List<Piece> pieces(List<Site> sites, long seed, List<Marker> markers) {
        return layout(sites, seed, markers).parts();
    }

    private static Layout layout(List<Site> sites, long seed, List<Marker> markers) {
        var frame = new ArrayList<Piece>();
        var targets = new ArrayList<Target>();
        rim(frame);
        // 近隣を常に北固定で再現。広くなったら5×5に縮尺を切り替え、表示数は一定に抑える。
        double step = sites.stream().anyMatch(s -> Math.max(Math.abs(s.x),Math.abs(s.z))>1) ? .59 : .96;
        boolean compact = step < .9;
        markers.add(new Marker(0, 0, 0, false, false, 0));
        var all = new ArrayList<>(sites);
        all.add(new Site(0,0,null,true));
        for (Site from : all) {
            var coord = new SectorCoord(from.x, from.z);
            var connected = coord.neighbors(seed);
            for (Site to : all) {
                if (to.z < from.z || to.z==from.z && to.x<=from.x
                        || !connected.contains(new SectorCoord(to.x, to.z))) continue;
                double dx=to.x-from.x, dz=to.z-from.z;
                int direction = dz==0 ? 0 : dx>0 ? 1 : dx==0 ? 2 : 3;
                markers.add(new Marker((from.x+to.x)*step/2, (from.z+to.z)*step/2,
                        from.cleared || to.cleared ? 8 : 9, false, compact, direction));
                frame.add(new Piece(from.cleared || to.cleared ? Block.GOLD_BLOCK : Block.EXPOSED_CUT_COPPER,
                        (from.x+to.x)*step/2,1.045,(from.z+to.z)*step/2,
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
            markers.add(new Marker(from.x*step, from.z*step, kind, kind>1 && from.cleared, compact, 0));
        }
        var parts = new ArrayList<>(frame);
        for (Target target : targets) parts.addAll(target.pieces());
        return new Layout(List.copyOf(parts), List.copyOf(frame), List.copyOf(targets));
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
