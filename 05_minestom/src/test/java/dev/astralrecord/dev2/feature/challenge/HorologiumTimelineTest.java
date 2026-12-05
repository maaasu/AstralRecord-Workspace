package dev.astralrecord.dev2.feature.challenge;

import net.minestom.server.coordinate.Pos;
import org.junit.Test;

import static org.junit.Assert.*;

public class HorologiumTimelineTest {
    private static final Pos CENTER = new Pos(.5, 64, .5);

    @Test public void phaseThresholdsOnlyAdvanceOneStepPerWave() {
        assertEquals(1, HorologiumTimeline.nextPhase(1, 70.01, 100));
        assertEquals(2, HorologiumTimeline.nextPhase(1, 70, 100));
        assertEquals(2, HorologiumTimeline.nextPhase(1, 10, 100));
        assertEquals(2, HorologiumTimeline.nextPhase(2, 35.01, 100));
        assertEquals(3, HorologiumTimeline.nextPhase(2, 35, 100));
        assertEquals(3, HorologiumTimeline.nextPhase(3, 100, 100));
    }

    @Test public void waveDeadlinesAndGearApproachUseGameTicks() {
        assertEquals(new HorologiumTimeline(20, 60, 100, -1, 135, .55), HorologiumTimeline.begin(20, 1, 0));
        assertEquals(new HorologiumTimeline(20, 60, 90, -1, 125, .55), HorologiumTimeline.begin(20, 2, 0));
        assertEquals(new HorologiumTimeline(20, 50, 80, 115, 150, .65), HorologiumTimeline.begin(20, 3, 0));
        assertEquals(60, HorologiumTimeline.begin(20, 3, 4.5).lock());
        assertEquals(65, HorologiumTimeline.begin(20, 3, 4.51).lock());
    }

    @Test public void bearingsAndClockwiseQuarterTurnAgree() {
        var north = HorologiumTimeline.Hand.aim(CENTER.add(0, 0, -12), CENTER);
        var east = HorologiumTimeline.Hand.aim(CENTER.add(12, 0, 0), CENTER);
        assertEquals(0, north.bearing());
        assertEquals(90, east.bearing());
        assertEquals(315, HorologiumTimeline.Hand.aim(CENTER.add(-1, 0, -1), CENTER).bearing());
        assertEquals(180, HorologiumTimeline.Hand.aim(CENTER, CENTER).bearing());
        assertEquals(north, north.impact(1));
        for (int phase : new int[]{2, 3}) {
            assertEquals(90, north.impact(phase).bearing());
            assertEquals(east.x(), north.impact(phase).x(), 0);
            assertEquals(east.z(), north.impact(phase).z(), 0);
        }
    }

    @Test public void handAndEchoRespectFloorWidthLengthAndArena() {
        var north = HorologiumTimeline.Hand.aim(CENTER.add(0, 0, -12), CENTER);
        assertTrue(north.hits(CENTER.add(2.4, 6, -10), CENTER));
        assertTrue(north.hits(CENTER.add(0, 0, -24), CENTER));
        assertFalse(north.hits(CENTER.add(2.401, 0, -10), CENTER));
        assertFalse(north.hits(CENTER.add(0, 6.001, -10), CENTER));
        assertFalse(north.hits(CENTER.add(0, 0, 1), CENTER));
        assertFalse(north.hits(CENTER.add(0, 0, -24.001), CENTER));
        assertFalse(north.hits(CENTER.add(1, 0, -24), CENTER));
        assertTrue(HorologiumTimeline.echoHits(CENTER.add(3, 0, 0), CENTER));
        assertTrue(HorologiumTimeline.echoHits(CENTER.add(2, 2, 0), CENTER));
        assertFalse(HorologiumTimeline.echoHits(CENTER.add(3, 1, 0), CENTER));
        assertFalse(HorologiumTimeline.echoHits(CENTER.add(0, 2.001, 0), CENTER));
    }

    @Test public void recoveryBoostExpiresAtDeadline() {
        for (boolean success : new boolean[]{false, true}) {
            var window = HorologiumTimeline.Recovery.after(93, success);
            assertEquals(93 + (success ? 180 : 120), window.end());
            assertEquals(1, window.multiplierAt(92), 0);
            assertEquals(success ? 1.35 : 1.25, window.multiplierAt(93), 0);
            assertEquals(success ? 1.35 : 1.25, window.multiplierAt(window.end() - 1), 0);
            assertEquals(1, window.multiplierAt(window.end()), 0);
        }
    }

    @Test public void selectedLevelUsesMagicPowerOrNormalAttackFallback() {
        var master = com.google.gson.JsonParser.parseString("""
                {"ai":{"combat":{"style":"RANGED"}},
                 "baseStats":[{"status":"ATTACK","value":12},{"status":"RANGED_ATTACK","value":3}],
                 "levels":[{"level":20,"baseStats":[{"status":"ATTACK","value":2},{"status":"MAGIC_ATTACK","value":40}]}]}
                """).getAsJsonObject();
        assertEquals(15, HorologiumEncounter.Offense.from(java.util.Map.of(), master, 10).power(), 0);
        assertEquals(40, HorologiumEncounter.Offense.from(java.util.Map.of(), master, 20).power(), 0);
        assertEquals(75, HorologiumEncounter.Offense.from(java.util.Map.of("MAGIC_ATTACK", 75d), master, 20).power(), 0);
    }
}
