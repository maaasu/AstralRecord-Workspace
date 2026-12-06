package dev.astralrecord.dev2.feature.pet;

import org.junit.Test;
import static org.junit.Assert.*;

public final class PetIncomingVitalsTest {
    @Test public void damageIsStoredAsRatioAndDefeatIsEmittedOnlyOnce() {
        var health = new PetIncomingVitals(.5, false);
        assertEquals(40, PetIncomingVitals.maxHealth(100, .4), 1e-9);
        var wound = health.damage(10, 40);
        assertEquals(new PetIncomingVitals.Hit(20, 10, 10, false), wound);
        assertEquals(.25, health.ratio(), 1e-9);
        var defeat = health.damage(50, 80);
        assertEquals(new PetIncomingVitals.Hit(20, 0, 20, true), defeat);
        assertTrue(health.dead());
        assertEquals(new PetIncomingVitals.Hit(0, 0, 0, false), health.damage(1, 80));
    }

    @Test public void ownerStatsScaleOnlyTheIntendedDefensesAndKeepPaperEvasionCap() {
        var raw = PetIncomingVitals.defense(100, 4, .3, .04);
        assertEquals(30, raw.general(), 1e-9);
        assertEquals(8, raw.evasion(), 1e-9);
        assertEquals(20, PetIncomingVitals.defense(100, 19, .3, .04).evasion(), 1e-9);
        assertEquals(1, PetIncomingVitals.maxHealth(Double.NaN, .4), 1e-9);
        var dead = new PetIncomingVitals(.5, true);
        assertEquals(0, dead.ratio(), 1e-9);
        assertTrue(dead.dead());
    }
}
