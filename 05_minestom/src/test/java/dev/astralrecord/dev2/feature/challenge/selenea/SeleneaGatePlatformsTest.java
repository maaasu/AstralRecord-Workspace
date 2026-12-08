package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaGatePlatformsTest {
    @Test public void fillsOnlySevenBySevenBelowGateAndNeverRestoresOverAnExternalChange() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var room=manager.createInstanceContainer();
        try {
            room.loadChunk(0,0).join();
            var gate=new Vec(8.5,70,8.5);
            room.setBlock(8,69,8,Block.STONE);
            room.setBlock(9,69,8,Block.LIGHT);
            room.setBlock(8,70,9,Block.GLASS);
            var lease=new SeleneaGatePlatforms(room);
            assertTrue(lease.acquire(List.of(gate)));
            assertEquals(Block.DARK_OAK_PLANKS,room.getBlock(5,69,5));
            assertEquals(Block.DARK_OAK_PLANKS,room.getBlock(11,69,11));
            assertEquals(Block.AIR,room.getBlock(12,69,11));
            assertEquals(Block.STONE,room.getBlock(8,69,8));
            assertEquals(Block.GLASS,room.getBlock(8,70,9));
            assertEquals(Block.DARK_OAK_PLANKS,room.getBlock(9,69,8));
            room.setBlock(5,69,5,Block.EMERALD_BLOCK);
            lease.close();
            lease.close();
            assertEquals(Block.EMERALD_BLOCK,room.getBlock(5,69,5));
            assertEquals(Block.LIGHT,room.getBlock(9,69,8));
            assertEquals(Block.AIR,room.getBlock(11,69,11));
        } finally { manager.unregisterInstance(room); }
    }

    @Test public void missingChunkLeavesAllPlannedCellsUntouched() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var room=manager.createInstanceContainer();
        try {
            room.loadChunk(0,0).join();
            var lease=new SeleneaGatePlatforms(room);
            assertFalse(lease.acquire(List.of(new Vec(8.5,70,8.5),new Vec(15.5,70,8.5))));
            assertEquals(Block.AIR,room.getBlock(8,69,8));
            assertFalse(room.isChunkLoaded(new Vec(17,69,8)));
            room.loadChunk(1,0).join();
            assertTrue(lease.acquire(List.of(new Vec(8.5,70,8.5),new Vec(15.5,70,8.5))));
            assertEquals(Block.DARK_OAK_PLANKS,room.getBlock(17,69,8));
            lease.close();
            assertEquals(Block.AIR,room.getBlock(17,69,8));
        } finally { manager.unregisterInstance(room); }
    }
}
