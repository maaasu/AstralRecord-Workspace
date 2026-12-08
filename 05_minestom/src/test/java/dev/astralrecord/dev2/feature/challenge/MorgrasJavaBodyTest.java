package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class MorgrasJavaBodyTest {
    @Test public void equippedJavaModelKeepsBodyYawAndPacklessClientsKeepTheZombie() {
        verify(EntityType.ZOMBIE, "astralrecord:midgard_moss_zombie");
    }

    private static void verify(EntityType carrier, String selected) {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var javaPack = new Viewer("ReadyJava");
        var noPack = new Viewer("Vanilla");
        var bedrock = new Viewer(".Bedrock");
        var pos = new Pos(6.5, 70, 6.5, 135f, 28f);
        var source = new Entity(carrier);
        var ready = new AtomicBoolean(true);
        var body = new MorgrasJavaBody( p -> p != noPack.player && ready.get());
        try {
            world.loadChunk(pos).join();
            for (var watcher : List.of(javaPack, noPack, bedrock)) watcher.player.setInstance(world, pos.add(0, 0, 3)).join();
            source.setInstance(world, pos).join();
            body.sync(source, 5);
            var model = javaPack.packets.stream().filter(SpawnEntityPacket.class::isInstance)
                    .map(SpawnEntityPacket.class::cast).filter(p -> p.type() == EntityType.ITEM_DISPLAY)
                    .findFirst().orElseThrow();
            assertEquals(135f, model.position().yaw(), 0);
            assertEquals(0f, model.position().pitch(), 0);
            var item = javaPack.packets.stream().filter(EntityMetaDataPacket.class::isInstance)
                    .map(EntityMetaDataPacket.class::cast).filter(v -> v.entityId() == model.entityId())
                    .flatMap(v -> v.entries().values().stream()).map(Metadata.Entry::value)
                    .filter(net.minestom.server.item.ItemStack.class::isInstance)
                    .map(net.minestom.server.item.ItemStack.class::cast).findFirst().orElseThrow();
            assertEquals(selected, item.get(net.minestom.server.component.DataComponents.ITEM_MODEL));
            assertFalse(noPack.hasModel());
            assertFalse(bedrock.hasModel());
            int flags = MetadataDef.ENTITY_FLAGS.index();
            var update = new EntityMetaDataPacket(source.getEntityId(), Map.of(flags, Metadata.Byte((byte) 0x41)));
            var projected = (EntityMetaDataPacket) SunbirdJavaBody.project(javaPack.player, update);
            assertEquals((byte) 0x21, projected.entries().get(flags).value());
            assertSame(update, SunbirdJavaBody.project(noPack.player, update));
            assertSame(update, SunbirdJavaBody.project(bedrock.player, update));
            source.teleport(pos.add(1, 0, 0).withView(-90, 50)).join();
            body.sync(source, 5);
            var moved = javaPack.packets.stream().filter(EntityTeleportPacket.class::isInstance)
                    .map(EntityTeleportPacket.class::cast).filter(p -> p.entityId() == model.entityId())
                    .findFirst().orElseThrow();
            assertEquals(-90f, moved.position().yaw(), 0);
            assertEquals(0f, moved.position().pitch(), 0);
            ready.set(false);
            body.sync(source, 5);
            assertTrue(javaPack.packets.stream().filter(DestroyEntitiesPacket.class::isInstance)
                    .map(DestroyEntitiesPacket.class::cast).anyMatch(p -> p.entityIds().contains(model.entityId())));
            assertSame(update, SunbirdJavaBody.project(javaPack.player, update));
        } finally {
            body.close(source);
            source.remove();
            javaPack.player.remove();
            noPack.player.remove();
            bedrock.player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static final class Viewer extends PlayerConnection {
        private final Player player;
        private final List<SendablePacket> packets = new ArrayList<>();

        Viewer(String name) {
            player = new Player(this, new GameProfile(UUID.randomUUID(), name));
            setPlayer(player);
            setClientState(ConnectionState.PLAY);
            setServerState(ConnectionState.PLAY);
        }

        boolean hasModel() {
            return packets.stream().filter(SpawnEntityPacket.class::isInstance).map(SpawnEntityPacket.class::cast)
                    .anyMatch(p -> p.type() == EntityType.ITEM_DISPLAY);
        }

        @Override public void sendPacket(SendablePacket packet) {
            var decoded = SendablePacket.extractServerPacket(ConnectionState.PLAY, packet);
            packets.add(decoded == null ? packet : decoded);
        }

        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
    }
}
