package dev.astralrecord.dev2.feature.skill.hud;

import static org.junit.Assert.*;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.junit.Test;

public class ActionRingCooldownGlyphsTest {
    @Test public void compactSparseSlotsInPresetOrderAndEncodeReadyAndBlocked() {
        var result = ActionRingCooldownGlyphs.render(List.of(entry(7, 0, 0, false), entry(-1, 20, 20, true),
                entry(2, 0, 0, true), entry(7, 20, 20, true)));
        assertEquals(6, result.children().size());
        verify(result, 0, 12, 8, 0);
        verify(result, 2, 11, 96, 0);
        verify(result, 4, 0, 97, 0);
        assertEquals(Component.empty(), ActionRingCooldownGlyphs.render(List.of()));
    }

    @Test public void encodesActualProgressAndRoundsSecondsUpUntilExpiry() {
        var active = ActionRingCooldownGlyphs.render(List.of(entry(0, 21, 40, true)));
        verify(active, 2, 5, 112, 0);
        verify(active, 4, 15, 112, 1);
        var lastTick = ActionRingCooldownGlyphs.render(List.of(entry(0, 1, 40, true)));
        verify(lastTick, 2, 1, 112, 0);
        verify(lastTick, 4, 14, 112, 1);
        var expired = ActionRingCooldownGlyphs.render(List.of(entry(0, 0, 0, true)));
        assertEquals(4, expired.children().size());
        verify(expired, 2, 11, 112, 0);
    }

    @Test public void usesThreeLayerDigitsAndCapsLargeDurations() {
        var longCooldown = ActionRingCooldownGlyphs.render(List.of(entry(0, 2460, 2460, true)));
        verify(longCooldown, 4, 14, 112, 4);
        verify(longCooldown, 6, 15, 112, 1);
        verify(longCooldown, 8, 16, 112, 5);
        var capped = ActionRingCooldownGlyphs.render(List.of(entry(0, Long.MAX_VALUE, Long.MAX_VALUE, true)));
        verify(capped, 4, 23, 112, 1);
    }

    @Test public void sharesTheDodgeOffsetAcrossHubProgressAndAllCountdownDigits() {
        int layout = 27;
        int flag = layout << 3;
        var capped = ActionRingCooldownGlyphs.render(List.of(entry(0, 20000, 20000, true)), layout);
        verify(capped, 0, 12, 8, flag);
        verify(capped, 2, 10, 112, flag);
        verify(capped, 4, 23, 112, flag + 1);
        var threeDigits = ActionRingCooldownGlyphs.render(List.of(entry(0, 2460, 2460, true)), layout);
        verify(threeDigits, 4, 14, 112, flag + 4);
        verify(threeDigits, 6, 15, 112, flag + 1);
        verify(threeDigits, 8, 16, 112, flag + 5);
    }

    private static ActionRingCooldownGlyphs.Entry entry(int slot, long remaining, long duration, boolean available) {
        return new ActionRingCooldownGlyphs.Entry(slot, remaining, duration, available);
    }

    private static void verify(Component result, int index, int glyph, int green, int blue) {
        var text = (TextComponent) result.children().get(index);
        var spacer = (TextComponent) result.children().get(index + 1);
        assertEquals(0xe100 + glyph, text.content().codePointAt(0));
        assertEquals(0xe118, spacer.content().codePointAt(0));
        assertEquals(Key.key("astralrecord:action_ring_cooldown"), text.font());
        assertEquals(text.font(), spacer.font());
        assertEquals(226 << 16 | green << 8 | blue, text.color().value());
    }
}
