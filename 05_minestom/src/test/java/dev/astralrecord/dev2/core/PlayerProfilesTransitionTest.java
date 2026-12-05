package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Slot;
import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.feature.user.UserAccess;
import dev.astralrecord.dev2.infrastructure.api.AccountManagementApi;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandParser;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.player.PlayerGameModeRequestEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class PlayerProfilesTransitionTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private final PlayerSessions sessions = new PlayerSessions();
    private AstralApi api;
    private Player player;
    private InstanceContainer instance;
    private PlayerProfiles profiles;
    private LobbyTransfers transfers;
    private PlayerSessions.Session session;

    @Before
    public void setUp() throws Exception {
        MinecraftServer.init();
        Path root = temporary.getRoot().toPath();
        fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        api = fixture.connect(root);
        for (String name : new String[] {"inventory-ja.json", "login-ja.json", "account-ja.json", "user-management-ja.json"}) {
            Files.copy(Path.of("config/lang", name), root.resolve("config/lang").resolve(name));
        }
        api.startCharacterRuntime();
        var masters = StorageTransportFixture.masterData();
        masters.refresh();
        var inventory = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        var login = new LoginPresentation(root);
        transfers = new LobbyTransfers(api, sessions, login, inventory, root);
        profiles = new PlayerProfiles(api, masters, inventory, sessions, login, transfers, null,
                ignored -> {}, ignored -> {});
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), "AccountFixture"));
        Pos spawn = new Pos(8.5, 64, 8.5);
        player.setRespawnPoint(spawn);
        player.setInstance(instance, spawn).get(5, TimeUnit.SECONDS);
        session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), masters.snapshot()).state();
        session.controls = new PlayerControls(session.character);
        session.joining = false;
        session.leaseAccount = fixture.accountId();
        session.leaseId = fixture.join(api);
        session.inventory.initialize(inventory.store.load(player.getUuid(), fixture.accountId(), masters.snapshot()));
    }

    @After
    public void tearDown() {
        sessions.shutdown(connection -> {
            var departing = sessions.remove(connection);
            if (departing != null) departing.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (api != null) api.stopCharacterRuntime();
        if (player != null) player.remove();
        if (instance != null) MinecraftServer.getInstanceManager().unregisterInstance(instance);
    }

    @Test
    public void savesOldInventoryAndReleasesItsLeaseBeforeChangingTheSelection() throws Exception {
        var previous = session.inventory.view();
        var ore = previous.entryAt(new Slot("BAG", 1));
        session.inventory.replace(previous, InventoryStore.discard(previous, Map.of(ore.id(), 1L)));
        var original = session.leaseId;
        var changed = change(() -> {
            assertTrue(session.reloading);
            assertEquals(1, fixture.commitCount());
            assertFalse(api.hasCharacterRuntime(player.getUuid(), fixture.accountId(), original));
            fixture.switchCharacter();
            return null;
        });
        until(changed::isDone);
        changed.get();
        assertEquals(1, session.character.slotIndex());
        assertNotEquals(fixture.accountId(), session.character.accountId());
        assertTrue(api.hasCharacterRuntime(player.getUuid(), session.character.accountId(), session.leaseId));
        assertFalse(session.reloading);
    }

    @Test
    public void modeTransitionsReleaseAndReacquireGameplayPersistence() throws Exception {
        var admin = change(() -> {
            fixture.characterMode(2);
            return null;
        });
        until(admin::isDone);
        admin.get();
        assertEquals(2, session.character.mode());
        assertNull(session.inventory.view());
        assertNull(session.leaseId);
        var normal = change(() -> {
            fixture.characterMode(0);
            return null;
        });
        until(normal::isDone);
        normal.get();
        assertEquals(0, session.character.mode());
        assertNotNull(session.inventory.view());
        assertTrue(api.hasCharacterRuntime(player.getUuid(), fixture.accountId(), session.leaseId));
        assertEquals(Integer.valueOf(0), AccountManagementCommands.parseMode("player"));
        assertEquals(Integer.valueOf(2), AccountManagementCommands.parseMode("2"));
        assertNull(AccountManagementCommands.parseMode("1"));
    }

    @Test
    public void rejectedMutationReloadsThePersistedAccountAndRestoresItsLease() throws Exception {
        IOException rejected = new IOException("模擬の更新失敗");
        var original = session.leaseId;
        var failed = change(() -> { throw rejected; });
        until(failed::isDone);
        assertSame(rejected, assertThrows(ExecutionException.class, failed::get).getCause());
        assertEquals(fixture.accountId(), session.character.accountId());
        assertNotEquals(original, session.leaseId);
        assertTrue(api.hasCharacterRuntime(player.getUuid(), fixture.accountId(), session.leaseId));
        assertFalse(session.reloading);
    }

    @Test
    public void unconfirmedLeaseCloseStopsTheMutationAndRequiresReconnection() throws Exception {
        fixture.loseNextLeaseClose();
        var mutated = new AtomicBoolean();
        var failed = change(() -> mutated.getAndSet(true));
        until(failed::isDone);
        assertTrue(assertThrows(ExecutionException.class, failed::get).getCause()
                instanceof PlayerProfiles.ChangeReloadFailed);
        assertFalse(mutated.get());
        assertNull(session.character);
        assertNull(session.leaseId);
        assertNull(session.inventory.view());
        assertFalse(player.isOnline());
    }

    @Test
    public void offlineSwitchWaitsUntilItsPriorDepartureCanBeRecovered() throws Exception {
        var previous = session.inventory.view();
        var ore = previous.entryAt(new Slot("BAG", 1));
        session.inventory.replace(previous, InventoryStore.discard(previous, Map.of(ore.id(), 1L)));
        fixture.snapshotsUnavailable(true);
        transfers.endSession(player).get(5, TimeUnit.SECONDS);

        var mutated = new AtomicBoolean();
        var blocked = change(() -> mutated.getAndSet(true));
        until(blocked::isDone);
        assertTrue(assertThrows(ExecutionException.class, blocked::get).getCause() instanceof IOException);
        assertFalse(mutated.get());
        assertEquals(0, fixture.commitCount());

        fixture.snapshotsUnavailable(false);
        var allowed = change(() -> {
            assertEquals(1, fixture.commitCount());
            fixture.switchCharacter();
            return null;
        });
        until(allowed::isDone);
        allowed.get();
        assertEquals(1, fixture.commitCount());
    }

    @Test
    public void managementCommandsParseAndUseTheAdministratorDeclarationCondition() throws Exception {
        var userAccess = new UserAccess(temporary.getRoot().toPath(), api);
        var access = new AdminCommandAccess(api, sessions, userAccess);
        var registered = AccountManagementCommands.register(temporary.getRoot().toPath(),
                new AccountManagementApi(api), sessions, profiles, access);
        UserManagementCommands.register(api, sessions, userAccess, access);
        var manager = MinecraftServer.getCommandManager();
        var console = manager.getConsoleSender();
        assertFalse(registered.getCondition().canUse(player, null));
        assertTrue(registered.getCondition().canUse(player, "account uuid"));
        assertTrue(manager.getCommand("am").getCondition().canUse(console, null));
        assertFalse(manager.getCommand("user").getCondition().canUse(player, null));
        assertTrue(manager.getCommand("wl").getCondition().canUse(console, null));
        for (String input : new String[] {"user permission ADMIN Fixture", "uperm 0 Fixture",
                "ban Fixture indefinite", "ban Fixture temporary 7", "whitelist enable true",
                "wl user remove Fixture", "account create Fixture", "account rename Account_Name",
                "account mode 2 Fixture", "am ADMIN Fixture", "account delete Fixture 0",
                "account switch 0", "account uuid Fixture 0",
                "account clone Fixture 0 Target 1", "account confirm token"}) {
            assertTrue(input, manager.parseCommand(console, input) instanceof CommandParser.Result.KnownCommand.Valid);
        }
    }

    @Test
    public void chatAndClientGameModeRequestsRequireCurrentAdministratorPermission() throws Exception {
        var command = registerGameMode();
        var manager = MinecraftServer.getCommandManager();
        assertFalse(command.getCondition().canUse(player, null));
        assertTrue(command.getCondition().canUse(manager.getConsoleSender(), null));

        player.setGameMode(GameMode.ADVENTURE);
        player.setPermissionLevel(2);
        manager.execute(player, "gamemode creative");
        EventDispatcher.call(new PlayerGameModeRequestEvent(player, GameMode.CREATIVE));
        awaitSessionQueue();
        assertEquals(0, player.getPermissionLevel());
        assertEquals(GameMode.ADVENTURE, player.getGameMode());
        assertEquals(AccountManagementApi.PLAYER_MODE, session.character.mode());
    }

    @Test
    public void chatAndClientGameModeRequestsPreservePaperCharacterModeTransitions() throws Exception {
        registerGameMode();
        var manager = MinecraftServer.getCommandManager();
        fixture.setAdministrator(true);
        player.setGameMode(GameMode.ADVENTURE);

        EventDispatcher.call(new PlayerGameModeRequestEvent(player, GameMode.SPECTATOR));
        awaitSessionQueue();
        assertEquals(GameMode.ADVENTURE, player.getGameMode());
        assertEquals(AccountManagementApi.PLAYER_MODE, session.character.mode());

        manager.execute(player, "gamemode creative @s");
        until(() -> player.getGameMode() == GameMode.CREATIVE);
        assertEquals(AccountManagementApi.ADMIN_MODE, session.character.mode());

        EventDispatcher.call(new PlayerGameModeRequestEvent(player, GameMode.SPECTATOR));
        until(() -> player.getGameMode() == GameMode.SPECTATOR);
        assertEquals(AccountManagementApi.ADMIN_MODE, session.character.mode());

        EventDispatcher.call(new PlayerGameModeRequestEvent(player, GameMode.ADVENTURE));
        until(() -> player.getGameMode() == GameMode.ADVENTURE && !session.reloading);
        assertEquals(AccountManagementApi.PLAYER_MODE, session.character.mode());
    }

    private net.minestom.server.command.builder.Command registerGameMode() throws IOException {
        var access = new UserAccess(temporary.getRoot().toPath(), api);
        return GameModeCommands.register(api, new AccountManagementApi(api), sessions, profiles,
                new AdminCommandAccess(api, sessions, access));
    }

    private void awaitSessionQueue() throws InterruptedException {
        var done = new AtomicBoolean();
        assertTrue(sessions.submit(session, () -> sessions.onTick(player, session, () -> done.set(true))));
        until(done::get);
    }

    @Test
    public void lobbyTransferAndDisconnectPreventQueuedMutation() throws Exception {
        var mutated = new AtomicBoolean();
        session.transferring = true;
        var transfer = change(() -> mutated.getAndSet(true));
        until(transfer::isDone);
        assertTrue(assertThrows(ExecutionException.class, transfer::get).getCause() instanceof PlayerProfiles.ChangeBusy);
        assertFalse(mutated.get());

        session.transferring = false;
        var resume = new CountDownLatch(1);
        assertTrue(sessions.submit(session, () -> {
            try {
                if (!resume.await(5, TimeUnit.SECONDS)) throw new AssertionError("テストの保存待機が期限を超えました");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }));
        var disconnect = change(() -> mutated.getAndSet(true));
        try {
            until(() -> session.reloading);
            var departure = transfers.endSession(player);
            resume.countDown();
            until(disconnect::isDone);
            assertTrue(assertThrows(ExecutionException.class, disconnect::get).getCause() instanceof PlayerProfiles.ChangeBusy);
            departure.get(5, TimeUnit.SECONDS);
            assertFalse(mutated.get());
        } finally {
            resume.countDown();
        }
    }

    private <T> CompletableFuture<T> change(PlayerProfiles.AccountChange<T> action) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return profiles.changeAccounts(Set.of(player.getUuid()), action);
            } catch (IOException failure) {
                throw new CompletionException(failure);
            }
        });
    }

    private static void until(BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!done.getAsBoolean() && System.nanoTime() < deadline) {
            MinecraftServer.getSchedulerManager().processTick();
            Thread.sleep(1);
        }
        assertTrue("キャラクター変更が期限内に完了しませんでした", done.getAsBoolean());
    }
}
