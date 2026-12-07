package dev.astralrecord.dev2.feature.challenge.selenea;

import static dev.astralrecord.dev2.feature.challenge.selenea.SeleneaSeals.Result.*;
import static org.junit.Assert.*;

import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaSealEncounterTest {
    @Test public void placementToCounterWindowUsesFrozenAnchorAndRealFloor() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            var home = new Vec(4.5,64,5.5);
            for (int x=4; x<=14; x++) world.setBlock(x,63,5,Block.STONE);
            var id = UUID.randomUUID();
            var attacker = new SeleneaSealEncounter.Participant(id,world.getUuid(),home,1.5,false,true);
            var encounter = SeleneaSealEncounter.prepare(world,home,18,false,0,100,List.of(attacker));
            assertNotNull(encounter);
            assertEquals(List.of(home.add(9,0,0)), encounter.anchors());
            Vec seal = encounter.anchors().getFirst();
            var holder = new SeleneaSealEncounter.Participant(id,world.getUuid(),seal,1.5,true,true);
            assertEquals(ACTIVE, encounter.tick(105,List.of(holder)));
            var otherWorld = new SeleneaSealEncounter.Participant(id,UUID.randomUUID(),seal,1.5,true,true);
            assertEquals(ACTIVE, encounter.tick(125,List.of(otherWorld)));
            assertEquals(ACTIVE, encounter.tick(130,List.of(holder)));
            assertEquals(ACTIVE, encounter.tick(155,List.of(holder)));
            assertEquals(EXPOSURE, encounter.tick(160,List.of(holder)));
            assertTrue(encounter.complete(0));
            assertEquals(140, encounter.exposureTicks());
        } finally { manager.unregisterInstance(world); }
    }
}
