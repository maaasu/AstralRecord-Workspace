package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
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
