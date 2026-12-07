package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.challenge.BedrockBossBody;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class BedrockBossBodyWireTest {
    @Test public void trackersSendTheLegacyUuidMarkerOnlyToBedrockAndPreserveTheRotation() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var java = new Viewer("java");
        var bedrock = new Viewer(".bedrock");
        var pos = new Pos(6.5, 70, 6.5, 135f, 20f);
        try {
            world.loadChunk(pos).join();
            java.player.setInstance(world, pos.add(0, 0, 3)).join();
            bedrock.player.setInstance(world, pos.add(0, 0, 3)).join();
            verify(world, pos, java, bedrock, "morgras", EntityType.ZOMBIE,
                    0x4153544D4F535331L, 0x4153544D4F534D31L);
            verify(world, pos, java, bedrock, "midgard_savanna_sunbird", EntityType.PARROT,
                    0x41535453554e4231L, 0x41535453554e4d31L);
            verify(world, pos, java, bedrock, "selenea_eclipse_witch", EntityType.WITCH,
                    0x41535453454c4231L, 0x41535453454c4d31L);
            verify(world, pos, java, bedrock, "orrery_heart_nyxeron", EntityType.IRON_GOLEM,
                    0x4153544e59584231L, 0x4153544e59584d31L);
        } finally {
            java.player.remove();
            bedrock.player.remove();
            manager.unregisterInstance(world);
        }
    }

    @Test public void retrackingBetweenSyncsResendsTheCurrentBodyYawOnlyToThatViewer() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var bedrock = new Viewer(".retracking");
        var other = new Viewer(".observer");
        var source = new Entity(EntityType.ZOMBIE);
        var runtime = BedrockBossBody.attach("morgras", source);
        var pos = new Pos(6.5, 70, 6.5, -.1f, 50);
        long motion = 0x4153544D4F534D31L;
        try {
            assertNotNull(runtime);
            world.loadChunk(pos).join();
            bedrock.player.setInstance(world, pos.add(0, 0, 3)).join();
            other.player.setInstance(world, pos.add(1, 0, 3)).join();
            source.setInstance(world, pos).join();
            runtime.sync(source, 2, true);
            runtime.sync(source, 2, true);
            assertEquals(3600L, bedrock.motion(motion).getLast().uuid().getLeastSignificantBits() >>> 41);

            source.teleport(pos.withView(.1f, -50f)).join();
            runtime.sync(source, 2, true);
            var previousYaw = bedrock.motion(motion).getLast().uuid().getLeastSignificantBits();
            assertEquals(2L, previousYaw >>> 41);
            int tracked = bedrock.motion(motion).size();
            int unchanged = other.motion(motion).size();

            // The same viewer can lose/re-acquire the native carrier between two boss AI ticks.
            source.updateOldViewer(bedrock.player);
            source.updateNewViewer(bedrock.player);
            runtime.sync(source, 2, true);
            runtime.sync(source, 2, true);
            runtime.sync(source, 2, true);
            var replayed = bedrock.motion(motion);
            assertEquals(tracked + 2, replayed.size());
            assertEquals(previousYaw, replayed.getLast().uuid().getLeastSignificantBits());
            assertEquals(unchanged, other.motion(motion).size());
        } finally {
            if (runtime != null) runtime.close();
            source.remove();
            bedrock.player.remove();
            other.player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static void verify(net.minestom.server.instance.Instance world, Pos pos, Viewer java, Viewer bedrock,
                               String master, EntityType carrier, long body, long motion) {
        var source = new Entity(carrier);
        var normal = new Entity(carrier);
        var wrongCarrier = new Entity(EntityType.COW);
        var runtime = BedrockBossBody.attach(master, source);
        assertNotNull(runtime);
        try {
            assertNull(BedrockBossBody.attach("unrelated", normal));
            assertNull(BedrockBossBody.attach(master, wrongCarrier));
            source.setInstance(world, pos).join();
            normal.setInstance(world, pos).join();
            var a = java.spawn(source);
            var b = bedrock.spawn(source);
            assertEquals(source.getUuid(), a.uuid());
            assertEquals(body, b.uuid().getMostSignificantBits());
            assertEquals(a.uuid().getLeastSignificantBits(), b.uuid().getLeastSignificantBits());
            assertEquals(a.position(), b.position());
            assertEquals(a.headRot(), b.headRot(), 0f);
            assertEquals(a.velocity(), b.velocity());
            assertEquals(normal.getUuid(), bedrock.spawn(normal).uuid());
            for (int tick = 0; tick < 3; tick++) runtime.syncYaw(source);
            var frames = bedrock.motion(motion);
            assertEquals(2, frames.size());
            assertEquals(0, java.motion(motion).size());
            assertEquals(Integer.toUnsignedLong(source.getEntityId()), frames.getFirst().uuid().getLeastSignificantBits() & 0xffffffffL);
            assertEquals(1351, frames.getFirst().uuid().getLeastSignificantBits() >>> 41);
            source.teleport(pos.withView(-90, 8)).join();
            runtime.syncYaw(source);
            assertEquals(2701, bedrock.motion(motion).getLast().uuid().getLeastSignificantBits() >>> 41);
            if (master.equals("midgard_savanna_sunbird")) {
                long count = bedrock.motion(motion).size();
                runtime.sync(source, 2, true);
                runtime.sync(source, 2, true);
                assertEquals(count + 1, bedrock.motion(motion).size());
                long cast = bedrock.motion(motion).getLast().uuid().getLeastSignificantBits();
                assertEquals(2L, (cast >>> 32) & 0xffL);
                assertEquals(1L, (cast >>> 40) & 1L);
                assertEquals(2701, cast >>> 41);
                runtime.sync(source, 3, false);
                long strike = bedrock.motion(motion).getLast().uuid().getLeastSignificantBits();
                assertEquals(3L, (strike >>> 32) & 0xffL);
                assertEquals(0L, (strike >>> 40) & 1L);
                assertEquals(2701, strike >>> 41);
                assertEquals(0, java.motion(motion).size());
            }
            runtime.close();
            assertSame(a, BedrockBossBody.project(bedrock.player, a));
        } finally {
            runtime.close();
            source.remove();
            normal.remove();
        }
    }

    private static final class Viewer extends PlayerConnection {
        private final HudPlayer player;
        private final List<SpawnEntityPacket> packets = new ArrayList<>();

        Viewer(String name) {
            player = new HudPlayer(this, new GameProfile(UUID.randomUUID(), name));
            setPlayer(player);
            setClientState(ConnectionState.PLAY);
            setServerState(ConnectionState.PLAY);
        }

        SpawnEntityPacket spawn(Entity entity) {
            return packets.stream().filter(p -> p.entityId() == entity.getEntityId()).findFirst().orElseThrow();
        }

        List<SpawnEntityPacket> motion(long marker) {
            return packets.stream().filter(p -> p.uuid().getMostSignificantBits() == marker).toList();
        }

        @Override public void sendPacket(SendablePacket packet) {
            if (SendablePacket.extractServerPacket(ConnectionState.PLAY, packet) instanceof SpawnEntityPacket spawn)
                packets.add(spawn);
        }

        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
    }
}
