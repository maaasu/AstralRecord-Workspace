package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;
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
}
