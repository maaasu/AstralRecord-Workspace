package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.user.UserAccess;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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

public class LevelCommandTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void commandRequiresCurrentAdministratorAndRefreshesOnlyOnceAfterSuccess() throws Exception {
        MinecraftServer.init();
        var root = temporary.getRoot().toPath();
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        Files.copy(Path.of("config/lang/user-management-ja.json"), root.resolve("config/lang/user-management-ja.json"));
        var masters = StorageTransportFixture.masterDataWithItemsAndClasses(List.of(), List.of());
        var definitions = masters.refresh();
        var sessions = new PlayerSessions();
        var inventory = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        var admin = new AdminCommandAccess(api, sessions, new UserAccess(root, api));
        var refreshed = new AtomicInteger();
        var command = new LevelCommand(sessions, inventory, admin, api, api.messages().withPackagedJapaneseFallback(),
                (player, session) -> refreshed.incrementAndGet()).command();
        var manager = MinecraftServer.getCommandManager();
        manager.register(command);
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(fixture.playerId(), "LevelFixture"));
        connection.setPlayer(player);
        player.setInstance(world, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        var session = sessions.begin(player);
        api.startCharacterRuntime();
        try {
            fixture.startClassSelectionFixture();
            session.character = api.loadCharacter(player.getUuid(), definitions).state();
            session.joining = false;
            session.leaseAccount = session.character.accountId();
            session.leaseId = fixture.join(api);
            session.inventoryDefinitions = definitions;
            manager.execute(player, "level +3");
            drain(sessions, session);
            assertEquals(25, api.inventoryAccount(player.getUuid(), fixture.accountId()).get("level").getAsInt());
            assertEquals(0, refreshed.get());

            fixture.setAdministrator(true);
            manager.execute(player, "level +3");
            drain(sessions, session);
            var saved = api.inventoryAccount(player.getUuid(), fixture.accountId());
            assertEquals(28, saved.get("level").getAsInt());
            assertEquals(31, saved.get("highestLevel").getAsInt());
            assertEquals(3, saved.get("classLevel").getAsInt());
            assertEquals(250, saved.get("classExperience").getAsLong());
            assertEquals(4, saved.get("progressVersion").getAsInt());
            assertEquals(1, refreshed.get());
            assertFalse(session.economyBusy);

            manager.execute(player, "level 10");
            // 最初の権限照会が戻る前にキャラクターの世代が変わった場合は実行しない。
            session.characterGeneration++;
            drain(sessions, session);
            assertEquals(28, api.inventoryAccount(player.getUuid(), fixture.accountId()).get("level").getAsInt());
            assertEquals(1, refreshed.get());
        } finally {
            sessions.shutdown(p -> CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            manager.unregister(command);
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static void drain(PlayerSessions sessions, PlayerSessions.Session session) throws Exception {
        for (int i = 0; i < 3; i++) {
            sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();
        }
    }
}
