package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.Area;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.FishChance;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.FishDefinition;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.LevelRange;
import dev.astralrecord.dev2.feature.fishing.service.FishingCatchOutbox;
import dev.astralrecord.dev2.feature.fishing.service.FishingCatalog;
import dev.astralrecord.dev2.feature.fishing.service.FishingFileJournal;
import dev.astralrecord.dev2.feature.fishing.service.FishingFixtures;
import dev.astralrecord.dev2.feature.fishing.service.FishingSession;
import dev.astralrecord.dev2.feature.fishing.service.FishingSettlement;
import dev.astralrecord.dev2.feature.inventory.persistence.FishingRewardLane;
import dev.astralrecord.dev2.feature.inventory.persistence.FishingSnapshotFiles;
import dev.astralrecord.dev2.feature.inventory.persistence.FishingSnapshotTransport;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class FishingInventoryBindingTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final PlayerSessions sessions = new PlayerSessions();
    private Player player;
    private InstanceContainer world;
    private AstralApi api;

    @After public void cleanup() {
        sessions.shutdown(p -> {
            var session = sessions.remove(p);
            if (session != null) session.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (api != null) api.stopCharacterRuntime();
        if (player != null) player.remove();
        if (world != null) MinecraftServer.getInstanceManager().unregisterInstance(world);
    }

    @Test public void lostAcknowledgementWithRealFixtureTransportDoesNotResendOrProjectUntilConfirmed() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var root = temporary.getRoot().toPath();
        api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        api.startCharacterRuntime();
        var masters = StorageTransportFixture.masterData();
        var definitions = masters.refresh();
        var inventories = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), "FishBinding"));
        connection.setPlayer(player);
        player.setInstance(world, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        var session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), definitions).state();
        session.joining = false;
        session.leaseAccount = fixture.accountId();
        session.leaseId = fixture.join(api);
        session.inventoryDefinitions = definitions;
        session.inventory.initialize(inventories.store.load(player.getUuid(), fixture.accountId(), definitions));
        var plans = new FishingSnapshotFiles(Files.createDirectory(root.resolve("plans")));
        var ledger = new FishingFileJournal(Files.createDirectory(root.resolve("ledger")));
        var outbox = new FishingCatchOutbox(Files.createDirectory(root.resolve("outbox")));
        var lane = new FishingRewardLane(plans, new FishingSettlement(ledger, new FishingSnapshotTransport(plans::read, api)));
        var reported = new AtomicReference<CompletableFuture<JsonObject>>();
        var binding = new FishingInventoryBinding(inventories.external, lane, outbox, (viewer, current, proof, result) -> reported.set(result));
        var queue = new FishingRewardQueue(sessions, outbox, Runnable::run, binding);
        var fish = new FishDefinition(1, "fish", "魚", EntityType.COD, 20, .13, .26, .008, 45, .16, .32,
                StorageTransportFixture.ORE, 1, null);
        var rules = FishingFixtures.rules();
        var catalog = new FishingCatalog(List.of(fish), List.of(rules), List.of(new Area(1, "river", "川", "world",
                rules.id(), true, List.of(new LevelRange(1, 1, List.of(new FishChance(fish.id(), 100)))))), definitions::item);
        var identity = new FishingSession.Identity(player.getUuid(), fixture.accountId(), session.connectionIdentity(),
                session.leaseId, UUID.randomUUID());
        var caught = new FishingSession.Catch(UUID.randomUUID(), identity, catalog.find("world", 1), fish);

        fixture.loseNextAcknowledgementAndHideFirstReceipt();
        assertEquals(FishingRewardQueue.Result.DISPATCHED, queue.enqueue(player, caught).get(5, TimeUnit.SECONDS));
        assertEquals(1, fixture.postCount());
        assertTrue(session.uncertainInventory);
        assertFalse(reported.get().isDone());
        assertNotNull(outbox.read(caught.operation()));
        assertEquals(3, session.inventory.view().container("BAG").rows().getFirst().quantity());

        reconcile(sessions, inventories, session);
        assertTrue(session.uncertainInventory);
        assertEquals(1, fixture.postCount());
        reconcile(sessions, inventories, session);
        assertEquals("COMPLETED", reported.get().get(5, TimeUnit.SECONDS).get("status").getAsString());
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.commitCount());
        assertEquals(4, session.inventory.view().container("BAG").rows().getFirst().quantity());
        assertFalse(session.uncertainInventory);
        assertNull(outbox.read(caught.operation()));
    }

    private static void reconcile(PlayerSessions sessions, InventoryActions inventories, PlayerSessions.Session session)
            throws Exception {
        sessions.finish(session, () -> {
            try { inventories.external.reconcile(session); }
            catch (IOException pending) { /* 不明な受領は同じ操作の次回照会へ残す。 */ }
        }).get(5, TimeUnit.SECONDS);
    }
}
