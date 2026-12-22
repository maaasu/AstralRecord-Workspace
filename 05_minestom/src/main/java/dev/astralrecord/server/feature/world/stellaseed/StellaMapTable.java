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

    static List<Base> base(List<Site> sites) {
        List<Base> blocks = new ArrayList<>();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            if (Math.abs(x) + Math.abs(z) > 3) continue;
            Block material = Block.DARK_PRISMARINE;
            if (Math.abs(x) == 2 || Math.abs(z) == 2) {
                material = (x == 0 || z == 0) ? Block.WAXED_EXPOSED_CUT_COPPER_SLAB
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
        for (Piece p : pieces(sites, seed, markers)) {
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
        drawn = List.copyOf(sites);
        dirty = false;
    }

    synchronized void clear() {
        for (var display : relief) if (!display.isRemoved()) display.remove();
        relief.clear();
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

    static List<Piece> pieces(List<Site> sites, long seed, List<Marker> markers) {
        List<Piece> parts = new ArrayList<>();
        Block bronze = Block.EXPOSED_CUT_COPPER, brass = Block.GOLD_BLOCK;
        // 板の木口、青銅の帯、留め金。天板と縁の上面をずらしてちらつきを防ぐ。
        parts.add(new Piece(Block.STRIPPED_DARK_OAK_WOOD, 0,.55,0,3.19,.42,3.19,0));
        parts.add(new Piece(Block.DARK_PRISMARINE, 0,1,0,3.25,.045,3.25,0));
        for (int i=0; i<4; i++) {
            double a = i * Math.PI / 2;
            var side = new Side(parts, a);
            side.add(brush(i),0,.5,1.61,2.97,.18,.25);
            side.add(bronze,0,.91,1.62,3.38,.12,.18);
            side.add(Block.DARK_OAK_PLANKS,0,1.03,1.64,3.16,.07,.17);
            side.add(brass,0,1.046,1.535,3.10,.012,.024);
            side.add(Block.CHISELED_COPPER,1.60,.50,1.60,.36,.635,.36);
            side.add(Block.OXIDIZED_CUT_COPPER,1.60,1.135,1.60,.28,.065,.28);
            side.add(Block.SEA_LANTERN,1.60,1.20,1.60,.17,.055,.17);
            for (int sign : new int[]{-1,1}) {
                side.add(brass,sign*1.21,1.032,1.64,.064,.08,.19);
                side.add(Block.DARK_OAK_WOOD,sign*.85,.50,1.63,.17,.41,.17);
            }
            side.add(i==2?Block.REDSTONE_BLOCK:brass,0,1.1,1.64,.17,.035,.15);
            if (i==2) side.add(Block.REDSTONE_BLOCK,0,1.135,1.72,.08,.028,.16);
        }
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
                parts.add(new Piece(from.cleared || to.cleared ? brass : bronze,
                        (from.x+to.x)*step/2,1.045,(from.z+to.z)*step/2,
                        step*Math.hypot(dx,dz),.012,.037,-Math.atan2(dz,dx)));
            }
            miniature(parts,from,step);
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
        return parts;
    }

    private static Block brush(int side) {
        return side%2==0 ? Block.WEATHERED_CUT_COPPER : Block.OXIDIZED_CUT_COPPER;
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

    private static void miniature(List<Piece> pieces, Site s, double step) {
        var m = new Model(pieces,s,step/16);
        m.add(s.cleared ? Block.GOLD_BLOCK : Block.DEEPSLATE_TILES,0,0,0,11,1.2,11);
        if (s.area==null) {
            m.add(Block.CHISELED_POLISHED_BLACKSTONE,0,1.2,0,9,1.5,9);
            m.add(Block.GOLD_BLOCK,0,2.7,0,6,1,6);
            m.add(Block.SEA_LANTERN,0,3.7,0,3,4.5,3);
            m.add(Block.DIAMOND_BLOCK,0,8.2,0,2,1.8,2);
            return;
        }
        m.add(s.area.pedestalPrimary(),0,1.2,0,9.8,1.3,9.8);
        switch (s.area) {
            case PLAINS -> {
                m.add(Block.MOSS_BLOCK,0,2.5,0,9.7,1,9.7);
                m.add(Block.LIME_TERRACOTTA,-1,3.5,-1,6,1.4,5);
                m.add(Block.GRASS_BLOCK,-1.8,4.9,-1.4,4,1,3.5);
                m.add(Block.LIGHT_BLUE_CONCRETE,.4,3.5,3,8,.25,1.5);
            }
            case FOREST -> {
                m.add(Block.MOSS_BLOCK,0,2.5,0,9.8,.8,9.8);
                for (int i : new int[]{-1,1}) {
                    m.add(Block.SPRUCE_WOOD,2*i,3.3,i,1.25,2,1.25);
                    m.add(Block.GREEN_CONCRETE,2*i,5.3,i,4,2-i,4);
                    m.add(Block.MOSS_BLOCK,2*i,7.3-i,i,2.2,1.6,2.2);
                }
            }
            case DESERT -> {
                m.add(Block.SAND,0,2.5,0,9.7,.6,9.7);
                m.add(Block.RED_SANDSTONE,-1,3.1,-1,7,1.8,7);
                m.add(Block.CUT_SANDSTONE,-1,4.9,-1,5,1.6,5);
                m.add(Block.SMOOTH_SANDSTONE,-1,6.5,-1,3,1.4,3);
            }
            case SNOW -> {
                m.add(Block.BLUE_ICE,0,2.5,0,9.6,.8,9.6);
                for (int i : new int[]{-1,1}) {
                    m.add(Block.PACKED_ICE,2*i,3.3,i,4,3-i,4.6);
                    m.add(Block.SNOW_BLOCK,2*i,6.3-i,i,2.9,1.8,3.3);
                    m.add(Block.SNOW_BLOCK,2*i,8.1-i,i,1.6,1,1.6);
                }
            }
            case RUINS -> {
                for (int i : new int[]{-1,1}) {
                    m.add(Block.STONE_BRICKS,3*i,2.5,-1,2.1,4.6,2.2);
                    m.add(Block.MOSSY_STONE_BRICKS,3*i,2.5,2.7,2,1.8+i,2);
                }
                m.add(Block.POLISHED_TUFF,0,7.1,-1,9,1.6,2.8);
            }
            case CRYSTAL_CAVE -> {
                for (int i=-1;i<=1;i++) {
                    double height=i==0?6:3+i;
                    m.add(Block.AMETHYST_BLOCK,2.7*i,2.5,i,2.5,height,2.7);
                    m.add(Block.PURPLE_STAINED_GLASS,2.7*i,2.5+height,i,1.7,1.4,1.7);
                }
            }
        }
    }
}
