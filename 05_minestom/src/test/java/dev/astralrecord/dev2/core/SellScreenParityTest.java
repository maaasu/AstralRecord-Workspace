package dev.astralrecord.dev2.core;

import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class SellScreenParityTest {
    @BeforeClass public static void start() { MinecraftServer.init(); }

    @Test public void confirmationUsesThreeRowsAndAnInertSurface() {
        var screen = SellCommands.confirmationLayout(Component.text("売却しますか？"));
        assertEquals(27, screen.getSize());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, screen.getItemStack(0).material());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, screen.getItemStack(25).material());
    }

    @Test public void matchesPaperStackAmountsAndIgnoresNonTransferClicks() {
        assertEquals(1L, SellCommands.units(new Click.Left(10), 64, 64));
        assertEquals(32L, SellCommands.units(new Click.Right(10), 64, 64));
        assertEquals(2L, SellCommands.units(new Click.Right(10), 3, 64));
        assertEquals(64L, SellCommands.units(new Click.LeftShift(10), 3, 64));
        assertEquals(0L, SellCommands.units(new Click.RightShift(10), 3, 64));
    }
}
