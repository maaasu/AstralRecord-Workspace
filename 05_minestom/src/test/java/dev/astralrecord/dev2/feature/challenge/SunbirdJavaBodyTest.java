package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class SunbirdJavaBodyTest {
    @Test public void fullRigUsesFiveExistingModelsAndDoesNotAffectPacklessOrBedrockViews() {
        verifyRig(List.of("sunbird_body_v2",
                "sunbird_wing_left_v2", "sunbird_wing_right_v2", "sunbird_tip_left_v2", "sunbird_tip_right_v2"));
    }

    private static void verifyRig(List<String> models) {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var ready = new Viewer("ReadyJava");
        var vanilla = new Viewer("VanillaJava");
        var bedrock = new Viewer(".Bedrock");
        var source = new Entity(EntityType.PARROT);
        var enabled = new AtomicBoolean(true);
        var body = new SunbirdJavaBody(p -> p != vanilla.player && enabled.get());
        var pos = new Pos(8.5, 70, 8.5, 110, 50);
        try {
            world.loadChunk(pos).join();
            for (var watcher : List.of(ready, vanilla, bedrock)) watcher.player.setInstance(world, pos.add(0, 0, 3)).join();
            source.setInstance(world, pos).join();
            body.sync(source, 0, 0);
            var ids = ready.spawns().stream().map(SpawnEntityPacket::entityId).collect(Collectors.toSet());
            assertEquals(models.size(), ids.size());
            assertTrue(ready.spawns().stream().allMatch(p -> p.position().yaw() == 110 && p.position().pitch() == 0));
            assertTrue(vanilla.spawns().isEmpty());
            assertTrue(bedrock.spawns().isEmpty());
            var textures = ready.packets.stream().filter(EntityMetaDataPacket.class::isInstance)
                    .map(EntityMetaDataPacket.class::cast).filter(p -> ids.contains(p.entityId()))
                    .flatMap(p -> p.entries().values().stream()).map(Metadata.Entry::value)
                    .filter(ItemStack.class::isInstance).map(ItemStack.class::cast)
                    .map(i -> i.get(DataComponents.ITEM_MODEL)).collect(Collectors.toSet());
            assertEquals(models.stream().map(model -> "astralrecord:" + model).collect(Collectors.toSet()), textures);
            int before = ready.packets.size();
            body.sync(source, 1, 0);
            assertEquals(before, ready.packets.size());
            body.sync(source, 2, 2);
            assertTrue(ready.packets.size() >= before + models.size());
            var sourceFlags = new EntityMetaDataPacket(source.getEntityId(), java.util.Map.of(
                    net.minestom.server.entity.MetadataDef.ENTITY_FLAGS.index(), Metadata.Byte((byte) 0x40)));
            assertNotSame(sourceFlags, SunbirdJavaBody.project(ready.player, sourceFlags));
            assertSame(sourceFlags, SunbirdJavaBody.project(vanilla.player, sourceFlags));
            body.hurt(2);
            body.sync(source, 3, 3);
            enabled.set(false);
            body.sync(source, 3, 3);
            var destroyed = ready.packets.stream().filter(DestroyEntitiesPacket.class::isInstance)
                    .map(DestroyEntitiesPacket.class::cast).anyMatch(p -> Set.copyOf(p.entityIds()).equals(ids));
            assertTrue(destroyed);
            assertSame(sourceFlags, SunbirdJavaBody.project(ready.player, sourceFlags));
        } finally {
            body.close(source);
            source.remove();
            ready.player.remove();
            vanilla.player.remove();
            bedrock.player.remove();
            manager.unregisterInstance(world);
        }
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
