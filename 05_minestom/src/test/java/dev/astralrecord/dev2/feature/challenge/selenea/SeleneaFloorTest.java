package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;
import java.util.List;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaFloorTest {
    @Test public void matchesJumpingTargetsOnCentralFloorWithoutLoadingChunksOrSkippingBadSurfaces() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            world.setBlock(3,63,3,Block.STONE);
            world.setBlock(4,61,3,Block.STONE);
            world.setBlock(5,63,3,Block.MAGMA_BLOCK);
            world.setBlock(5,61,3,Block.STONE);
            var center=new Vec(3.5,64,3.5);
            var floors=new SeleneaFloor(world,center);
            var area=new SeleneaAttackArea(SeleneaAttackArea.Shape.INNER,world.getUuid(),center,
                    new Vec(1,0,0),List.of(),48,true);
            assertEquals(64d,floors.fieldFloor(center.add(0,12,0)),.0001);
            assertTrue(area.hits(world.getUuid(),center.add(0,12,0),floors::fieldFloor));
            assertEquals(62d,floors.fieldFloor(center.add(1,12,0)),.0001);
            assertFalse(area.hits(world.getUuid(),center.add(1,12,0),floors::fieldFloor));
            assertNull(floors.fieldFloor(center.add(2,12,0)));
            assertNull(floors.fieldFloor(center.add(40,12,0)));
            assertFalse(world.isChunkLoaded(center.add(40,12,0)));
        } finally { manager.unregisterInstance(world); }
    }
}
