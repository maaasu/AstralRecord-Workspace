package dev.astralrecord.dev2.feature.currency;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import dev.astralrecord.dev2.feature.currency.GoldCurrency.Denomination;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class CurrencyMenusTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void currencyDepositPreservesUnselectedStacksAndMergesLegacyGold() throws Exception {
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(temporary.getRoot().toPath());
        var masters = StorageTransportFixture.masterData().refresh();
        var view = new InventoryStore(api).load(fixture.playerId(), fixture.accountId(), masters);
        var source = row("BAG", 1, "99a00001", "currency", 15);
        var hotbar = row("HOTBAR", 2, "gold", "currency", 12);
        var legacyOffhand = row("HOTBAR", 10, "gold", "currency", 4);
        var stock = row("CURRENCY", null, "ast_gold", "currency", 3);
        var ore = row("BAG", 2, "ore", "material", 3);
        var initial = view.withContainers(Map.of("BAG", container("BAG", source, ore),
                "HOTBAR", container("HOTBAR", hotbar, legacyOffhand), "CURRENCY", container("CURRENCY", stock)));

        var part = GoldCurrency.deposit(initial, source.id(), 8, false, UUID.randomUUID());
        assertEquals(11, GoldCurrency.count(part, Denomination.NUGGET));
        assertEquals(7, part.row(source.id()).quantity());
        assertEquals(12, part.row(hotbar.id()).quantity());
        assertEquals(15, initial.row(source.id()).quantity());

        var all = GoldCurrency.deposit(part, hotbar.id(), 0, true, UUID.randomUUID());
        assertEquals(30, GoldCurrency.count(all, Denomination.NUGGET));
        assertNull(all.row(source.id()));
        assertNull(all.row(hotbar.id()));
        assertEquals(4, all.row(legacyOffhand.id()).quantity());
        assertEquals(3, all.row(ore.id()).quantity());

        var overflow = initial.withContainers(Map.of("CURRENCY", container("CURRENCY",
                stock.withQuantity(Long.MAX_VALUE))));
        assertThrows(IOException.class, () -> GoldCurrency.deposit(overflow, source.id(), 1, false, UUID.randomUUID()));
        assertEquals(15, overflow.row(source.id()).quantity());
    }

    private static Container container(String type, Entry... rows) {
        return new Container(UUID.randomUUID(), type, null, null, "old", List.of(rows));
    }

    private static Entry row(String type, Integer slot, String itemId, String category, long quantity) {
        return new Entry(UUID.randomUUID(), type, slot, itemId, category, null, null, quantity, null, "old");
    }
}
