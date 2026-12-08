package dev.astralrecord.dev2.feature.challenge.sunbird;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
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

public class SunbirdJavaEffectsTest {
    @Test public void warningClearsAndImpactExpiresForPackReadyViewersOnly() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var ready = new Viewer("ReadyJava");
        var vanilla = new Viewer("VanillaJava");
        var bedrock = new Viewer(".Bedrock");
        var players = List.of(ready.player, vanilla.player, bedrock.player);
        var effects = new SunbirdPackEffects(world, p -> p != vanilla.player, true);
        var window = new SunbirdCastQueue.Window(1, SunbirdCadence.Attack.SOLAR_FLARE, new Vec(8, 70, 8), Vec.ZERO, null, 10);
        try {
            for (var player : players) player.setInstance(world, new Pos(8, 70, 8)).join();
            assertEquals(Set.of(ready.player), effects.warning(players, window, 0));
            assertEquals(1, ready.spawns().size());
            int warnId = ready.spawns().getFirst().entityId();
            effects.warning(players, window, 5);
            assertEquals(1, ready.spawns().size());
            effects.impact(players, List.of(SunbirdTelegraph.impact(window)), 10);
            assertEquals(2, ready.spawns().size());
            int impactId = ready.spawns().getLast().entityId();
            assertTrue(effects.warning(players, null, 10).isEmpty());
            assertTrue(removed(ready, warnId));
            assertFalse(removed(ready, impactId));
            int before = ready.packets.size();
            effects.tick(players, 12);
            assertTrue(ready.packets.subList(before, ready.packets.size()).stream()
                    .anyMatch(p -> p instanceof EntityMetaDataPacket m && m.entityId() == impactId));
            effects.tick(players, 20);
            assertTrue(removed(ready, impactId));
            assertTrue(vanilla.spawns().isEmpty());
            assertTrue(bedrock.spawns().isEmpty());
            var markers = bedrock.packets.stream().filter(SpawnEntityPacket.class::isInstance)
                    .map(SpawnEntityPacket.class::cast).filter(spawn -> spawn.type() == EntityType.TEXT_DISPLAY).toList();
            assertEquals(2, markers.size());
            assertTrue(markers.stream().allMatch(marker -> marker.uuid().getMostSignificantBits() == 0x41535453554e4631L));
            assertEquals(0, markers.getFirst().uuid().getLeastSignificantBits() & 0xff);
            assertEquals(3, markers.getLast().uuid().getLeastSignificantBits() & 0xff);
            assertTrue(markers.stream().allMatch(marker -> removed(bedrock, marker.entityId())));
            assertFalse(ready.packets.stream().filter(SpawnEntityPacket.class::isInstance)
                    .map(SpawnEntityPacket.class::cast).anyMatch(spawn -> spawn.uuid().getMostSignificantBits() == 0x41535453554e4631L));
        } finally {
            effects.close();
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
        }
    }

    private static boolean removed(Viewer viewer, int id) {
        return viewer.packets.stream().anyMatch(p -> p instanceof DestroyEntitiesPacket d && d.entityIds().contains(id));
    }

    private static final class Viewer extends PlayerConnection {
        private final Player player;
        private final List<SendablePacket> packets = new ArrayList<>();

        Viewer(String name) {
            player = new Player(this, new GameProfile(UUID.randomUUID(), name)) {
                @Override public void sendPackets(Collection<? extends SendablePacket> batch) {
                    batch.forEach(this::sendPacket);
                }
            };
            setPlayer(player);
            setClientState(ConnectionState.PLAY);
            setServerState(ConnectionState.PLAY);
        }

        List<SpawnEntityPacket> spawns() {
            return packets.stream().filter(SpawnEntityPacket.class::isInstance).map(SpawnEntityPacket.class::cast)
                    .filter(s -> s.type() == EntityType.ITEM_DISPLAY).toList();
        }

        @Override public void sendPacket(SendablePacket packet) {
            var decoded = SendablePacket.extractServerPacket(ConnectionState.PLAY, packet);
            packets.add(decoded == null ? packet : decoded);
        }

        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
    }
}
