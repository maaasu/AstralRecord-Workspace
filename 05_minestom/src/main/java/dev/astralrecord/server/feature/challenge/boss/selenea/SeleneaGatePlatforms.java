package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

/** Owns only the temporary floor cells in a dedicated challenge instance. */
public final class SeleneaGatePlatforms {
    private static final Block PLANK=Block.DARK_OAK_PLANKS;
    private static final Set<String> FILLABLE=Set.of("air","cave_air","void_air","light");
    private final Instance room;
    private final Map<Cell,Block> written=new LinkedHashMap<>();
    private boolean acquired;
    private boolean closed;

    public SeleneaGatePlatforms(Instance room) { this.room=room; }

    public boolean acquire(List<Vec> landings) {
        if(closed || landings.isEmpty() || landings.size()>4) return false;
        if(acquired) return true;
        var height=MinecraftServer.getDimensionTypeRegistry().get(room.getDimensionType());
        if(height==null) return false;
        var plan=new LinkedHashMap<Cell,Block>();
        for(var gate:landings) {
            if(!Double.isFinite(gate.lengthSquared())) return false;
            int y=gate.blockY()-1;
            if(y<height.minY() || y>=height.maxY()) return false;
            for(int x=gate.blockX()-3;x<=gate.blockX()+3;x++) for(int z=gate.blockZ()-3;z<=gate.blockZ()+3;z++) {
                if(!room.isChunkLoaded(new Vec(x,y,z)) || !room.getWorldBorder().inBounds(new Vec(x+.5,y,z+.5))) return false;
                var original=room.getBlock(x,y,z);
                if(FILLABLE.contains(original.key().value())) plan.putIfAbsent(new Cell(x,y,z),original);
            }
        }
        try {
            for(var change:plan.entrySet()) {
                if(closed) return false;
                var cell=change.getKey();
                if(!room.isChunkLoaded(cell.point()) || !room.getBlock(cell.x,cell.y,cell.z).equals(change.getValue())) continue;
                written.put(cell,change.getValue());
                room.setBlock(cell.x,cell.y,cell.z,PLANK);
            }
        } catch(RuntimeException failure) {
            try { close(); }
            catch(RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
        if(closed) return false;
        acquired=true;
        return true;
    }

    /** If the owning instance has already unloaded a chunk, leave it alone rather than force a load. */
    public void close() {
        closed=true;
        for(var change:List.copyOf(written.entrySet())) {
            var at=change.getKey();
            if(!room.isChunkLoaded(at.point())) continue;
            if(room.getBlock(at.x,at.y,at.z).equals(PLANK)) room.setBlock(at.x,at.y,at.z,change.getValue());
            written.remove(at);
        }
    }

    private record Cell(int x,int y,int z) {
        public Vec point(){return new Vec(x,y,z);}
    }
}
