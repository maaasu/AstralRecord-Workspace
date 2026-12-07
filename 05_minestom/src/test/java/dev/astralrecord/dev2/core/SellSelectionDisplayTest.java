package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import org.junit.Test;

public class SellSelectionDisplayTest {
    @Test public void stagesAndRestoresQuantitiesWithoutMutatingTheOriginalStack() {
        MinecraftServer.init();
        var stack = ItemStack.of(Material.IRON_INGOT, 10);
        assertEquals(6, SellCommands.unselectedStack(stack, 10, 4).amount());
        assertTrue(SellCommands.unselectedStack(stack, 10, 10).isAir());
        assertTrue(SellCommands.unselectedStack(stack, 10, 99).isAir());
        assertSame(stack, SellCommands.unselectedStack(stack, 10, 0));
        assertEquals(10, stack.amount());
        assertEquals(64, SellCommands.unselectedStack(stack, 1000, 1).amount());
        assertTrue(SellCommands.unselectedStack(ItemStack.AIR, 10, 1).isAir());
    }

    @Test public void fullSelectionCompactsLikeTheConfirmedBagWithoutChangingInputRows() {
        var first = row(1, "test_iron", 10);
        var second = row(3, "test_gold", 8);
        var third = row(4, "test_coal", 9);
        var original = List.of(first, second, third);

        var partial = SellCommands.compactSelection(original, Map.of(first.id(), 4L));
        assertEquals(List.of(1, 3, 4), partial.stream().map(InventoryStore.Entry::slot).toList());
        assertEquals(List.of(6L, 8L, 9L), partial.stream().map(InventoryStore.Entry::quantity).toList());

        var emptyFirst = SellCommands.compactSelection(original, Map.of(first.id(), 10L));
        assertEquals(InventoryStore.compactBag(List.of(second, third)), emptyFirst);
        assertEquals(List.of(second.id(), third.id()), emptyFirst.stream().map(InventoryStore.Entry::id).toList());
        assertEquals(List.of(1, 2), emptyFirst.stream().map(InventoryStore.Entry::slot).toList());

        var deselected = SellCommands.compactSelection(original, Map.of());
        assertEquals(original, deselected);
        assertEquals(10L, first.quantity());
        assertEquals(Integer.valueOf(3), second.slot());
    }

    private static InventoryStore.Entry row(int slot, String item, long count) {
        return new InventoryStore.Entry(UUID.randomUUID(), "BAG", slot, item, "material",
                null, null, count, null, null, null);
    }
}
