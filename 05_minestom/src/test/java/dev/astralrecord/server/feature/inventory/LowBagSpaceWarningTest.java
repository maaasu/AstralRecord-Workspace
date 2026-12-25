package dev.astralrecord.server.feature.inventory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class LowBagSpaceWarningTest {
    @Test
    void warnsWhenNewSlotIsOccupiedAndThreeOrFewerRemain() {
        assertTrue(InventoryActions.crossedLowBagSpace(4, 3));
        assertTrue(InventoryActions.crossedLowBagSpace(3, 2));
        assertTrue(InventoryActions.crossedLowBagSpace(2, 1));
        assertTrue(InventoryActions.crossedLowBagSpace(1, 0));
        assertTrue(InventoryActions.crossedLowBagSpace(5, 2));
        assertTrue(InventoryActions.crossedLowBagSpace(6, 0));
    }

    @Test
    void skipsWhenMoreThanThreeRemainOrNoNewSlotIsOccupied() {
        assertFalse(InventoryActions.crossedLowBagSpace(5, 4));
        assertFalse(InventoryActions.crossedLowBagSpace(4, 4));
        assertFalse(InventoryActions.crossedLowBagSpace(3, 3));
        assertFalse(InventoryActions.crossedLowBagSpace(2, 2));
        assertFalse(InventoryActions.crossedLowBagSpace(1, 1));
        assertFalse(InventoryActions.crossedLowBagSpace(0, 0));
        assertFalse(InventoryActions.crossedLowBagSpace(2, 3));
        assertFalse(InventoryActions.crossedLowBagSpace(0, 1));
        assertFalse(InventoryActions.crossedLowBagSpace(1, -1));
    }
}
