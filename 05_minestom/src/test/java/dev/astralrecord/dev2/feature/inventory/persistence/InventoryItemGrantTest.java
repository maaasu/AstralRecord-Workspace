package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class InventoryItemGrantTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final JsonObject MATERIAL = item("ore", "material", 8);
    private static final JsonObject BLADE = JsonParser.parseString("""
            {"id":"sword","category":"equipment","maxStack":1,
             "equipment":{"slot":"WEAPON","durability":{"max":20},"rune":{"maxSlots":"1~2"},"stats":[
               {"status":"ATTACK_DAMAGE","value":{"min":"4.5","max":"8"}},
               {"status":"MAX_HP","value":{"min":"10","max":"10"},
                "random":{"offsetMin":-1,"offsetMax":1,"step":0.5}},
               {"status":"DEFENSE","value":"2","random":{"offsetMin":0,"offsetMax":0,"step":1,"zeroChance":1}}
             ]}}
            """).getAsJsonObject();

    @Test
    public void regularGrantFillsExistingStacksAndOnlyUnlockedSlots() throws Exception {
        var first = row("BAG", 1, "ore", "material", 6);
        var overflow = row("BAG", 5, "ore", "material", 3);
        var original = view(Map.of("BAG", container("BAG", 2, first, overflow)), 5);
        var granted = InventoryItemGrant.grant(original, MATERIAL, 40);
        assertEquals(10, granted.amount());
        assertEquals(8, granted.view().row(first.id()).quantity());
        assertEquals(3, granted.view().row(overflow.id()).quantity());
        assertEquals(8, granted.view().entryAt(new InventoryStore.Slot("BAG", 2)).quantity());
        assertEquals(6, original.row(first.id()).quantity());
    }

    @Test
    public void currencyRemainsIndependentOfBagAndDoesNotOverflow() throws Exception {
        var existing = row("CURRENCY", 1, "coin", "currency", Long.MAX_VALUE - 6);
        var duplicate = row("CURRENCY", 2, "coin", "currency", 4);
        var original = view(Map.of("CURRENCY", container("CURRENCY", null, existing, duplicate)), 0);
        var granted = InventoryItemGrant.grant(original, item("coin", "currency", 1), 8);
        assertEquals(2, granted.amount());
        assertEquals(Long.MAX_VALUE, granted.view().row(existing.id()).quantity());
        assertNull(granted.view().row(duplicate.id()));
        assertNull(granted.view().container("BAG"));
    }

    @Test
    public void remoteOrbGrantUsesStorageAndRetainsTheLegacyAcquisitionMetadata() throws Exception {
        var token = row("CURRENCY", null, "99a00023", "currency", 1);
        var original = view(Map.of("CURRENCY", container("CURRENCY", null, token)), 0);
        var type = item("orb", "orb", 2);
        var stored = InventoryItemGrant.grant(original, type, 20);
        var row = stored.view().container("STORAGE").rows().getFirst();
        assertEquals(20, stored.amount());
        assertTrue(JsonParser.parseString(row.metadata()).getAsJsonObject().has("acquiredAt"));
        var increased = InventoryItemGrant.grant(stored.view(), type, 3);
        assertEquals(row.id(), increased.view().container("STORAGE").rows().getFirst().id());
        assertEquals(23, increased.view().row(row.id()).quantity());
        assertEquals(row.metadata(), increased.view().row(row.id()).metadata());
        assertNull(increased.view().container("BAG"));
    }

    @Test
    public void newEquipmentIsSavedWithItsBagRowAndRollsAfterAnImmediateUpgrade() throws Exception {
        var original = view(Map.of(), 2);
        var granted = InventoryItemGrant.grant(original, BLADE, 3);
        assertEquals(2, granted.amount());
        var bag = granted.view().container("BAG");
        var blade = bag.rows().getFirst();
        assertNotEquals(blade.instanceId(), bag.rows().getLast().instanceId());
        var created = granted.view().equipmentInstance(blade.instanceId());
        assertEquals(original.accountId(), InventoryStore.uuid(created, "accountId"));
        assertEquals(20, created.get("durabilityMax").getAsInt());
        assertTrue(List.of(1, 2).contains(created.get("runeMaxSlots").getAsInt()));
        assertNull(InventoryStore.text(created, "updatedAt"));
        var rolls = created.getAsJsonArray("statRolls");
        var range = rolls.get(0).getAsJsonObject();
        assertEquals("4.5", InventoryStore.text(range, "min"));
        assertEquals("8", InventoryStore.text(range, "max"));
        var random = rolls.get(1).getAsJsonObject();
        assertEquals(InventoryStore.text(random, "min"), InventoryStore.text(random, "max"));
        assertTrue(List.of("9", "9.5", "10", "10.5", "11").contains(InventoryStore.text(random, "min")));
        assertEquals("0", InventoryStore.text(rolls.get(2).getAsJsonObject(), "min"));

        created.addProperty("enhanceLevel", 1);
        var changed = granted.view().withEquipment(blade.instanceId(), created);
        var payload = InventoryStoreSnapshot.payload(original, changed);
        var individual = byId(payload.getAsJsonArray("equipment"), "equipmentInstanceId", blade.instanceId());
        assertTrue(individual.get("isNew").getAsBoolean());
        assertEquals(1, individual.get("enhanceLevel").getAsInt());
        assertEquals(rolls, individual.getAsJsonArray("statRolls"));
        var section = payload.getAsJsonArray("inventories").get(0).getAsJsonObject();
        assertEquals(blade.instanceId(), InventoryStore.uuid(
                byId(section.getAsJsonArray("entries"), "inventoryEntryId", blade.id()), "instanceId"));
    }

    @Test
    public void savesNewEquipmentWithoutDurabilityAsNulls() throws IOException {
        var original = view(Map.of(), 1);
        var model = BLADE.deepCopy();
        model.getAsJsonObject("equipment").remove("durability");
        var granted = InventoryItemGrant.grant(original, model, 1).view();
        var instance = granted.container("BAG").rows().getFirst().instanceId();
        var payload = InventoryStoreSnapshot.payload(original, granted);
        var write = byId(payload.getAsJsonArray("equipment"), "equipmentInstanceId", instance);
        assertTrue(write.get("isNew").getAsBoolean());
        assertTrue(write.get("durabilityMax").isJsonNull());
        assertTrue(write.get("durabilityValue").isJsonNull());
    }

    @Test
    public void discardBeforeTheFirstSaveNeverDeletesAnUnknownInstance() throws Exception {
        var original = view(Map.of("BAG", container("BAG", null)), 2);
        var granted = InventoryItemGrant.grant(original, BLADE, 1).view();
        var row = granted.container("BAG").rows().getFirst();
        var discarded = InventoryStore.discard(granted, Map.of(row.id(), 1L));
        assertTrue(InventoryStoreSnapshot.payload(original, discarded).isEmpty());
        var rebased = InventoryStoreRebase.merge(original, discarded, original);
        assertTrue(InventoryStoreSnapshot.payload(rebased.baseline(), rebased.contents()).isEmpty());
    }

    @Test
    public void rebaseKeepsNewEquipmentWhenAnIndependentRowVersionChanges() throws Exception {
        var other = row("BAG", 1, "ore", "material", 2);
        var original = view(Map.of("BAG", container("BAG", null, other)), 2);
        var granted = InventoryItemGrant.grant(original, BLADE, 1).view();
        var row = granted.entryAt(new InventoryStore.Slot("BAG", 2));
        var changed = other.at(new InventoryStore.Slot("BAG", 1), 5, other.id()).withVersion("new");
        var latest = original.withContainers(Map.of("BAG", original.container("BAG").withRows(List.of(changed))));
        var rebased = InventoryStoreRebase.merge(original, granted, latest);
        assertEquals(5, rebased.contents().row(other.id()).quantity());
        assertEquals("sword", rebased.contents().itemIds.get(row.instanceId()));
        var payload = InventoryStoreSnapshot.payload(rebased.baseline(), rebased.contents());
        assertTrue(byId(payload.getAsJsonArray("equipment"), "equipmentInstanceId", row.instanceId())
                .get("isNew").getAsBoolean());
    }

    @Test
    public void lostCreationAcknowledgementIsReusedBeforeSavingUpgradeAndDiscard() throws Exception {
        var wire = new StorageTransportFixture();
        var api = wire.connect(folder.getRoot().toPath());
        api.startCharacterRuntime();
        try {
            var lease = wire.join(api);
            var masters = StorageTransportFixture.masterData().refresh();
            var store = new InventoryStore(api);
            var memory = new InventoryMemory();
            var original = store.load(wire.playerId(), wire.accountId(), masters);
            memory.initialize(original);
            var blade = BLADE.deepCopy();
            blade.addProperty("id", StorageTransportFixture.BLADE);
            var granted = InventoryItemGrant.grant(memory.view(), blade, 2).view();
            var keep = granted.container("BAG").rows().getFirst();
            var discard = granted.container("BAG").rows().getLast();
            memory.replace(memory.view(), granted);

            wire.loseNextAcknowledgementAndLookup();
            assertThrows(IOException.class, () -> memory.saveOne(store, lease, masters));
            var instance = granted.equipmentInstance(keep.instanceId());
            var rolls = instance.getAsJsonArray("statRolls");
            instance.addProperty("enhanceLevel", 2);
            var later = InventoryStore.discard(granted.withEquipment(keep.instanceId(), instance),
                    Map.of(discard.id(), 1L));
            memory.replace(granted, later);

            memory.saveOne(store, lease, masters);
            assertEquals(1, wire.postCount());
            assertEquals(List.of(wire.postedSnapshotIds().getFirst(), wire.postedSnapshotIds().getFirst()),
                    wire.probedSnapshotIds());
            assertTrue(memory.dirty());
            memory.saveOne(store, lease, masters);
            assertFalse(memory.dirty());
            assertEquals(2, wire.commitCount());
            var updated = byId(wire.lastPostedSnapshot().getAsJsonArray("equipment"),
                    "equipmentInstanceId", keep.instanceId());
            assertFalse(updated.has("isNew"));
            assertNotNull(InventoryStore.text(updated, "expectedUpdatedAt"));
            assertEquals(discard.instanceId().toString(), wire.lastPostedSnapshot()
                    .getAsJsonArray("deletedEquipmentInstanceIds").get(0).getAsString());

            wire.join(api);
            var rejoined = store.load(wire.playerId(), wire.accountId(), masters);
            assertEquals(List.of(keep.id()), rejoined.container("BAG").rows().stream().map(Entry::id).toList());
            assertNull(rejoined.equipmentInstance(discard.instanceId()));
            var confirmed = rejoined.equipmentInstance(keep.instanceId());
            assertEquals(2, confirmed.get("enhanceLevel").getAsInt());
            assertEquals(rolls, confirmed.getAsJsonArray("statRolls"));
        } finally {
            api.stopCharacterRuntime();
        }
    }

    private static View view(Map<String, Container> containers, int limit) throws IOException {
        return new View(UUID.randomUUID(), UUID.randomUUID(), 1, 1, "test",
                id -> "sword".equals(id) ? BLADE : MATERIAL, containers, Map.of(), Map.of(), limit);
    }

    private static Container container(String type, Integer capacity, Entry... rows) {
        return new Container(UUID.randomUUID(), type, capacity, null, "old", List.of(rows));
    }

    private static Entry row(String type, Integer slot, String id, String category, long quantity) {
        return new Entry(UUID.randomUUID(), type, slot, id, category, null, null, quantity, null, "old");
    }

    private static JsonObject item(String id, String category, int maxStack) {
        var item = new JsonObject();
        item.addProperty("id", id);
        item.addProperty("category", category);
        item.addProperty("maxStack", maxStack);
        return item;
    }

    private static JsonObject byId(JsonArray rows, String key, UUID id) {
        return rows.asList().stream().map(raw -> raw.getAsJsonObject())
                .filter(row -> id.equals(InventoryStore.uuid(row, key))).findFirst().orElseThrow();
    }
}
