package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaEscapeTest {
    @Test public void playerMustHaveTimeToFitEntirelyIntoNarrowCorridor() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            for (int x=0; x<2; x++) for (int z=0; z<2; z++) world.loadChunk(x,z).join();
            for (int x=0;x<32;x++) for (int z=0;z<32;z++) world.setBlock(x,63,z,Block.STONE);
            var center = new Vec(15.5,64,15.5);
            var origin = center.add(0,0,8);
            var floor = new SeleneaFloor(world,center);
            var area = new SeleneaAttackArea(SeleneaAttackArea.Shape.ULTIMATE_PASSAGE,world.getUuid(),
                    center,new Vec(1,0,0),List.of(),18,false);
            assertNull(SeleneaEscape.plan(area,40,List.of(origin),floor));
            var result = SeleneaEscape.plan(area,60,List.of(origin,center),floor);
            assertNotNull(result);
            assertEquals(2,result.size());
            assertEquals(center,result.get(1));
            assertTrue(Math.abs(result.getFirst().z()-center.z()) <= .9);
            for (int x=0;x<32;x++) world.setBlock(x,64,19,Block.STONE);
            assertNull(SeleneaEscape.plan(area,60,List.of(center,origin),floor));
        } finally { manager.unregisterInstance(world); }
    }

    @Test public void withheldWhenAllCandidateFloorsAreMissingWithoutLoadingNewChunks() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            var center = new Vec(14.5,64,7.5);
            world.setBlock(14,63,7,Block.STONE);
            var area = new SeleneaAttackArea(SeleneaAttackArea.Shape.OUTER,world.getUuid(),center,
                    new Vec(1,0,0),List.of(),18,false);
            assertNull(SeleneaEscape.find(area,70,center,new SeleneaFloor(world,center)));
            assertFalse(world.isChunkLoaded(center.add(5,0,0)));
        } finally { manager.unregisterInstance(world); }
    }
}
