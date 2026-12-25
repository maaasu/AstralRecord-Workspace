package dev.astralrecord.server.shared.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.astralrecord.server.feature.economy.sell.SellCommands;
import dev.astralrecord.server.feature.inventory.TrashActions;
import net.minestom.server.inventory.click.Click;
import org.junit.jupiter.api.Test;

class GuiDoubleClickTest {
    @Test
    void normalizeClickMapsDoubleToLeft() {
        Click normalized = ActionMenu.normalizeClick(new Click.Double(7));
        assertEquals(new Click.Left(7), normalized);

        Click left = new Click.Left(3);
        Click right = new Click.Right(4);
        Click leftShift = new Click.LeftShift(5);
        Click rightShift = new Click.RightShift(6);
        assertSame(left, ActionMenu.normalizeClick(left));
        assertSame(right, ActionMenu.normalizeClick(right));
        assertSame(leftShift, ActionMenu.normalizeClick(leftShift));
        assertSame(rightShift, ActionMenu.normalizeClick(rightShift));
    }

    @Test
    void quantityModeTreatsDoubleAsLeft() {
        Click doubleClick = new Click.Double(1);
        assertTrue(GuiQuantityMode.isActionClick(doubleClick));
        assertEquals(1, GuiQuantityMode.ONE.resolve(doubleClick, 10, 64));
        assertEquals(5, GuiQuantityMode.HALF.resolve(doubleClick, 10, 64));
        assertEquals(10, GuiQuantityMode.STACK.resolve(doubleClick, 10, 64));
        assertEquals(10, GuiQuantityMode.ALL.resolve(doubleClick, 10, 64));
    }

    @Test
    void trashAndSellHelpersTreatDoubleAsLeft() {
        Click doubleClick = new Click.Double(2);
        assertEquals(1, TrashActions.amount(doubleClick, 10, 64));
        assertEquals(1, SellCommands.units(doubleClick, 10, 64));
    }
}
