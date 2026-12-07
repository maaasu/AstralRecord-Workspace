package dev.astralrecord.dev2.feature.challenge.selenea;

import static dev.astralrecord.dev2.feature.challenge.selenea.SeleneaCadence.Move.*;
import static org.junit.Assert.*;

import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaEncounterTest {
    @Test public void thresholdInterruptsWarningThenRunsBothUltimatesOneWaveAtATime() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            for (int x=0;x<3;x++) for(int z=0;z<3;z++) world.loadChunk(x,z).join();
            for (int x=3;x<45;x++) for(int z=3;z<45;z++) world.setBlock(x,63,z,Block.STONE);
            var center = new Vec(24.5,64,24.5);
            var p = new SeleneaEncounter.Participant(UUID.randomUUID(),world.getUuid(),center,1.62,false,true);
            var roster = List.of(p);
            var engine = new SeleneaEncounter(world,center,false,new BoundingBox(1,2,1));
            var intro = engine.tick(0,100,100,center,roster).started();
            assertEquals(INTRO,intro.move());
            assertSame(intro,engine.tick(60,100,100,center,roster).ended());
            assertNull(engine.tick(60,100,100,center,roster).ended());
            var recovery = engine.tick(61,100,100,center,roster).started();
            assertEquals(RECOVERY,recovery.move());
            assertSame(recovery,engine.tick(recovery.ends(),100,100,center,roster).ended());
            long ordinaryTick = recovery.ends() + 1;
            var ordinary = engine.tick(ordinaryTick,100,100,center,roster).started();
            assertNotNull(ordinary);
            assertEquals(FORK, ordinary.move());
            long tick = ordinaryTick + 1;
            assertEquals(0,engine.incomingDamageFactor(19,100),0);
            assertEquals(0,engine.incomingDamageFactor(90,100),0);
            var move = engine.tick(tick,19,100,center,roster);
            assertSame(ordinary,move.ended());
            assertTrue(move.hits().isEmpty());
            var wave = move.started();
            for (int target=2;target<=3;target++) {
                for (int n=0;n<(target==2?4:6);n++) {
                    assertNotNull("Missing wave "+target+"/"+n,wave);
                    assertEquals(ULTIMATE,wave.move());
                    assertEquals(target,wave.wave().targetPhase());
                    assertEquals(n,wave.wave().index());
                    assertTrue(engine.ultimateActive());
                    assertEquals(target-1,engine.phase());
                    var safe=pAt(p,wave.hints().getFirst());
                    tick=wave.ends();
                    var end=engine.tick(tick,19,100,center,List.of(safe));
                    assertSame(wave,end.ended());
                    assertTrue(end.hits().isEmpty());
                    assertTrue(engine.tick(tick,19,100,center,roster).hits().isEmpty());
                    if (target==2 || n<5) wave=engine.tick(++tick,19,100,center,roster).started();
                }
            }
            assertEquals(3,engine.phase());
            assertFalse(engine.ultimateActive());
            assertEquals(1,engine.incomingDamageFactor(19,100),0);
            assertEquals(INTERLUDE,engine.tick(++tick,19,100,center,roster).started().move());
        } finally { manager.unregisterInstance(world); }
    }

    @Test public void emptyRoomCancelsWarningAndARepeatedTickDoesNotRestartIt() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        try {
            world.loadChunk(0,0).join();
            var center = new Vec(6.5,64,6.5);
            var engine = new SeleneaEncounter(world,center,false,new BoundingBox(1,2,1));
            var p = new SeleneaEncounter.Participant(UUID.randomUUID(),world.getUuid(),center,1.62,false,true);
            var intro=engine.tick(0,100,100,center,List.of(p)).started();
            assertSame(intro,engine.tick(5,100,100,center,List.of()).ended());
            assertNull(engine.tick(5,100,100,center,List.of(p)).started());
            assertEquals(INTRO,engine.tick(6,100,100,center,List.of(p)).started().move());
        } finally { manager.unregisterInstance(world); }
    }

    @Test public void firstRotationGrantsSealGuardThenCounterattackAndReturnsToNormal() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        try {
            for(int x=0;x<3;x++) for(int z=0;z<3;z++) world.loadChunk(x,z).join();
            for(int x=3;x<45;x++) for(int z=3;z<45;z++) world.setBlock(x,63,z,Block.STONE);
            var center=new Vec(24.5,64,24.5);
            var engine=new SeleneaEncounter(world,center,false,new BoundingBox(1,2,1));
            var p=new SeleneaEncounter.Participant(UUID.randomUUID(),world.getUuid(),center,1.62,false,true);
            var roster=List.of(p);
            long tick=0;
            for (var expected : List.of(INTRO,RECOVERY,FORK,RECOVERY,MARKS,RECOVERY,BLINK,RECOVERY,INNER,OUTER,RECOVERY)) {
                var warning=engine.tick(tick,100,100,center,roster).started();
                assertNotNull("Missing " + expected,warning);
                assertEquals(expected,warning.move());
                var end=engine.tick(warning.ends(),100,100,center,roster);
                assertSame(warning,end.ended());
                if(expected==BLINK) assertNotNull(end.blinkDestination());
                tick=warning.ends()+1;
            }
            var seal=engine.tick(tick,100,100,center,roster).started();
            assertEquals(SEALS,seal.move());
            assertEquals(.35,engine.incomingDamageFactor(100,100),0);
            var holder=new SeleneaEncounter.Participant(p.id(),p.world(),seal.hints().getFirst(),1.5,true,true);
            assertNull(engine.tick(tick+5,100,100,center,List.of(holder)).ended());
            assertSame(seal,engine.tick(tick+35,100,100,center,List.of(holder)).ended());
            var exposure=engine.tick(tick+36,100,100,center,roster).started();
            assertEquals(EXPOSURE,exposure.move());
            assertEquals(140,exposure.ends()-exposure.start());
            assertEquals(1.45,engine.incomingDamageFactor(100,100),0);
            engine.tick(exposure.ends(),100,100,center,roster);
            assertEquals(1,engine.incomingDamageFactor(100,100),0);
        } finally { manager.unregisterInstance(world); }
    }

    private static SeleneaEncounter.Participant pAt(SeleneaEncounter.Participant p,Vec at) {
        return new SeleneaEncounter.Participant(p.id(),p.world(),at,p.eyeHeight(),p.sneaking(),p.alive());
    }
}
