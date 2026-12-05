package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.item.AdminItemCatalog;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.PetGrantTransportFixture;
import dev.astralrecord.dev2.infrastructure.api.PetGrantTransportFixture.Failure;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ItemPetGrantsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private final PlayerSessions sessions = new PlayerSessions();
    private final PetGrantTransportFixture fixture = new PetGrantTransportFixture();
    private final List<Notice> notices = new ArrayList<>();
    private AstralApi api;
    private InventoryActions inventory;
    private ItemPetGrants grants;
    private AdminItemCatalog catalog;
    private Player player;
    private Session session;

    private record Notice(int amount, String error) {}

    @After
    public void close() {
        sessions.shutdown(connection -> {
            var active = sessions.remove(connection);
            if (active != null) active.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (player != null) player.remove();
        if (api != null) api.stopCharacterRuntime();
    }

    @Test
    public void firstPetCreatesTheBagAndRecoversALostReceipt() throws Exception {
        prepare();
        assertNull(session.inventory.view().container("BAG"));
        fixture.failNextPost(Failure.AFTER_COMMIT);
        grant(PetGrantTransportFixture.PET, 1);
        drain();

        assertNotNull(session.pendingPetGrant);
        assertTrue(session.uncertainInventory);
        assertEquals(List.of(new Notice(0, "P_9603")), notices);
        assertEquals(1, fixture.createdPets());
        assertEquals(1, fixture.inventories().postCount());
        assertThrows(IOException.class,
                () -> inventory.mutateLocal(player, session.inventory.view(), current -> current));
        var external = inventory.external.submit(player, session.character.accountId(), false,
                saved -> { throw new AssertionError("ペット付与の確定中に外部操作を準備できません"); });
        assertTrue(external.isCompletedExceptionally());

        inventory.requestSave(player);
        drain();

        assertEquals(1, fixture.posts().size());
        assertEquals(List.of(operation()), fixture.probes());
        assertNull(session.pendingPetGrant);
        assertFalse(session.uncertainInventory);
        assertFalse(session.inventory.dirty());
        assertEquals(List.of(new Notice(0, "P_9603"), new Notice(1, null)), notices);
        var row = inventory.store.load(player.getUuid(), session.character.accountId(), session.inventoryDefinitions)
                .container("BAG").rows().getFirst();
        assertEquals("PET", row.instanceType());
        assertEquals(PetGrantTransportFixture.PET, row.itemId());
        assertEquals(Integer.valueOf(1), row.slot());
        assertNotNull(row.instanceId());
    }

    @Test
    public void retriesTheSameEggRequestAndHonorsTheLastAvailableSlot() throws Exception {
        for (int slot = 1; slot <= 35; slot++)
            fixture.inventories().addItem(Kind.BAG, slot, StorageTransportFixture.ORE, 64);
        prepare();
        assertEquals(36, session.inventory.view().unlockedBagSlots());
        fixture.failNextPost(Failure.BEFORE_COMMIT);
        grant(PetGrantTransportFixture.EGG, 2);
        drain();
        assertEquals(0, fixture.createdPets());
        assertNotNull(session.pendingPetGrant);

        inventory.requestSave(player);
        drain();

        assertEquals(1, fixture.createdPets());
        assertEquals(List.of(operation()), fixture.probes());
        assertEquals(2, fixture.posts().size());
        assertEquals(fixture.posts().get(0), fixture.posts().get(1));
        assertEquals(List.of(new Notice(0, "P_9603"), new Notice(1, "P_5241")), notices);
        var bag = session.inventory.view().container("BAG").rows();
        assertEquals(36, bag.size());
        assertEquals("PET_EGG", bag.getLast().instanceType());
        assertNull(session.pendingPetGrant);
    }

    @Test
    public void departureFinishesTheSubmittedPetAndStopsTheRemainingGrants() throws Exception {
        prepare();
        fixture.failNextPost(Failure.AFTER_COMMIT);
        grant(PetGrantTransportFixture.PET, 2);
        drain();
        session.transferring = true;
        flushOnQueue();

        assertEquals(1, fixture.posts().size());
        assertEquals(1, fixture.createdPets());
        assertEquals(List.of(operation()), fixture.probes());
        assertNull(session.pendingPetGrant);
        assertFalse(session.inventory.dirty());
        assertEquals(List.of(new Notice(0, "P_9603")), notices);
    }

    @Test
    public void restoresAnExpiredLeaseBeforeRepostingTheSameRequest() throws Exception {
        prepare();
        fixture.failNextPost(Failure.BEFORE_COMMIT);
        grant(PetGrantTransportFixture.PET, 1);
        drain();
        UUID expired = session.leaseId;
        api.closeCharacterRuntime(session.leaseAccount, expired);

        inventory.requestSave(player);
        drain();

        assertNotEquals(expired, session.leaseId);
        assertTrue(api.hasCharacterRuntime(player.getUuid(), session.character.accountId(), session.leaseId));
        assertEquals(List.of(operation()), fixture.probes());
        assertEquals(2, fixture.posts().size());
        assertEquals(fixture.posts().get(0), fixture.posts().get(1));
        assertEquals(1, fixture.createdPets());
        assertNull(session.pendingPetGrant);
    }

    @Test
    public void releasesReloadAfterTheSelectedCharacterChangesWithoutReposting() throws Exception {
        prepare();
        fixture.failNextPost(Failure.BEFORE_COMMIT);
        grant(PetGrantTransportFixture.PET, 1);
        drain();
        fixture.switchCharacter();
        session.reloading = true;

        flushOnQueue();

        assertEquals(List.of(operation()), fixture.probes());
        assertEquals(1, fixture.posts().size());
        assertEquals(0, fixture.createdPets());
        assertNull(session.pendingPetGrant);
        assertNull(session.leaseId);
        assertFalse(session.uncertainInventory);
        assertEquals(List.of(new Notice(0, "P_9603")), notices);
    }

    @Test
    public void aFullBagWithAnExplicitCapacityDoesNotStartARequest() throws Exception {
        fixture.inventories().addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 1);
        fixture.setBagSlotCapacity(1);
        prepare();

        grant(PetGrantTransportFixture.EGG, 1);
        drain();

        assertEquals(List.of(new Notice(0, "P_5241")), notices);
        assertTrue(fixture.posts().isEmpty());
        assertNull(session.pendingPetGrant);
    }

    @Test
    public void waitsForAReceiptWhenTheCreatedPetInventoryRowDoesNotMatch() throws Exception {
        prepare();
        fixture.failNextPost(Failure.WRONG_ENTRY);
        grant(PetGrantTransportFixture.PET, 1);
        drain();
        assertNotNull(session.pendingPetGrant);
        assertEquals(List.of(new Notice(0, "P_9603")), notices);

        inventory.requestSave(player);
        drain();

        assertEquals(List.of(operation()), fixture.probes());
        assertEquals(1, fixture.posts().size());
        assertEquals(1, fixture.createdPets());
        assertEquals(List.of(new Notice(0, "P_9603"), new Notice(1, null)), notices);
        assertNull(session.pendingPetGrant);
    }

    @Test
    public void waitsForAnExistingExternalOperationBeforeStartingAPetGrant() throws Exception {
        prepare();
        var submissions = new AtomicInteger();
        var lookups = new AtomicInteger();
        var receipt = new JsonObject();
        receipt.addProperty("status", "COMPLETED");
        var pending = inventory.external.submit(player, session.character.accountId(), false,
                saved -> new ExternalInventoryActions.Request() {
                    @Override public JsonObject submit() throws IOException {
                        submissions.incrementAndGet();
                        throw new IOException("外部操作の応答喪失");
                    }

                    @Override public JsonObject findReceipt() {
                        lookups.incrementAndGet();
                        return receipt;
                    }
                });
        drain();
        assertNotNull(session.externalInventory);

        grant(PetGrantTransportFixture.EGG, 1);
        assertEquals(List.of(new Notice(0, "P_9603")), notices);
        assertTrue(fixture.posts().isEmpty());
        assertNull(session.pendingPetGrant);

        inventory.requestSave(player);
        drain();
        assertEquals(receipt, pending.join());
        assertEquals(1, submissions.get());
        assertEquals(1, lookups.get());
        assertNull(session.externalInventory);

        grant(PetGrantTransportFixture.EGG, 1);
        drain();
        assertEquals(1, fixture.createdPets());
        assertEquals(List.of(new Notice(0, "P_9603"), new Notice(1, null)), notices);
    }

    private void prepare() throws IOException {
        MinecraftServer.init();
        Path root = temporary.getRoot().toPath();
        api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        api.startCharacterRuntime();
        var masters = StorageTransportFixture.masterData();
        var snapshot = masters.refresh();
        inventory = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, null));
        grants = new ItemPetGrants(api, sessions, inventory);
        catalog = new AdminItemCatalog(snapshot);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var stored = fixture.inventories();
        player = new Player(connection, new GameProfile(stored.playerId(), "PetGrantFixture"));
        session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), snapshot).state();
        session.joining = false;
        session.leaseAccount = stored.accountId();
        session.leaseId = stored.join(api);
        session.inventoryDefinitions = snapshot;
        session.inventory.initialize(inventory.store.load(player.getUuid(), session.leaseAccount, snapshot));
    }

    private void grant(String item, int amount) {
        grants.grant(player, session, session.character.accountId(), catalog.byId(item), amount,
                (granted, error) -> notices.add(new Notice(granted, error)));
    }

    private void drain() throws Exception {
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }

    private void flushOnQueue() throws Exception {
        sessions.finish(session, () -> {
            try {
                inventory.flush(session);
            } catch (IOException unavailable) {
                throw new CompletionException(unavailable);
            }
        }).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }

    private UUID operation() {
        return UUID.fromString(fixture.posts().getFirst().get("operationId").getAsString());
    }
}
