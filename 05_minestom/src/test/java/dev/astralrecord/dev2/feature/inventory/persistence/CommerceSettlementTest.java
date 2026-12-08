package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.feature.sell.SellSettlement;
import dev.astralrecord.dev2.feature.shop.ShopCatalog;
import dev.astralrecord.dev2.feature.shop.ShopSettlement;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public final class CommerceSettlementTest {
    private static final String VERSION = "2026-12-05T01:00:00";
    private final UUID player = UUID.randomUUID();
    private final UUID account = UUID.randomUUID();
    private final UUID operation = UUID.randomUUID();

    @Test
    public void goldExchangeIncludesOldIdsAndKeepsOtherCurrencies() throws Exception {
        var other = entry("CURRENCY", null, "astrald", "currency", 20);
        var view = inventory(3, null, other, entry("CURRENCY", null, "gold", "currency", 11),
                entry("CURRENCY", null, "ast_gold", "currency", 9),
                entry("CURRENCY", null, "gold_ingot", "currency", 1));
        var combined = GoldCurrency.exchange(view, GoldCurrency.Denomination.NUGGET, true, true, operation);
        var broken = GoldCurrency.exchange(combined, GoldCurrency.Denomination.INGOT, false, false, UUID.randomUUID());

        assertEquals(120, GoldCurrency.balance(combined));
        assertEquals(120, GoldCurrency.balance(broken));
        assertEquals(0, GoldCurrency.count(combined, GoldCurrency.Denomination.NUGGET));
        assertEquals(12, GoldCurrency.count(broken, GoldCurrency.Denomination.COIN));
        assertEquals(other, broken.row(other.id()));
        assertEquals(20, GoldCurrency.count(view, GoldCurrency.Denomination.NUGGET));
        assertThrows(IOException.class, () -> GoldCurrency.change(broken, Long.MAX_VALUE, UUID.randomUUID()));
    }

    @Test
    public void shopCreditsProductAndDebitsGoldAndMaterialsInOneSnapshot() throws Exception {
        var material = entry("HOTBAR", 2, "ore", "material", 8);
        var view = inventory(4, null, material, entry("CURRENCY", null, "99a00001", "currency", 100));
        var product = new ShopCatalog.Product("drink", "drink", "consumable", 2, 1, 0, 4,
                List.of(new ShopCatalog.Cost("ore", "material", 3)), true);

        var changed = ShopSettlement.purchase(view, product, consumable(), 2, operation);
        assertEquals(92, GoldCurrency.balance(changed));
        assertEquals(2, changed.row(material.id()).quantity());
        assertEquals(4, changed.container("BAG").rows().getFirst().quantity());
        assertEquals(3, InventoryStoreSnapshot.payload(view, changed).getAsJsonArray("inventories").size());
        assertEquals(100, GoldCurrency.balance(view));
        assertEquals(8, view.row(material.id()).quantity());
    }

    @Test
    public void shopDeclinesMissingFundsOrFullBagWithoutChangingHoldings() throws Exception {
        var filler = entry("BAG", 1, "ore", "material", 2);
        var view = inventory(1, null, filler, entry("CURRENCY", null, "99a00001", "currency", 4));
        var product = new ShopCatalog.Product("drink", "drink", "consumable", 1, 1, 0, 4,
                List.of(), true);

        var capacity = assertThrows(ShopSettlement.Rejected.class,
                () -> ShopSettlement.purchase(view, product, consumable(), 1, operation));
        assertEquals("P_5935", capacity.key());
        var funds = assertThrows(ShopSettlement.Rejected.class,
                () -> ShopSettlement.purchase(view, product, consumable(), 2, operation));
        assertEquals("P_5931", funds.key());
        assertEquals(4, GoldCurrency.balance(view));
        assertEquals(filler, view.container("BAG").rows().getFirst());
    }

    @Test
    public void equipmentExchangeConsumesOldInstanceAndSavesNewRollInSameSnapshot() throws Exception {
        var oldId = UUID.randomUUID();
        var old = new Entry(UUID.randomUUID(), "BAG", 1, "old_blade", "equipment", oldId, "EQUIPMENT",
                1, null, VERSION);
        var equipment = blade();
        var view = inventory(1, equipment, old).withInstances(Map.of(oldId, instance(oldId, false)));
        var preset = new InventoryStore.Preset(UUID.randomUUID(), "控え", false);
        var savedSlot = new InventoryStore.Slot("HEAD", 0);
        var referenced = view.withState(view.containers,
                Map.of(preset.id(), new InventoryStore.Loadout(preset, VERSION, Map.of(savedSlot, oldId))),
                view.discardedEquipment, view.discardedPets);
        var product = new ShopCatalog.Product("blade", "blade", "equipment", 1, 1, 0, 0,
                List.of(new ShopCatalog.Cost("old_blade", "equipment", 1)), true);

        var changed = ShopSettlement.purchase(referenced, product, equipment, 1, operation);
        var row = changed.container("BAG").rows().getFirst();
        var fresh = changed.equipmentInstance(row.instanceId());
        assertNotEquals(oldId, row.instanceId());
        assertEquals("blade", row.itemId());
        assertEquals(80, fresh.get("durabilityMax").getAsInt());
        assertEquals(1, fresh.get("runeMaxSlots").getAsInt());
        assertEquals("5", fresh.getAsJsonArray("statRolls").get(0).getAsJsonObject().get("min").getAsString());

        var body = InventoryStoreSnapshot.payload(referenced, changed);
        var created = body.getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertEquals(row.instanceId().toString(), created.get("equipmentInstanceId").getAsString());
        assertEquals("blade", created.get("itemId").getAsString());
        assertTrue(created.get("isNew").getAsBoolean());
        assertEquals(oldId.toString(), body.getAsJsonArray("deletedEquipmentInstanceIds").get(0).getAsString());
        var savedPreset = body.getAsJsonArray("loadouts").get(0).getAsJsonObject();
        assertEquals(preset.id().toString(), savedPreset.get("equipmentLoadoutId").getAsString());
        assertTrue(savedPreset.getAsJsonArray("slots").isEmpty());
    }

    @Test
    public void purchaseWithoutDurabilityUsesNullInTheSnapshot() throws Exception {
        var equipment = blade();
        equipment.getAsJsonObject("equipment").remove("durability");
        var view = inventory(1, equipment);
        var product = new ShopCatalog.Product("blade", "blade", "equipment", 1, 1, 0, 0, List.of(), true);

        var changed = ShopSettlement.purchase(view, product, equipment, 1, operation);
        var created = InventoryStoreSnapshot.payload(view, changed).getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertTrue(created.get("durabilityMax").isJsonNull());
        assertTrue(created.get("durabilityValue").isJsonNull());
    }

    @Test
    public void protectedEquipmentCannotPayAndStorageRequiresTheRemoteToken() throws Exception {
        var oldId = UUID.randomUUID();
        var old = new Entry(UUID.randomUUID(), "STORAGE", 1, "old_blade", "equipment", oldId, "EQUIPMENT",
                1, null, VERSION);
        var token = entry("CURRENCY", null, "99a00010", "currency", 1);
        var product = new ShopCatalog.Product("drink", "drink", "consumable", 1, 1, 0, 0,
                List.of(new ShopCatalog.Cost("old_blade", "equipment", 1)), true);
        var noToken = inventory(1, null, old).withInstances(Map.of(oldId, instance(oldId, false)));
        var protectedView = inventory(1, null, old, token).withInstances(Map.of(oldId, instance(oldId, true)));
        var eligible = inventory(1, null, old, token).withInstances(Map.of(oldId, instance(oldId, false)));

        for (var view : List.of(noToken, protectedView)) {
            assertEquals("P_5931", assertThrows(ShopSettlement.Rejected.class,
                    () -> ShopSettlement.purchase(view, product, consumable(), 1, operation)).key());
            assertEquals(old, view.row(old.id()));
        }
        var after = ShopSettlement.purchase(eligible, product, consumable(), 1, operation);
        assertNull(after.row(old.id()));
        assertEquals(token, after.row(token.id()));
        assertEquals(oldId.toString(),
                InventoryStoreSnapshot.payload(eligible, after).getAsJsonArray("deletedEquipmentInstanceIds")
                        .get(0).getAsString());
    }

    @Test
    public void sellingCreditAndRemovalShareTheSnapshotWhileUnsellableRowsRemain() throws Exception {
        var sellable = entry("BAG", 1, "ore", "material", 5);
        var unsellable = entry("BAG", 2, "key", "material", 1);
        var view = inventory(2, null, sellable, unsellable);
        var masters = saleMasters();
        assertEquals("P_5605", assertThrows(SellSettlement.Rejected.class,
                () -> SellSettlement.sell(view, masters, Map.of(unsellable.id(), 1L), operation)).key());

        var changed = SellSettlement.sell(view, masters, Map.of(sellable.id(), 3L), operation);
        assertEquals(21, GoldCurrency.balance(changed));
        assertEquals(2, changed.row(sellable.id()).quantity());
        assertEquals(unsellable, changed.row(unsellable.id()));
        assertEquals(2, InventoryStoreSnapshot.payload(view, changed).getAsJsonArray("inventories").size());
        assertEquals(5, view.row(sellable.id()).quantity());
    }

    @Test
    public void sellPreviewCombinesStacksButKeepsTheSameTotalAndSourceRows() throws Exception {
        var first = entry("BAG", 1, "ore", "material", 5);
        var second = entry("HOTBAR", 2, "ore", "material", 8);
        var view = inventory(3, null, first, second);
        var selected = new java.util.LinkedHashMap<UUID, Long>();
        selected.put(first.id(), 3L);
        selected.put(second.id(), 7L);
        var masters = saleMasters();

        assertEquals(List.of(new SellSettlement.PreviewLine(first, 10, 70)),
                SellSettlement.previewLines(view, masters, selected));
        assertEquals(new SellSettlement.Total(10, 70), SellSettlement.total(view, masters, selected));
        assertEquals(5, view.row(first.id()).quantity());
        assertEquals(8, view.row(second.id()).quantity());
    }

    @Test
    public void astraldShopUsesLegacyTenderAndCreditsCurrencyInsteadOfBag() throws Exception {
        var legacy = entry("CURRENCY", null, "astrald", "currency", 300);
        var view = inventory(1, null, legacy, entry("BAG", 1, "ore", "material", 64));
        var product = new ShopCatalog.Product("token", "99a00010", "currency", 1, 1, 0, 0,
                List.of(new ShopCatalog.Cost("99a00008", "currency", 300)), true);
        var item = json("""
                {"id":"99a00010","category":"currency","maxStack":1}
                """);

        var after = ShopSettlement.purchase(view, product, item, 1, operation);
        assertNull(after.row(legacy.id()));
        assertEquals("99a00010", after.container("CURRENCY").rows().getFirst().itemId());
        assertEquals(view.container("BAG"), after.container("BAG"));
        assertEquals(1, InventoryStoreSnapshot.payload(view, after).getAsJsonArray("inventories").size());
    }

    @Test
    public void catalogMergesDirectAndRecipeCostsAndKeepsNpcOnlyShopsOutOfTheCommand() throws Exception {
        var publicShop = json("""
                {"schemaVersion":1,"type":"SHOP","id":"public_shop","name":"&6交換 店","mode":"EXCHANGE",
                 "items":[{"id":"key","itemId":{"ref":"item:key"},"category":"material","page":2,"slot":3,
                 "priceGold":2,"recipeId":{"ref":"recipe:key_recipe"},
                 "requiredItems":[{"itemId":"item:ore","category":"material","amount":1}]}]}
                """);
        var npcShop = json("""
                {"schemaVersion":1,"type":"SHOP","id":"npc_shop","name":"&6窓口","access":"NPC_ONLY","items":[]}
                """);
        var recipe = json("""
                {"schemaVersion":1,"type":"RECIPE","category":"SHOP","id":"key_recipe","requiredCurrency":5,
                 "ingredients":[{"itemId":{"ref":"item:ore"},"amount":3}]}
                """);
        var masters = readMasters(Map.of("45.features.shop/v1.public_shop.yml", publicShop,
                "45.features.shop/v1.npc_shop.yml", npcShop, "85.shared.recipe/v1.key_recipe.yml", recipe));
        assertEquals(List.of("public_shop", "交換 店"), ShopCatalog.suggestions(masters));
        assertNull(ShopCatalog.commandShop(masters, "npc_shop"));
        assertEquals("npc_shop", ShopCatalog.npcShop(masters, "npc_shop").id());
        var shop = ShopCatalog.commandShop(masters, "交換  店");
        assertTrue(shop.exchange());
        var product = shop.products().getFirst();
        assertTrue(product.available());
        assertEquals(7, product.gold());
        assertEquals(List.of(new ShopCatalog.Cost("ore", "material", 4)), product.costs());
        assertEquals(2, product.page());
        assertEquals(3, product.slot());
    }

    private View inventory(int capacity, JsonObject equipment, Entry... entries) throws IOException {
        return new View(player, account, 1, 1, "novice",
                id -> equipment != null && "blade".equals(id) ? equipment : null,
                Map.of("BAG", holder("BAG", entries), "HOTBAR", holder("HOTBAR", entries),
                        "STORAGE", holder("STORAGE", entries), "CURRENCY", holder("CURRENCY", entries)),
                Map.of(), Map.of(), capacity);
    }

    private static Container holder(String type, Entry[] rows) {
        return new Container(UUID.randomUUID(), type, null, null, VERSION,
                Arrays.stream(rows).filter(row -> type.equals(row.container())).toList());
    }

    private static Entry entry(String type, Integer index, String id, String category, long quantity) {
        return new Entry(UUID.randomUUID(), type, index, id, category, null, null, quantity, null, VERSION);
    }

    private JsonObject instance(UUID id, boolean protect) {
        var gear = new JsonObject();
        gear.addProperty("equipmentInstanceId", id.toString());
        gear.addProperty("accountId", account.toString());
        gear.addProperty("itemId", "old_blade");
        gear.addProperty("isProtected", protect);
        gear.addProperty("updatedAt", VERSION);
        return gear;
    }

    private static JsonObject consumable() {
        return json("""
                {"id":"drink","category":"consumable","maxStack":64}
                """);
    }

    private static JsonObject blade() {
        return json("""
                {"id":"blade","category":"equipment","maxStack":1,"equipment":{
                 "slot":"WEAPON","stats":[{"status":"MELEE_ATTACK","value":5}],
                 "durability":{"max":80},"rune":{"maxSlots":{"random":"1~1"}}}}
                """);
    }

    private static MasterData.Snapshot saleMasters() throws IOException {
        return readMasters(Map.of());
    }

    private static MasterData.Snapshot readMasters(Map<String, JsonObject> definitions) throws IOException {
        UUID revision = UUID.randomUUID();
        return new MasterData(path -> {
            if (path.equals("master-data/health")) {
                var health = json("""
                        {"lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05T01:00:00Z"}
                        """);
                health.addProperty("lastSeedRunId", revision.toString());
                return health;
            }
            if (path.equals("master-data/runtime-filebase")) {
                var runtime = json("""
                        {"schemaVersion":1,"files":[]}
                        """);
                definitions.forEach((location, content) -> {
                    var file = new JsonObject();
                    file.addProperty("path", location);
                    file.addProperty("content", content.toString());
                    runtime.getAsJsonArray("files").add(file);
                });
                return runtime;
            }
            if (path.startsWith("Item/details")) return json("""
                    {"generation":"g","total":2,"items":[
                      {"master":{"schemaVersion":1,"id":"ore","saleValue":7}},
                      {"master":{"schemaVersion":1,"id":"key","saleValue":999,"unSellable":true}}
                    ]}
                    """);
            if (path.startsWith("Class/details") || path.startsWith("Skill/details")) return json("""
                    {"generation":"g","total":0,"items":[]}
                    """);
            if (path.equals("Mob?category=NPC")) return new JsonArray();
            throw new IOException(path);
        }).refresh();
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }
}
