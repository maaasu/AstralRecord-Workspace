package dev.astralrecord.server.feature.life.fishing.service;

import java.util.*;
import net.minestom.server.collision.*;
import net.minestom.server.coordinate.*;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.*;
import net.minestom.server.instance.block.Block;

/** 読込済みチャンクだけの水路と衝突判定。loadChunk/instance.getBlockには依存しない。 */
public final class LoadedFishingWorld {
    public record Cell(int x, int y, int z) {
        public static Cell at(Point at) { return new Cell(at.blockX(), at.blockY(), at.blockZ()); }
        public Pos center() { return new Pos(x+.5, y+.5, z+.5); }
    }
    public record Move(Pos position, boolean blocked, boolean grounded) {}
    private final Instance instance;
    public LoadedFishingWorld(Instance instance) { this.instance = Objects.requireNonNull(instance); }
    public Instance instance() { return instance; }
    public Block block(int x, int y, int z) {
        synchronized(instance) {
        var dim = instance.getCachedDimensionType();
        if (y < dim.minY() || y >= dim.maxY()) return null;
        Chunk chunk = instance.getChunk(x >> 4, z >> 4);
        if (chunk == null) return null;
        chunk.lockReadLock();
        try { return chunk.isLoaded() ? chunk.getBlock(x,y,z) : null; }
        finally { chunk.unlockReadLock(); }
            }
    }
    public boolean water(Point at) { return water(block(at.blockX(), at.blockY(), at.blockZ())); }
    static boolean water(Block block) {
        if (block == null) return false;
        return Set.of("minecraft:water","minecraft:bubble_column","minecraft:seagrass","minecraft:tall_seagrass",
                "minecraft:kelp","minecraft:kelp_plant").contains(block.key().asString());
    }
    public boolean touchesWater(Pos position, BoundingBox box) {
        double low = position.y()+box.minY(), high = position.y()+box.maxY();
        for (int x=(int)Math.floor(position.x()+box.minX()+1e-8);x<=Math.floor(position.x()+box.maxX()-1e-8);x++)
            for (int z=(int)Math.floor(position.z()+box.minZ()+1e-8);z<=Math.floor(position.z()+box.maxZ()-1e-8);z++)
                for (int y=(int)Math.floor(low+1e-8);y<=Math.floor(high-1e-8);y++) {
                    Block block=block(x,y,z);
                    if (block == null) continue;
                    double height = waterHeight(x,y,z,block);
                    if (height>0 && low < y+height-1e-8 && high > y+1e-8) {
                        if(!"true".equals(block.getProperty("waterlogged"))) return true;
                        double x0=Math.max(position.x()+box.minX(),x), x1=Math.min(position.x()+box.maxX(),x+1);
                        double y0=Math.max(low,y), y1=Math.min(high,y+height);
                        double z0=Math.max(position.z()+box.minZ(),z), z1=Math.min(position.z()+box.maxZ(),z+1);
                        int nx=Math.max(1,(int)Math.ceil((x1-x0)/.04)),ny=Math.max(1,(int)Math.ceil((y1-y0)/.04)),nz=Math.max(1,(int)Math.ceil((z1-z0)/.04));
                        for(int ix=0;ix<nx;ix++) for(int iy=0;iy<ny;iy++) for(int iz=0;iz<nz;iz++) {
                            Vec local=new Vec(x0+(ix+.5)*(x1-x0)/nx-x,y0+(iy+.5)*(y1-y0)/ny-y,z0+(iz+.5)*(z1-z0)/nz-z);
                            if(!block.collisionShape().intersectBox(local,new BoundingBox(1e-6,1e-6,1e-6))) return true;
                        }
                    }
                }
        return false;
    }

    private double waterHeight(int x,int y,int z,Block block) {
        if(block==null || !water(block) && !"true".equals(block.getProperty("waterlogged"))) return 0;
        Block above=block(x,y+1,z);
        if(water(above) || above!=null && "true".equals(above.getProperty("waterlogged"))) return 1;
        String level=block.getProperty("level");
        int value=level==null?0:Integer.parseInt(level);
        return value>=8?8d/9:(8d-value)/9;
    }
    public boolean submerged(Point point) {
        Block block=block(point.blockX(),point.blockY(),point.blockZ());
        return water(block) && point.y()<point.blockY()+waterHeight(point.blockX(),point.blockY(),point.blockZ(),block);
    }

    /** 占有検査/掃引と座標の反映をunloadChunkと同じmonitor内で行う。 */
    public boolean moveEntity(Entity entity,Pos target) {
        synchronized(instance) {
            if(entity.isRemoved() || entity.getInstance()!=instance || !clear(entity.getPosition(),target,entity.getBoundingBox())) return false;
            entity.refreshPosition(target);return true;
        }
    }
    /** 向きを変えずに位置だけを同期する。滑らかな向き制御は呼び出し側の setView で行う。 */
    public boolean moveEntityPosition(Entity entity,Pos target) {
        synchronized(instance) {
            if(entity.isRemoved() || entity.getInstance()!=instance || !clear(entity.getPosition(),target,entity.getBoundingBox())) return false;
            entity.refreshPosition(target,true);return true;
        }
    }
    /** 指定座標を含む水柱の水底ブロックYを返す。水でなければ point.blockY() を返す。 */
    public int waterFloorY(Point point) {
        int x=point.blockX(),y=point.blockY(),z=point.blockZ();
        if(!water(block(x,y,z))) return y;
        int bottom=y;
        for(int depth=0;depth<16 && water(block(x,bottom-1,z));depth++) bottom--;
        return bottom;
    }
    /** 占有検査のみを通過した位置・向きを1回だけEntityへ反映する。 */
    public boolean placeEntity(Entity entity,Pos target) {
        synchronized(instance) {
            if(!finite(target) || entity.isRemoved() || entity.getInstance()!=instance || !space(target,entity.getBoundingBox())) return false;
            entity.refreshPosition(target);return true;
        }
    }
    /** 足元直下の薄い掃引に床があるか調べる。 */
    public boolean blockedBelow(Pos position,BoundingBox box) {
        Move probe=move(position,new Vec(0,-.025,0),box);
        return probe.blocked() || probe.grounded();
    }
    public Move advanceEntity(Entity entity,Vec delta) {
        synchronized(instance) {
            Pos start=entity.getPosition();
            if(entity.isRemoved() || entity.getInstance()!=instance) return new Move(start,true,false);
            Move step=move(start,delta,entity.getBoundingBox());
            if(!space(step.position(),entity.getBoundingBox())) return new Move(start,true,step.grounded());
            entity.refreshPosition(step.position());return step;
        }
    }
    /** 表示Entityは固体との衝突を無視するが、未読込位置には反映しない。 */
    public boolean place(Entity entity,Pos target) {
        synchronized(instance) {
            if(entity.isRemoved() || entity.getInstance()!=instance || block(target.blockX(),target.blockY(),target.blockZ())==null) return false;
            entity.refreshPosition(target);return true;
        }
    }

    /** sweepの全チャンクを先に固定し、未読込/範囲外は進めずに返す。 */
    public Move move(Pos from, Vec delta, BoundingBox box) {
        synchronized(instance) {
        Pos target=from.add(delta);
        if (!finite(from) || !finite(target) || delta.lengthSquared()>64*64) return new Move(from,true,false);
        int minX=(int)Math.floor(Math.min(from.x(),target.x())+box.minX())>>4;
        int maxX=(int)Math.floor(Math.max(from.x(),target.x())+box.maxX())>>4;
        int minZ=(int)Math.floor(Math.min(from.z(),target.z())+box.minZ())>>4;
        int maxZ=(int)Math.floor(Math.max(from.z(),target.z())+box.maxZ())>>4;
        var dimension=instance.getCachedDimensionType();
        if ((long)(maxX-minX+1)*(maxZ-minZ+1)>64 || Math.min(from.y(),target.y())+box.minY()<dimension.minY()
                || Math.max(from.y(),target.y())+box.maxY()>=dimension.maxY()) return new Move(from,true,false);
        List<Chunk> locked=new ArrayList<>();
        try {
            for(int x=minX;x<=maxX;x++) for(int z=minZ;z<=maxZ;z++) {
                Chunk chunk=instance.getChunk(x,z);
                if(chunk==null) return new Move(from,true,false);
                chunk.lockReadLock();locked.add(chunk);
                if(!chunk.isLoaded()) return new Move(from,true,false);
            }
            var result=CollisionUtils.handlePhysics(instance,instance.getChunkAt(from),box,from,delta,null,false);
            return new Move(result.newPosition(),result.hasCollision(),result.isOnGround());
        } finally { for(int n=locked.size()-1;n>=0;n--) locked.get(n).unlockReadLock(); }
            }
    }
    public boolean clear(Pos from, Pos to, BoundingBox box) {
        synchronized(instance) { return space(to,box) && move(from, vector(to).sub(vector(from)),box).position().distanceSquared(to)<1e-8; }
    }
    public boolean space(Pos position,BoundingBox box) {
        if(!finite(position)) return false;
        synchronized(instance) {
            for(int x=(int)Math.floor(position.x()+box.minX()+1e-8);x<=Math.floor(position.x()+box.maxX()-1e-8);x++)
                for(int y=(int)Math.floor(position.y()+box.minY()+1e-8);y<=Math.floor(position.y()+box.maxY()-1e-8);y++)
                    for(int z=(int)Math.floor(position.z()+box.minZ()+1e-8);z<=Math.floor(position.z()+box.maxZ()-1e-8);z++) {
                        Block block=block(x,y,z);
                        if(block==null || block.collisionShape().intersectBox(new Vec(position.x()-x,position.y()-y,position.z()-z),box)) return false;
                    }
            return true;
        }
    }
    public void spawn(Entity entity, Pos position) {
        synchronized(instance) {
        Chunk chunk=instance.getChunkAt(position);
        if(chunk==null) throw new IllegalStateException("Unloaded fishing spawn");
        chunk.lockReadLock();
        try {
            if(!chunk.isLoaded()) throw new IllegalStateException("Unloaded fishing spawn");
            var spawn=entity.setInstance(instance,position);
            if(!spawn.isDone()) {
                spawn.whenComplete((ignored,error)->entity.remove());
                throw new IllegalStateException("Fishing spawn is not immediately available");
            }
            spawn.join();
        } finally { chunk.unlockReadLock(); }
            }
    }
    public Map<Cell,Cell> paths(Pos hook,double radius) {
        Cell root=Cell.at(hook);
        Map<Cell,Cell> parents=new LinkedHashMap<>();
        if(!water(hook)) return parents;
        ArrayDeque<Cell> queue=new ArrayDeque<>();parents.put(root,root);queue.add(root);
        int[][] offsets={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        while(!queue.isEmpty() && parents.size()<5000) {
            Cell current=queue.remove();
            for(var d:offsets) {
                Cell next=new Cell(current.x()+d[0],current.y()+d[1],current.z()+d[2]);
                if(parents.size()>=5000 || parents.containsKey(next) || next.center().distanceSquared(hook)>radius*radius
                        || !water(next.center())) continue;
                parents.put(next,current);queue.add(next);
            }
        }
        return parents;
    }
    public static List<Pos> path(Pos hook,Cell target,Map<Cell,Cell> parents) {
        if(!parents.containsKey(target)) return List.of();
        List<Pos> path=new ArrayList<>();Cell root=Cell.at(hook);
        for(Cell cursor=target;!cursor.equals(root);cursor=parents.get(cursor)) path.add(cursor.center());
        path.add(hook);Collections.reverse(path);return path;
    }
    public double surface(Pos point) {
        int y=point.blockY();
        for(int depth=0;depth<=16;depth++) if(water(new Pos(point.x(),y-depth,point.z()))) {
            int top=y-depth;
            for(int n=0;n<64 && water(new Pos(point.x(),top+1,point.z()));n++) top++;
            return top+1.02;
        }
        return Double.NaN;
    }
    public static Vec vector(Point point) { return new Vec(point.x(),point.y(),point.z()); }
    private static boolean finite(Point point) { return Double.isFinite(point.x()) && Double.isFinite(point.y()) && Double.isFinite(point.z()); }
}
