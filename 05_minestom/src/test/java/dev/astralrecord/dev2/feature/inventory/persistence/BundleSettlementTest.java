package dev.astralrecord.dev2.feature.inventory.persistence;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.feature.item.BundleSettlement;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

public class BundleSettlementTest {
    @Test public void fixedGoldAndItemsAndConsumedBundleAreOnePlan() throws Exception {
        var bundle = new InventoryStore.Entry(UUID.randomUUID(), "HOTBAR", 2, "bundle", "bundle",
                null, null, 1, null, "version");
        var before = view(bundle, List.of());
        var definition = definition("""
                "gold":1500,"items":[{"itemId":"ore","amount":"3"},{"itemId":"ore","amount":1}]
                """);
        assertEquals(20, definition.waitTicks());
        var after = BundleSettlement.apply(before, bundle, definition, UUID.randomUUID());
        assertNull(after.row(bundle.id()));
        assertEquals(1500, GoldCurrency.balance(after));
        assertEquals(4, after.container("BAG").rows().getFirst().quantity());
        assertSame(bundle, before.row(bundle.id()));
        assertEquals(0, GoldCurrency.balance(before));
    }

    @Test public void fullBagOrOldApiPayloadCannotLoseBundleOrPayPartialGold() throws Exception {
        var bundle = new InventoryStore.Entry(UUID.randomUUID(), "HOTBAR", 2, "bundle", "bundle",
                null, null, 1, null, "version");
        var ore = new InventoryStore.Entry(UUID.randomUUID(), "BAG", 1, "ore", "material",
                null, null, 8, null, "version");
        var before = view(bundle, List.of(ore));
        var definition = definition("\"gold\":1500,\"items\":[{\"itemId\":\"ore\",\"amount\":1}]");
        assertThrows(IOException.class, () -> BundleSettlement.apply(before, bundle, definition, UUID.randomUUID()));
        assertEquals(0, GoldCurrency.balance(before));
        assertSame(bundle, before.row(bundle.id()));
        assertThrows(IOException.class, () -> definition("\"items\":[{\"itemId\":\"ore\"}]"));
        assertThrows(IOException.class, () -> definition("\"gold\":0,\"lootTableId\":\"unresolved\",\"items\":[{\"itemId\":\"ore\"}]"));
    }

    private static InventoryStore.View view(InventoryStore.Entry bundle, List<InventoryStore.Entry> bagRows) throws IOException {
        var ore = JsonParser.parseString("{\"id\":\"ore\",\"category\":\"material\",\"maxStack\":8}").getAsJsonObject();
        var hotbar = new InventoryStore.Container(UUID.randomUUID(), "HOTBAR", null, null, "version", List.of(bundle));
        var bag = new InventoryStore.Container(UUID.randomUUID(), "BAG", null, null, "version", bagRows);
        return new InventoryStore.View(UUID.randomUUID(), UUID.randomUUID(), 1, 1, "novice",
                Map.of("ore", ore)::get, Map.of("HOTBAR", hotbar, "BAG", bag), Map.of(), Map.of(), 1);
    }

    private static BundleSettlement.Definition definition(String fields) throws IOException {
        var master = JsonParser.parseString("{\"category\":\"bundle\",\"bundle\":{" + fields + "}}").getAsJsonObject();
        return BundleSettlement.fixedDefinition(master);
    }
}
