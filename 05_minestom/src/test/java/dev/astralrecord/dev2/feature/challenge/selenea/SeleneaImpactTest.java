package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaImpactTest {
    @Test public void warnedGeometryHitsOnceAndRespectsWallsMovementAndRosterAtImpact() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            for (int x=0;x<2;x++) for(int z=0;z<2;z++) world.loadChunk(x,z).join();
            for (int x=0;x<32;x++) for(int z=0;z<32;z++) world.setBlock(x,63,z,Block.STONE);
            var center = new Vec(15.5,64,15.5);
            var exposed = center.add(0,0,8);
            var sheltered = center.add(5,0,8);
            var safe = center.add(0,0,4);
            var geometry = new SeleneaAttackArea(SeleneaAttackArea.Shape.PASSAGE,world.getUuid(),center,
                    new Vec(1,0,0),List.of(),18,false);
            var cast = SeleneaImpact.prepare(SeleneaCadence.Move.PASSAGE,geometry,world,10,0,List.of(exposed,sheltered));
            assertNotNull(cast);
            assertEquals(110,cast.deadline());
            assertEquals(2,cast.escapeHints().size());
            world.setBlock(18,65,20,Block.STONE);
            world.setBlock(18,66,20,Block.STONE);
            var direct = participant(world.getUuid(),exposed,true);
            var roster = List.of(direct,participant(world.getUuid(),sheltered,true),
                    participant(world.getUuid(),safe,true),participant(UUID.randomUUID(),exposed,true),
                    participant(world.getUuid(),exposed,false),direct);
            assertNull(cast.resolve(109,roster));
            assertEquals(List.of(new SeleneaImpact.Hit(direct.id(),.90)),cast.resolve(110,roster));
            assertNull(cast.resolve(111,roster));
            assertNull(SeleneaImpact.prepare(SeleneaCadence.Move.INNER,geometry,world,10,0,List.of(exposed)));
        } finally { manager.unregisterInstance(world); }
    }

    private static SeleneaImpact.Participant participant(UUID world, Vec feet, boolean alive) {
        return new SeleneaImpact.Participant(UUID.randomUUID(),world,feet,feet.add(0,1.62,0),alive);
    }
}
