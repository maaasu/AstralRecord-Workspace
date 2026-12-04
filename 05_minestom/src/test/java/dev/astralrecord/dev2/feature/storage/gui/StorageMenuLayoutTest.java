package dev.astralrecord.dev2.feature.storage.gui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.storage.gui.StorageMenuLayout.Filter;
import dev.astralrecord.dev2.feature.storage.gui.StorageMenuLayout.Options;
import dev.astralrecord.dev2.feature.storage.gui.StorageMenuLayout.Row;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Amount;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Entry;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minestom.server.inventory.click.Click;
import org.junit.Test;

public final class StorageMenuLayoutTest {
    @Test
    public void contentAndControlsMatchThePaperSlots() {
        assertEquals(54, StorageMenuLayout.SIZE);
        assertEquals(45, StorageMenuLayout.CONTENT);
        assertEquals(45, StorageMenuLayout.PREVIOUS);
        assertEquals(46, Filter.CATEGORY.slot);
        assertEquals(47, Filter.RARITY.slot);
        assertEquals(48, Filter.SORT.slot);
        assertEquals(49, StorageMenuLayout.BACK);
        assertEquals(50, Filter.DIRECTION.slot);
        assertEquals(51, StorageMenuLayout.GUIDE);
        assertEquals(52, Filter.TAG.slot);
        assertEquals(53, StorageMenuLayout.NEXT);
    }

    @Test
    public void normalizesPageAndPreservesRowsBeyondTheOriginalCapacity() {
        var empty = StorageMenuLayout.page(List.of(), 3);
        assertEquals(0, empty.index());
        assertEquals(1, empty.total());
        assertEquals(List.of(), empty.items());
        var rows = IntStream.range(0, 226).boxed().toList();
        var first = StorageMenuLayout.page(rows, -1);
        assertEquals(rows.subList(0, 45), first.items());
        var last = StorageMenuLayout.page(rows, 9);
        assertEquals(5, last.index());
        assertEquals(6, last.total());
        assertEquals(List.of(225), last.items());
    }

    @Test
    public void combinesFiltersAndKeepsStoredOrderForSortTies() {
        Row newer = row(1, "common", 20, "2026-11-04T01:00:00", null);
        Row older = row(2, "common", 20, "2026-11-05T01:00:00",
                "{\"acquiredAt\":\"2026-11-03T01:00:00\"}");
        Row rare = row(3, "rare", 1, "2026-11-05T01:00:00", "旧データ");
        List<Row> rows = List.of(rare, older, newer);
        assertEquals("2026-11-03 01:00", older.acquiredLabel());
        assertEquals("2026-11-05 01:00", rare.acquiredLabel());
        assertEquals(List.of(newer, older, rare), StorageMenuLayout.visible(rows, Options.DEFAULT));
        Options acquired = Options.DEFAULT.select(Filter.SORT, "acquired");
        assertEquals(List.of(older, newer, rare), StorageMenuLayout.visible(rows, acquired));
        Options rareFirst = Options.DEFAULT.select(Filter.SORT, "rarity").select(Filter.DIRECTION, "desc");
        assertEquals(List.of(rare, newer, older), StorageMenuLayout.visible(rows, rareFirst));
        Options saleFirst = Options.DEFAULT.select(Filter.SORT, "sale").select(Filter.DIRECTION, "desc");
        assertEquals(List.of(newer, older, rare), StorageMenuLayout.visible(rows, saleFirst));
        Options filtered = rareFirst.select(Filter.TAG, "rune").select(Filter.CATEGORY, "material")
                .select(Filter.RARITY, "common");
        assertEquals(List.of(newer, older), StorageMenuLayout.visible(rows, filtered));
        assertEquals("ルーン", StorageMenuLayout.label(Filter.TAG, "rune"));
    }

    @Test
    public void onlyPaperTransferClicksHaveAnAmount() {
        assertSame(Amount.ONE, StorageMenus.amount(new Click.Left(0)));
        assertSame(Amount.HALF, StorageMenus.amount(new Click.Right(0)));
        assertSame(Amount.STACK, StorageMenus.amount(new Click.LeftShift(0)));
        assertSame(Amount.ALL, StorageMenus.amount(new Click.RightShift(0)));
        assertNull(StorageMenus.amount(new Click.HotbarSwap(0, 0)));
        assertNull(StorageMenus.amount(new Click.Double(0)));
        assertNull(StorageMenus.amount(new Click.Middle(0)));
        assertNull(StorageMenus.amount(new Click.DropSlot(0, true)));
    }

    @Test
    public void keepsLegacyPetsWithoutAnItemIdVisible() {
        var pet = new Entry(UUID.randomUUID(), Kind.STORAGE, 1, null, "pet",
                UUID.randomUUID(), "PET", 1, null, "2026-11-03T00:00:00", "v");
        var egg = new Entry(UUID.randomUUID(), Kind.STORAGE, 2, null, "pet_egg",
                UUID.randomUUID(), "PET_EGG", 1, null, "2026-11-03T00:00:00", "v");
        Row petRow = StorageMenuLayout.storedRow(pet, null);
        Row eggRow = StorageMenuLayout.storedRow(egg, null);
        assertEquals("SADDLE", petRow.master().get("icon").getAsString());
        assertEquals("EGG", eggRow.master().get("icon").getAsString());
        assertEquals(List.of(eggRow), StorageMenuLayout.visible(List.of(petRow, eggRow),
                Options.DEFAULT.select(Filter.CATEGORY, "pet_egg")));
    }

    private static Row row(int slot, String rarity, int sale, String createdAt, String metadata) {
        var entry = new Entry(UUID.randomUUID(), Kind.STORAGE, slot, "fixture", "material",
                null, null, 1, metadata, createdAt, createdAt);
        var master = new JsonObject();
        master.addProperty("rarity", rarity);
        master.addProperty("saleValue", sale);
        if ("common".equals(rarity)) {
            var tags = new JsonArray();
            tags.add("rune");
            master.add("tags", tags);
        }
        return new Row(entry, master, StorageMenuLayout.acquired(entry));
    }
}
