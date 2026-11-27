package io.github.maaasu.astralRecord.feature.inventory.service;

import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Holding;
import io.github.maaasu.astralRecord.feature.inventory.service.ProgressionPresetHoldingPlan.Placement;
import io.github.maaasu.astralRecord.feature.inventory.service.ProgressionPresetHoldingPlan.StackRule;
import io.github.maaasu.astralRecord.feature.inventory.service.ProgressionPresetHoldingPlan.Status;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProgressionPresetHoldingPlanTest {
    private static final String MATERIAL = "item:material";
    private static final String GEAR = "item:gear";
    private static final Map<String, StackRule> RULES = Map.of(
        MATERIAL, new StackRule(16, false), GEAR, new StackRule(1, true));

    @Test
    void reservesFixedSlotsBeforeSplittingStacksAndAllocatingPets() {
        var plan = plan(List.of(new Holding(9, MATERIAL, 16), new Holding(2, GEAR, 1)), List.of(
            new Holding(null, MATERIAL, 33), new Holding(3, MATERIAL, 5),
            new Holding(null, GEAR, 2), new Holding(7, MATERIAL, 1)), 9, 2);

        assertEquals(Status.READY, plan.status());
        assertEquals(List.of(new Placement(9, MATERIAL, 16), new Placement(2, GEAR, 1)), plan.hotbar());
        assertEquals(List.of(new Placement(3, MATERIAL, 5), new Placement(7, MATERIAL, 1),
            new Placement(1, MATERIAL, 16), new Placement(2, MATERIAL, 16), new Placement(4, MATERIAL, 1),
            new Placement(5, GEAR, 1), new Placement(6, GEAR, 1)), plan.bag());
        assertEquals(List.of(8, 9), plan.petSlots());
    }

    @Test
    void reportsCapacityFailureWithoutReturningPartialPlacements() {
        var plan = plan(List.of(new Holding(2, MATERIAL, 1)), List.of(new Holding(null, MATERIAL, 17)), 2, 1);
        assertEquals(Status.BAG_FULL, plan.status());
        assertTrue(plan.hotbar().isEmpty());
        assertTrue(plan.bag().isEmpty());
        assertTrue(plan.petSlots().isEmpty());
        assertEquals(Status.BAG_FULL, plan(List.of(), List.of(), 0, 1).status());
        assertEquals(Status.BAG_FULL, plan(List.of(), List.of(new Holding(null, GEAR, Integer.MAX_VALUE)), 9, 0).status());
        assertEquals(Status.READY, plan(List.of(), List.of(), 0, 0).status());
    }

    @Test
    void rejectsIllegalSlotsDuplicateSlotsAndAmountsThatCannotShareOneSlot() {
        for (Holding holding : List.of(new Holding(null, MATERIAL, 1), new Holding(1, MATERIAL, 1),
            new Holding(10, MATERIAL, 1), new Holding(3, MATERIAL, 17), new Holding(3, GEAR, 2))) {
            assertEquals(Status.INVALID, plan(List.of(holding), List.of(), 9, 0).status());
        }
        for (Holding holding : List.of(new Holding(0, MATERIAL, 1), new Holding(10, MATERIAL, 1),
            new Holding(3, MATERIAL, 17), new Holding(3, GEAR, 2), new Holding(null, MATERIAL, 0),
            new Holding(1, "item:unavailable", 1))) {
            assertEquals(Status.INVALID, plan(List.of(), List.of(holding), 9, 0).status());
        }
        var first = new Holding(2, MATERIAL, 1);
        var duplicate = new Holding(2, GEAR, 1);
        assertEquals(Status.INVALID, plan(List.of(first, duplicate), List.of(), 9, 0).status());
        assertEquals(Status.INVALID, plan(List.of(), List.of(first, duplicate), 9, 0).status());
    }

    private static ProgressionPresetHoldingPlan plan(List<Holding> hotbar, List<Holding> bag, int capacity, int pets) {
        return ProgressionPresetHoldingPlan.plan(hotbar, bag, RULES, capacity, pets);
    }
}
