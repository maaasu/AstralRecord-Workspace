package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.core.HealArrowImpactSprite.Variant;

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

public final class HealArrowImpactSpriteTest {
    @Test public void onlySuccessfulEditionSpecificDeliverySuppressesTheStandardImpact() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var java = new Viewer("JavaReady", false);
        var bedrock = new Viewer(".BedrockReady", false);
        var wrongJava = new Viewer("JavaNoPack", false);
        var wrongBedrock = new Viewer(".BedrockNoPack", false);
        var failing = new Viewer("JavaFailed", true);
        var viewers = List.of(java, bedrock, wrongJava, wrongBedrock, failing);
        var at = new Pos(8, 64, 8);
        try {
            for (var view : viewers) view.player.setInstance(world, at).join();
            viewers.forEach(view -> view.packets.clear());
            var sprite = new HealArrowImpactSprite(
                    p -> p == java.player || p == wrongBedrock.player || p == failing.player,
                    p -> p == bedrock.player || p == wrongJava.player);
            assertEquals(Set.of(java.player, bedrock.player), sprite.show(java.player, new Vec(8, 64, 8)));
            var javaSpawn = java.find(SpawnEntityPacket.class).getFirst();
            var beSpawn = bedrock.find(SpawnEntityPacket.class).getFirst();
            assertNotEquals(0x41535452534b4c31L, javaSpawn.uuid().getMostSignificantBits());
            assertEquals(0x41535452534b4c31L, beSpawn.uuid().getMostSignificantBits());
            assertEquals(134, beSpawn.uuid().getLeastSignificantBits() & 0x3ffL);
            var metadata = java.find(EntityMetaDataPacket.class).stream()
                    .filter(p -> p.entityId() == javaSpawn.entityId()).findFirst().orElseThrow();
            String text = String.valueOf(metadata.entries().get(MetadataDef.TextDisplay.TEXT.index()).value());
            assertTrue(text.contains("skill_effect"));
            assertTrue(text.contains("\ue724"));
            assertTrue(bedrock.find(EntityMetaDataPacket.class).isEmpty());
            assertTrue(wrongJava.find(SpawnEntityPacket.class).isEmpty());
            assertTrue(wrongBedrock.find(SpawnEntityPacket.class).isEmpty());
            assertTrue(failing.find(DestroyEntitiesPacket.class).stream()
                    .anyMatch(p -> p.entityIds().contains(javaSpawn.entityId())));
            assertSame(Variant.NORMAL, Variant.fromImplementationId("hunter_heal_arrow"));
            assertSame(Variant.ALPHA, Variant.fromImplementationId("archer_heal_arrow_alpha"));
            assertNull(Variant.fromImplementationId("archer_heal_arrow_alpha_extra"));
            assertEquals(Set.of(), sprite.show(java.player, new Vec(8, 64, 8), null));
            assertEquals(Set.of(java.player, bedrock.player),
                    sprite.show(java.player, new Vec(8, 64, 8), Variant.ALPHA));
            var javaAlpha = java.find(SpawnEntityPacket.class).getLast();
            var bedrockAlpha = bedrock.find(SpawnEntityPacket.class).getLast();
            assertNotEquals(javaSpawn.entityId(), javaAlpha.entityId());
            assertNotEquals(0x41535452534b4c31L, javaAlpha.uuid().getMostSignificantBits());
            assertEquals(0x41535452534b4c31L, bedrockAlpha.uuid().getMostSignificantBits());
            assertEquals(42, bedrockAlpha.uuid().getLeastSignificantBits() & 0x3ffL);
            assertTrue(font(java, javaAlpha.entityId()).contains("\ue4fc"));
            assertTrue(bedrock.find(EntityMetaDataPacket.class).isEmpty());
            assertTrue(wrongJava.find(SpawnEntityPacket.class).isEmpty());
            assertTrue(wrongBedrock.find(SpawnEntityPacket.class).isEmpty());
            assertTrue(failing.find(DestroyEntitiesPacket.class).stream()
                    .anyMatch(p -> p.entityIds().contains(javaAlpha.entityId())));
            sprite.tick();
            assertTrue(font(java, javaSpawn.entityId()).contains("\ue725"));
            assertTrue(font(java, javaAlpha.entityId()).contains("\ue4fd"));
            for (int i = 1; i < 6; i++) sprite.tick();
            assertTrue(java.find(DestroyEntitiesPacket.class).stream()
                    .anyMatch(p -> p.entityIds().contains(javaAlpha.entityId())));
            assertTrue(bedrock.find(DestroyEntitiesPacket.class).stream()
                    .anyMatch(p -> p.entityIds().contains(bedrockAlpha.entityId())));
            assertTrue(java.find(DestroyEntitiesPacket.class).stream()
                    .anyMatch(p -> p.entityIds().contains(javaSpawn.entityId())));
            assertTrue(bedrock.find(DestroyEntitiesPacket.class).stream()
                    .anyMatch(p -> p.entityIds().contains(beSpawn.entityId())));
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
