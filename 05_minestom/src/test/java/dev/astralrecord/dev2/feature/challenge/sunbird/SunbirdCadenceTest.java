package dev.astralrecord.dev2.feature.challenge.sunbird;

import static dev.astralrecord.dev2.feature.challenge.sunbird.SunbirdCadence.Attack.*;
import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class SunbirdCadenceTest {
    @Test public void preservesTheSixStepOpeningRotationAndMissingTargetDoesNotAdvanceIt() {
        var cycle = new SunbirdCadence(0);
        var seen = new ArrayList<SunbirdCadence.Attack>();
        assertNull(cycle.pulse(35, 100, 100, true, false, seen::add));
        assertNull(cycle.pulse(40, 100, 100, true, false, attack -> {
            assertEquals(SOLAR_NOVA, attack);
            return false;
        }));
        assertNull(cycle.pulse(55, 100, 100, true, false, seen::add));
        for (long now = 60; now <= 360; now += 60) {
            assertNotNull(cycle.pulse(now, 100, 100, true, false, seen::add));
            assertNull(cycle.pulse(now, 100, 100, true, false, seen::add));
        }
        assertEquals(List.of(SOLAR_NOVA, SOLAR_FLARE, SUNSTRIKE, SOLAR_BEAM, SOLAR_FLARE, SUNSTRIKE), seen);
    }

    @Test public void oneMeteorAtExactlyThirtyPercentEvenWhileAiBlockedDoesNotResetRotationIndex() {
        var cycle = new SunbirdCadence(0);
        var seen = new ArrayList<SunbirdCadence.Attack>();
        assertEquals(new SunbirdCadence.Intent.Ordinary(SOLAR_NOVA), cycle.pulse(40, 31, 100, true, false, seen::add));
        assertEquals(new SunbirdCadence.Intent.MeteorCharge(), cycle.pulse(45, 30, 100, false, true, seen::add));
        assertNull(cycle.pulse(50, 10, 100, false, true, seen::add));
        assertNull(cycle.pulse(240, 10, 100, true, false, seen::add));
        assertEquals(new SunbirdCadence.Intent.Ordinary(SOLAR_BEAM), cycle.pulse(245, 50, 100, true, false, seen::add));
        assertNull(cycle.pulse(291, 50, 100, true, false, seen::add)); // 46 nominal ticks, observed at 5-tick pulse.
        assertEquals(new SunbirdCadence.Intent.Ordinary(SUNSTRIKE), cycle.pulse(295, 50, 100, true, false, seen::add));
        assertEquals(List.of(SOLAR_NOVA, SOLAR_BEAM, SUNSTRIKE), seen);
        assertTrue(SUNSTRIKE.anchorToTarget());
        assertFalse(SOLAR_FLARE.anchorToTarget());
        assertEquals(60, SOLAR_NOVA.warningTicks());
        assertEquals(100, SunbirdCadence.METEOR_CHARGE_TICKS);
        assertEquals(80, SunbirdCadence.METEOR_WARNING_TICKS);
    }

    @Test public void scriptedActionOrInvalidHealthCannotQueueNormalAttacks() {
        assertNull(new SunbirdCadence(100).pulse(95, 30, 100, true, false, attack -> { fail(); return true; }));
        var cycle = new SunbirdCadence(0);
        assertNull(cycle.pulse(40, 100, 100, true, true, attack -> { fail(); return true; }));
        assertNull(cycle.pulse(45, 100, 100, false, false, attack -> { fail(); return true; }));
        assertNull(cycle.pulse(50, 0, 100, true, false, attack -> { fail(); return true; }));
        assertNull(cycle.pulse(55, 10, Double.NaN, true, false, attack -> { fail(); return true; }));
        assertEquals(new SunbirdCadence.Intent.Ordinary(SOLAR_NOVA), cycle.pulse(60, 95, 100, true, false, attack -> true));
    }
}
