package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaSealPlacementTest {
    @Test public void positionsOnWalkableFloorRespectMinimumSpacingAndWalkTime() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            for (int x=0; x<=1; x++) for (int z=0; z<=1; z++) world.loadChunk(x,z).join();
            for (int x=3; x<=28; x++) for (int z=3; z<=28; z++) world.setBlock(x,63,z,Block.STONE);
            var center = new Vec(15.5,64,15.5);
            var floors = new SeleneaFloor(world,center);
            var players = List.of(center,center,center,center,center);
            var points = SeleneaSealPlacement.find(center,false,0,220,players,floors);
            assertEquals(3, points.size());
            assertEquals(center.add(9,0,0), points.getFirst());
            for (int i=0;i<points.size();i++) for (int j=i+1;j<points.size();j++) {
                assertTrue(points.get(i).distanceSquared(points.get(j)) >= 36);
            }
            assertTrue(SeleneaSealPlacement.find(center,false,0,80,players,floors).isEmpty());
            world.setBlock(20,64,15,Block.STONE);
            assertFalse(SeleneaSealPlacement.walkable(center,points.getFirst(),floors));
            var alternatives = SeleneaSealPlacement.find(center,false,0,220,players,floors);
            assertEquals(3, alternatives.size());
            assertFalse(alternatives.contains(points.getFirst()));
        } finally { manager.unregisterInstance(world); }
    }

    @Test public void noSupportInUnloadedNeighborsMeansNoSpawnAndNoChunkLoad() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            var center = new Vec(15.5,64,15.5);
            world.setBlock(15,63,15,Block.STONE);
            var other = center.add(9,0,0);
            assertTrue(SeleneaSealPlacement.find(center,false,0,220,List.of(center),
                    new SeleneaFloor(world,center)).isEmpty());
            assertFalse(world.isChunkLoaded(other));
        } finally { manager.unregisterInstance(world); }
    }
}
