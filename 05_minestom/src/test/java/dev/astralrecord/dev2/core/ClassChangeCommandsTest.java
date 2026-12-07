package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.user.UserAccess;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ClassChangeCommandsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void commandRequiresLiveAdminAndAnExactCurrentTargetBeforeSaving() throws Exception {
        check(false);
    }

    @Test public void lostAcknowledgementReloadsAfterExactlyOneCommittedWrite() throws Exception {
        check(true);
    }

    private void check(boolean lost) throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var root = temporary.getRoot().toPath();
        var api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        Files.copy(Path.of("config/lang/user-management-ja.json"), root.resolve("config/lang/user-management-ja.json"));
        var masters = StorageTransportFixture.masterDataWithItemsAndClasses(List.of(), List.of(JsonParser.parseString("""
                {"schemaVersion":1,"id":"hunter","name":"&aハンター","commandOnly":true,
                 "type":"CLASS","unlockLevel":99,"baseStats":[],"growthPerLevel":[]}
                """).getAsJsonObject()));
        var catalogue = masters.refresh();
        var sessions = new PlayerSessions();
        var inventory = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(fixture.playerId(), "ClassTester"));
        wire.setPlayer(player);
        player.setInstance(world, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        var session = sessions.begin(player);
        api.startCharacterRuntime();
        try {
            fixture.startClassSelectionFixture();
            session.character = api.loadCharacter(player.getUuid(), catalogue).state();
            session.joining = false;
            session.leaseAccount = session.character.accountId();
            var lease = fixture.join(api);
            session.leaseId = lease;
            session.inventoryDefinitions = catalogue;
            var reloads = new AtomicInteger();
            var selection = new ClassSelectionActions(sessions, api, inventory, p -> reloads.incrementAndGet(), p -> false);
            var access = new AdminCommandAccess(api, sessions, new UserAccess(root, api));
            ClassChangeCommands.register(sessions, api.messages().withPackagedJapaneseFallback(), access, selection);
            var commands = MinecraftServer.getCommandManager();

            commands.execute(player, "class change hunter");
            drain(sessions, session);
            assertEquals(0, fixture.commitCount());
            fixture.setAdministrator(true);

            commands.execute(player, "class change hunter ClassTest");
            commands.execute(commands.getConsoleSender(), "class change hunter");
            drain(sessions, session);
            assertEquals(0, fixture.commitCount());

            commands.execute(player, "class change hunter ClassTester");
            session.characterGeneration++;
            drain(sessions, session);
            assertEquals(0, fixture.commitCount());

            commands.execute(player, "class change hunter ClassTester");
            sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            fixture.setAdministrator(false);
            drain(sessions, session);
            assertEquals(0, fixture.commitCount());
            fixture.setAdministrator(true);

            session.leaseId = UUID.randomUUID();
            commands.execute(player, "class change hunter ClassTester");
            drain(sessions, session);
            assertEquals(0, fixture.commitCount());
            session.leaseId = lease;

            if (lost) fixture.loseNextAcknowledgementAndLookup();
            commands.execute(player, "class change ハンター classtester");
            drain(sessions, session);
            assertEquals(1, fixture.commitCount());
            assertEquals(1, reloads.get());
            assertFalse(session.economyBusy);
            var account = api.inventoryAccount(player.getUuid(), fixture.accountId());
            assertEquals("hunter", account.get("classId").getAsString());
            assertEquals(7, account.get("classLevel").getAsInt());
            assertEquals(555, account.get("classExperience").getAsLong());
            assertEquals(2, account.getAsJsonArray("classProgresses").size());
            assertEquals(4, account.get("progressVersion").getAsInt());

            commands.execute(player, "class change hunter");
            drain(sessions, session);
            assertEquals(1, fixture.commitCount());
            assertEquals(1, reloads.get());
        } finally {
            sessions.shutdown(p -> CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static void drain(PlayerSessions sessions, PlayerSessions.Session session) throws Exception {
        for (int i = 0; i < 3; i++) {
            sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();
        }
    }
}
