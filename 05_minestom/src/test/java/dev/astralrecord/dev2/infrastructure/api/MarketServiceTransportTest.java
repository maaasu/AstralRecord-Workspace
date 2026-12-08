package dev.astralrecord.dev2.infrastructure.api;

import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.BLADE;
import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.ORE;
import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.market.MarketInventory;
import dev.astralrecord.dev2.feature.market.MarketService;
import dev.astralrecord.dev2.feature.market.MarketMenus;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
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
    public void marketBackUsesPaperDestinationIconAndText() throws IOException {
        MinecraftServer.init();
        var menus = new MarketMenus(MessageCatalog.load(Path.of("."), ""));
        assertMarketBack(menus, MarketMenus.BackDestination.BROWSE, Material.EMERALD, 910056f, "マーケット画面へ戻る");
        assertMarketBack(menus, MarketMenus.BackDestination.OWN_LISTINGS, Material.CHEST, 910043f, "自分の出品一覧画面へ戻る");
        assertMarketBack(menus, MarketMenus.BackDestination.ITEM_SELECTION, Material.CHEST, 910043f, "出品アイテム選択画面へ戻る");
    }

    @Test
    public void ownListingSlotsDistinguishUsedAvailableAndLockedWithLegacyDictionary() throws IOException {
        MinecraftServer.init();
        var root = temp.newFolder().toPath();
        var lang = Files.createDirectories(root.resolve("config/lang"));
        Files.writeString(lang.resolve("ja.json"), """
                {"market_own_title":"マーケット","market_title":"マーケット","market_empty":"表示できる出品がありません"}
                """);
        var menus = new MarketMenus(MessageCatalog.load(root, "").withPackagedJapaneseFallback());
        var data = new MarketService.Page(List.of(), false, 37, 38, -1, -1, null);
        for (boolean themed : new boolean[] {false, true}) {
            var own = menus.listingPage("ja", true, themed, 2, data);
            assertEquals(Material.BLACK_STAINED_GLASS_PANE, own.getItemStack(8).material());
            assertSlot(own.getItemStack(9), Material.IRON_BARS, "使用中の出品枠");
            assertSlot(own.getItemStack(10), Material.LIGHT_GRAY_STAINED_GLASS_PANE, "出品可能枠");
            assertSlot(own.getItemStack(11), Material.IRON_BARS, "未開放の出品枠");
            assertSlot(own.getItemStack(44), Material.IRON_BARS, "未開放の出品枠");
            assertEquals(Material.GRAY_STAINED_GLASS_PANE, own.getItemStack(45).material());
        }
        var publicPage = menus.listingPage("ja", false, false, 1, data);
        assertEquals(Material.PAPER, publicPage.getItemStack(22).material());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, publicPage.getItemStack(9).material());
    }

    @Test
    public void marketPaginationUsesPaperHeadsAndAnnouncesDestination() throws IOException {
        MinecraftServer.init();
        var root = temp.newFolder().toPath();
        var lang = Files.createDirectories(root.resolve("config/lang"));
        Files.writeString(lang.resolve("ja.json"), "{}");
        var menus = new MarketMenus(MessageCatalog.load(root, "").withPackagedJapaneseFallback());
        var plain = PlainTextComponentSerializer.plainText();
        var previous = menus.pageButton("ja", true, 1);
        var next = menus.pageButton("ja", false, 3);
        assertEquals(Material.PLAYER_HEAD, previous.material());
        assertEquals(Material.PLAYER_HEAD, next.material());
        assertEquals(List.of(910003f), previous.get(DataComponents.CUSTOM_MODEL_DATA).floats());
        assertEquals(List.of(910004f), next.get(DataComponents.CUSTOM_MODEL_DATA).floats());
        assertNotNull(previous.get(DataComponents.PROFILE));
        assertNotNull(next.get(DataComponents.PROFILE));
        assertNotEquals(previous.get(DataComponents.PROFILE), next.get(DataComponents.PROFILE));
        assertEquals("ページ: 1", plain.serialize(previous.get(DataComponents.LORE).getFirst()));
        assertEquals("ページ: 3", plain.serialize(next.get(DataComponents.LORE).getFirst()));
    }

    @Test
    public void marketQuantityButtonsUseSharedPackArtworkWithoutChangingShiftHelp() throws IOException {
        MinecraftServer.init();
        var menus = new MarketMenus(MessageCatalog.load(Path.of("."), ""));
        var path = Path.of("..", "50_resourcepack", "gui-icons.json");
        try (var file = Files.newBufferedReader(path)) {
            var registry = JsonParser.parseReader(file).getAsJsonObject().getAsJsonArray("icons");
            for (boolean increase : new boolean[] {false, true}) {
                String role = increase ? "increase" : "decrease";
                var item = menus.quantityButton("ja", increase);
                assertEquals(increase ? Material.LIME_CONCRETE : Material.RED_CONCRETE, item.material());
                var matching = new ArrayList<Float>();
                for (var entry : registry) {
                    var icon = entry.getAsJsonObject();
                    if (role.equals(icon.get("role").getAsString())
                            && item.material().key().asString().equals(icon.get("base_item").getAsString()))
                        matching.add(icon.get("custom_model_data").getAsFloat());
                }
                assertEquals(1, matching.size());
                assertEquals(matching, item.get(DataComponents.CUSTOM_MODEL_DATA).floats());
                assertEquals("Shiftクリックで16個ずつ変更",
                        PlainTextComponentSerializer.plainText().serialize(item.get(DataComponents.LORE).getFirst()));
            }
        }
    }

    private static void assertSlot(ItemStack item, Material material, String label) {
        assertEquals(material, item.material());
        assertEquals(label, PlainTextComponentSerializer.plainText().serialize(item.get(DataComponents.CUSTOM_NAME)));
        assertEquals(1, item.get(DataComponents.LORE).size());
    }

    private static void assertMarketBack(MarketMenus menus, MarketMenus.BackDestination destination,
                                         Material material, float model, String label) {
        var item = menus.back("ja", destination);
        var plain = PlainTextComponentSerializer.plainText();
        assertEquals(material, item.material());
        assertEquals(List.of(model), item.get(DataComponents.CUSTOM_MODEL_DATA).floats());
        assertEquals(label, plain.serialize(item.get(DataComponents.CUSTOM_NAME)));
        assertEquals("クリックして戻ります", plain.serialize(item.get(DataComponents.LORE).getFirst()));
    }

    @Test
    public void listingExpiryMatchesPaperStateAndExactTimeBoundary() {
        var deadline = Instant.parse("2026-12-06T16:00:00Z");
        var active = listingAt("ACTIVE", deadline);
        assertFalse(active.expiredAt(deadline.minusNanos(1)));
        assertTrue(active.expiredAt(deadline));
        assertTrue(active.expiredAt(deadline.plusNanos(1)));
        assertFalse(listingAt("SUSPENDED", deadline).expiredAt(deadline.plusSeconds(1)));
        assertFalse(listingAt("SOLD", deadline).expiredAt(deadline.plusSeconds(1)));
        assertFalse(listingAt("CANCELED", deadline).expiredAt(deadline.plusSeconds(1)));
        assertFalse(listingAt("ACTIVE", null).expiredAt(deadline));
        assertTrue(listingAt("EXPIRED", null).expiredAt(deadline));
    }

    @Test
    public void ordinaryCancellationMustShowNewConfirmationWhenDeadlinePasses() {
        var deadline = Instant.parse("2026-12-06T16:00:00Z");
        var active = listingAt("ACTIVE", deadline);
        assertFalse(active.needsExpiryReconfirmation(false, deadline.minusNanos(1)));
        assertTrue(active.needsExpiryReconfirmation(false, deadline));
        assertFalse(active.needsExpiryReconfirmation(true, deadline));
        assertFalse(listingAt("SUSPENDED", deadline).needsExpiryReconfirmation(false, deadline));
    }

    private MarketService.Listing listingAt(String status, Instant expiry) {
        return new MarketService.Listing(listing, account, "fixture", "consumable", ORE, null, null,
                1, 10, status, expiry, 0, 1, null, null, 0);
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
        assertEquals(4, offer.quantity());
        assertEquals(-1, offer.sellerSlot());
        assertNull(offer.listedAt());
        assertEquals(0, offer.proceeds());
        assertEquals("ACTIVE", offer.status());
    }

    @Test
    public void oldMarketTooltipDetailsAndIconSurvivePublicAndSellerViews() throws IOException {
        MinecraftServer.init();
        var itemId = "test-market-armor";
        var gear = UUID.randomUUID();
        var definitions = StorageTransportFixture.masterDataWithItems(List.of(com.google.gson.JsonParser.parseString("""
                {"schemaVersion":1,"id":"%s","name":"出品テスト","category":"EQUIPMENT","maxStack":1,
                 "icon":"IRON_HELMET","customModelData":1234,"iconGlint":true,
                 "equipment":{"transcendence":[{"rank":1,"overrides":{"name":"超越テスト品"}}]}}
                """.formatted(itemId)).getAsJsonObject())).refresh();
        replies.add(new AstralApi.Reply(200, """
                [{"listingId":"%s","sellerAccountId":"%s","sellerAccountName":"出品者名","sellerAccountSlotIndex":2,
                  "itemCategory":"equipment","itemId":"%s","instanceId":"%s",
                  "equipmentInstance":{"equipmentInstanceId":"%s","itemId":"%s","transcendenceRank":1},
                  "quantity":3,"remainingQuantity":2,"unitPrice":12,"status":"ACTIVE",
                  "listedAt":"2026-12-03T01:45:00Z","expiresAt":"2099-04-01T00:00:00Z","pendingProceeds":12}]
                """.formatted(listing, account, itemId, gear, gear, itemId)));
        replies.add(new AstralApi.Reply(200, """
                {"usedListingSlotCount":2,"maxListingSlotCount":3,"activeListingCount":1,"completedTradeCount":8,"tier":"1"}
                """));
        var result = market.listings(account, true, 1);
        var offer = result.listings().getFirst();
        assertEquals(3, offer.quantity());
        assertEquals(2, offer.remaining());
        assertEquals(2, offer.sellerSlot());
        var menus = new MarketMenus(MessageCatalog.load(Path.of("."), ""));
        var display = menus.listing(null, "ja", definitions, true, offer, true);
        assertEquals(Material.IRON_HELMET, display.material());
        assertEquals(1, display.amount());
        assertEquals(List.of(1234f), display.get(DataComponents.CUSTOM_MODEL_DATA).floats());
        assertEquals(Boolean.TRUE, display.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE));
        var serializer = PlainTextComponentSerializer.plainText();
        String baseName = serializer.serialize(display.get(DataComponents.CUSTOM_NAME));
        assertTrue(baseName, baseName.contains("超越テスト品"));
        assertTrue(lore(display).containsAll(List.of("出品者　出品者名#2", "出品数　3 個", "残り　2 個",
                "残り合計　24 Gold", "出品日時　2026/12/03 10:45", "状態　出品中", "未受取の売上　12 Gold")));
        assertTrue(lore(menus.summary("ja", 100, result)).containsAll(List.of(
                "出品枠　2 / 3", "出品中　1", "取引実績　8 件", "現在Tier　1", "所持 Gold　100")));

        var mismatch = new MarketService.Listing(offer.id(), offer.seller(), offer.sellerName(), offer.category(),
                offer.itemId(), UUID.randomUUID(), offer.equipment(), offer.remaining(), offer.unitPrice(),
                "SOLD", offer.expiry(), 12, offer.quantity(), offer.listedAt(), "EXPIRED_AFTER_PARTIAL_SALE", 2);
        var mismatchedDisplay = menus.listing(null, "ja", definitions, true, mismatch, true);
        assertTrue(serializer.serialize(mismatchedDisplay.get(DataComponents.CUSTOM_NAME)).contains("出品テスト"));
        assertEquals(display.get(DataComponents.CUSTOM_MODEL_DATA), mismatchedDisplay.get(DataComponents.CUSTOM_MODEL_DATA));
        assertTrue(lore(mismatchedDisplay).contains("未売却分の取り下げ理由　掲載期限切れ"));

        var absent = menus.listing(null, "ja", StorageTransportFixture.masters(), false, offer, false);
        assertEquals(Material.CHEST, absent.material());
        assertEquals("未解決の出品アイテム", serializer.serialize(absent.get(DataComponents.CUSTOM_NAME)));
        assertTrue(lore(absent).contains("クリックして購入確認へ進みます。"));
    }

    @Test
    public void saleDraftUsesTheSelectedQuantityAndPriceInsteadOfTheOwnedStack() throws IOException {
        MinecraftServer.init();
        var row = new InventoryStore.Entry(UUID.randomUUID(), "BAG", 1, ORE, "consumable",
                null, null, 9, null, null);
        var menus = new MarketMenus(MessageCatalog.load(Path.of("."), ""));
        var stack = menus.draft(null, "ja", StorageTransportFixture.masters(), row, null, false, 3);
        assertEquals(3, stack.amount());
        assertTrue(lore(stack).contains("出品予定数　3 個"));
        var price = menus.draftPrice("ja", 50, 3, 25, 500, new MarketService.Quote(55, 40, 80), true);
        assertTrue(lore(price).containsAll(List.of("合計　150 Gold", "出品可能　25〜500 Gold / 個",
                "おすすめ価格　55 Gold / 個", "相場の参考帯　40〜80 Gold / 個", "クリックして価格を設定します。")));
    }

    private static List<String> lore(ItemStack item) {
        return item.get(DataComponents.LORE).stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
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
                item, instance, null, 2, 5, "ACTIVE", Instant.parse("2099-04-01T00:00:00Z"), 0, 2, null, null, -1);
    }

    private String receipt() {
        return "{\"listingId\":\"%s\",\"sellerAccountId\":\"%s\"}".formatted(listing, account);
    }
}
