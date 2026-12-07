package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaGroundWaveTest {
    @Test public void ringConsumesGroundAndJumpCrossingsOnce() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            for(int x=1;x<15;x++) for(int z=1;z<15;z++) world.setBlock(x,63,z,Block.STONE);
            var center=new Vec(6.5,64,6.5);
            var ground=p(world.getUuid(),center.add(2,0,0));
            var airborne=p(world.getUuid(),center.add(0,.7,2));
            var stranger=p(UUID.randomUUID(),center.add(2,0,0));
            var roster=List.of(ground,airborne,stranger);
            var wave=new SeleneaGroundWave(world,center,6,false,100);
            assertTrue(wave.tick(100,roster).isEmpty());
            assertTrue(wave.tick(106,roster).isEmpty());
            assertEquals(List.of(new SeleneaImpact.Hit(ground.id(),.55)),wave.tick(107+1,roster));
            assertTrue(wave.tick(108,roster).isEmpty());
            var landed=new SeleneaEncounter.Participant(airborne.id(),airborne.world(),airborne.feet().withY(64),1.6,false,true);
            assertTrue(wave.tick(109,List.of(ground,landed,stranger)).isEmpty());
            wave.tick(133,roster);
            assertTrue(wave.ended());
            assertEquals(6.55,wave.radius(),1e-10);
        } finally { manager.unregisterInstance(world); }
    }

    private static SeleneaEncounter.Participant p(UUID room,Vec pos) {
        return new SeleneaEncounter.Participant(UUID.randomUUID(),room,pos,1.62,false,true);
    }
}
