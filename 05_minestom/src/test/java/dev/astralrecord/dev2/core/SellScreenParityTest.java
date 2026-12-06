package dev.astralrecord.dev2.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class SellScreenParityTest {
    @BeforeClass public static void start() { MinecraftServer.init(); }

    @Test public void confirmationUsesThreeRowsAndAnInertSurface() {
        var screen = SellCommands.confirmationLayout(Component.text("売却しますか？"));
        assertEquals(27, screen.getSize());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, screen.getItemStack(0).material());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, screen.getItemStack(25).material());
    }

    @Test public void stagingUsesSixRowsAndPaintsBothItemAndControlSpaces() {
        var screen = SellCommands.stageLayout(Component.text("売却"));
        assertEquals(54, screen.getSize());
        for (int slot = 0; slot < 54; slot++) {
            var item = screen.getItemStack(slot);
            assertEquals(Material.GRAY_STAINED_GLASS_PANE, item.material());
            assertEquals(910009f, item.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
        }
    }

    @Test public void onlyAvailablePageArrowsUseDirectionSpecificArt() {
        for (var item : new String[][]{{"previous", "910003"}, {"next", "910004"}}) {
            var enabled = SellCommands.pageButton(item[0], true, Component.text("移動"), Component.text("1 / 2"),
                    Component.text("移動できません"), Component.empty());
            assertEquals(Material.PLAYER_HEAD, enabled.material());
            assertEquals(Float.parseFloat(item[1]), enabled.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            assertNotNull(enabled.get(DataComponents.PROFILE));
            var disabled = SellCommands.pageButton(item[0], false, Component.text("移動"), Component.text("1 / 2"),
                    Component.text("移動できません"), Component.empty());
            assertEquals(Material.PLAYER_HEAD, disabled.material());
            assertEquals(910007f, disabled.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            assertEquals(Component.text("移動できません").decoration(TextDecoration.ITALIC, false),
                    disabled.get(DataComponents.CUSTOM_NAME));
            assertNotNull(disabled.get(DataComponents.PROFILE));
        }
    }

    @Test public void confirmationBackUsesPaperEmeraldAndItsExistingPackModel() {
        var back = SellCommands.confirmationBack(Component.text("売却画面へ戻る"), Component.text("クリックして戻ります"));
        assertEquals(Material.EMERALD, back.material());
        assertEquals(910056f, back.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
    }

    @Test public void matchesPaperStackAmountsAndIgnoresNonTransferClicks() {
        assertEquals(1L, SellCommands.units(new Click.Left(10), 64, 64));
        assertEquals(32L, SellCommands.units(new Click.Right(10), 64, 64));
        assertEquals(2L, SellCommands.units(new Click.Right(10), 3, 64));
        assertEquals(64L, SellCommands.units(new Click.LeftShift(10), 3, 64));
        assertEquals(0L, SellCommands.units(new Click.RightShift(10), 3, 64));
    }
}
