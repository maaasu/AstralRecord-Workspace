package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;

/** Bounded chunk reservation for a dedicated, explicitly enabled support room. */
public final class SeleneaSupportPreload {
    private SeleneaSupportPreload() {}

    public static List<Cell> required(Vec center) {
        if(!Double.isFinite(center.lengthSquared()) || Math.abs(center.x())>29_999_800 || Math.abs(center.z())>29_999_800) {
            return List.of();
        }
        var chunks=new LinkedHashSet<Cell>();
        chunks.add(Cell.at(center));
        for(var role:SeleneaSupportWaves.Role.values()) {
            chunks.add(Cell.at(role.anchor(center,26,0)));
            chunks.add(Cell.at(role.anchor(center,77,3)));
            Vec outer=role.anchor(center,63,3);
            chunks.add(Cell.at(outer));
            for(int dx:new int[]{-3,3}) for(int dz:new int[]{-3,3}) chunks.add(Cell.at(outer.add(dx,0,dz)));
        }
        return List.copyOf(chunks);
    }

    public static CompletableFuture<Boolean> prepare(Instance arena,Vec center,BooleanSupplier current) {
        return prepare(center,current,cell->arena.loadChunk(cell.x,cell.z)
                .thenApply(chunk->chunk!=null && chunk.getInstance()==arena && chunk.isLoaded()));
    }

    public static CompletableFuture<Boolean> prepare(Vec center,BooleanSupplier current,Function<Cell,CompletableFuture<Boolean>> load) {
        var chunks=required(center);
        if(chunks.isEmpty() || !current.getAsBoolean()) return CompletableFuture.completedFuture(false);
        var work=new ArrayList<CompletableFuture<Boolean>>(chunks.size());
        for(var cell:chunks) {
            if(!current.getAsBoolean()) return CompletableFuture.completedFuture(false);
            try { work.add(load.apply(cell).exceptionally(error->false)); }
            catch(RuntimeException denied) { return CompletableFuture.completedFuture(false); }
        }
        return CompletableFuture.allOf(work.toArray(CompletableFuture[]::new))
                .thenApply(ignored->current.getAsBoolean() && work.stream().allMatch(future->Boolean.TRUE.equals(future.join())));
    }

    public record Cell(int x,int z) {
        public static Cell at(Vec point) { return new Cell(Math.floorDiv(point.blockX(),16),Math.floorDiv(point.blockZ(),16)); }
    }
}
