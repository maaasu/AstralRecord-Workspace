package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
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

public final class EconomyIntegrationTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private final PlayerSessions sessions = new PlayerSessions();
    private final AtomicInteger profileReloads = new AtomicInteger();
    private AstralApi api;
    private InstanceContainer instance;
    private Player player;
    private PlayerSessions.Session session;
    private InventoryActions inventories;
    private EconomySettlement settlement;
    private UUID item;

    @Before
    public void setup() throws Exception {
        MinecraftServer.init();
        var root = temporary.getRoot().toPath();
        api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        item = fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        api.startCharacterRuntime();
        var masters = StorageTransportFixture.masterData();
        var definitions = masters.refresh();
        inventories = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        settlement = new EconomySettlement(api, sessions, inventories, ignored -> profileReloads.incrementAndGet());
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), "EconomyFixture"));
        player.setInstance(instance, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), definitions).state();
        session.joining = false;
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.join(api);
        session.inventoryDefinitions = definitions;
        session.inventory.initialize(inventories.store.load(player.getUuid(), fixture.accountId(), definitions));
    }

    @After
    public void cleanup() {
        sessions.shutdown(connection -> {
            var connected = sessions.remove(connection);
            if (connected != null) connected.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (api != null) api.stopCharacterRuntime();
        if (player != null) player.remove();
        if (instance != null) MinecraftServer.getInstanceManager().unregisterInstance(instance);
    }

    @Test
    public void unknownOutcomeKeepsTheAccountReservedAndRetriesTheSameOperation() throws Exception {
        var firstOperation = new AtomicReference<UUID>();
        var result = new AtomicReference<String>();
        var failure = new AtomicReference<Exception>();
        settlement.external(player, session.inventory.view(), (view, id) -> {
            if (firstOperation.compareAndSet(null, id)) throw new AstralApi.CommerceUncertain("応答喪失");
            assertEquals(firstOperation.get(), id);
            fixture.updateQuantityOutsideSession(item, 1);
            return "確定";
        }, result::set, failure::set);
        finishTick();

        assertTrue(session.economyBusy);
        assertNull(result.get());
        assertNull(failure.get());
        assertTrue(inventories.external.submit(player, fixture.accountId(), true, view -> {
            throw new AssertionError("決済の保留中は別の所持品操作を確定できません");
        }).isCompletedExceptionally());
        settlement.local(player, session.inventory.view(), (view, id) -> view,
                () -> fail("保留中に別の決済を受理しました"), failure::set);
        assertNotNull(failure.get());
        failure.set(null);

        settlement.retryPending();
        finishTick();
        assertEquals("確定", result.get());
        assertNull(failure.get());
        assertFalse(session.economyBusy);
        assertEquals(1, session.inventory.view().row(item).quantity());
    }

    @Test
    public void confirmedIncomingStackIsSplitAndSavedBeforeTheAccountIsReleased() throws Exception {
        var error = new AtomicReference<Exception>();
        settlement.external(player, session.inventory.view(), (view, id) -> {
            fixture.updateQuantityOutsideSession(item, 127);
            return true;
        }, ignored -> {}, error::set);
        finishTick();

        assertNull(error.get());
        assertFalse(session.economyBusy);
        var fresh = inventories.store.load(player.getUuid(), fixture.accountId(), session.inventoryDefinitions);
        var quantities = fresh.container("BAG").rows().stream().map(row -> row.quantity()).sorted().toList();
        assertEquals(List.of(63L, 64L), quantities);
    }

    @Test
    public void confirmedPaymentDoesNotKeepThePreviousCharacterReserved() throws Exception {
        var error = new AtomicReference<Exception>();
        settlement.external(player, session.inventory.view(), (view, id) -> {
            fixture.switchCharacter();
            return true;
        }, ignored -> {}, error::set);
        finishTick();

        assertNull(error.get());
        assertFalse(session.economyBusy);
        assertNull(session.inventory.view());
        assertEquals(1, profileReloads.get());
    }

    private void finishTick() throws Exception {
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }
}
