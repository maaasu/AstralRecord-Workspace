package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public final class InventoryReceivedStacksTest {
    private static final UUID PLAYER = UUID.randomUUID();
    private static final UUID ACCOUNT = UUID.randomUUID();
    private static final UUID BAG = UUID.randomUUID();
    private static final UUID OPERATION = UUID.randomUUID();

    @Test
    public void splitNewStackAcrossAdditionalSavedSlots() throws IOException {
        Entry incoming = stack(null, "ore", 127, "{\"source\":\"trade\"}");
        View before = bag(List.of());
        View after = bag(List.of(incoming));
        var first = InventoryReceivedStacks.split(before, after, OPERATION);
        var replay = InventoryReceivedStacks.split(before, after, OPERATION);
        var rows = first.container("BAG").rows();
        assertEquals(List.of(64L, 63L), rows.stream().map(Entry::quantity).toList());
        assertEquals(List.of(1, 2), rows.stream().map(Entry::slot).toList());
        assertEquals(incoming.id(), rows.getFirst().id());
        assertNotEquals(incoming.id(), rows.getLast().id());
        assertEquals(incoming.metadata(), rows.getLast().metadata());
        assertEquals(incoming.updatedAt(), rows.getFirst().updatedAt());
        assertNull(rows.getLast().updatedAt());
        assertEquals(rows, replay.container("BAG").rows());
        assertEquals(2, first.bagCapacity());
    }

    @Test
    public void fillsMatchingPartialStacksBeforeAddingAnyRow() throws IOException {
        Entry first = stack(1, "ore", 63, null);
        Entry second = stack(2, "ore", 63, null);
        var before = bag(List.of(first, second));
        var after = bag(List.of(first.withVersion("new").at(new InventoryStore.Slot("BAG", 1), 65, first.id()), second));
        var adjusted = InventoryReceivedStacks.split(before, after, OPERATION);
        assertEquals(List.of(64L, 64L), adjusted.container("BAG").rows().stream().map(Entry::quantity).toList());
        assertEquals(List.of(first.id(), second.id()), adjusted.container("BAG").rows().stream().map(Entry::id).toList());
        assertEquals("new", adjusted.row(first.id()).updatedAt());
    }

    @Test
    public void preservesLegacyOversizedQuantityAndDoesNotCrossMetadataOrCategory() throws IOException {
        Entry oversized = stack(1, "ore", 100, null);
        Entry matching = stack(2, "ore", 63, null);
        Entry metadata = stack(3, "ore", 63, "{\"quality\":2}");
        Entry category = row("BAG", 4, "ore", "consumable", null, 63, null);
        var before = bag(List.of(oversized, matching, metadata, category));
        var after = bag(List.of(oversized.at(new InventoryStore.Slot("BAG", 1), 106, oversized.id()),
                matching, metadata, category));
        var adjusted = InventoryReceivedStacks.split(before, after, OPERATION);
        assertEquals(List.of(100L, 64L, 63L, 63L, 5L),
                adjusted.container("BAG").rows().stream().map(Entry::quantity).toList());
        assertEquals(oversized, adjusted.row(oversized.id()));
        assertEquals(metadata, adjusted.row(metadata.id()));
        assertEquals(category, adjusted.row(category.id()));
    }

    @Test
    public void leavesEquipmentCurrenciesAndUnchangedOverstacksAlone() throws IOException {
        Entry unchanged = stack(1, "ore", 999, null);
        Entry equipment = row("BAG", 2, "blade", "equipment", UUID.randomUUID(), 1, null);
        Entry oldBagCurrency = row("BAG", 3, "coin", "currency", null, 4, null);
        Entry oldCurrency = row("CURRENCY", null, "coin", "currency", null, 80, null);
        Entry newCurrency = row("CURRENCY", null, "coin", "currency", null, 145, null);
        Entry newBagCurrency = row("BAG", 3, "coin", "currency", null, 7, null);
        var before = view(List.of(unchanged, oldBagCurrency), List.of(oldCurrency));
        var after = view(List.of(unchanged, equipment, newBagCurrency), List.of(newCurrency));

        var actual = InventoryReceivedStacks.split(before, after, OPERATION);
        assertSame(after, actual);
        assertEquals(equipment.instanceId(), actual.row(equipment.id()).instanceId());
        assertEquals(145, actual.container("CURRENCY").rows().getFirst().quantity());
    }

    @Test
    public void capsStackAllocationForHugeRowsWithoutLosingAnyQuantity() throws IOException {
        Entry incoming = stack(1, "ore", Long.MAX_VALUE, null);
        var actual = InventoryReceivedStacks.split(bag(List.of()), bag(List.of(incoming)), OPERATION);
        var rows = actual.container("BAG").rows();
        assertTrue(rows.size() > 1);
        assertTrue(rows.size() < 1000);
        assertEquals(rows.size(), new HashSet<>(rows.stream().map(Entry::id).toList()).size());
        assertEquals(Long.MAX_VALUE, rows.stream().mapToLong(Entry::quantity).sum());
        assertTrue(rows.stream().skip(1).allMatch(entry -> entry.quantity() <= 64));
    }

    @Test
    public void usesDisplayLimitAndDefaultsMissingDefinitionsToOne() throws IOException {
        Entry hugeLimit = stack(1, "oversized-definition", 100, null);
        Entry missingLimit = stack(2, "missing", 3, null);
        var after = bag(List.of(hugeLimit, missingLimit));
        var actual = InventoryReceivedStacks.split(bag(List.of()), after, OPERATION);
        var rows = actual.container("BAG").rows();
        assertEquals(List.of(99L, 1L), rows.stream().filter(row -> row.itemId().equals("oversized-definition"))
                .map(Entry::quantity).toList());
        assertEquals(List.of(1L, 1L, 1L), rows.stream().filter(row -> row.itemId().equals("missing"))
                .map(Entry::quantity).toList());
    }

    private static View bag(List<Entry> bag) throws IOException {
        return view(bag, List.of());
    }

    private static View view(List<Entry> bag, List<Entry> currencies) throws IOException {
        var containers = new HashMap<String, Container>();
        containers.put("BAG", new Container(BAG, "BAG", null, null, "bag-version", bag));
        if (!currencies.isEmpty())
            containers.put("CURRENCY", new Container(UUID.randomUUID(), "CURRENCY", null, null, "currency-version", currencies));
        return new View(PLAYER, ACCOUNT, 1, 1, "novice", InventoryReceivedStacksTest::definition,
                containers, Map.of(), Map.of(), 1);
    }

    private static JsonObject definition(String item) {
        var master = new JsonObject();
        if (item.equals("ore")) master.addProperty("maxStack", 64);
        if (item.equals("oversized-definition")) master.addProperty("maxStack", 1000);
        return master;
    }

    private static Entry stack(Integer slot, String item, long quantity, String metadata) {
        return row("BAG", slot, item, "material", null, quantity, metadata);
    }

    private static Entry row(String container, Integer slot, String item, String category, UUID instance,
                             long quantity, String metadata) {
        return new Entry(UUID.randomUUID(), container, slot, item, category, instance,
                instance == null ? null : "EQUIPMENT", quantity, metadata, "row-version", null);
    }
}
