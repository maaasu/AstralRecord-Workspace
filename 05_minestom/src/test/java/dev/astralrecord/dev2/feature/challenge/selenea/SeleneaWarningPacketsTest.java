package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SeleneaWarningPacketsTest {
    @Test public void exactClientCapabilityChoosesPacketTypeAndRemovesOnPackLossAndExpiry() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var arena=process.instance().createInstanceContainer();
            var other=process.instance().createInstanceContainer();
            var home=new Pos(8.5,64,8.5);
            arena.loadChunk(home).join();
            other.loadChunk(home).join();
            var java=new Viewer("WarningJava");
            var bedrock=new Viewer("WarningBedrock");
            var unready=new Viewer("WarningNoPack");
            var foreign=new Viewer("WarningOther");
            var roster=List.of(java.player,bedrock.player,unready.player,foreign.player);
            for(Player p:roster) p.setInstance(p==foreign.player?other:arena,home).join();
            var capability=new HashMap<Player,SeleneaWarningPackets.Capability>();
            capability.put(java.player,SeleneaWarningPackets.Capability.JAVA);
            capability.put(bedrock.player,SeleneaWarningPackets.Capability.BEDROCK);
            capability.put(foreign.player,SeleneaWarningPackets.Capability.JAVA);
            var area=new SeleneaAttackArea(SeleneaAttackArea.Shape.INNER,arena.getUuid(),home.asVec(),new Vec(1,0,0),List.of(),18,false);
            var warning=new SeleneaEncounter.Warning(SeleneaCadence.Move.INNER,10,110,area,List.of(),null);
            var packets=new SeleneaWarningPackets(arena,capability::get,warning,home.asVec());
            for(var viewer:List.of(java,bedrock,unready,foreign)) viewer.packets.clear();
            packets.sync(roster,9);
            assertTrue(java.packets.isEmpty());
            packets.sync(roster,10);
            var j=java.firstSpawn();
            var b=bedrock.firstSpawn();
            assertEquals(EntityType.ITEM_DISPLAY,j.type());
            assertEquals(EntityType.TEXT_DISPLAY,b.type());
            assertEquals(0x41535453454c4631L,b.uuid().getMostSignificantBits());
            assertEquals(24*32,(b.uuid().getLeastSignificantBits()>>>8)&0xfff);
            assertEquals(24*32,(b.uuid().getLeastSignificantBits()>>>20)&0xfff);
            assertEquals(48,(b.uuid().getLeastSignificantBits()>>>32)&0xfff);
            assertTrue(java.packets.stream().anyMatch(EntityMetaDataPacket.class::isInstance));
            assertTrue(unready.packets.isEmpty());
            assertTrue(foreign.packets.isEmpty());
            java.packets.clear();
            bedrock.packets.clear();
            packets.sync(roster,13);
            assertTrue(java.packets.stream().anyMatch(EntityMetaDataPacket.class::isInstance));
            assertTrue(bedrock.packets.isEmpty());
            capability.remove(java.player);
            packets.sync(roster,14);
            assertTrue(java.packets.stream().anyMatch(DestroyEntitiesPacket.class::isInstance));
            packets.sync(roster,110);
            assertTrue(bedrock.packets.stream().anyMatch(DestroyEntitiesPacket.class::isInstance));
            java.packets.clear();
            capability.put(java.player,SeleneaWarningPackets.Capability.JAVA);
            packets.sync(roster,111);
            assertTrue(java.packets.isEmpty());
            roster.forEach(Player::remove);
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
        SpawnEntityPacket firstSpawn() {
            return packets.stream().filter(SpawnEntityPacket.class::isInstance).map(SpawnEntityPacket.class::cast).findFirst().orElseThrow();
        }
        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
    }
}
