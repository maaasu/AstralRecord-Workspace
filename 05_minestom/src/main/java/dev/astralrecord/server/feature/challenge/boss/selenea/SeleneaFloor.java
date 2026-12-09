package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.Set;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

/** Resolves actual safe floor without loading chunks or trusting a client-reported grounded flag. */
public final class SeleneaFloor {
    private static final Set<String> BAD_FLOOR=Set.of("magma_block","campfire","soul_campfire","cactus");
    private static final Set<String> BAD_SPACE=Set.of("fire","soul_fire","sweet_berry_bush");
    private final Instance instance;
    private final Point center;

    public SeleneaFloor(Instance instance,Point center) { this.instance=instance; this.center=center; }

    public Double fieldFloor(Point point) {
        double y=point.y()-center.y(), dx=point.x()-center.x(), dz=point.z()-center.z();
        if (!Double.isFinite(y) || !Double.isFinite(dx) || !Double.isFinite(dz)
                || y<-16 || y>40 || dx*dx+dz*dz>90*90) return null;
        return floor(point,true);
    }

    public Double nearbyFloor(Point point) { return floor(point,false); }

    private Double floor(Point point,boolean field) {
        var height = MinecraftServer.getDimensionTypeRegistry().get(instance.getDimensionType());
        if (height==null || !Double.isFinite(point.y()) || !instance.isChunkLoaded(point)) return null;
        int x=point.blockX(), z=point.blockZ();
        int top = Math.min(point.blockY(),height.maxY()-1);
        int min = Math.max(height.minY(),field?(int)Math.floor(center.y()-16)-1:point.blockY()-3);
        for (int y=top;y>=min;y--) {
            var candidate=instance.getBlock(x,y,z);
            if (!candidate.solid() || noCollision(candidate)) continue;
            double surface=y+candidate.collisionShape().relativeEnd().y();
            if (field) {
                if (surface>point.y()+.05) return null;
                if (surface<center.y()-16 || surface>center.y()+40) continue;
                return walkable(x,surface,z,height.maxY(),candidate)?surface:null;
            }
            if (surface>point.y()+.05 || surface<point.y()-2.5) continue;
            if (walkable(x,surface,z,height.maxY(),candidate)) return surface;
        }
        return null;
    }

    private boolean walkable(int x,double y,int z,int max,Block floor) {
        if (hazard(floor)||BAD_FLOOR.contains(floor.key().value())
                || !instance.getWorldBorder().inBounds(new Vec(x+.5,y,z+.5))) return false;
        for (double delta=.1;delta<=1.90001;delta+=.6) {
            int blockY=(int)Math.floor(y+delta);
            if (blockY>=max) return false;
            var block=instance.getBlock(x,blockY,z);
            if (!noCollision(block)||hazard(block)||BAD_SPACE.contains(block.key().value())) return false;
        }
        return true;
    }

    private static boolean noCollision(Block block) {
        var shape=block.collisionShape();
        return shape.relativeStart().samePoint(shape.relativeEnd());
    }

    private static boolean hazard(Block block) {
        return block.liquid() || "true".equals(block.getProperty("waterlogged"));
    }
}
