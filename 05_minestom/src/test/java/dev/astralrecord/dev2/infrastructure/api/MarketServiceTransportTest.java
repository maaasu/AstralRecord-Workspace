package dev.astralrecord.dev2.infrastructure.api;

import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.BLADE;
import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.ORE;
import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.market.MarketInventory;
import dev.astralrecord.dev2.feature.market.MarketService;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class MarketServiceTransportTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private final UUID account = UUID.randomUUID();
    private final UUID listing = UUID.randomUUID();
    private final UUID operation = UUID.randomUUID();
    private final ArrayDeque<AstralApi.Reply> replies = new ArrayDeque<>();
    private final List<String> paths = new ArrayList<>();
    private final List<JsonObject> posted = new ArrayList<>();
    private MarketService market;

    @Before
    public void setUp() throws IOException {
        var root = temp.newFolder().toPath();
        var config = root.resolve("config");
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        market = new MarketService(new AstralApi(root, request -> {
            assertEquals("fixture", request.headers().firstValue("X-Api-Key").orElseThrow());
            paths.add(request.uri().getPath() + (request.uri().getQuery() == null ? "" : "?" + request.uri().getQuery()));
            if (request.method().equals("POST")) posted.add(CharacterRuntimeFixtureTest.body(request));
            return replies.removeFirst();
        }));
    }

    @Test
    public void listingRetryUsesSameOperationAndEscrowSources() throws IOException {
        var entryId = UUID.randomUUID();
        var entry = new InventoryStore.Entry(entryId, "BAG", 1, ORE, "consumable", null, null, 9, null, null);
        var selection = new MarketInventory.Selection(entry, List.of(new MarketService.Source(entryId, 9)), 9, 1);
        var sources = selection.sources(3);
        replies.add(new AstralApi.Reply(503, ""));
        replies.add(new AstralApi.Reply(404, ""));
        replies.add(new AstralApi.Reply(201, receipt()));

        assertThrows(AstralApi.CommerceUncertain.class, () -> market.create(operation, account, selection, sources, 3, 52));
        assertEquals(listing.toString(), market.create(operation, account, selection, sources, 3, 52)
                .get("listingId").getAsString());
        assertEquals(List.of("/api/market/listings",
                "/api/market/listing-create-results/" + operation + "?sellerAccountId=" + account,
                "/api/market/listings"), paths);
        assertEquals(posted.getFirst(), posted.getLast());
        assertEquals(operation.toString(), posted.getFirst().get("operationId").getAsString());
        var source = posted.getFirst().getAsJsonArray("sourceEntries").get(0).getAsJsonObject();
        assertEquals(entryId.toString(), source.get("inventoryEntryId").getAsString());
        assertEquals(3, source.get("quantity").getAsLong());
    }

    @Test
    public void cancellationReturnsReceiptWhenResponseIsLost() throws IOException {
        replies.add(new AstralApi.Reply(503, ""));
        replies.add(new AstralApi.Reply(200, receipt()));
        market.cancel(listing(ORE, null), account, true);
        String key = "market-cancel-" + listing;
        String base = "/api/market/listings/" + listing;
        assertEquals(List.of(base + "/cancel",
                base + "/cancel-result?sellerAccountId=" + account + "&idempotencyKey=" + key), paths);
        assertEquals(key, posted.getFirst().get("idempotencyKey").getAsString());
        assertEquals("expired_claim", posted.getFirst().get("reason").getAsString());
    }

    @Test
    public void webReplayPreservesOnlineFlagAndWebReceiptKey() throws IOException {
        var buyer = UUID.randomUUID();
        var player = UUID.randomUUID();
        var request = new MarketService.PendingPurchase(operation, buyer, listing, 2);
        String transaction = """
                {"transactionId":"%s","listingId":"%s","buyerAccountId":"%s"}
                """.formatted(UUID.randomUUID(), listing, buyer);
        replies.add(new AstralApi.Reply(200, "{}")); // HTTP 成功でも不正な receipt は確定扱いにしない。
        replies.add(new AstralApi.Reply(200, transaction));
        assertThrows(AstralApi.CommerceUncertain.class, () -> market.processWeb(request, player));
        market.processWeb(request, player);
        var body = posted.getFirst();
        assertEquals(body, posted.getLast());
        assertTrue(body.get("preparedOnline").getAsBoolean());
        assertEquals("web-" + operation.toString().replace("-", ""), body.get("idempotencyKey").getAsString());
        assertEquals(player.toString(), body.get("updatedBy").getAsString());
        assertEquals(operation.toString(), body.get("webOperationId").getAsString());
    }

    @Test
    public void showNextPageWithoutSkippingListings() throws IOException {
        var page = new JsonArray();
        String row = """
                {"listingId":"%s","sellerAccountId":"%s","sellerAccountName":"seller","itemCategory":"consumable",
                "itemId":"%s","remainingQuantity":2,"unitPrice":12,"status":"ACTIVE","expiresAt":"2099-04-01T00:00:00",
                "pendingProceeds":0}
                """.formatted(listing, account, ORE);
        for (int i = 0; i < MarketService.PAGE_SIZE; i++) page.add(com.google.gson.JsonParser.parseString(row));
        replies.add(new AstralApi.Reply(200, page.toString()));
        replies.add(new AstralApi.Reply(200, "[" + row + "]"));
        replies.add(new AstralApi.Reply(200, "{\"usedListingSlotCount\":2,\"maxListingSlotCount\":3}"));
        var result = market.listings(account, false, 1);
        assertTrue(result.hasNext());
        assertEquals(36, result.listings().size());
        assertTrue(paths.get(0).endsWith("&page=1&page_size=36"));
        assertTrue(paths.get(1).endsWith("&page=2&page_size=36"));
    }

    @Test
    public void acceptsOlderListingsWithoutRemainingQuantityOrProceedsFields() throws IOException {
        replies.add(new AstralApi.Reply(200, """
                [{"listingId":"%s","sellerAccountId":"%s","itemCategory":"consumable","itemId":"%s",
                  "quantity":4,"unitPrice":12,"status":"active","expiresAt":"2099-04-01T00:00:00"}]
                """.formatted(listing, account, ORE)));
        replies.add(new AstralApi.Reply(200, """
                {"activeListingCount":1,"maxActiveListingCount":3}
                """));

        var offer = market.listings(account, false, 1).listings().getFirst();
        assertEquals(4, offer.remaining());
        assertEquals(0, offer.proceeds());
        assertEquals("ACTIVE", offer.status());
    }

    @Test
    public void respectsStackSpaceProtectedEquipmentAndSourceOrder() throws IOException {
        var fixture = new StorageTransportFixture();
        var bag = fixture.addItem(Kind.BAG, 1, ORE, 63);
        var hotbar = fixture.addItem(Kind.HOTBAR, 3, ORE, 8);
        var instance = UUID.randomUUID();
        var protectedGear = fixture.addEquipment(Kind.BAG, 2, instance, null);
        fixture.markEquipmentProtected(instance);
        var master = StorageTransportFixture.masters();
        var api = fixture.connect(temp.newFolder().toPath());
        var store = new InventoryStore(api);
        var snapshot = store.load(fixture.playerId(), fixture.accountId(), master);
        assertNull(MarketInventory.selection(snapshot, master, protectedGear));
        assertEquals(List.of(new MarketService.Source(bag, 63), new MarketService.Source(hotbar, 2)),
                MarketInventory.selection(snapshot, master, hotbar).sources(65));

        for (int slot = 3; slot <= snapshot.unlockedBagSlots(); slot++) fixture.addItem(Kind.BAG, slot, ORE, 64);
        var full = store.load(fixture.playerId(), fixture.accountId(), master);
        assertTrue(MarketInventory.canReceive(full, master, listing(ORE, null), 1, true));
        assertFalse(MarketInventory.canReceive(full, master, listing(ORE, null), 2, false));
        assertFalse(MarketInventory.canReceive(full, master, listing(BLADE, instance), 1, true));
    }

    private MarketService.Listing listing(String item, UUID instance) {
        return new MarketService.Listing(listing, account, "seller", instance == null ? "consumable" : "equipment",
                item, instance, null, 2, 5, "ACTIVE", Instant.parse("2099-04-01T00:00:00Z"), 0);
    }

    private String receipt() {
        return "{\"listingId\":\"%s\",\"sellerAccountId\":\"%s\"}".formatted(listing, account);
    }
}
