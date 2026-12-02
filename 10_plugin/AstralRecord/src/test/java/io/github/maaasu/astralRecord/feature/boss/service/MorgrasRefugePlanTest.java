package io.github.maaasu.astralRecord.feature.boss.service;

import io.github.maaasu.astralRecord.feature.boss.service.MorgrasRefugePlan.Cell;
import io.github.maaasu.astralRecord.feature.boss.service.MorgrasRefugePlan.Walker;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class MorgrasRefugePlanTest {
    @Test
    void separateIslandsServeBothSidesOfAWallAndMoveForTheNextWave() {
        UUID left = new UUID(0, 1), right = new UUID(0, 2);
        Map<UUID, Walker> starts = Map.of(left, new Walker(new Cell(-5, 0), 6), right, new Walker(new Cell(5, 0), 6));
        Predicate<Cell> walkable = c -> Math.abs(c.x()) <= 8 && Math.abs(c.z()) <= 3 && c.x() != 0;
        var first = MorgrasRefugePlan.select(starts, walkable, Set.of(), 0);
        assertEquals(starts.keySet(), first.eligible());
        assertEquals(8, first.tiles().size());
        assertTrue(first.tiles().stream().allMatch(walkable));
        assertTrue(first.tiles().stream().anyMatch(c -> c.x() < 0));
        assertTrue(first.tiles().stream().anyMatch(c -> c.x() > 0));
        var second = MorgrasRefugePlan.select(starts, walkable, first.tiles(), 1);
        assertEquals(first.eligible(), second.eligible());
        assertTrue(first.tiles().stream().noneMatch(second.tiles()::contains));
    }

    @Test
    void noPenaltyAcrossDiagonalObstaclesOrInUnreachablePockets() {
        UUID trapped = new UUID(0, 1), walker = new UUID(0, 2);
        Set<Cell> island = Set.of(new Cell(1, 1), new Cell(2, 1), new Cell(1, 2), new Cell(2, 2));
        Set<Cell> floor = new HashSet<>(island);
        floor.add(new Cell(0, 0));
        var plan = MorgrasRefugePlan.select(Map.of(trapped, new Walker(new Cell(0, 0), 6),
            walker, new Walker(new Cell(2, 2), 0)), floor::contains, Set.of(), 0);
        assertEquals(island, plan.tiles());
        assertEquals(Set.of(walker), plan.eligible());
    }

    @Test
    void sharingAndMobilityLimitsUseActualWalkingDistance() {
        UUID stationary = new UUID(0, 1), moving = new UUID(0, 2), tooFar = new UUID(0, 3);
        Set<Cell> island = Set.of(new Cell(5, 2), new Cell(6, 2), new Cell(5, 3), new Cell(6, 3));
        Set<Cell> floor = new HashSet<>(island);
        for (int z = 0; z < 3; z++) floor.add(new Cell(0, z));
        for (int x = 1; x < 5; x++) floor.add(new Cell(x, 2));
        var plan = MorgrasRefugePlan.select(Map.of(stationary, new Walker(new Cell(6, 3), 0),
            moving, new Walker(new Cell(0, 1), 6), tooFar, new Walker(new Cell(0, 0), 6)),
            floor::contains, Set.of(), 0);
        assertEquals(island, plan.tiles());
        assertEquals(Set.of(stationary, moving), plan.eligible());
    }

    @Test
    void missedOrInterruptedWarningNeverDamagesAParticipant() {
        UUID participant = new UUID(0, 1), latecomer = new UUID(0, 2);
        Cell floor = new Cell(0, 0), outside = new Cell(1, 0);
        var wave = new MorgrasRefugePlan(Set.of(floor), Set.of(participant));
        assertFalse(wave.hits(participant, outside, false));
        assertTrue(wave.hits(participant, outside, true));
        assertFalse(wave.hits(participant, floor, true));
        assertFalse(wave.hits(latecomer, outside, true));
        var resumed = wave.retainPresent(Set.of()).retainPresent(Set.of(participant));
        assertFalse(resumed.hits(participant, outside, true));
        assertEquals(wave.tiles(), resumed.tiles());
    }

    @Test
    void fourIslandsAreTheLimitAndExcessPlayersAreExempt() {
        Map<UUID, Walker> starts = new HashMap<>();
        for (int i = 0; i < 6; i++) starts.put(new UUID(0, i), new Walker(new Cell(i * 20, 0), 6));
        var plan = MorgrasRefugePlan.select(starts, c -> true, Set.of(), 2);
        assertEquals(16, plan.tiles().size());
        assertEquals(4, plan.eligible().size());
        assertFalse(plan.eligible().contains(new UUID(0, 42)));
    }
}
