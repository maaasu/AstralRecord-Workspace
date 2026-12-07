package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class JustDodgeSpriteTest {
    private static final Pos ORIGIN = new Pos(8.5, 64, 8.5);
    private final List<Listener> listeners = new ArrayList<>();
    private final List<InstanceContainer> worlds = new ArrayList<>();

    @Before public void setup() { MinecraftServer.init(); }

    @After public void cleanup() {
        listeners.forEach(listener -> listener.player.remove());
        worlds.forEach(MinecraftServer.getInstanceManager()::unregisterInstance);
    }

    @Test public void exactAtlasFramesGoOnlyToEligibleJavaViewersAndExpireAtTickSix() throws Exception {
        var world = world();
        var source = join(world, "Source", ORIGIN);
        var java = join(world, "Ready", ORIGIN.add(1, 0, 0));
        var unready = join(world, "Unready", ORIGIN.add(2, 0, 0));
        var bedrock = join(world, ".Bedrock", ORIGIN.add(3, 0, 0));
        var hidden = join(world, "Hidden", ORIGIN.add(4, 0, 0));
        var far = join(world, "Far", ORIGIN.add(65, 0, 0));
        var otherWorld = join(world(), "Elsewhere", ORIGIN);
        var settings = new PlayerSettings(hidden.player.getUuid(), new JsonArray());
        settings.edit(Map.of(PlayerSettingKey.PARTICLE_DENSITY, "OFF"));
        hidden.player.setTag(PlayerSettings.TAG, settings);
        for (var viewer : List.of(java, unready, bedrock, hidden, far)) source.player.addViewer(viewer.player);
        listeners.forEach(listener -> listener.packets.clear());
        var display = new JustDodgeSprite(viewer -> viewer != unready.player);

        display.show(source.player);
        for (var viewer : List.of(source, java)) {
            var spawn = viewer.only(SpawnEntityPacket.class).getFirst();
            assertEquals(EntityType.TEXT_DISPLAY, spawn.type());
            assertEquals(ORIGIN.y() + .2, spawn.position().y(), .001);
        }
        int id = source.only(SpawnEntityPacket.class).getFirst().entityId();
        assertEquals(id, java.only(SpawnEntityPacket.class).getFirst().entityId());
        for (int tick = 1; tick < JustDodgeSprite.FRAME_COUNT; tick++) display.tick();
        assertTrue(source.only(DestroyEntitiesPacket.class).isEmpty());
        display.tick();
        display.tick();

        for (var viewer : List.of(source, java)) {
            var frames = viewer.only(EntityMetaDataPacket.class);
            assertEquals(6, frames.size());
            for (int i = 0; i < frames.size(); i++) {
                var metadata = frames.get(i);
                assertEquals(id, metadata.entityId());
                var glyph = (TranslatableComponent) metadata.entries().get(MetadataDef.TextDisplay.TEXT.index()).value();
                assertEquals("astralrecord.skill_effect.glyph", glyph.key());
                assertEquals(" ", glyph.fallback());
                var character = (TextComponent) glyph.arguments().getFirst().asComponent();
                assertEquals(Character.toString(0xe40c + i), character.content());
                assertEquals("astralrecord:skill_effect", character.font().asString());
            }
            assertEquals(List.of(id), viewer.only(DestroyEntitiesPacket.class).getFirst().entityIds());
            assertEquals(1, viewer.only(DestroyEntitiesPacket.class).size());
        }
        for (var viewer : List.of(unready, bedrock, hidden, far, otherWorld)) assertTrue(viewer.packets.isEmpty());
    }

    @Test public void losingCompatiblePackRemovesAnExistingSpriteWithoutAnotherFrame() throws Exception {
        var source = join(world(), "Source", ORIGIN);
        var ready = new java.util.concurrent.atomic.AtomicBoolean(true);
        var display = new JustDodgeSprite(player -> ready.get());
        source.packets.clear();
        display.show(source.player);
        int id = source.only(SpawnEntityPacket.class).getFirst().entityId();
        ready.set(false);
        display.tick();
        assertEquals(1, source.only(EntityMetaDataPacket.class).size());
        assertEquals(List.of(id), source.only(DestroyEntitiesPacket.class).getFirst().entityIds());
    }

    @Test public void worldTransferClearsViewersAndDoesNotMoveAnOldSpriteToTheNewWorld() throws Exception {
        var original = world();
        var destination = world();
        destination.loadChunk(ORIGIN.chunkX(), ORIGIN.chunkZ()).get(5, TimeUnit.SECONDS);
        var source = join(original, "Source", ORIGIN);
        var viewer = join(original, "Viewer", ORIGIN.add(1, 0, 0));
        var newViewer = join(destination, "NewViewer", ORIGIN.add(1, 0, 0));
        source.player.addViewer(viewer.player);
        listeners.forEach(listener -> listener.packets.clear());
        var display = new JustDodgeSprite(ignored -> true);
        display.show(source.player);
        int sprite = source.only(SpawnEntityPacket.class).getFirst().entityId();

        source.player.setInstance(destination, ORIGIN).get(5, TimeUnit.SECONDS);
        listeners.forEach(listener -> listener.packets.clear());
        display.tick();

        assertTrue(viewer.only(EntityMetaDataPacket.class).isEmpty());
        assertEquals(List.of(sprite), viewer.only(DestroyEntitiesPacket.class).getFirst().entityIds());
        assertTrue(newViewer.packets.isEmpty());
    }

    @Test public void matchingProxyAcknowledgementEnablesOnlyTheCurrentBedrockRecipient() throws Exception {
        var world = world();
        var source = join(world, "Source", ORIGIN);
        var approved = join(world, ".Approved", ORIGIN.add(1, 0, 0));
        var waiting = join(world, ".Waiting", ORIGIN.add(2, 0, 0));
        var java = join(world, "Java", ORIGIN.add(3, 0, 0));
        for (var viewer : List.of(approved, waiting, java)) source.player.addViewer(viewer.player);
        var current = new java.util.HashSet<>(List.of(approved.player, waiting.player, java.player));
        var forwarding = new net.minestom.server.Auth.Velocity("fixture-only");
        assertFalse(BedrockSkillSpriteReadiness.safeRoute(false, forwarding));
        assertFalse(BedrockSkillSpriteReadiness.safeRoute(true, null));
        assertTrue(BedrockSkillSpriteReadiness.safeRoute(true, forwarding));
        var readiness = new BedrockSkillSpriteReadiness(current::contains);
        var wire = new java.io.ByteArrayOutputStream();
        try (var out = new java.io.DataOutputStream(wire)) { out.writeUTF("skill_effects_v2_ready"); }
        assertFalse(readiness.accept(java.player, "astralrecord:network", wire.toByteArray()));
        assertFalse(readiness.accept(approved.player, "other:network", wire.toByteArray()));
        assertFalse(readiness.accept(approved.player, "astralrecord:network", new byte[0]));
        assertTrue(readiness.accept(approved.player, "astralrecord:network", wire.toByteArray()));
        assertFalse(readiness.ready(waiting.player));

        listeners.forEach(listener -> listener.packets.clear());
        var display = new JustDodgeSprite(ignored -> false, readiness::ready);
        display.show(source.player);
        var spawn = approved.only(SpawnEntityPacket.class).getFirst();
        assertEquals(EntityType.TEXT_DISPLAY, spawn.type());
        assertEquals(0x41535452534b4c31L, spawn.uuid().getMostSignificantBits());
        assertEquals(2, spawn.uuid().getLeastSignificantBits() & 0x3ffL);
        assertEquals(27, (spawn.uuid().getLeastSignificantBits() >>> 10) & 0xffL);
        for (int i = 0; i < 6; i++) display.tick();
        assertTrue(approved.only(EntityMetaDataPacket.class).isEmpty());
        assertEquals(List.of(spawn.entityId()), approved.only(DestroyEntitiesPacket.class).getFirst().entityIds());
        assertTrue(waiting.packets.isEmpty());
        assertTrue(java.packets.isEmpty());

        current.remove(approved.player);
        assertFalse(readiness.ready(approved.player));
        assertFalse(readiness.accept(approved.player, "astralrecord:network", wire.toByteArray()));
        readiness.clear(approved.player);
        current.add(approved.player);
        assertFalse(readiness.ready(approved.player));
    }

    private InstanceContainer world() {
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        worlds.add(world);
        world.enableAutoChunkLoad(false);
        return world;
    }

    private Listener join(InstanceContainer world, String name, Pos point) throws Exception {
        world.loadChunk(point.chunkX(), point.chunkZ()).get(5, TimeUnit.SECONDS);
        var packets = new ArrayList<SendablePacket>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), name));
        connection.setPlayer(player);
        player.setRespawnPoint(point);
        player.setInstance(world, point).get(5, TimeUnit.SECONDS);
        var listener = new Listener(player, packets);
        listeners.add(listener);
        return listener;
    }

    private record Listener(Player player, ArrayList<SendablePacket> packets) {
        <T> List<T> only(Class<T> type) {
            return packets.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }
}
