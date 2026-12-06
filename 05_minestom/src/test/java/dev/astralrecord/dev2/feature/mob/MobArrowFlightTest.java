package dev.astralrecord.dev2.feature.mob;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public class MobArrowFlightTest {
    @Test public void wallStopsTheArrowAndUsesPaperImpactParticles() throws Exception {
        exercise(true, false);
    }

    @Test public void exposedTargetIsHitOnceWithMatchingTrailAndImpact() throws Exception {
        exercise(false, false);
    }

    @Test public void hexBoltHasItsOwnFlightCueAndStopsAtTheFirstObstruction() throws Exception {
        exercise(true, true);
        exercise(false, true);
    }

    @Test public void emberTurnsGraduallyAfterTheTargetMovesButZeroSteeringStaysStraight() throws Exception {
        assertTrue(ember(.12, false, false, false) > .25);
        assertEquals(0, ember(0, false, false, false), .001);
    }

    @Test public void emberUsesTheSameWallCollisionAndCancelsWhenItsTargetLeaves() throws Exception {
        assertTrue(ember(.12, true, false, false) >= 0);
        assertEquals(0, ember(.12, false, true, false), .001);
        assertEquals(0, ember(.12, false, false, true), .001);
    }

    private static double ember(double steering, boolean wall, boolean leaves, boolean dies) throws Exception {
        MinecraftServer.init();
        var spawn = new Pos(5.5, 70, 7.5);
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(spawn).join();
        instance.loadChunk(spawn.add(16, 0, 0)).join();
        var mob = FieldMobFixture.spawn(instance, spawn);
        var packets = new ArrayList<SendablePacket>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "EmberFixture"));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(instance, spawn.add(6, 0, 0)).join();
        var origin = spawn.add(0, 1.35, 0);
        if (wall) for (int z = 5; z <= 13; z++) instance.setBlock(8, 71, z, Block.STONE);
        var hits = new AtomicInteger();
        try {
            var master = new MobEmberSkill(16, 48, 12, .75, .85, .25, steering, 20, 18, 60, 24);
            MobArrowFlight.launchEmber(mob, instance, origin, new Vec(1, 0, 0), player, master,
                    target -> target == player, target -> hits.incrementAndGet());
            instance.scheduler().processTick();
            player.teleport(player.getPosition().add(0, 0, 3)).join();
            if (leaves) player.remove();
            if (dies) mob.remove();
            for (int i = 0; i < 20; i++) {
                instance.scheduler().processTick();
                if (!leaves) player.scheduler().processTick();
            }
            var flames = packets.stream().filter(ParticlePacket.class::isInstance).map(ParticlePacket.class::cast)
                    .filter(p -> p.particle().equals(Particle.FLAME)).toList();
            assertEquals(1, packets.stream().filter(p -> p instanceof SoundEffectPacket sound
                    && sound.soundEvent().equals(SoundEvent.ENTITY_WITCH_THROW)).count());
            assertFalse(flames.isEmpty());
            assertEquals(2, flames.getFirst().particleCount());
            if (wall) {
                assertEquals(8d, flames.getLast().x(), .02);
                assertEquals(0, hits.get());
            } else if (leaves || dies) {
                assertEquals(1, flames.size());
                assertEquals(0, hits.get());
            }
            return flames.stream().limit(7).mapToDouble(p -> Math.abs(p.z() - origin.z())).max().orElseThrow();
        } finally {
            if (!player.isRemoved()) player.remove();
            if (!mob.isRemoved()) mob.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }

    private static void exercise(boolean wall, boolean hex) throws Exception {
        MinecraftServer.init();
        var spawn = new Pos(6.5, 70, 8.5);
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(spawn).join();
        var mob = FieldMobFixture.spawn(instance, spawn);
        var packets = new ArrayList<SendablePacket>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "ArrowFixture"));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(instance, spawn.add(5, 0, 0)).join();
        if (wall) instance.setBlock(9, 71, 8, Block.STONE);
        packets.clear();
        var hits = new AtomicInteger();
        if (hex) MobArrowFlight.launchHex(mob, instance, spawn.add(0, 1.35, 0), new Vec(1, 0, 0),
                () -> true, target -> target == player, target -> hits.incrementAndGet());
        else MobArrowFlight.launch(mob, instance, spawn.add(0, 1.35, 0), new Vec(1, 0, 0),
                new MobBowSkill(14, 48, 16, 1, 1.25, .2), target -> target == player,
                target -> hits.incrementAndGet());
        try {
            for (int i = 0; i < 18; i++) {
                instance.scheduler().processTick();
                player.scheduler().processTick();
            }
            assertEquals(wall ? 0 : 1, hits.get());
            assertEquals(1, packets.stream().filter(p -> p instanceof SoundEffectPacket sound
                    && sound.soundEvent().equals(hex ? SoundEvent.ENTITY_WITCH_THROW : SoundEvent.ENTITY_ARROW_SHOOT)).count());
            List<ParticlePacket> particles = packets.stream().filter(ParticlePacket.class::isInstance)
                    .map(ParticlePacket.class::cast).toList();
            assertTrue(particles.size() >= 2);
            var flight = particles.getFirst();
            var impact = particles.getLast();
            if (hex) {
                assertTrue(flight.particle() instanceof Particle.Dust);
                assertEquals(4, flight.particleCount());
                assertEquals(Particle.WITCH, impact.particle());
                assertEquals(12, impact.particleCount());
                assertEquals(1, packets.stream().filter(p -> p instanceof SoundEffectPacket sound
                        && sound.soundEvent().equals(SoundEvent.BLOCK_AMETHYST_BLOCK_BREAK)).count());
            } else {
                assertEquals(Particle.CRIT, flight.particle());
                assertEquals(1, flight.particleCount());
                assertEquals(.02f, flight.offsetX(), .00001f);
                assertEquals(.01f, flight.maxSpeedY(), .00001f);
                assertEquals(Particle.END_ROD, impact.particle());
                assertEquals(3, impact.particleCount());
                assertEquals(.08f, impact.offsetZ(), .00001f);
            }
            assertEquals(wall ? 9d : 11d, impact.x(), .08);
        } finally {
            player.remove();
            mob.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }
}
