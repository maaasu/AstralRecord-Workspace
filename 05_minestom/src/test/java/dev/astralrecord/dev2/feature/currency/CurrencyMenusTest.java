package dev.astralrecord.dev2.feature.currency;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.currency.GoldCurrency.Denomination;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class CurrencyMenusTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @BeforeClass
    public static void start() {
        MinecraftServer.init();
    }

    @Test
    public void currencyListShowsZeroGoldAndKeepsQuantityBeyondTheStackLimit() throws Exception {
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(temporary.getRoot().toPath());
        var masters = StorageTransportFixture.masterData().refresh();
        var original = new InventoryStore(api).load(fixture.playerId(), fixture.accountId(), masters);
        var currency = container("CURRENCY",
                row("CURRENCY", 1, "99a00002", "currency", 12_345),
                row("CURRENCY", 2, "99a00007", "currency", 1));
        var view = original.withContainers(Map.of("CURRENCY", currency));
        var menus = new CurrencyMenus(api.messages());
        var menu = menus.list("ja", view, masters, 0, false, false, true, page -> {}, () -> {}, () -> {});

        assertEquals("カレンシー 1/1", plain(menu.getTitle()));
        assertEquals(1, menu.getItemStack(0).amount());
        assertTrue(lore(menu.getItemStack(0)).contains("  0"));
        var coin = menu.getItemStack(1);
        assertEquals(64, coin.amount());
        assertTrue(lore(coin).contains("◆ 所持量 ◆"));
        assertTrue(lore(coin).contains("  12,345"));
        assertTrue(lore(coin).contains("残高表示専用（所持品へ取り出せません）"));
        assertNotNull(coin.get(DataComponents.TOOLTIP_DISPLAY));
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, menu.getItemStack(47).material());
        assertEquals(Material.PLAYER_HEAD, menu.getItemStack(49).material());
        assertEquals(Material.EMERALD, menu.getItemStack(51).material());
        assertNotNull(menu.getItemStack(45).get(DataComponents.PROFILE));

        var summary = menus.summary("ja", view, masters).stream().map(CurrencyMenusTest::plain).toList();
        assertTrue(summary.contains("1,123,450 G"));
        assertTrue(summary.contains("99a00002: 12,345"));
        assertFalse(summary.stream().anyMatch(line -> line.endsWith(": 0")));
    }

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

    private static List<String> lore(ItemStack item) {
        return item.get(DataComponents.LORE).stream().map(CurrencyMenusTest::plain).toList();
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }
}
