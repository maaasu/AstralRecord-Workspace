package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.channelboost.ChannelBoosts;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.infrastructure.api.WebPaidActionsTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class WebPaidPurchaseConnectionIntegrationTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void lostTerminalResponseRecoversSameOperationAfterReconnectWithoutSecondCharge() throws Exception {
        MinecraftServer.init();
        var fixture = new WebPaidActionsTransportFixture();
        var sessions = new PlayerSessions();
        var root = temporary.getRoot().toPath();
        var api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        api.startCharacterRuntime();
        var masters = StorageTransportFixture.masterDataWithItems(List.of(JsonParser.parseString("""
            {"schemaVersion":1,"id":"99a00021","name":"Fixture paid Astrald","category":"currency","maxStack":64}
            """).getAsJsonObject()));
        var definitions = masters.refresh();
        var inventories = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        var economy = new EconomySettlement(api, sessions, inventories, ignored -> {});
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var boosts = new ChannelBoosts(api, "dev2", events -> fail("No background poller is started in this fixture"));
        var protocolBoot = UUID.randomUUID(); // local generation witness; API uses its actual boot/lease proof.
        Player old = null, follower = null;
        try {
            old = join(world, fixture.storage.playerId());
            var oldSession = sessions.begin(old);
            login(api, fixture, inventories, definitions, old, oldSession);
            UUID oldLease = oldSession.leaseId;
            assertEquals(100, oldSession.inventory.view().row(fixture.paidEntry).quantity());
            var marker = root.resolve("data/pending-web-astrald-purchases").resolve(fixture.storage.accountId() + ".pending");

            assertThrows(java.io.IOException.class,
                    () -> new WebPaidPurchaseActions(root, api, "build", protocolBoot, sessions, economy, boosts, 1, 4));
            assertEquals(0, fixture.pendingReads());
            assertFalse(Files.exists(marker));
            try (var actions = new WebPaidPurchaseActions(root, api, "dev2", protocolBoot, sessions, economy, boosts, 1, 4)) {
                assertEquals(0, fixture.pendingReads());
                assertTrue(fixture.attemptedOperations().isEmpty());
                waitFor(() -> fixture.attemptedOperations().size() == 1, actions::poll);
                assertEquals(fixture.operation.toString(), Files.readString(marker));
                assertEquals(1, fixture.debits());
                assertEquals(List.of(oldLease), fixture.attemptedLeases());
                assertEquals(100, oldSession.inventory.view().row(fixture.paidEntry).quantity());
                assertNull(actions.benefits(old));
                assertEquals(1.0, boosts.rates().exp(), 0);
            }
            // Emulate the old owned lane detaching without treating the uncertain response as a rejection.
            waitFor(() -> !oldSession.economyBusy, economy::retryPending);
            assertTrue(Files.exists(marker));
            assertEquals(1, fixture.attemptedOperations().size());
            disconnect(sessions, api, old);
            old = null;

            follower = join(world, fixture.storage.playerId());
            var resumed = sessions.begin(follower);
            resumed.characterGeneration++;
            login(api, fixture, inventories, definitions, follower, resumed);
            assertNotEquals(oldLease, resumed.leaseId);
            assertEquals(60, resumed.inventory.view().row(fixture.paidEntry).quantity());
            Player finalFollower = follower;
            try (var actions = new WebPaidPurchaseActions(root, api, "dev2", protocolBoot, sessions, economy, boosts, 1, 4)) {
                int readsBeforeRestore = fixture.pendingReads();
                waitFor(() -> actions.benefits(finalFollower) != null && !Files.exists(marker), actions::poll);
                assertEquals(readsBeforeRestore, fixture.pendingReads()); // restore did not rely on GET pending
                assertEquals(List.of(fixture.operation, fixture.operation), fixture.attemptedOperations());
                assertEquals(List.of(oldLease, resumed.leaseId), fixture.attemptedLeases());
                assertEquals(1, fixture.debits());
                assertEquals(60, resumed.inventory.view().row(fixture.paidEntry).quantity());
                assertEquals(60, actions.benefits(follower).wallet());
                assertEquals(2, actions.benefits(follower).benefits().get("instancePriorityUses").getAsInt());
                assertEquals(1.4, boosts.rates().exp(), 0);
                assertEquals(1.0, boosts.rates().drop(), 0);
            }
        } finally {
            if (old != null) disconnect(sessions, api, old);
            if (follower != null) disconnect(sessions, api, follower);
            sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
            boosts.close();
            api.stopCharacterRuntime();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static void login(AstralApi api, WebPaidActionsTransportFixture fixture, InventoryActions inventories,
                              dev.astralrecord.dev2.infrastructure.master.MasterData.Snapshot definitions,
                              Player player, PlayerSessions.Session session) throws Exception {
        session.character = api.loadCharacter(player.getUuid(), definitions).state();
        session.joining = false;
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.storage.join(api);
        session.inventoryDefinitions = definitions;
        session.inventory.initialize(inventories.store.load(player.getUuid(), fixture.storage.accountId(), definitions));
    }

    private static Player join(InstanceContainer instance, UUID id) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var manager = MinecraftServer.getConnectionManager();
        var created = new CompletableFuture<Player>();
        Thread.startVirtualThread(() -> {
            try {
                created.complete(manager.createPlayer(connection, new GameProfile(id, "WebPaidFixture")));
            } catch (RuntimeException | AssertionError failure) {
                created.completeExceptionally(failure);
            }
        });
        var player = created.get(5, TimeUnit.SECONDS);
        connection.setPlayer(player);
        player.setPendingOptions(instance, false);
        player.setRespawnPoint(new Pos(8, 64, 8));
        MinecraftServer.getConnectionManager().transitionConfigToPlay(player);
        MinecraftServer.getConnectionManager().updateWaitingPlayers();
        assertSame(player, MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(id));
        return player;
    }

    private static void disconnect(PlayerSessions sessions, AstralApi api, Player player) {
        var state = sessions.remove(player);
        if (state != null) state.closeLease(api);
        MinecraftServer.getConnectionManager().removePlayer(player.getPlayerConnection());
        player.remove();
    }

    private static void waitFor(BooleanSupplier complete, Runnable pulse) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!complete.getAsBoolean() && System.nanoTime() < until) {
            pulse.run();
            Thread.sleep(10);
        }
        assertTrue("fixture did not finish in deadline", complete.getAsBoolean());
    }
}
