package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaFallbackWarningTest {
    @Test public void fallbackOutlineOnlyMarksLoadedDangerAndDoesNotCrossThroughSafeLane() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            for(int x=0;x<16;x++) for(int z=0;z<16;z++) world.setBlock(x,63,z,Block.STONE);
            var center=new Vec(8.5,64,8.5);
            var area=new SeleneaAttackArea(SeleneaAttackArea.Shape.ULTIMATE_PASSAGE,world.getUuid(),center,
                    new Vec(1,0,0),List.of(),18,false);
            var danger=SeleneaFallbackWarning.outline(world,
                    new SeleneaEncounter.Warning(SeleneaCadence.Move.ULTIMATE,0,110,area,List.of(),null)).danger();
            assertFalse(danger.isEmpty());
            assertTrue(danger.size()<=320);
            for(var p:danger) {
                assertTrue(world.isChunkLoaded(p));
                assertTrue(area.hits(world.getUuid(),p,null));
                assertTrue(Math.abs(p.z()-center.z())>2.75);
            }
            assertFalse(world.isChunkLoaded(center.add(12,0,0)));
            var noShape=new SeleneaAttackArea(SeleneaAttackArea.Shape.NONE,world.getUuid(),center,
                    new Vec(1,0,0),List.of(),18,false);
            var safe=SeleneaFallbackWarning.outline(world,
                    new SeleneaEncounter.Warning(SeleneaCadence.Move.SEALS,0,220,noShape,List.of(center),null));
            assertTrue(safe.danger().isEmpty());
            assertEquals(36,safe.safe().size());
        } finally { manager.unregisterInstance(world); }
    }
}
