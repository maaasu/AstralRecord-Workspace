package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.challenge.BossVisualCarrierMask;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SeleneaJavaBodyTest {
    @Test public void modelOnlyMasksPackedJavaAfterSpawnAndRestoresCarrierOnPackLoss() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var room=process.instance().createInstanceContainer();
            var at=new Pos(8.5,66,8.5,35,12);
            room.loadChunk(at).join();
            var java=new Viewer("SeleneaJavaBody");
            var bedrock=new Viewer(".SeleneaBody");
            for(var p:List.of(java.player,bedrock.player)) p.setInstance(room,at).join();
            var source=new LivingEntity(EntityType.WITCH);
            source.getAttribute(Attribute.SCALE).setBaseValue(1.25);
            source.setInstance(room,at).join();
            if(!source.getViewers().contains(java.player)) source.addViewer(java.player);
            if(!source.getViewers().contains(bedrock.player)) source.addViewer(bedrock.player);
            var ready=new AtomicBoolean();
            var visual=new SeleneaJavaBody(p->ready.get());
            java.packets.clear();bedrock.packets.clear();
            visual.sync(source,SeleneaBodyModel.Pose.IDLE,false,0);
            assertTrue(java.packets.isEmpty());
            ready.set(true);
            visual.sync(source,SeleneaBodyModel.Pose.MOVE,false,1);
            var first=java.packets.stream().filter(SpawnEntityPacket.class::isInstance)
                    .map(SpawnEntityPacket.class::cast).findFirst().orElseThrow();
            assertEquals(EntityType.ITEM_DISPLAY,first.type());
            assertEquals(35,first.position().yaw(),0);
            assertEquals(0,first.position().pitch(),0);
            int flags=MetadataDef.ENTITY_FLAGS.index();
            var unmasked=new EntityMetaDataPacket(source.getEntityId(),Map.of(flags,Metadata.Byte((byte)0x40)));
            var hidden=(EntityMetaDataPacket)BossVisualCarrierMask.project(java.player,unmasked);
            assertEquals((byte)0x20,hidden.entries().get(flags).value());
            assertSame(unmasked,BossVisualCarrierMask.project(bedrock.player,unmasked));
            assertTrue(bedrock.packets.isEmpty());
            java.packets.clear();
            source.teleport(at.add(3.5,0,0)).join();
            java.packets.clear();
            visual.sync(source,SeleneaBodyModel.Pose.CAST,true,5);
            assertTrue(java.packets.stream().anyMatch(EntityTeleportPacket.class::isInstance));
            ready.set(false);
            visual.sync(source,SeleneaBodyModel.Pose.IDLE,false,6);
            assertTrue(java.packets.stream().anyMatch(DestroyEntitiesPacket.class::isInstance));
            assertSame(unmasked,BossVisualCarrierMask.project(java.player,unmasked));
            visual.close(source);
            source.remove();java.player.remove();bedrock.player.remove();
        } finally {process.stop();}
    }

    private static final class Viewer extends PlayerConnection {
        final Player player;
        final List<SendablePacket> packets=new ArrayList<>();
        Viewer(String name) {
            player=new Player(this,new GameProfile(UUID.randomUUID(),name));
            setPlayer(player);setServerState(ConnectionState.PLAY);setClientState(ConnectionState.PLAY);
        }
        @Override public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}
        @Override public void sendPacket(SendablePacket packet){packets.add(packet);}
    }
}
