package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.EntityAttributesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.UpdateHealthPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class HudPlayerTest {
    private static final int HEALTH_INDEX = MetadataDef.LivingEntity.HEALTH.index();
    private final List<SendablePacket> packets = new ArrayList<>();
    private InstanceContainer instance;
    private HudPlayer player;

    @Before
    public void start() {
        MinecraftServer.init();
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
    }

    @After
    public void stop() {
        if (player != null) player.remove();
        MinecraftServer.getInstanceManager().unregisterInstance(instance);
    }

    @Test
    public void javaSeesOneHeartRowWhileProfilesAndCombatUseActualHealth() {
        connect("adventurer");
        new CharacterHealth(220d, Map.of()).apply(player, true);
        assertEquals(220d, player.getAttributeValue(Attribute.MAX_HEALTH), 0d);
        assertEquals(220f, player.getHealth(), 0f);
        assertEquals(20d, lastMaximum().value(), 0d);
        assertEquals(20f, last(UpdateHealthPacket.class).health(), 0f);
        assertEquals(20f, lastHealthMetadata(), 0f);

        player.setHealth(110f);
        player.setFood(14);
        player.setFoodSaturation(4f);
        assertEquals(110f, player.getHealth(), 0f);
        assertEquals(new UpdateHealthPacket(10f, 14, 4f), last(UpdateHealthPacket.class));
        assertEquals(10f, lastHealthMetadata(), 0f);

        new CharacterHealth(440d, Map.of()).apply(player, false);
        assertEquals(440d, player.getAttributeValue(Attribute.MAX_HEALTH), 0d);
        assertEquals(110f, player.getHealth(), 0f);
        assertEquals(20d, lastMaximum().value(), 0d);
        assertEquals(new UpdateHealthPacket(5f, 14, 4f), last(UpdateHealthPacket.class));
        player.sendPacket(new UpdateHealthPacket(0f, 14, 4f));
        assertEquals(0f, last(UpdateHealthPacket.class).health(), 0f);
    }

    @Test
    public void javaDoesNotChangeOtherEntitiesOrUnrelatedAttributes() {
        connect("adventurer");
        var maxHealth = new EntityAttributesPacket.Property(Attribute.MAX_HEALTH, 220d, List.of());
        var speed = new EntityAttributesPacket.Property(Attribute.MOVEMENT_SPEED, 0.15d, List.of());
        var remoteAttributes = new EntityAttributesPacket(player.getEntityId() + 1, List.of(maxHealth));
        var remoteMetadata = new EntityMetaDataPacket(remoteAttributes.entityId(),
                Map.of(HEALTH_INDEX, Metadata.Float(110f)));
        player.sendPacket(remoteAttributes);
        assertSame(remoteAttributes, last(EntityAttributesPacket.class));
        player.sendPacket(remoteMetadata);
        assertSame(remoteMetadata, last(EntityMetaDataPacket.class));

        player.sendPacket(new EntityAttributesPacket(player.getEntityId(), List.of(speed, maxHealth)));
        assertEquals(List.of(speed, new EntityAttributesPacket.Property(Attribute.MAX_HEALTH, 20d, List.of())),
                last(EntityAttributesPacket.class).properties());
    }

    @Test
    public void bedrockStillReceivesActualHealth() {
        connect(".bedrock");
        new CharacterHealth(220d, Map.of()).apply(player, true);
        player.setHealth(110f);
        assertEquals(220d, lastMaximum().value(), 0d);
        assertEquals(110f, last(UpdateHealthPacket.class).health(), 0f);
        assertEquals(110f, lastHealthMetadata(), 0f);
    }

    private void connect(String name) {
        PlayerConnection connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        player = new HudPlayer(connection, new GameProfile(UUID.randomUUID(), name));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setPendingOptions(instance, false);
        player.setRespawnPoint(new Pos(8.5, 70, 8.5));
        player.UNSAFE_init().join();
    }

    private EntityAttributesPacket.Property lastMaximum() {
        return packets.reversed().stream().filter(EntityAttributesPacket.class::isInstance)
                .map(EntityAttributesPacket.class::cast).filter(packet -> packet.entityId() == player.getEntityId())
                .flatMap(packet -> packet.properties().stream()).filter(property -> property.attribute() == Attribute.MAX_HEALTH)
                .findFirst().orElseThrow();
    }

    private float lastHealthMetadata() {
        return packets.reversed().stream().filter(EntityMetaDataPacket.class::isInstance)
                .map(EntityMetaDataPacket.class::cast).filter(packet -> packet.entityId() == player.getEntityId())
                .map(packet -> packet.entries().get(HEALTH_INDEX)).filter(java.util.Objects::nonNull)
                .map(entry -> (Float) entry.value()).findFirst().orElseThrow();
    }

    private <T extends SendablePacket> T last(Class<T> type) {
        return packets.reversed().stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }
}
