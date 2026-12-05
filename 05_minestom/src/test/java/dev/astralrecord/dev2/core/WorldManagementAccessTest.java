package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class WorldManagementAccessTest {
    @Test
    public void rechecksPermissionEachTimeBeforeExecutingThePlayerCommand() throws Exception {
        MinecraftServer.init();
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var refreshes = new AtomicInteger();
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "manager")) {
            @Override public void refreshCommands() { refreshes.incrementAndGet(); }
        };
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(instance, new Pos(0, 65, 0)).join();
        refreshes.set(0);
        var sessions = new PlayerSessions();
        var session = sessions.begin(player);
        session.joining = false;
        session.character = new CharacterState(player.getUuid(), UUID.randomUUID(), "manager", 0, 0, 1, 0,
                "adventurer", "adventurer", 1, 0, 0, 0, 0f, 0f, false, Map.of(), List.of(),
                Map.of(), List.of(), List.of(), new CharacterHealth(20d, Map.of()));
        try {
            var allowed = new AtomicBoolean(true);
            var requests = new AtomicInteger();
            new WorldManagementAccess(sessions, user -> {
                assertEquals(player.getUuid(), user);
                requests.incrementAndGet();
                return allowed.get();
            }, MessageCatalog.load(Path.of("."), "mob")).registerCommands();
            var executions = new AtomicInteger();
            var command = new Command("mob");
            command.addSyntax((sender, arguments) -> executions.incrementAndGet(),
                    ArgumentType.Literal("delete"), ArgumentType.Word("id"));
            var manager = MinecraftServer.getCommandManager();
            manager.register(command);

            manager.execute(player, "mob delete fixture");
            await(() -> executions.get() == 1);
            assertEquals(1, requests.get());

            allowed.set(false);
            manager.execute(player, "mob delete fixture");
            await(() -> refreshes.get() == 2);
            assertEquals(2, requests.get());
            assertEquals(1, executions.get());
        } finally {
            sessions.remove(player);
            sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            MinecraftServer.getSchedulerManager().processTick();
            Thread.sleep(1L);
        }
        assertTrue(condition.getAsBoolean());
    }
}
