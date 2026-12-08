package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class MorgrasEscapeTerrainTest {
    @Test public void onlyLoadedDryFloorWithHeadroomInsideTheBossRoomCanBeAnEscape() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            world.loadChunk(0, 0).join();
            for (int x = 1; x <= 8; x++) world.setBlock(x, 63, 2, Block.STONE);
            world.setBlock(2, 63, 2, Block.MAGMA_BLOCK);
            world.setBlock(3, 64, 2, Block.STONE_SLAB.withProperty("type", "bottom"));
            world.setBlock(4, 64, 2, Block.STONE_SLAB.withProperty("type", "bottom").withProperty("waterlogged", "true"));
            world.setBlock(5, 65, 2, Block.STONE);
            world.setBlock(6, 66, 2, Block.STONE);
            world.setBlock(7, 63, 2, Block.AIR);
            var terrain = new MorgrasEscapeTerrain(world, p -> p.blockX() <= 7);
            var twoHigh = terrain.floorAt(64, 2, false);
            var halfSteps = terrain.floorAt(64, 2, true);
            assertTrue(twoHigh.walkable(1, 2));
            for (int x : new int[]{2, 3, 4, 5, 7, 8, 65}) assertFalse("column " + x, twoHigh.walkable(x, 2));
            assertTrue(halfSteps.walkable(3, 2));
            for (int x : new int[]{4, 5, 6}) assertFalse("column " + x, halfSteps.walkable(x, 2));
            assertTrue(twoHigh.walkable(6, 2));
            assertFalse(world.isChunkLoaded(new net.minestom.server.coordinate.Vec(65, 64, 2)));
        } finally {
            manager.unregisterInstance(world);
        }
    }
}
