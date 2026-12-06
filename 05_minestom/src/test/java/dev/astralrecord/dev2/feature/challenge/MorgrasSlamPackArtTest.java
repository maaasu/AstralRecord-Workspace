package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.Collection;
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
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class MorgrasSlamPackArtTest {
    @Test public void allWarningPiecesAreRemovedBeforeImpactAndOnlyCompatibleViewersReceiveModels() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var place = new Pos(8, 64, 8);
        var java = new Viewer("JavaReady");
        var plain = new Viewer("JavaVanilla");
        var bedrock = new Viewer(".Bedrock");
        var players = List.of(java.player, plain.player, bedrock.player);
        var art = new MorgrasSlamPackArt(world, p -> p == java.player);
        try {
            world.loadChunk(place).join();
            for (var p : players) p.setInstance(world, place).join();
            var fan = MorgrasSlamGeometry.targeted(place, place.add(2,0,0), Vec.ZERO);
            art.begin(fan, false, 0);
            art.sync(players, 0);
            var javaWarning = java.models(EntityType.ITEM_DISPLAY);
            var bedrockWarning = bedrock.models(EntityType.TEXT_DISPLAY);
            assertEquals(8, javaWarning.size());
            assertEquals(8, bedrockWarning.size());
            assertTrue(plain.models(EntityType.ITEM_DISPLAY).isEmpty());
            assertTrue(bedrockWarning.stream().allMatch(mark -> (mark.uuid().getLeastSignificantBits() & 0xff) == 2));
            art.begin(fan, true, 30);
            art.sync(players, 30);
            assertTrue(javaWarning.stream().allMatch(mark -> java.removed(mark.entityId())));
            assertTrue(bedrockWarning.stream().allMatch(mark -> bedrock.removed(mark.entityId())));
            var hit = bedrock.models(EntityType.TEXT_DISPLAY).subList(8,16);
            assertTrue(hit.stream().allMatch(mark -> (mark.uuid().getLeastSignificantBits() & 0xff) == 3));
            art.sync(players, 45);
            assertFalse(bedrock.removed(hit.getFirst().entityId()));
            art.sync(players, 46);
            assertTrue(hit.stream().allMatch(mark -> bedrock.removed(mark.entityId())));
        } finally {
            art.cancel();
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
        }
    }

    private static final class Viewer extends PlayerConnection {
        private final Player player;
        private final List<SendablePacket> packets = new ArrayList<>();
        Viewer(String name) {
            player = new Player(this,new GameProfile(UUID.randomUUID(),name)) {
                @Override public void sendPackets(Collection<? extends SendablePacket> batch) { batch.forEach(this::sendPacket); }
            };
            setPlayer(player);
            setServerState(ConnectionState.PLAY);
            setClientState(ConnectionState.PLAY);
        }
        List<SpawnEntityPacket> models(EntityType type) {
            return packets.stream().filter(SpawnEntityPacket.class::isInstance).map(SpawnEntityPacket.class::cast)
                    .filter(packet -> packet.type() == type).toList();
        }
        boolean removed(int id) {
            return packets.stream().anyMatch(p -> p instanceof DestroyEntitiesPacket packet && packet.entityIds().contains(id));
        }
        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
    }
}
