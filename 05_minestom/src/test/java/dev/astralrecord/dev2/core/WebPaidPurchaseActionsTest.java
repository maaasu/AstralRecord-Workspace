package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.infrastructure.api.WebAstrald;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class WebPaidPurchaseActionsTest {
    @Rule public TemporaryFolder root = new TemporaryFolder();

    @Test public void journalSurvivesRestartAndKeepsOnlyTheOriginalOperationId() throws Exception {
        var path = root.newFolder().toPath();
        var account = UUID.randomUUID();
        var pending = new WebPaidPurchasePoller.Pending(UUID.randomUUID(), account);
        var sameAccountOtherPurchase = new WebPaidPurchasePoller.Pending(UUID.randomUUID(), account);
        var journal = new WebPaidPurchaseJournal(path);
        assertTrue(journal.begin(pending));
        assertFalse(journal.begin(pending));
        assertThrows(IOException.class, () -> journal.begin(sameAccountOtherPurchase));
        var marker = path.resolve("data/pending-web-astrald-purchases").resolve(account + ".pending");
        assertEquals(pending.operation().toString(), Files.readString(marker));
        var restarted = new WebPaidPurchaseJournal(path);
        assertEquals(List.of(pending), restarted.pending());
        assertThrows(IOException.class, () -> restarted.finish(sameAccountOtherPurchase));
        restarted.finish(pending);
        assertTrue(restarted.pending().isEmpty());
    }

    @Test public void journalCorruptionRejectsStartupInsteadOfForgettingAnAmbiguousWrite() throws Exception {
        var path = root.newFolder().toPath();
        var journal = new WebPaidPurchaseJournal(path);
        var pending = new WebPaidPurchasePoller.Pending(UUID.randomUUID(), UUID.randomUUID());
        assertTrue(journal.begin(pending));
        var marker = path.resolve("data/pending-web-astrald-purchases").resolve(pending.account() + ".pending");
        Files.writeString(marker, "not a valid marker");
        assertThrows(IOException.class, journal::pending);
        assertTrue(Files.isRegularFile(marker));
    }

    @Test public void noBoostCursorMayEscapeFromHistoricalOrWalletOnlyReceipts() {
        var pending = new WebAstrald.Pending(UUID.randomUUID(), UUID.randomUUID());
        var owned = new JsonObject();
        owned.addProperty("channelId", "game");
        var verified = new WebAstrald.Receipt(pending, WebAstrald.Status.COMPLETED, null, List.of(),
                100L, null, null, owned, 75L);
        var update = WebPaidPurchaseActions.boostUpdate(verified);
        assertEquals(75, update.get("eventCursor").getAsLong());
        assertEquals("game", update.getAsJsonObject("boost").get("channelId").getAsString());
        var historical = new WebAstrald.Receipt(pending, WebAstrald.Status.COMPLETED, null, List.of(),
                100L, null, null, null, 76L);
        assertNull(WebPaidPurchaseActions.boostUpdate(historical));
        var rejected = new WebAstrald.Receipt(pending, WebAstrald.Status.REJECTED, null, List.of(),
                null, null, null, owned, 77L);
        assertNull(WebPaidPurchaseActions.boostUpdate(rejected));
    }
    @Test public void observedLaneHandOffDoesNotResolveUnknownWriteOrClearActorInventory() throws Exception {
        withLane((settlement, session, player, fixture) -> {
            var authorized = new java.util.concurrent.atomic.AtomicBoolean(true);
            var attempted = new java.util.concurrent.atomic.AtomicInteger();
            var done = new java.util.concurrent.CompletableFuture<Exception>();
            var reconciled = new java.util.concurrent.atomic.AtomicBoolean();
            var baseline = session.inventory.view();
            settlement.externalObserved(player, baseline, (view, id) -> {
                attempted.incrementAndGet();
                authorized.set(false);
                throw new dev.astralrecord.dev2.infrastructure.api.AstralApi.CommerceUncertain("fake response loss");
            }, new EconomySettlement.ObservedExternal<String>(authorized::get,
                    (receipt, view) -> reconciled.set(true), (receipt, error) -> done.complete(error)));
            // After the first uncertain send, the next save-lane attempt must not call the stale actor again.
            await(() -> session.economyBusy && attempted.get() == 1);
            long timeout = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            do {
                settlement.retryPending();
                Thread.sleep(10);
            } while (!done.isDone() && System.nanoTime() < timeout);
            assertNotNull(done.get(5, java.util.concurrent.TimeUnit.SECONDS));
            assertFalse(reconciled.get());
            assertFalse(session.economyBusy);
            assertEquals(1, attempted.get());
            assertNotNull(session.inventory.view());
        });
    }

    @Test public void observedLaneReconcilesFreshInventoryBeforeReleaseWithoutMarketStackSplitting() throws Exception {
        withLane((settlement, session, player, fixture) -> {
            var row = session.inventory.view().container("BAG").rows().getFirst().id();
            var done = new java.util.concurrent.CompletableFuture<Exception>();
            var reconciled = new java.util.concurrent.atomic.AtomicBoolean();
            settlement.externalObserved(player, session.inventory.view(), (view, id) -> {
                fixture.updateQuantityOutsideSession(row, 127);
                return "verified";
            }, new EconomySettlement.ObservedExternal<String>(() -> true, (receipt, view) -> {
                assertTrue(session.economyBusy);
                assertEquals("verified", receipt);
                assertEquals(127, view.row(row).quantity());
                assertEquals(1, view.container("BAG").rows().size());
                reconciled.set(true);
            }, (receipt, error) -> done.complete(error)));
            assertNull(done.get(5, java.util.concurrent.TimeUnit.SECONDS));
            assertFalse(session.economyBusy);
            assertTrue(reconciled.get());
        });
    }

    @FunctionalInterface private interface LaneTest {
        void run(EconomySettlement settlement, PlayerSessions.Session session,
                 net.minestom.server.entity.Player player,
                 dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture fixture) throws Exception;
    }

    private void withLane(LaneTest test) throws Exception {
        net.minestom.server.MinecraftServer.init();
        var path = root.newFolder().toPath();
        var fixture = new dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture();
        var api = fixture.connect(path);
        Files.copy(java.nio.file.Path.of("config/lang/inventory-ja.json"), path.resolve("config/lang/inventory-ja.json"));
        var sessions = new PlayerSessions();
        fixture.addItem(dev.astralrecord.dev2.feature.storage.service.StorageService.Kind.BAG, 1, dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.ORE, 3);
        api.startCharacterRuntime();
        var masters = dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.masterData();
        var snapshot = masters.refresh();
        var inventories = new InventoryActions(path, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        var settlement = new EconomySettlement(api, sessions, inventories, ignored -> {});
        var world = net.minestom.server.MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, java.util.concurrent.TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var connection = new net.minestom.server.network.player.PlayerConnection() {
            @Override public void sendPacket(net.minestom.server.network.packet.server.SendablePacket packet) {}
            @Override public java.net.SocketAddress getRemoteAddress() { return new java.net.InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(net.minestom.server.network.ConnectionState.PLAY);
        connection.setClientState(net.minestom.server.network.ConnectionState.PLAY);
        var player = new net.minestom.server.entity.Player(connection,
                new net.minestom.server.network.player.GameProfile(fixture.playerId(), "PurchaseFixture"));
        player.setInstance(world, new net.minestom.server.coordinate.Pos(8, 64, 8)).get(5, java.util.concurrent.TimeUnit.SECONDS);
        var session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), snapshot).state();
        session.joining = false;
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.join(api);
        session.inventoryDefinitions = snapshot;
        session.inventory.initialize(inventories.store.load(player.getUuid(), fixture.accountId(), snapshot));
        try {
            test.run(settlement, session, player, fixture);
        } finally {
            sessions.shutdown(p -> {
                var selected = sessions.remove(p);
                if (selected != null) selected.closeLease(api);
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            });
            api.stopCharacterRuntime();
            player.remove();
            net.minestom.server.MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long timeout = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < timeout) Thread.sleep(5);
        assertTrue(condition.getAsBoolean());
    }
}
