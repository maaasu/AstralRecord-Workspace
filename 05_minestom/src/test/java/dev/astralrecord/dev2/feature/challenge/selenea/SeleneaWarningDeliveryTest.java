package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SeleneaWarningDeliveryTest {
    @Test public void fallbackAndPackAreExclusiveAndInterruptionRemovesOldDisplayBeforeReplacement() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var world=process.instance().createInstanceContainer();
            var at=new Pos(8.5,64,8.5);
            world.loadChunk(at).join();
            for(int x=0;x<16;x++) for(int z=0;z<16;z++) world.setBlock(x,63,z,Block.STONE);
            var packed=new Viewer("SeleneaPacked");
            var normal=new Viewer("SeleneaPlain");
            var allowed=List.of(packed.player,normal.player);
            for(var p:allowed) p.setInstance(world,at).join();
            packed.packets.clear();
            normal.packets.clear();
            var render=new SeleneaWarningDelivery(world,p->p==packed.player
                    ? SeleneaWarningPackets.Capability.JAVA : SeleneaWarningPackets.Capability.NONE);
            var area=new SeleneaAttackArea(SeleneaAttackArea.Shape.PASSAGE,world.getUuid(),at.asVec(),
                    new Vec(1,0,0),List.of(),18,false);
            var corridor=new SeleneaEncounter.Warning(SeleneaCadence.Move.PASSAGE,0,100,area,List.of(),null);
            render.sync(new SeleneaEncounter.Step(corridor,null,List.of(),null),at.asVec(),allowed,0);
            assertTrue(packed.has(SpawnEntityPacket.class));
            assertFalse(packed.has(ParticlePacket.class));
            assertTrue(normal.has(ParticlePacket.class));
            assertFalse(normal.has(SpawnEntityPacket.class));
            packed.packets.clear();
            normal.packets.clear();
            var justSeal=new SeleneaAttackArea(SeleneaAttackArea.Shape.NONE,world.getUuid(),at.asVec(),
                    new Vec(1,0,0),List.of(),18,false);
            var seal=new SeleneaEncounter.Warning(SeleneaCadence.Move.SEALS,3,223,justSeal,List.of(at.asVec()),null);
            render.sync(new SeleneaEncounter.Step(seal,corridor,List.of(),null),at.asVec(),allowed,3);
            assertTrue(packed.packets.getFirst() instanceof DestroyEntitiesPacket);
            assertTrue(packed.has(SpawnEntityPacket.class));
            assertTrue(normal.has(ParticlePacket.class));
            packed.packets.clear();
            normal.packets.clear();
            render.close();
            assertTrue(packed.has(DestroyEntitiesPacket.class));
            packed.packets.clear();
            render.sync(SeleneaEncounter.Step.EMPTY,at.asVec(),allowed,10);
            assertTrue(packed.packets.isEmpty());
            assertTrue(normal.packets.isEmpty());
            allowed.forEach(Player::remove);
        } finally { process.stop(); }
    }

    private static final class Viewer extends PlayerConnection {
        final Player player;
        final List<SendablePacket> packets=new ArrayList<>();
        Viewer(String name) {
            player=new Player(this,new GameProfile(UUID.randomUUID(),name));
            setPlayer(player);
            setServerState(ConnectionState.PLAY);
            setClientState(ConnectionState.PLAY);
        }
        boolean has(Class<?> type) { return packets.stream().anyMatch(type::isInstance); }
        @Override public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}
        @Override public void sendPacket(SendablePacket packet){packets.add(packet);}
    }
}
