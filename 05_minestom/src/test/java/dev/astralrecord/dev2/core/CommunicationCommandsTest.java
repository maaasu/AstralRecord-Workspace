package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.infrastructure.api.WebLoginTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SystemChatPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public final class CommunicationCommandsTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void paperAliasesReachOnlyTheSameServerSenderAndRecipient() throws Exception {
        var process = MinecraftServer.updateProcess();
        try {
            var sessions = new PlayerSessions();
            var api = new StorageTransportFixture().connect(folder.newFolder().toPath());
            CommunicationCommands.register(sessions, api);
            var manager = MinecraftServer.getCommandManager();
            var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
            instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            instance.enableAutoChunkLoad(false);
            var from = new ArrayList<String>();
            var to = new ArrayList<String>();
            var other = new ArrayList<String>();
            var sender = join(sessions, instance, "Sender", from);
            join(sessions, instance, "Target", to);
            join(sessions, instance, "Other", other);
            for (String alias : List.of("msg", "tell", "w", "whisper", "message")) {
                assertSame(manager.getCommand("message"), manager.getCommand(alias));
                from.clear();
                to.clear();
                other.clear();
                var body = "fixture " + alias + " &a";
                manager.execute(sender, alias + " Target " + body);
                assertEquals(1, from.stream().filter(line -> line.contains(body)).count());
                assertEquals(1, to.stream().filter(line -> line.contains(body)).count());
                assertTrue(other.stream().noneMatch(line -> line.contains(body)));
            }
        } finally {
            process.stop();
        }
    }

    @Test public void repeatedWebLoginOnlyIssuesOneChallengeUntilTheFirstIsShown() throws Exception {
        var process = MinecraftServer.updateProcess();
        var fixture = new WebLoginTransportFixture();
        try {
            var sessions = new PlayerSessions();
            var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
            instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            instance.enableAutoChunkLoad(false);
            var ownLines = new ArrayList<String>();
            var otherLines = new ArrayList<String>();
            var requester = join(sessions, instance, "Fixture", ownLines);
            join(sessions, instance, "Observer", otherLines);
            var manager = MinecraftServer.getCommandManager();
            CommunicationCommands.register(sessions, fixture.connect(folder.newFolder().toPath(), requester.getUuid()));
            var session = sessions.get(requester);

            manager.execute(requester, "web login");
            assertTrue(fixture.requested.await(5, TimeUnit.SECONDS));
            manager.execute(requester, "web login");
            manager.execute(requester, "web login");
            fixture.release.countDown();
            sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            // API response exists, but the output has not been delivered on the game tick yet.
            manager.execute(requester, "web login");
            sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();

            assertEquals(1, fixture.requests.get());
            assertEquals(1, ownLines.stream().filter(line -> line.contains("FIXTURE-CODE-1")).count());
            assertFalse(otherLines.stream().anyMatch(line -> line.contains("FIXTURE-CODE")));

            manager.execute(requester, "web login");
            sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();
            assertEquals(2, fixture.requests.get());
            assertEquals(1, ownLines.stream().filter(line -> line.contains("FIXTURE-CODE-2")).count());
        } finally {
            fixture.release.countDown();
            process.stop();
        }
    }

    @Test public void lateWebLoginCodeIsNotDeliveredAfterTheSessionIsReplaced() throws Exception {
        var process = MinecraftServer.updateProcess();
        var fixture = new WebLoginTransportFixture();
        try {
            var sessions = new PlayerSessions();
            var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
            instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            instance.enableAutoChunkLoad(false);
            var lines = new ArrayList<String>();
            var requester = join(sessions, instance, "Fixture", lines);
            var manager = MinecraftServer.getCommandManager();
            CommunicationCommands.register(sessions, fixture.connect(folder.newFolder().toPath(), requester.getUuid()));
            var first = sessions.get(requester);

            manager.execute(requester, "web login");
            assertTrue(fixture.requested.await(5, TimeUnit.SECONDS));
            assertSame(first, sessions.remove(requester));
            var replacement = sessions.begin(requester);
            replacement.joining = false;
            manager.execute(requester, "web login");
            fixture.release.countDown();
            sessions.finish(first, () -> {}).get(5, TimeUnit.SECONDS);
            sessions.finish(replacement, () -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();
            assertEquals(1, fixture.requests.get());
            assertTrue(lines.stream().noneMatch(line -> line.contains("FIXTURE-CODE-")));

            manager.execute(requester, "web login");
            sessions.finish(replacement, () -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();
            assertEquals(2, fixture.requests.get());
            assertEquals(1, lines.stream().filter(line -> line.contains("FIXTURE-CODE-2")).count());
        } finally {
            fixture.release.countDown();
            process.stop();
        }
    }

    private static Player join(PlayerSessions sessions, InstanceContainer instance, String name, List<String> lines) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (SendablePacket.extractServerPacket(getServerState(), packet) instanceof SystemChatPacket chat)
                    lines.add(PlainTextComponentSerializer.plainText().serialize(chat.message()));
            }

            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), name));
        connection.setPlayer(player);
        player.setPendingOptions(instance, false);
        player.setRespawnPoint(new Pos(8.5, 70, 8.5));
        MinecraftServer.getConnectionManager().transitionConfigToPlay(player);
        MinecraftServer.getConnectionManager().updateWaitingPlayers();
        sessions.begin(player).joining = false;
        return player;
    }
}
