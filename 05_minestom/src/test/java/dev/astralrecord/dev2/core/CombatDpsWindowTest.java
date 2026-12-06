package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;

public class CombatDpsWindowTest {
    private static final long SEC = 1_000_000_000L;

    @Test public void usesThePaperRecordAndReadWindowsWithExactBoundaries() {
        var window = new CombatDpsWindow();
        window.record(0, 40);
        window.record(SEC, 10);
        assertEquals(5, window.perSecond(SEC), 0d);
        window.record(SEC + 1, 5);
        assertEquals(1.5, window.perSecond(SEC + 1), 0d);
        assertEquals(1.5, window.perSecond(11 * SEC), 0d);
        assertEquals(.5, window.perSecond(11 * SEC + 1), 0d);
        assertEquals(0, window.perSecond(11 * SEC + 2), 0d);
    }

    @Test public void ignoresInvalidHitsAndUsesThePaperTextFormat() {
        var window = new CombatDpsWindow();
        for (double v : new double[]{0, -5, Double.NaN, Double.POSITIVE_INFINITY}) window.record(0, v);
        assertEquals(0, window.perSecond(0), 0d);
        var text = PlainTextComponentSerializer.plainText();
        assertEquals("〚DPS 0/s〛", text.serialize(CombatDisplay.dpsText(0)));
        assertEquals("〚DPS 5/s〛", text.serialize(CombatDisplay.dpsText(5)));
        assertEquals("〚DPS 5.1/s〛", text.serialize(CombatDisplay.dpsText(5.1)));
    }
}
