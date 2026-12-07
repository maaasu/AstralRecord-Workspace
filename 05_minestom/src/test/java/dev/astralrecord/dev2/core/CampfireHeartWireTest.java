package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;

import dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.junit.Test;

public final class CampfireHeartWireTest {
    @Test public void actualCampfireHealingSendsVisibleHeartsAtTheViewerDensity() throws Exception {
        MinecraftServer.init();
        var packets = new ArrayList<ParticlePacket>();
        var player = player("HeartOwner", packets);
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var at = new Pos(.5, 40.5, .5);
        world.loadChunk(at).join();
        player.setInstance(world, at).join();
        var nearPackets = new ArrayList<ParticlePacket>();
        var near = player("HeartNear", nearPackets);
        near.setInstance(world, at.add(5d, 0, 0)).join();
        player.addViewer(near);
        var farPackets = new ArrayList<ParticlePacket>();
        var far = player("HeartFar", farPackets);
        far.setInstance(world, at.add(13d, 0, 0)).join();
        player.addViewer(far);
        world.setBlock(1, 40, 0, Block.CAMPFIRE.withProperty("lit", "true"));
        try {
            var cast = new SkillCasting();
            var stats = Map.of("HP_REGEN", 5d);
            player.setHealth(5f);
            ticks(cast, player, stats);
            assertEquals(10d, player.getHealth(), 1e-6);
            assertEquals(List.of(3), packets.stream().map(ParticlePacket::particleCount).toList());
            assertEquals(1, nearPackets.size());
            assertEquals(0, farPackets.size());

            var settings = new PlayerSettings(player.getUuid(), new com.google.gson.JsonArray());
            settings.edit(Map.of(PlayerSettingKey.PARTICLE_DENSITY, "VERY_HIGH"));
            player.setTag(PlayerSettings.TAG, settings);
            player.setHealth(5f);
            ticks(cast, player, stats);
            assertEquals(List.of(3, 6), packets.stream().map(ParticlePacket::particleCount).toList());

            settings.edit(Map.of(PlayerSettingKey.PARTICLE_DENSITY, "OFF"));
            player.setHealth(5f);
            ticks(cast, player, stats);
            assertEquals(10d, player.getHealth(), 1e-6);
            assertEquals(2, packets.size());
            assertEquals(3, nearPackets.size());
            player.setHealth((float) player.getAttributeValue(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH));
            ticks(cast, player, stats);
            assertEquals(3, nearPackets.size());
        } finally {
            near.remove();
            far.remove();
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    @Test public void onlyCompatibleVisibleViewersGetTheRisingCampfireLightAndItsRemoval() throws Exception {
        MinecraftServer.init();
        var sourceWire = new ArrayList<SendablePacket>();
        var viewerWire = new ArrayList<SendablePacket>();
        var otherWire = new ArrayList<SendablePacket>();
        var source = capture("SparkOwner", sourceWire);
        var packed = capture("SparkViewer", viewerWire);
        var unready = capture("SparkUnready", otherWire);
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var at = new Pos(0.5, 40.5, 0.5);
        world.loadChunk(at).join();
        source.setInstance(world, at).join();
        packed.setInstance(world, at.add(1, 0, 0)).join();
        unready.setInstance(world, at.add(2, 0, 0)).join();
        source.addViewer(packed);
        source.addViewer(unready);
        world.setBlock(1, 40, 0, Block.CAMPFIRE.withProperty("lit", "true"));
        sourceWire.clear();
        viewerWire.clear();
        otherWire.clear();
        try {
            var cast = new SkillCasting(p -> 1d, p -> p != unready);
            source.setHealth((float) source.getAttributeValue(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH));
            var stats = Map.of("MAX_ENERGY", 100d, "ENERGY_REGEN", 5d);
            cast.tick(source, stats, null);
            cast.consume(Map.of(dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.ENERGY, 20d));
            for (int i = 0; i < 19; i++) cast.tick(source, stats, null);
            assertEquals(85d, cast.vitals().energy(), 0d);
            assertEquals(1, sparkIds(sourceWire).size());
            int id = sparkIds(sourceWire).getFirst();
            assertEquals(List.of(id), sparkIds(viewerWire));
            assertEquals(List.of(), sparkIds(otherWire));
            var metadata = sourceWire.stream()
                    .filter(net.minestom.server.network.packet.server.play.EntityMetaDataPacket.class::isInstance)
                    .map(net.minestom.server.network.packet.server.play.EntityMetaDataPacket.class::cast)
                    .filter(packet -> packet.entityId() == id).findFirst().orElseThrow();
            var glyph = (net.kyori.adventure.text.TextComponent) metadata.entries()
                    .get(net.minestom.server.entity.MetadataDef.TextDisplay.TEXT.index()).value();
            assertEquals("astralrecord:campfire_recovery", glyph.font().asString());
            assertEquals(Character.toString(0xe000), glyph.content());
            MinecraftServer.getSchedulerManager().processTick();
            org.junit.Assert.assertFalse(moveSent(sourceWire, id));
            MinecraftServer.getSchedulerManager().processTick();
            org.junit.Assert.assertTrue(moveSent(sourceWire, id));
            for (int i = 0; i < 11; i++) MinecraftServer.getSchedulerManager().processTick();
            org.junit.Assert.assertFalse(removalSent(viewerWire, id));
            MinecraftServer.getSchedulerManager().processTick();
            org.junit.Assert.assertTrue(removalSent(sourceWire, id));
            org.junit.Assert.assertTrue(removalSent(viewerWire, id));
        } finally {
            unready.remove();
            packed.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static List<Integer> sparkIds(List<SendablePacket> packets) {
        return packets.stream().filter(net.minestom.server.network.packet.server.play.SpawnEntityPacket.class::isInstance)
                .map(net.minestom.server.network.packet.server.play.SpawnEntityPacket.class::cast)
                .filter(packet -> packet.type().equals(net.minestom.server.entity.EntityType.TEXT_DISPLAY))
                .map(net.minestom.server.network.packet.server.play.SpawnEntityPacket::entityId).toList();
    }

    private static boolean moveSent(List<SendablePacket> packets, int id) {
        return packets.stream().anyMatch(packet ->
                packet instanceof net.minestom.server.network.packet.server.play.EntityTeleportPacket move
                        && move.entityId() == id);
    }

    private static boolean removalSent(List<SendablePacket> packets, int id) {
        return packets.stream().anyMatch(packet ->
                packet instanceof net.minestom.server.network.packet.server.play.DestroyEntitiesPacket destroy
                        && destroy.entityIds().contains(id));
    }

    private static HudPlayer capture(String name, List<SendablePacket> packets) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        return new HudPlayer(connection, new GameProfile(UUID.randomUUID(), name));
    }

    private static void ticks(SkillCasting cast, HudPlayer player, Map<String, Double> stats) {
        for (int i = 0; i < 20; i++) cast.tick(player, stats, null);
    }

    private static HudPlayer player(String name, List<ParticlePacket> packets) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket particle && particle.particle().equals(Particle.HEART)) packets.add(particle);
            }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        return new HudPlayer(connection, new GameProfile(UUID.randomUUID(), name));
    }
}
