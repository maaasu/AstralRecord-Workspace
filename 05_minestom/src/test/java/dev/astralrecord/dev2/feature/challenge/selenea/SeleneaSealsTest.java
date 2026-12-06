package dev.astralrecord.dev2.feature.challenge.selenea;

import static dev.astralrecord.dev2.feature.challenge.selenea.SeleneaSeals.Result.*;
import static org.junit.Assert.*;

import java.util.List;
import java.util.UUID;
import org.junit.Test;

public class SeleneaSealsTest {
    private final UUID one = UUID.randomUUID(), two = UUID.randomUUID(), three = UUID.randomUUID();

    @Test public void interruptionResetsContinuousHoldAndDeadlineCanBeMetExactly() {
        var seals = new SeleneaSeals(1, 65);
        var players = List.of(one);
        var holding = List.of(players);
        assertEquals(ACTIVE, seals.step(0, players, holding));
        assertEquals(ACTIVE, seals.step(25, players, List.of(List.of())));
        assertEquals(ACTIVE, seals.step(35, players, holding));
        assertEquals(ACTIVE, seals.step(60, players, holding));
        assertEquals(EXPOSURE, seals.step(65, players, holding));
        assertEquals(100, seals.exposureTicks());
    }

    @Test public void samePlayerCannotCountTwiceAndReducedPartyKeepsCompletedSeal() {
        var seals = new SeleneaSeals(3, 300);
        var players = List.of(one, two, three);
        var onlyOne = List.of(List.of(one), List.of(one));
        seals.step(0, players, onlyOne);
        assertEquals(ACTIVE, seals.step(30, players, onlyOne));
        assertTrue(seals.complete(0));
        assertFalse(seals.complete(1));
        assertEquals(ACTIVE, seals.step(35, List.of(one), onlyOne));
        assertEquals(2, seals.required());
        assertEquals(EXPOSURE, seals.step(65, List.of(one), onlyOne));
        assertEquals(140, seals.exposureTicks());
    }

    @Test public void departureWithoutCompletionReducesOutstandingRequirementButNoPlayerCannotClear() {
        var seals = new SeleneaSeals(3, 35);
        var bothSeals = List.of(List.of(one), List.of(two));
        assertEquals(ACTIVE, seals.step(0, List.of(one, two, three), bothSeals));
        assertEquals(ACTIVE, seals.step(5, List.of(one), bothSeals));
        assertEquals(1, seals.required());
        assertEquals(ECLIPSE, seals.step(35, List.of(), bothSeals));
        assertEquals(ECLIPSE, seals.step(40, List.of(one), bothSeals));
    }
}
