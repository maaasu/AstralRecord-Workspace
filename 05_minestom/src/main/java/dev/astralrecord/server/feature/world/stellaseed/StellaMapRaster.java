package dev.astralrecord.server.feature.world.stellaseed;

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
    final byte[] pixels = new byte[128*128];

    private StellaMapRaster() {
        for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) {
            int edge = Math.min(Math.min(x,127-x),Math.min(y,127-y));
            set(x, y, edge == 1 || edge == 3 ? 104 : edge == 2 ? GOLD : edge < 5 ? INK :
                    (x % 16 == 0 || y % 16 == 0) ? 124 : SEA);
        }
        for (int i : new int[]{3,124}) for (int j : new int[]{3,124}) {
            disc(i,j,3,INK);
            disc(i,j,2,GOLD);
            disc(i,j,1,JADE);
        }
    }

    private void set(int x, int y, int color) {
        if (x >= 0 && x < 128 && y >= 0 && y < 128) pixels[y*128 + x] = (byte)color;
    }

    private void disc(int x, int y, int radius, int color) {
        for (int a=-radius; a<=radius; a++) for (int b=-radius; b<=radius; b++)
            if (a*a + b*b <= radius*radius) set(x+a,y+b,color);
    }

    private void line(int x, int y, int u, int v, int color, boolean dashed) {
        int steps = Math.max(1, Math.max(Math.abs(u-x),Math.abs(v-y)));
        for (int i=0; i<=steps; i++)
            if (!dashed || i%4<2) set(x + (u-x)*i/steps, y + (v-y)*i/steps, color);
    }

    private void marker(int x, int y, float yaw) {
        // Minecraftのyaw=0は南。黒縁と赤い先端で他のピンと区別する。
        double a = Math.toRadians(yaw);
        double sin=Math.sin(a), cos=Math.cos(a);
        for (int i=-7; i<=7; i++) for (int j=-7; j<=7; j++) {
            double forward=-sin*i+cos*j, side=Math.abs(cos*i+sin*j);
            if (forward >= Math.max(-5,-2-side) && forward <= 7.5-2*side) {
                boolean border = forward < Math.max(-4,-1-side) || forward > 5.6-2*side;
                set(x+i,y+j,border ? INK : forward > 1.5 ? RED : LIGHT);
            }
        }
        line(9,16,9,7,LIGHT,false);
        line(6,11,9,7,RED,false);
        line(12,11,9,7,RED,false);
        line(7,20,7,24,LIGHT,false);
        line(7,20,11,24,LIGHT,false);
        line(11,20,11,24,LIGHT,false);
    }

    private static int project(double value, int center) {
        return 64 + (int)Math.round((value - center) * .82);
    }

    static StellaMapRaster atlas(StellaSeedWorlds.MapInfo map, Pos at, List<Pos> party) {
        var raster = new StellaMapRaster();
        int cx = Math.floorDiv(at.blockX()+8,16)*16, cz = Math.floorDiv(at.blockZ()+8,16)*16;
        var near = new HashMap<SectorCoord,MapNode>();
        var known = new HashSet<SectorCoord>();
        var preview = new HashSet<SectorCoord>();
        for (var n : map.nodes()) {
            // 端では星標の実位置と区画中心が表示境界をまたぐ。未解放の判定は区画で行う。
            if (Math.abs(n.x()*StellaSeedObelisks.SECTOR_SIZE-cx)<80
                    && Math.abs(n.z()*StellaSeedObelisks.SECTOR_SIZE-cz)<80) known.add(n.sector());
            if (n.selected()) preview.addAll(n.neighbors());
            if (Math.abs(n.position().x()-cx) < 68 && Math.abs(n.position().z()-cz) < 68)
                near.put(n.sector(),n);
        }
        for (MapNode n : near.values()) {
            int x=project(n.position().x(),cx), z=project(n.position().z(),cz);
            for (var neighbor : n.neighbors()) {
                MapNode next = near.get(neighbor);
                if (next == null) {
                    int u=project(neighbor.centerBlockX(),cx), v=project(neighbor.centerBlockZ(),cz);
                    if (u<7 || u>120 || v<7 || v>120 || known.contains(neighbor)) continue;
                    raster.line(x,z,u,v,n.selected()?GOLD:124,true);
                    raster.disc(u,v,2,preview.contains(neighbor)?GOLD:124);
                    raster.disc(u,v,1,INK);
                } else if (n.z() < next.z() || n.z()==next.z() && n.x()<next.x()) {
                    raster.line(x,z,project(next.position().x(),cx),project(next.position().z(),cz),
                            n.cleared() || next.cleared() ? 9 : 125,false);
                }
            }
        }
        for (var n : near.values()) {
            int x=project(n.position().x(),cx), z=project(n.position().z(),cz);
            int color = n.area()==null ? LIGHT : switch (n.area()) {
                case FOREST -> 30;
                case PLAINS -> 78;
                case DESERT -> 62;
                case SNOW -> LIGHT;
                case RUINS -> 70;
                case CRYSTAL_CAVE -> 98;
            };
            if (n.selected()) raster.disc(x,z,6,LIGHT);
            raster.disc(x,z,5,INK);
            raster.disc(x,z,4,n.cleared()?GOLD:JADE);
            raster.disc(x,z,3,INK);
            if (n.area()==null) {
                raster.line(x-2,z,x+2,z,LIGHT,false);
                raster.line(x,z-2,x,z+2,LIGHT,false);
            } else {
                // 5×5の小さな地形記号で、色が似た地点やクリア済みの場所も識別できる。
                int shape = switch(n.area()) {
                    case FOREST -> 0b00100_01110_01110_11111_00100;
                    case PLAINS -> 0b00000_01000_11101_11111_00000;
                    case DESERT -> 0b10000_00100_01110_11111_00000;
                    case SNOW -> 0b00100_01110_10101_10001_11111;
                    case RUINS -> 0b11111_01010_01010_01010_11111;
                    case CRYSTAL_CAVE -> 0b00100_01110_11011_01110_00100;
                };
                for (int i=0; i<25; i++) if ((shape & (1 << (24-i)))!=0) raster.set(x+i%5-2,z+i/5-2,color);
                if (n.cleared()) {
                    raster.line(x+1,z+3,x+3,z+5,GOLD,false);
                    raster.line(x+3,z+5,x+6,z+2,GOLD,false);
                }
            }
        }
        for (Pos friend : party) raster.disc(project(friend.x(),cx),project(friend.z(),cz),2,JADE);
        raster.marker(project(at.x(),cx),project(at.z(),cz),at.yaw());
        return raster;
    }

    private static int map(double p) {
        return Math.clamp(6+Math.round(p*115/SIZE),6,121);
    }

    /** 探索履歴はプレイヤー・挑戦単位。足跡は身長差のある立体交差では連結しない。 */
    static final class Survey {
        final UUID token;
        final long started;
        private final short[] floor = new short[128*128];
        private final ArrayList<Pos> trail = new ArrayList<>();
        private Pos last;
        boolean returning;

        Survey(UUID token) {
            this.token = token;
            started = System.nanoTime();
        }

        void walk(Instance world, Pos pos) {
            if (pos.x()<0 || pos.z()<0 || pos.x()>=SIZE || pos.z()>=SIZE) return;
            if (last!=null && last.distanceSquared(pos)<1) return;
            if (last!=null && last.distanceSquared(pos)>12*12) trail.clear();
            last = pos;
            // 近傍の歩ける地面だけを段差に沿って探索。上空の屋根や壁の向こうを塗らない。
            final int width=17;
            int[] queue = new int[width*width], heights = new int[queue.length];
            boolean[] seen = new boolean[queue.length];
            int head=0,tail=1;
            queue[0]=queue.length/2;
            seen[queue[0]]=true;
            heights[queue[0]]=pos.blockY();
            while (head<tail) {
                int index=queue[head++];
                int dx=index%width-8, dz=index/width-8, x=pos.blockX()+dx, z=pos.blockZ()+dz;
                if (x<0 || z<0 || x>=SIZE || z>=SIZE || dx*dx+dz*dz>64 || !world.isChunkLoaded(x>>4,z>>4)) continue;
                int y=heights[index],level=y;
                if (!standable(world,x,y,z)) {
                    if (standable(world,x,y+1,z)) level++;
                    else if (standable(world,x,y-1,z)) level--;
                    else if (standable(world,x,y-2,z)) level-=2;
                    else continue;
                }
                floor[map(z)*128+map(x)]=(short)(level+512);
                for (int d=0; d<4; d++) {
                    if (d==0 && dx==-8 || d==1 && dx==8) continue;
                    int next=index+switch(d) {case 0 -> -1; case 1 -> 1; case 2 -> -width; default -> width;};
                    if (next<0 || next>=queue.length || seen[next]) continue;
                    seen[next]=true;
                    heights[next]=level;
                    queue[tail++]=next;
                }
            }
            // 同じ道を戻った場合は戻った分を消す。繰り返し歩いても無制限に伸ばさない。
            for (int i=trail.size()-1; i>=0; i--) {
                if (trail.get(i).distanceSquared(pos)<2.25) {
                    trail.subList(i+1,trail.size()).clear();
                    return;
                }
            }
            if (trail.size()>=SIZE*SIZE) trail.removeFirst();
            trail.add(pos);
        }

        private static boolean standable(Instance world, int x, int y, int z) {
            return y>-64 && y<319 && world.getBlock(x,y-1,z).solid()
                    && !world.getBlock(x,y,z).solid() && !world.getBlock(x,y+1,z).solid();
        }

        Pos next(Pos here, Pos entry) {
            for (int i=trail.size()-1; i>=0; i--)
                if (trail.get(i).distanceSquared(here)>9) return trail.get(i);
            return entry;
        }

        StellaMapRaster draw(StellaSeedChallenges.MapInfo info, Pos pos, List<Pos> party) {
            var raster = new StellaMapRaster();
            for (int i=0; i<floor.length; i++) if (floor[i]!=0) {
                int diff=floor[i]-512-pos.blockY();
                raster.pixels[i]=(byte)(Math.abs(diff)>3 ? 11 : diff<0 ? 8 : diff>0 ? 10 : 9);
            }
            Pos previous=null;
            for (Pos point:trail) {
                if (previous!=null) raster.line(map(previous.x()),map(previous.z()),map(point.x()),map(point.z()),
                        Math.abs(point.y()-pos.y())>3 ? 104 : returning ? RED : INK,false);
                previous=point;
            }
            if (info.boss()!=null && !info.cleared()) {
                var boss=info.boss();
                if (info.bossSpawned()) raster.pin(boss,RED);
                else {
                    double heading=Math.atan2(boss.z()-pos.z(),boss.x()-pos.x());
                    for (int i=7; i<=13; i+=3)
                        raster.disc(map(pos.x())+(int)Math.round(i*Math.cos(heading)),
                                map(pos.z())+(int)Math.round(i*Math.sin(heading)),1,RED);
                }
            }
            if (info.entry()!=null) raster.pin(info.entry(),GOLD);
            if (info.exit()!=null) raster.pin(info.exit(),JADE);
            for (Pos p : party) raster.disc(map(p.x()),map(p.z()),2,JADE);
            raster.marker(map(pos.x()), map(pos.z()),pos.yaw());
            return raster;
        }
    }

    private void pin(Pos pos,int color) {
        int x=map(pos.x()), z=map(pos.z());
        disc(x,z,4,INK);
        disc(x,z,3,color);
        disc(x,z,1,INK);
    }
}
