package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.user.UserAccess;
import dev.astralrecord.dev2.infrastructure.api.DiagnosticEffectApiFixture;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.BossBarPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class OperationalCommandsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void operationsUseCurrentPermissionsAndPreserveConsoleControls() throws Exception {
        MinecraftServer.init();
        Path root = temporary.getRoot().toPath();
        UUID userId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        var permissions = new ConcurrentHashMap<>(Map.of(userId, 0, targetId, 0));
        var api = DiagnosticEffectApiFixture.connect(root, permissions);
        var sessions = new PlayerSessions();
        var access = new AdminCommandAccess(api, sessions, new UserAccess(root, api));
        var healthChecks = new AtomicInteger();
        var revision = UUID.randomUUID();
        var masters = new MasterData(path -> {
            if (path.equals("master-data/health")) {
                healthChecks.incrementAndGet();
                return JsonParser.parseString("""
                        {"lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05","lastSeedRunId":"%s"}
                        """.formatted(revision));
            }
            if (path.contains("/details?")) {
                return JsonParser.parseString("{\"generation\":\"fixture\",\"total\":0,\"items\":[]}");
            }
            if (path.equals("master-data/runtime-filebase")) {
                return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
            }
            if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
            throw new AssertionError(path);
        });
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        List<BossBarPacket.Action> targetBars = new ArrayList<>();
        Player user = join(sessions, instance, userId, "Tester", new ArrayList<>());
        Player target = join(sessions, instance, targetId, "Target", targetBars);
        try (var worker = Executors.newSingleThreadScheduledExecutor();
                var operations = new OperationalCommands(masters, worker, () -> "published")) {
            operations.register(access, api.messages());
            var manager = MinecraftServer.getCommandManager();
            assertSame(manager.getCommand("adminmessage"), manager.getCommand("adminmsg"));
            assertFalse(manager.createDeclareCommandsPacket(user).nodes().stream()
                    .anyMatch(node -> "flyspeed".equals(node.name())));

            execute(sessions, user, "flyspeed 200");
            execute(sessions, user, "adminmsg 30 Ignored");
            execute(sessions, user, "masterdata reload");
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertEquals(0.05f, user.getFlyingSpeed(), 0);
            assertEquals(0, healthChecks.get());
            assertTrue(targetBars.isEmpty());

            permissions.put(userId, 99);
            execute(sessions, user, "flyspeed 200");
            execute(sessions, user, "flyspeed 300 target");
            execute(sessions, user, "adminmsg 30 &eTest  notice");
            execute(sessions, user, "masterdata reload");
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertEquals(0.10f, user.getFlyingSpeed(), 0);
            assertEquals(0.15f, target.getFlyingSpeed(), 0);
            assertEquals(2, healthChecks.get());
            assertEquals(revision.toString(), masters.snapshot().revision());
            assertEquals(1, targetBars.size());
            assertEquals("Test  notice", PlainTextComponentSerializer.plainText().serialize(
                    ((BossBarPacket.AddAction) targetBars.getFirst()).title()));
            assertTrue(manager.createDeclareCommandsPacket(user).nodes().stream()
                    .anyMatch(node -> "flyspeed".equals(node.name())));

            permissions.put(userId, 0);
            execute(sessions, user, "flyspeed 400");
            execute(sessions, user, "adminmessage clear");
            assertEquals(0.10f, user.getFlyingSpeed(), 0);
            assertEquals(1, targetBars.size());

            manager.execute(manager.getConsoleSender(), "flyspeed 800");
            manager.execute(manager.getConsoleSender(), "flyspeed 500 Target");
            manager.execute(manager.getConsoleSender(), "adminmessage clear");
            manager.execute(manager.getConsoleSender(), "masterdata reload");
            MinecraftServer.getSchedulerManager().processTick();
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertEquals(0.10f, user.getFlyingSpeed(), 0);
            assertEquals(0.25f, target.getFlyingSpeed(), 0);
            assertTrue(targetBars.getLast() instanceof BossBarPacket.RemoveAction);
            assertEquals(4, healthChecks.get());
        } finally {
            sessions.shutdown(player -> {
                sessions.remove(player);
                return CompletableFuture.completedFuture(null);
            });
            MinecraftServer.getConnectionManager().shutdown();
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }

    private static Player join(PlayerSessions sessions, InstanceContainer instance, UUID id, String name,
            List<BossBarPacket.Action> bossBars) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (SendablePacket.extractServerPacket(getServerState(), packet) instanceof BossBarPacket bar) {
                    bossBars.add(bar.action());
                }
            }

            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(id, name));
        connection.setPlayer(player);
        player.setPendingOptions(instance, false);
        player.setRespawnPoint(new Pos(8.5, 70, 8.5));
        MinecraftServer.getConnectionManager().transitionConfigToPlay(player);
        MinecraftServer.getConnectionManager().updateWaitingPlayers();
        sessions.begin(player).joining = false;
        return player;
    }

    private static void execute(PlayerSessions sessions, Player player, String command) throws Exception {
        MinecraftServer.getCommandManager().execute(player, command);
        sessions.finish(sessions.get(player), () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }
}
