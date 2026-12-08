package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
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
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.particle.Particle;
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
        var particleOutside = join(world, "ParticleOutside", ORIGIN.add(65, 0, 0));
        var casting = new SkillCasting();
        casting.tick(source.player(), Map.of("MAX_ENERGY", 100d), null);
        var successes = new AtomicInteger();

        GroundDodge.execute(source.player(), new SkillFootwork(), casting, ORIGIN.asVec(), 5,
                successes::incrementAndGet);

        assertEquals(1, successes.get());
        assertEquals(85d, casting.vitals().energy(), 0.0);
        for (var listener : List.of(source, java, bedrock))
            assertSound(listener, SoundEvent.ENTITY_PLAYER_ATTACK_SWEEP, .8f, 1.6f);
        for (var listener : List.of(radialOutside, boundary, otherWorld, particleOutside))
            assertTrue(listener.player().getUsername(), listener.sounds().isEmpty());
        for (var listener : List.of(source, java, radialOutside, boundary))
            assertParticle(listener, Particle.CLOUD, 6);
        assertParticle(bedrock, Particle.DUST, 4);
        assertTrue(otherWorld.particles().isEmpty());
        assertTrue(particleOutside.particles().isEmpty());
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
        assertTrue(source.particles().isEmpty());
        assertTrue(nearby.particles().isEmpty());
    }

    @Test public void playerDensityIsAppliedBeforeTheBedrockCapAndDoesNotMuteSound() throws Exception {
        var source = join(world, "Source", ORIGIN);
        var low = join(world, ".Low", ORIGIN.add(1, 0, 0));
        var high = join(world, ".High", ORIGIN.add(2, 0, 0));
        var off = join(world, "Hidden", ORIGIN.add(3, 0, 0));
        setParticles(low.player(), "LOW");
        setParticles(high.player(), "VERY_HIGH");
        setParticles(off.player(), "OFF");
        var casting = new SkillCasting();
        casting.tick(source.player(), Map.of("MAX_ENERGY", 100d), null);

        GroundDodge.execute(source.player(), new SkillFootwork(), casting, ORIGIN.asVec(), 5, () -> {});

        assertParticle(low, Particle.DUST, 3);
        assertParticle(high, Particle.DUST, 4);
        assertTrue(off.particles().isEmpty());
        assertSound(off, SoundEvent.ENTITY_PLAYER_ATTACK_SWEEP, .8f, 1.6f);
    }

    @Test public void justDodgeSendsRecoveryCuesOnlyOnTheFirstNegatedHit() throws Exception {
        var source = join(world, "Source", ORIGIN);
        var bedrock = join(world, ".Bedrock", ORIGIN.add(1, 0, 0));
        var casting = new SkillCasting();
        casting.tick(source.player(), Map.of("MAX_ENERGY", 100d), null);
        var footwork = new SkillFootwork();
        assertTrue(footwork.spend(4, casting, 20));
        footwork.dodged(5, 8, 15);

        var first = footwork.evade(6, casting);
        assertEquals(SkillFootwork.Evade.FIRST, first);
        DodgeEffects.negated(source.player(), first == SkillFootwork.Evade.FIRST);
        assertEquals(95, casting.vitals().energy(), .001);
        assertEquals(List.of(SoundEvent.ITEM_SHIELD_BLOCK, SoundEvent.ENTITY_EXPERIENCE_ORB_PICKUP),
                source.sounds().stream().map(SoundEffectPacket::soundEvent).toList());
        assertEquals(List.of(Particle.CLOUD, Particle.END_ROD),
                source.particles().stream().map(ParticlePacket::particle).toList());
        assertEquals(List.of(4, 4), bedrock.particles().stream().map(ParticlePacket::particleCount).toList());
        assertEquals(ORIGIN.y() + 1d, source.particles().get(1).y(), .001);

        source.sounds().clear();
        source.particles().clear();
        var repeat = footwork.evade(12, casting);
        assertEquals(SkillFootwork.Evade.REPEAT, repeat);
        DodgeEffects.negated(source.player(), repeat == SkillFootwork.Evade.FIRST);
        assertEquals(95, casting.vitals().energy(), .001);
        assertSound(source, SoundEvent.ITEM_SHIELD_BLOCK, .85f, 1.35f);
        assertParticle(source, Particle.CLOUD, 6);
        assertEquals(SkillFootwork.Evade.NONE, footwork.evade(13, casting));
    }

    private static void setParticles(Player player, String density) throws Exception {
        var settings = new PlayerSettings(player.getUuid(), new JsonArray());
        settings.edit(Map.of(PlayerSettingKey.PARTICLE_DENSITY, density));
        player.setTag(PlayerSettings.TAG, settings);
    }

    private static void assertParticle(Listener listener, Particle particle, int count) {
        assertEquals(listener.player().getUsername(), 1, listener.particles().size());
        var packet = listener.particles().getFirst();
        assertEquals(particle.name(), packet.particle().name());
        assertEquals(count, packet.particleCount());
        assertEquals(ORIGIN.y() + .2, packet.y(), .001);
        assertEquals(.2, packet.offsetX(), .001);
        assertEquals(.05, packet.offsetY(), .001);
        assertEquals(.2, packet.offsetZ(), .001);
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
        instance.loadChunk(position.chunkX(), position.chunkZ()).get(5, TimeUnit.SECONDS);
        var observed = new ArrayList<SoundEffectPacket>();
        var particles = new ArrayList<ParticlePacket>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound) observed.add(sound);
                if (packet instanceof ParticlePacket particle) particles.add(particle);
            }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new HudPlayer(connection, new GameProfile(UUID.randomUUID(), name));
        connection.setPlayer(player);
        players.add(player);
        player.setRespawnPoint(position);
        player.setInstance(instance, position).get(5, TimeUnit.SECONDS);
        return new Listener(player, observed, particles);
    }

    private record Listener(Player player, List<SoundEffectPacket> sounds, List<ParticlePacket> particles) {}
}
