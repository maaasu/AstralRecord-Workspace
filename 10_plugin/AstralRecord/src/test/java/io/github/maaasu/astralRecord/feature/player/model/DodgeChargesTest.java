package io.github.maaasu.astralRecord.feature.player.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DodgeChargesTest {
    @Test
    void defaultChargeRecoversAtExactlyTwoSeconds() {
        DodgeCharges charges = new DodgeCharges();
        assertTrue(charges.tryConsume(0L));
        assertFalse(charges.tryConsume(1999L));
        assertEquals(new DodgeCharges.Snapshot(0, 1, 2000L), charges.snapshot(1999L));
        assertEquals(new DodgeCharges.Snapshot(1, 1, 0L), charges.snapshot(2000L));
    }

    @Test
    void resetFillsTheClampedMaximum() {
        DodgeCharges charges = new DodgeCharges();

        charges.reset(-1.0D);
        assertEquals(new DodgeCharges.Snapshot(1, 1, 0L), charges.snapshot(100L));
        charges.reset(2.9D);
        assertEquals(new DodgeCharges.Snapshot(3, 3, 0L), charges.snapshot(100L));
        assertTrue(charges.tryConsume(100L));
        charges.reset(100.0D);
        assertEquals(new DodgeCharges.Snapshot(6, 6, 0L), charges.snapshot(100L));
    }

    @Test
    void successiveUsesKeepTheFirstRecoveryDeadline() {
        DodgeCharges charges = new DodgeCharges();
        charges.reset(2.0D);

        assertTrue(charges.tryConsume(100L));
        assertTrue(charges.tryConsume(500L));
        assertTrue(charges.tryConsume(1000L));
        assertFalse(charges.tryConsume(2099L));
        assertEquals(new DodgeCharges.Snapshot(0, 3, 2100L), charges.snapshot(2099L));
        assertEquals(new DodgeCharges.Snapshot(1, 3, 4100L), charges.snapshot(2100L));
        assertEquals(new DodgeCharges.Snapshot(3, 3, 0L), charges.snapshot(6100L));
    }

    @Test
    void increasingTheMaximumFillsTheNewSlotsOverTime() {
        DodgeCharges charges = new DodgeCharges();
        charges.updateMaximum(2.0D, 100L);

        assertEquals(new DodgeCharges.Snapshot(1, 3, 2100L), charges.snapshot(100L));
        assertEquals(new DodgeCharges.Snapshot(2, 3, 4100L), charges.snapshot(2100L));
        assertEquals(new DodgeCharges.Snapshot(3, 3, 0L), charges.snapshot(4100L));
    }

    @Test
    void decreasingTheMaximumClampsChargesAndPreservesOnlyAnActiveRecovery() {
        DodgeCharges charges = new DodgeCharges();
        charges.reset(2.0D);
        assertTrue(charges.tryConsume(100L));
        assertTrue(charges.tryConsume(200L));
        charges.updateMaximum(1.0D, 300L);
        assertEquals(new DodgeCharges.Snapshot(1, 2, 2100L), charges.snapshot(300L));
        charges.updateMaximum(0.0D, 500L);
        assertEquals(new DodgeCharges.Snapshot(1, 1, 0L), charges.snapshot(500L));

        charges.reset(2.0D);
        charges.updateMaximum(0.0D, 600L);
        assertEquals(new DodgeCharges.Snapshot(1, 1, 0L), charges.snapshot(600L));
    }
}
