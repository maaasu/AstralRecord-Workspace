package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaBlinkTest {
    @Test public void destinationIsFrozenAndRecheckedForBodiesAndNewBlocks() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            world.loadChunk(0,1).join();
            var center=new Vec(8.5,64,8.5);
            var target=center.add(0,0,12);
            world.setBlock(8,63,20,Block.STONE);
            var body=new BoundingBox(1.2,2.5,1.2);
            var aim=new Vec(1,0,0);
            var planned=SeleneaBlink.plan(world,center,center,aim,body,List.of(center));
            assertEquals(target,planned);
            assertEquals(target.add(0,2,0),SeleneaBlink.destination(world,center,planned,body,List.of(center)));
            assertNull(SeleneaBlink.destination(world,center,planned,body,List.of(target)));
            world.setBlock(7,68,20,Block.STONE);
            assertNull(SeleneaBlink.destination(world,center,planned,body,List.of(center)));
            assertFalse(world.isChunkLoaded(center.add(30,0,0)));
        } finally { manager.unregisterInstance(world); }
    }
}
