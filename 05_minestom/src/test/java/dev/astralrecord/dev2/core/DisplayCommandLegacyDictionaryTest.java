package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class DisplayCommandLegacyDictionaryTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void recordHelpUsesMissingKeyFallbackWithoutReplacingLocalPrefix() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var root = directory.getRoot().toPath();
        var api = fixture.connect(root, """
                {"P_5940":"[手元の書式]"}
                """);
        var sessions = new PlayerSessions();
        var messages = new ArrayList<String>();
        var exceptions = new ArrayList<Throwable>();
        var errorManager = MinecraftServer.getExceptionManager();
        errorManager.setExceptionHandler(exceptions::add);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(fixture.playerId(), "RecordHelp")) {
            @Override public boolean isOnline() { return true; }
            @Override public void sendMessage(Component message) {
                messages.add(PlainTextComponentSerializer.plainText().serialize(message));
            }
        };
        try (var displays = DisplayCommands.register(root, null, api, sessions,
                new AdminCommandAccess(api, sessions, null),
                limit -> { throw new AssertionError("help must not use the ranking API"); })) {
            MinecraftServer.getCommandManager().execute(player, "serverrecord help");
            assertTrue(exceptions.toString(), exceptions.isEmpty());
            assertEquals(messages.toString(), 1, messages.size());
            assertTrue(messages.getFirst(), messages.getFirst().startsWith("[手元の書式] "));
            assertTrue(messages.getFirst(), messages.getFirst().contains("/serverrecord back"));
        } finally {
            errorManager.setExceptionHandler(null);
            sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
        }
    }
}
