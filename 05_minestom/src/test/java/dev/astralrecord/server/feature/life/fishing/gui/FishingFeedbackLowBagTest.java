package dev.astralrecord.server.feature.life.fishing.gui;

import dev.astralrecord.server.feature.life.fishing.service.FishingReceipt;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class FishingFeedbackLowBagTest {
    private static FishingReceipt receipt(Map<String, Long> accepted, Map<String, Long> discarded,
                                          int remainingBagSlots, boolean consumedBagSlot) {
        return new FishingReceipt(UUID.randomUUID(), accepted, discarded, remainingBagSlots, consumedBagSlot);
    }

    @Test
    void warnsWhenNewSlotIsConsumedAndThreeOrFewerRemain() {
        assertTrue(FishingFeedback.shouldWarnLowBagSpace(receipt(Map.of("fish", 1L), Map.of(), 3, true)));
        assertTrue(FishingFeedback.shouldWarnLowBagSpace(receipt(Map.of("fish", 1L), Map.of(), 2, true)));
        assertTrue(FishingFeedback.shouldWarnLowBagSpace(receipt(Map.of("fish", 1L), Map.of(), 1, true)));
        assertTrue(FishingFeedback.shouldWarnLowBagSpace(receipt(Map.of("fish", 1L), Map.of(), 0, true)));
    }

    @Test
    void skipsWhenAboveThresholdNotConsumedNegativeOrAlreadyNotifiedAsFull() {
        assertFalse(FishingFeedback.shouldWarnLowBagSpace(receipt(Map.of("fish", 1L), Map.of(), 4, true)));
        assertFalse(FishingFeedback.shouldWarnLowBagSpace(receipt(Map.of("fish", 1L), Map.of(), 3, false)));
        assertFalse(FishingFeedback.shouldWarnLowBagSpace(receipt(Map.of("fish", 1L), Map.of(), 2, false)));
        assertFalse(FishingFeedback.shouldWarnLowBagSpace(receipt(Map.of("fish", 1L), Map.of(), 0, false)));
        assertFalse(FishingFeedback.shouldWarnLowBagSpace(receipt(Map.of("fish", 1L), Map.of("fish", 1L), 0, true)));
        assertFalse(FishingFeedback.shouldWarnLowBagSpace(receipt(Map.of("fish", 1L), Map.of(), -1, true)));
    }
}
