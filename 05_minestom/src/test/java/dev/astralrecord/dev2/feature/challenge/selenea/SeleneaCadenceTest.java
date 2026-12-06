package dev.astralrecord.dev2.feature.challenge.selenea;

import static dev.astralrecord.dev2.feature.challenge.selenea.SeleneaCadence.Move.*;
import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class SeleneaCadenceTest {
    @Test
    public void thresholdSkipStillRequiresBothEntireUltimatesAndResetsRotation() {
        var cadence = new SeleneaCadence();
        cadence.observeHealth(19, 100);
        assertEquals(INTRO, cadence.next());
        cadence.finishIntro();
        cadence.observeHealth(88, 100);
        assertEquals(ULTIMATE, cadence.next());
        finish(cadence, 2, 4);
        assertEquals(INTERLUDE, cadence.followUp(ULTIMATE).move());
        assertEquals(ULTIMATE, cadence.next());
        assertFalse(cadence.finishWave(new SeleneaCadence.Wave(3, 0)));
        finish(cadence, 3, 6);
        assertEquals(List.of(FORK, MARKS, BLINK, PASSAGE, INNER, SEALS), rotation(cadence, 6));
        assertEquals(new SeleneaCadence.FollowUp(ECHO, 90), cadence.followUp(FORK));
        assertEquals(new SeleneaCadence.FollowUp(REPRINT, 0), cadence.followUp(MARKS));
        assertEquals(new SeleneaCadence.FollowUp(TURN_PAGE, 90), cadence.followUp(PASSAGE));
    }

    @Test
    public void retriesFailedOrdinaryStartButSkipsAnUnsafeBlinkAndAlternatesTheMoon() {
        var cadence = new SeleneaCadence();
        cadence.finishIntro();
        cadence.observeHealth(60, 100);
        cadence.rotationResult(FORK, false);
        assertEquals(FORK, cadence.next());
        assertEquals(List.of(FORK, MARKS, BLINK, INNER, SEALS), rotation(cadence, 5));
        cadence.observeHealth(59, 100);
        finish(cadence, 2, 4);
        assertEquals(List.of(FORK, PASSAGE, MARKS, BLINK, INNER), rotation(cadence, 5));
        assertEquals(OUTER, cadence.followUp(INNER).move());
        assertEquals(RECOVERY, cadence.followUp(OUTER).move());
        assertEquals(List.of(SEALS, FORK, PASSAGE, MARKS, BLINK, OUTER), rotation(cadence, 6));
        assertEquals(INNER, cadence.followUp(OUTER).move());
        assertEquals(RECOVERY, cadence.followUp(INNER).move());
        cadence.observeHealth(20, 100);
        assertEquals(2, cadence.phase());
        assertFalse(cadence.ultimatePending());
    }

    @Test
    public void abortDoesNotCompleteThresholdAndFieldWarningsMatchLegacy() {
        var cadence = new SeleneaCadence();
        cadence.finishIntro();
        cadence.observeHealth(50, 100);
        var initial = cadence.startOrRetryUltimate();
        assertFalse(cadence.finishWave(initial));
        var aborted = cadence.startOrRetryUltimate();
        cadence.abortUltimate();
        var restarted = cadence.startOrRetryUltimate();
        assertEquals(0, restarted.index());
        assertFalse(cadence.finishWave(initial));
        assertFalse(cadence.finishWave(aborted));
        assertSame(restarted, cadence.startOrRetryUltimate());
        assertEquals(75, OUTER.warningTicks(false));
        assertEquals(180, OUTER.warningTicks(true));
        assertEquals(220, PASSAGE.warningTicks(true));
        assertEquals(280, SEALS.warningTicks(true));
        assertEquals(15, RECOVERY.warningTicks(true));
        assertEquals(SeleneaAttackArea.Shape.ULTIMATE_PASSAGE, SeleneaCadence.waveShape(3));
        assertEquals(SeleneaAttackArea.Shape.INNER, SeleneaCadence.waveShape(4));
        assertEquals(SeleneaAttackArea.Shape.OUTER, SeleneaCadence.waveShape(5));
    }

    private static void finish(SeleneaCadence cadence, int phase, int waves) {
        for (int i = 0; i < waves; i++) {
            var wave = cadence.startOrRetryUltimate();
            assertEquals(i, wave.index());
            assertEquals(phase, wave.targetPhase());
            assertEquals(i == waves - 1, cadence.finishWave(wave));
            assertEquals(i == waves - 1 ? phase : phase - 1, cadence.phase());
        }
    }

    private static List<SeleneaCadence.Move> rotation(SeleneaCadence cadence, int count) {
        var result = new ArrayList<SeleneaCadence.Move>();
        for (int i = 0; i < count; i++) {
            var move = cadence.next();
            result.add(move);
            cadence.rotationResult(move, move != BLINK);
        }
        return result;
    }
}
