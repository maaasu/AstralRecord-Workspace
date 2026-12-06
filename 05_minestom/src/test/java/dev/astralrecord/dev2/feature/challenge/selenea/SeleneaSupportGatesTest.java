package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.Set;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class SeleneaSupportGatesTest {
    @Test public void outboundNeedsLivingRoleButReturnSurvivesAndCannotPingPong() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var arena=manager.createInstanceContainer();
        try {
            var at=new Vec(8.5,64,8.5);
            var inner=at.add(26,0,0);
            var outer=at.add(63,3,0);
            arena.loadChunk(2,0).join();
            arena.loadChunk(4,0).join();
            arena.setBlock(34,63,8,Block.STONE);
            arena.setBlock(71,66,8,Block.STONE);
            var gates=new SeleneaSupportGates(arena,at);
            var player=UUID.randomUUID();
            var room=arena.getUuid();
            var living=Set.of(SeleneaSupportWaves.Role.WARD);
            assertNull(gates.request(player,room,inner,true,Set.of(),0).transfer());
            assertNull(gates.request(player,room,inner,false,living,0).transfer());
            var outbound=gates.request(player,room,inner,true,living,0).transfer();
            assertEquals(outer,outbound.destination());
            assertNull(gates.request(player,room,inner,true,living,1).transfer());
            gates.finish(outbound,true);
            assertNull(gates.request(player,room,outer,true,Set.of(),2).transfer());
            gates.request(player,room,outer.add(2,0,0),true,Set.of(),3);
            var returned=gates.request(player,room,outer,true,Set.of(),4).transfer();
            assertEquals(inner,returned.destination());
            gates.finish(outbound,false);
            assertNull(gates.request(player,room,outer,true,Set.of(),5).transfer());
            gates.finish(returned,false);
            assertNull(gates.request(player,UUID.randomUUID(),outer,true,Set.of(),6).transfer());
        } finally { manager.unregisterInstance(arena); }
    }

    @Test public void unloadedOrHarmfulLandingNeverTeleportsAndWarningIsThrottled() {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var arena=manager.createInstanceContainer();
        try {
            var at=new Vec(8.5,64,8.5);
            var inner=at.add(26,0,0);
            var outer=at.add(63,3,0);
            arena.loadChunk(2,0).join();
            var gates=new SeleneaSupportGates(arena,at);
            var player=UUID.randomUUID();
            var living=Set.of(SeleneaSupportWaves.Role.WARD);
            assertTrue(gates.request(player,arena.getUuid(),inner,true,living,0).blockedWarning());
            assertFalse(gates.request(player,arena.getUuid(),inner,true,living,39).blockedWarning());
            assertFalse(arena.isChunkLoaded(outer));
            arena.loadChunk(4,0).join();
            arena.setBlock(71,66,8,Block.MAGMA_BLOCK);
            var blocked=gates.request(player,arena.getUuid(),inner,true,living,40);
            assertTrue(blocked.blockedWarning());
            assertNull(blocked.transfer());
            arena.setBlock(71,66,8,Block.STONE);
            assertEquals(outer,gates.request(player,arena.getUuid(),inner,true,living,41).transfer().destination());
        } finally { manager.unregisterInstance(arena); }
    }
}
