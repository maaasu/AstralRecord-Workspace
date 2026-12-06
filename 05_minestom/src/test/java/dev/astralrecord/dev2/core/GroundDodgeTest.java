package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.skill.SkillCasting;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.sound.SoundEvent;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class GroundDodgeTest {
    private static final Pos ORIGIN = new Pos(8.5, 64, 8.5);
    private final List<InstanceContainer> worlds = new ArrayList<>();
    private final List<Player> players = new ArrayList<>();
    private InstanceContainer world;

    @Before public void setup() throws Exception {
        MinecraftServer.init();
        world = createWorld();
    }

    @After public void cleanup() {
        players.forEach(Player::remove);
        worlds.forEach(MinecraftServer.getInstanceManager()::unregisterInstance);
    }

    @Test public void successPlaysOneVanillaPacketAtTheDodgeForThePlayerAndNearbyViewers() throws Exception {
        var source = join(world, "Source", ORIGIN);
        var java = join(world, "Java", ORIGIN.add(1, 0, 0));
        var bedrock = join(world, ".Bedrock", ORIGIN.add(15, 0, 0));
        var radialOutside = join(world, "RadialOutside", ORIGIN.add(12, 0, 12));
        var boundary = join(world, "Boundary", ORIGIN.add(16, 0, 0));
        var otherWorld = join(createWorld(), "OtherWorld", ORIGIN);
        var casting = new SkillCasting();
        casting.tick(source.player(), Map.of("MAX_ENERGY", 100d), null);
        var successes = new AtomicInteger();

        GroundDodge.execute(source.player(), new SkillFootwork(), casting, ORIGIN.asVec(), 5,
                successes::incrementAndGet);

        assertEquals(1, successes.get());
        assertEquals(85d, casting.vitals().energy(), 0.0);
        for (var listener : List.of(source, java, bedrock))
            assertSound(listener, SoundEvent.ENTITY_PLAYER_ATTACK_SWEEP, .8f, 1.6f);
        for (var listener : List.of(radialOutside, boundary, otherWorld))
            assertTrue(listener.player().getUsername(), listener.sounds().isEmpty());
    }

    @Test public void noEnergyOrNoChargePlaysOnePrivateDenialPerAttemptWithoutADodge() throws Exception {
        var source = join(world, ".Bedrock", ORIGIN);
        var nearby = join(world, "Java", ORIGIN.add(1, 0, 0));
        var movement = new SkillFootwork();
        var casting = new SkillCasting();
        var successes = new AtomicInteger();
        var before = source.player().getVelocity();

        GroundDodge.execute(source.player(), movement, casting, ORIGIN.asVec(), 5, successes::incrementAndGet);
        assertSound(source, SoundEvent.BLOCK_NOTE_BLOCK_BASS, .4f, .7f);
        assertTrue(nearby.sounds().isEmpty());
        assertEquals(before, source.player().getVelocity());
        assertEquals(0, successes.get());

        casting.tick(source.player(), Map.of("MAX_ENERGY", 100d), null);
        assertTrue(movement.spend(6, casting, 0d));
        source.sounds().clear();
        GroundDodge.execute(source.player(), movement, casting, ORIGIN.asVec(), 7, successes::incrementAndGet);
        assertSound(source, SoundEvent.BLOCK_NOTE_BLOCK_BASS, .4f, .7f);
        assertTrue(nearby.sounds().isEmpty());
        assertEquals(before, source.player().getVelocity());
        assertEquals(100d, casting.vitals().energy(), 0.0);
        assertEquals(0, successes.get());
    }

    private static void assertSound(Listener listener, SoundEvent event, float volume, float pitch) {
        assertEquals(listener.player().getUsername(), 1, listener.sounds().size());
        var packet = listener.sounds().getFirst();
        assertEquals(event, packet.soundEvent());
        assertEquals(Sound.Source.PLAYER, packet.source());
        assertEquals(ORIGIN.x(), packet.origin().x(), 0.0);
        assertEquals(ORIGIN.y(), packet.origin().y(), 0.0);
        assertEquals(ORIGIN.z(), packet.origin().z(), 0.0);
        assertEquals(volume, packet.volume(), 0.0f);
        assertEquals(pitch, packet.pitch(), 0.0f);
    }

    private InstanceContainer createWorld() throws Exception {
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        worlds.add(instance);
        for (int x = 0; x <= 1; x++) {
            for (int z = 0; z <= 1; z++) instance.loadChunk(x, z).get(5, TimeUnit.SECONDS);
        }
        instance.enableAutoChunkLoad(false);
        return instance;
    }

    private Listener join(InstanceContainer instance, String name, Pos position) throws Exception {
        var observed = new ArrayList<SoundEffectPacket>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound) observed.add(sound);
            }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), name));
        connection.setPlayer(player);
        players.add(player);
        player.setRespawnPoint(position);
        player.setInstance(instance, position).get(5, TimeUnit.SECONDS);
        return new Listener(player, observed);
    }

    private record Listener(Player player, List<SoundEffectPacket> sounds) {}
}
