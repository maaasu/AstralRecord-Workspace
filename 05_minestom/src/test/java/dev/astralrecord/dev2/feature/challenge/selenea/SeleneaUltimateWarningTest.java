package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SeleneaUltimateWarningTest {
    private static final Vec CENTER = new Vec(0, 64, 0);
    private static final Vec EAST = new Vec(1, 0, 0);

    @Test public void firstWaveAndLaterCorridorsHaveDifferentMinimums() {
        assertEquals(100, ticks(0, false));
        assertEquals(140, ticks(0, true));
        assertEquals(70, ticks(3, false));
        assertEquals(100, ticks(1, true));
        assertEquals(80, ticks(2, false));
    }

    @Test public void extendsToWalkingTimeForFurthestPlayerAndRoundsToFiveTicks() {
        assertEquals(325, ticks(0, true, CENTER, new Vec(0, 64, 48)));
        assertEquals(265, ticks(2, true, new Vec(48, 75, 0)));
        assertEquals(105, ticks(1, false, CENTER));
        assertEquals(100, ticks(0, false, new Vec(3, 64, 0)));
    }

    @Test public void onlyCorridorsTurnAndWarningsCannotUseAnotherShape() {
        Vec first = SeleneaUltimateWarning.direction(EAST, 0);
        assertEquals(Math.sqrt(.5), first.x(), .000001);
        assertEquals(-Math.sqrt(.5), first.z(), .000001);
        assertEquals(first, SeleneaUltimateWarning.direction(first, 1));
        Vec fourth = SeleneaUltimateWarning.direction(first, 3);
        assertEquals(0, fourth.x(), .000001);
        assertEquals(-1, fourth.z(), .000001);
        assertThrows(IllegalArgumentException.class, () -> SeleneaUltimateWarning.ticks(area(0, false), 1, List.of()));
    }

    private static long ticks(int wave, boolean field, Vec... positions) {
        return SeleneaUltimateWarning.ticks(area(wave, field), wave, List.of(positions));
    }

    private static SeleneaAttackArea area(int wave, boolean field) {
        return new SeleneaAttackArea(SeleneaCadence.waveShape(wave), UUID.randomUUID(), CENTER, EAST,
                List.of(), field ? 48 : 18, field);
    }
}
