package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class ChallengeVictoryDisplaysTest {
    @Test public void sendsPrivateMarkedTextDisplayAndDestroysItOnlyForItsRun() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var arena = manager.createInstanceContainer();
        var elsewhere = manager.createInstanceContainer();
        var packets = new ArrayList<SendablePacket>();
        var otherPackets = new ArrayList<SendablePacket>();
        var participant = player(".ResultViewer", packets);
        var outsider = player(".OutsideArena", otherPackets);
        var at = new Pos(3, 65, 3);
        participant.setInstance(arena, at).join();
        outsider.setInstance(elsewhere, at).join();
        packets.clear();
        otherPackets.clear();
        var displays = new ChallengeVictoryDisplays();
        var run = UUID.randomUUID();
        try {
            displays.show(run, arena, at, participant, 15, () -> true, seconds -> Component.text("帰還まで " + seconds + "秒"));
            displays.show(run, arena, at, outsider, 15, () -> true, seconds -> Component.text("届かない"));
            var packet = packets.stream().filter(SpawnEntityPacket.class::isInstance)
                    .map(SpawnEntityPacket.class::cast).findFirst().orElseThrow();
            assertTrue(otherPackets.isEmpty());
            assertEquals(EntityType.TEXT_DISPLAY, packet.type());
            assertEquals(0xa57ac2e570000002L, packet.uuid().getMostSignificantBits());
            long layout = packet.uuid().getLeastSignificantBits() >>> 32;
            assertEquals(packet.entityId(), (int) packet.uuid().getLeastSignificantBits());
            assertEquals(6L, layout & 0xf);
            assertEquals(300L, (layout >>> 5) & 0xffff);
            assertEquals(0L, layout >>> 21);
            packets.clear();
            displays.tick(UUID.randomUUID(), 14);
            assertTrue(packets.isEmpty());
            displays.tick(run, 14);
            var update = packets.stream().filter(EntityMetaDataPacket.class::isInstance)
                    .map(EntityMetaDataPacket.class::cast).findFirst().orElseThrow();
            assertEquals(packet.entityId(), update.entityId());
            assertTrue(update.entries().values().stream().anyMatch(meta ->
                    Component.text("帰還まで 14秒").equals(meta.value())));
            assertFalse(packets.stream().anyMatch(SpawnEntityPacket.class::isInstance));
            packets.clear();
            var initial = new AtomicInteger();
            assertFalse(displays.replacePages(UUID.randomUUID(), participant, 12, ignored -> seconds -> Component.text("誤った会場")));
            assertTrue(displays.replacePages(run, participant, 12, seconds -> {
                initial.set(seconds);
                return remaining -> Component.text("受領表示 " + remaining);
            }));
            assertEquals(15, initial.get());
            assertTrue(packets.stream().filter(EntityMetaDataPacket.class::isInstance).map(EntityMetaDataPacket.class::cast)
                    .anyMatch(p -> p.entityId() == packet.entityId() && p.entries().values().stream()
                            .anyMatch(meta -> Component.text("受領表示 12").equals(meta.value()))));
            assertFalse(packets.stream().anyMatch(SpawnEntityPacket.class::isInstance));
            displays.clearRun(UUID.randomUUID());
            assertFalse(packets.stream().anyMatch(DestroyEntitiesPacket.class::isInstance));
            displays.clearRun(run);
            assertTrue(packets.stream().anyMatch(DestroyEntitiesPacket.class::isInstance));
            assertTrue(otherPackets.isEmpty());
        } finally {
            participant.remove();
            outsider.remove();
            manager.unregisterInstance(arena);
            manager.unregisterInstance(elsewhere);
        }
    }

    @Test public void sendsOnlyEachPersonsTextEvenWhenBothObserveTheSameArena() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var arena = manager.createInstanceContainer();
        var firstPackets = new ArrayList<SendablePacket>();
        var secondPackets = new ArrayList<SendablePacket>();
        var first = player(".FirstResult", firstPackets);
        var second = player(".SecondResult", secondPackets);
        var at = new Pos(3, 65, 3);
        first.setInstance(arena, at).join();
        second.setInstance(arena, at.add(1, 0, 0)).join();
        firstPackets.clear();
        secondPackets.clear();
        var displays = new ChallengeVictoryDisplays();
        var run = UUID.randomUUID();
        try {
            var one = Component.text("一人目だけ");
            var two = Component.text("二人目だけ");
            var sameAccount = new java.util.concurrent.atomic.AtomicBoolean(true);
            displays.show(run, arena, at, first, 30, sameAccount::get, seconds -> one);
            displays.show(run, arena, at, second, 30, () -> true, seconds -> two);
            var firstId = resultEntity(firstPackets, one, two);
            var secondId = resultEntity(secondPackets, two, one);
            assertNotEquals(firstId, secondId);
            sameAccount.set(false);
            displays.tick(run, 29);
            assertTrue(firstPackets.stream().filter(DestroyEntitiesPacket.class::isInstance)
                    .map(DestroyEntitiesPacket.class::cast).anyMatch(packet -> packet.entityIds().contains(firstId)));
            assertFalse(secondPackets.stream().anyMatch(DestroyEntitiesPacket.class::isInstance));
            displays.clearRun(run);
            assertTrue(secondPackets.stream().filter(DestroyEntitiesPacket.class::isInstance)
                    .map(DestroyEntitiesPacket.class::cast).anyMatch(packet -> packet.entityIds().contains(secondId)));
        } finally {
            first.remove();
            second.remove();
            manager.unregisterInstance(arena);
        }
    }

    private static int resultEntity(List<SendablePacket> packets, Component own, Component other) {
        var packet = packets.stream().filter(SpawnEntityPacket.class::isInstance).map(SpawnEntityPacket.class::cast)
                .filter(spawn -> spawn.uuid().getMostSignificantBits() == 0xa57ac2e570000002L).findFirst().orElseThrow();
        var body = packets.stream().filter(EntityMetaDataPacket.class::isInstance).map(EntityMetaDataPacket.class::cast)
                .filter(meta -> meta.entityId() == packet.entityId()).findFirst().orElseThrow();
        assertTrue(body.entries().values().stream().anyMatch(meta -> own.equals(meta.value())));
        assertFalse(body.entries().values().stream().anyMatch(meta -> other.equals(meta.value())));
        return packet.entityId();
    }

    @Test public void javaViewerReceivesPlainPrivateResultAtTheSamePositionWithoutGeyserMarker() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var arena = manager.createInstanceContainer();
        var own = new ArrayList<SendablePacket>();
        var others = new ArrayList<SendablePacket>();
        var viewer = player("JavaResult", own);
        var bystander = player("JavaOther", others);
        var at = new Pos(3, 65, 3);
        viewer.setInstance(arena, at).join();
        bystander.setInstance(arena, at.add(1, 0, 0)).join();
        own.clear();
        others.clear();
        var displays = new ChallengeVictoryDisplays();
        var run = UUID.randomUUID();
        var title = Component.text("本人だけのリザルト");
        try {
            displays.show(run, arena, at, viewer, 30, () -> true, seconds -> title);
            var packet = own.stream().filter(SpawnEntityPacket.class::isInstance).map(SpawnEntityPacket.class::cast)
                    .findFirst().orElseThrow();
            assertEquals(EntityType.TEXT_DISPLAY, packet.type());
            assertNotEquals(0xa57ac2e570000002L, packet.uuid().getMostSignificantBits());
            assertNotEquals(0xa57ac2e570000001L, packet.uuid().getMostSignificantBits());
            assertEquals(at.add(0, 2.4, 0), packet.position());
            assertTrue(own.stream().filter(EntityMetaDataPacket.class::isInstance).map(EntityMetaDataPacket.class::cast)
                    .anyMatch(meta -> meta.entityId() == packet.entityId() &&
                            meta.entries().values().stream().anyMatch(value -> title.equals(value.value()))));
            assertTrue(others.isEmpty());
            displays.clearRun(run);
            assertTrue(own.stream().anyMatch(DestroyEntitiesPacket.class::isInstance));
            assertTrue(others.isEmpty());
        } finally {
            viewer.remove();
            bystander.remove();
            manager.unregisterInstance(arena);
        }
    }

    private static Player player(String name, List<SendablePacket> packets) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        return new Player(connection, new GameProfile(UUID.randomUUID(), name));
    }
}
