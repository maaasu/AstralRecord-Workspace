package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SeleneaBedrockNativeReplayTest {
    @Test public void lateAcknowledgementReplaysTrackedWitchThenPoseOnOnlyThatViewer() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var world=process.instance().createInstanceContainer();
            var home=new Pos(6.5,64,6.5,135,0);
            world.loadChunk(home).join();
            var bedrock=new Client(".Replay");
            var observer=new Client("ReplayOther");
            bedrock.player.setInstance(world,home).join();
            observer.player.setInstance(world,home).join();
            var source=new Entity(EntityType.WITCH);
            var binding=BedrockBossBody.attach("selenea_eclipse_witch",source);
            assertNotNull(binding);
            var ready=new AtomicBoolean();
            binding.useVerifiedSeleneaReadiness(p->p==bedrock.player && ready.get());
            source.setInstance(world,home).join();
            if(!source.getViewers().contains(bedrock.player)) source.addViewer(bedrock.player);
            if(!source.getViewers().contains(observer.player)) source.addViewer(observer.player);
            var first=bedrock.packets.stream().filter(SpawnEntityPacket.class::isInstance)
                    .map(SpawnEntityPacket.class::cast).filter(p->p.entityId()==source.getEntityId()).findFirst().orElseThrow();
            assertEquals(source.getUuid(),first.uuid());
            var roster=java.util.Set.copyOf(source.getViewers());
            bedrock.packets.clear();
            observer.packets.clear();
            binding.sync(source,2,false);
            assertTrue(bedrock.packets.isEmpty());
            ready.set(true);
            binding.sync(source,2,false);
            assertTrue(bedrock.packets.getFirst() instanceof DestroyEntitiesPacket);
            var spawns=bedrock.packets.stream().filter(SpawnEntityPacket.class::isInstance)
                    .map(SpawnEntityPacket.class::cast).toList();
            assertEquals(2,spawns.size());
            assertEquals(source.getEntityId(),spawns.getFirst().entityId());
            assertEquals(EntityType.WITCH,spawns.getFirst().type());
            assertEquals(0x41535453454c4231L,spawns.getFirst().uuid().getMostSignificantBits());
            var pose=spawns.getLast();
            assertEquals(EntityType.TEXT_DISPLAY,pose.type());
            assertEquals(0x41535453454c4d31L,pose.uuid().getMostSignificantBits());
            assertEquals(source.getEntityId(),(int)pose.uuid().getLeastSignificantBits());
            assertEquals(2,(pose.uuid().getLeastSignificantBits()>>>32)&0xffL);
            assertEquals(roster,source.getViewers());
            assertTrue(observer.packets.isEmpty());
            bedrock.packets.clear();
            binding.sync(source,2,false);
            assertTrue(bedrock.packets.isEmpty());
            ready.set(false);
            binding.sync(source,2,false);
            var fallback=bedrock.packets.stream().filter(SpawnEntityPacket.class::isInstance)
                    .map(SpawnEntityPacket.class::cast).toList();
            assertEquals(1,fallback.size());
            assertEquals(source.getUuid(),fallback.getFirst().uuid());
            binding.close();
            source.remove();
            bedrock.player.remove();
            observer.player.remove();
        } finally { process.stop(); }
    }

    private static final class Client extends PlayerConnection {
        final Player player;
        final List<ServerPacket> packets=new ArrayList<>();
        Client(String name) {
            player=new Player(this,new GameProfile(UUID.randomUUID(),name));
            setPlayer(player);
            setServerState(ConnectionState.PLAY);
            setClientState(ConnectionState.PLAY);
        }
        @Override public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}
        @Override public void sendPacket(SendablePacket packet){
            var nativePacket=SendablePacket.extractServerPacket(ConnectionState.PLAY,packet);
            if(nativePacket!=null) packets.add(BedrockBossBody.project(player,nativePacket));
        }
    }
}
