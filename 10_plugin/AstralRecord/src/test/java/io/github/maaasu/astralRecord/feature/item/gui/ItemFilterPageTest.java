package io.github.maaasu.astralRecord.feature.item.gui;

import io.github.maaasu.astralRecord.shared.gui.paging.PagedGuiView;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class ItemFilterPageTest {
    @Test
    void selectionUsesTheDisplayedSnapshotAcrossPageBoundaries() {
        var options = new ArrayList<ItemFilterPage.Option>();
        options.add(new ItemFilterPage.Option(null, "all", (name, lore) -> null));
        for (int i = 1; i <= PagedGuiView.CONTENT_SLOT_COUNT; i++) {
            options.add(new ItemFilterPage.Option("tag" + i, "label" + i, (name, lore) -> null));
        }
        var first = new ItemFilterPage(options, "tag1", 0);
        options.clear();

        assertNull(first.optionAt(0).value());
        assertNull(first.optionAt(PagedGuiView.NEXT_SLOT));
        assertNull(first.moveAt(PagedGuiView.PREVIOUS_SLOT));
        var second = first.moveAt(PagedGuiView.NEXT_SLOT);
        assertNotNull(second);
        assertEquals("tag" + PagedGuiView.CONTENT_SLOT_COUNT, second.optionAt(0).value());
        assertEquals("tag1", second.selectedValue());
        assertNull(second.optionAt(1));
        assertNull(second.optionAt(-1));
        assertNull(second.moveAt(PagedGuiView.NEXT_SLOT));
        assertEquals(first, second.moveAt(PagedGuiView.PREVIOUS_SLOT));
    }
}
