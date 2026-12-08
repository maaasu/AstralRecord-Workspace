package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaPressureTest {
    @Test public void volleyLocksAimBeforeReleaseAndWallsStopEveryBolt() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            for(int x=1;x<15;x++) for(int z=1;z<15;z++) world.setBlock(x,63,z,Block.STONE);
            var at=new Vec(5.5,64,6.5);
            var target=at.add(7,0,0);
            var id=UUID.randomUUID();
            assertEquals(3,countMagicHits(world,at,target,target,id));
            assertEquals(0,countMagicHits(world,at,target,target.add(0,0,4),id));
            for(int y=64;y<=68;y++) for(int z=5;z<=7;z++) world.setBlock(9,y,z,Block.STONE);
            assertEquals(0,countMagicHits(world,at,target,target,id));
        } finally { manager.unregisterInstance(world); }
    }

    @Test public void suspensionClearsChargeWavesAndSubsequentLaunchUsesFreshAim() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            var at=new Vec(5.5,64,6.5);
            var id=UUID.randomUUID();
            List<SeleneaPressure.Hittable> left=List.of(player(world,id,at.add(4,0,0)));
            List<SeleneaPressure.Hittable> right=List.of(player(world,id,at.add(0,0,4)));
            var pressure=new SeleneaPressure(world,at,false,0);
            assertEquals(at.add(4,.9,0),pressure.tick(40,false,at,1,id,left).lockedAim());
            assertEquals(SeleneaPressure.Frame.EMPTY,pressure.tick(50,true,at,1,id,left));
            assertNull(pressure.tick(79,false,at,1,id,right).lockedAim());
            assertEquals(at.add(0,.9,4),pressure.tick(80,false,at,1,id,right).lockedAim());
            assertEquals(1,pressure.tick(90,false,at,1,id,right).waveRadius().size());
            assertEquals(3,pressure.tick(110,false,at,1,id,right).bolts());
            assertEquals(SeleneaPressure.Frame.EMPTY,pressure.tick(111,true,at,1,id,right));
            assertEquals(0,pressure.tick(112,false,at,1,id,right).bolts());
        } finally { manager.unregisterInstance(world); }
    }

    private static long countMagicHits(Instance room,Vec at,Vec initial,Vec after,UUID id) {
        var shots=new SeleneaPressure(room,at,false,0);
        var initialPlayers=List.of(player(room,id,initial));
        var current=List.of(player(room,id,after));
        assertNull(shots.tick(39,false,at,1,id,initialPlayers).lockedAim());
        assertEquals(initial.add(0,.9,0),shots.tick(40,false,at,1,id,initialPlayers).lockedAim());
        assertEquals(initial.add(0,.9,0),shots.tick(69,false,at,1,id,current).lockedAim());
        var release=shots.tick(70,false,at,1,id,current);
        assertTrue(release.released());
        assertEquals(3,release.bolts());
        long hits=0;
        for(int t=71;t<105;t++) {
            hits+=shots.tick(t,false,at,1,id,current).hits().stream().filter(h->h.ratio()==.22).count();
        }
        return hits;
    }

    private static SeleneaPressure.Hittable player(Instance room,UUID id,Vec feet) {
        var member=new SeleneaEncounter.Participant(id,room.getUuid(),feet,1.62,false,true);
        return new SeleneaPressure.Hittable(member,feet.add(-.3,0,-.3),feet.add(.3,1.8,.3));
    }
}
