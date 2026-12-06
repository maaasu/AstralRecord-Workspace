package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaSealProximityTest {
    @Test public void groundedSneakRequiresCorrectRoomAndNoWall() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            var seal = new Vec(6.5,64,6.5);
            var feet = seal.add(2.8,0,0);
            world.setBlock(6,63,6,Block.STONE);
            world.setBlock(9,63,6,Block.STONE);
            var floors = new SeleneaFloor(world,seal);
            assertTrue(SeleneaSealProximity.eligible(world,floors,seal,world.getUuid(),feet,1.5,true));
            assertFalse(SeleneaSealProximity.eligible(world,floors,seal,world.getUuid(),feet,1.5,false));
            assertFalse(SeleneaSealProximity.eligible(world,floors,seal,UUID.randomUUID(),feet,1.5,true));
            assertFalse(SeleneaSealProximity.eligible(world,floors,seal,world.getUuid(),feet.add(0,.2,0),1.5,true));
            world.setBlock(8,65,6,Block.STONE);
            assertFalse(SeleneaSealProximity.eligible(world,floors,seal,world.getUuid(),feet,1.5,true));
        } finally { manager.unregisterInstance(world); }
    }

    @Test public void rayCannotCrossAnUnloadedMiddleChunk() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            world.loadChunk(2,0).join();
            var west = new Vec(12.5,64,3.5);
            var east = new Vec(36.5,64,3.5);
            assertFalse(SeleneaSealProximity.visible(world,west,east));
            assertFalse(world.isChunkLoaded(new Vec(24,64,3)));
            world.loadChunk(1,0).join();
            assertTrue(SeleneaSealProximity.visible(world,west,east));
        } finally { manager.unregisterInstance(world); }
    }
}
