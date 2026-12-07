package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.core.SkillImpactSprite.Variant;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class BlastArrowImpactSpriteTest {
    @Test public void blastArrowUsesOnlyItsVerifiedEditionSpecificFrame() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var java = new Viewer("JavaReady", false);
        var bedrock = new Viewer(".BedrockReady", false);
        var missing = new Viewer(".WithoutPack", false);
        var failed = new Viewer("FailedSend", true);
        var viewers = List.of(java, bedrock, missing, failed);
        var at = new Pos(8, 64, 8);
        try {
            for (var viewer : viewers) viewer.player.setInstance(world, at).join();
            viewers.forEach(viewer -> viewer.packets.clear());
            var sprite = new SkillImpactSprite(p -> p == java.player || p == failed.player,
                    p -> p == bedrock.player);
            var blast = Variant.fromImplementationId("adventurer_blast_arrow");
            assertSame(Variant.BLAST_ARROW, blast);
            assertEquals(Set.of(java.player, bedrock.player), sprite.show(java.player, new Vec(8, 64, 8), blast));
            var j = java.find(SpawnEntityPacket.class).getFirst();
            var b = bedrock.find(SpawnEntityPacket.class).getFirst();
            assertNotEquals(0x41535452534b4c31L, j.uuid().getMostSignificantBits());
            assertEquals(0x41535452534b4c31L, b.uuid().getMostSignificantBits());
            assertEquals(14, b.uuid().getLeastSignificantBits() & 0x3ffL);
            assertTrue(font(java, j.entityId()).contains("\ue454"));
            assertTrue(bedrock.find(EntityMetaDataPacket.class).isEmpty());
            assertTrue(missing.find(SpawnEntityPacket.class).isEmpty());
            assertTrue(failed.find(DestroyEntitiesPacket.class).stream().anyMatch(p -> p.entityIds().contains(j.entityId())));
            for (int i = 0; i < 6; i++) sprite.tick();
            assertTrue(java.find(DestroyEntitiesPacket.class).stream().anyMatch(p -> p.entityIds().contains(j.entityId())));
            assertTrue(bedrock.find(DestroyEntitiesPacket.class).stream().anyMatch(p -> p.entityIds().contains(b.entityId())));
        } finally {
            viewers.forEach(view -> view.player.remove());
            manager.unregisterInstance(world);
        }
    }

    private static String font(Viewer viewer, int entityId) {
        return String.valueOf(viewer.find(EntityMetaDataPacket.class).stream()
                .filter(p -> p.entityId() == entityId).toList().getLast()
                .entries().get(MetadataDef.TextDisplay.TEXT.index()).value());
    }

    private static final class Viewer extends PlayerConnection {
        final List<SendablePacket> packets = new ArrayList<>();
        final Player player;
        final boolean failImpact;

        Viewer(String name, boolean failImpact) {
            this.failImpact = failImpact;
            player = new Player(this, new GameProfile(UUID.randomUUID(), name));
            setPlayer(player);
            setClientState(ConnectionState.PLAY);
            setServerState(ConnectionState.PLAY);
        }

        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        @Override public void sendPacket(SendablePacket p) {
            if (failImpact && p instanceof SpawnEntityPacket spawn
                    && spawn.type() == net.minestom.server.entity.EntityType.TEXT_DISPLAY)
                throw new IllegalStateException("表示送信失敗");
            packets.add(p);
        }

        <T> List<T> find(Class<T> type) {
            return packets.stream().map(p -> SendablePacket.extractServerPacket(ConnectionState.PLAY, p))
                    .filter(type::isInstance).map(type::cast).toList();
        }
    }
}
