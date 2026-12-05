package dev.astralrecord.dev2.feature.hud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.hud.StatusHud.Gauge;
import dev.astralrecord.dev2.feature.hud.StatusHud.Profile;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;

public final class StatusHudTest {
    private static final Key GAMEPLAY = Key.key("astralrecord", "gameplay_hud");
    private static final Key PLAYER = Key.key("astralrecord", "profile_hud_player");
    private static final Key CLASS = Key.key("astralrecord", "profile_hud_class");
    private static final Key CLASS_NAME = Key.key("astralrecord", "profile_hud_class_name_compact");
    private static final Gauge HALF = new Gauge(60, 120);

    @Test
    public void drawsThreeResourceGaugesAndTwoProfileLinesWithExistingFonts() {
        var profile = new Profile(20, "&b剣士", 9, 12_345L, 63);
        var details = Component.text("討伐対象 19.5/28", NamedTextColor.GOLD);
        Component hud = StatusHud.render(HALF, new Gauge(20, 40), new Gauge(40, 80), profile, details, true, 0);

        String text = visibleText(hud);
        assertTrue(text.contains("\ue90060/120"));
        assertTrue(text.contains("\ue90120/40"));
        assertTrue(text.contains("\ue90240/80"));
        assertTrue(text.contains("Lv. 20"));
        assertTrue(text.contains("12,345 G"));
        assertTrue(text.contains("剣士    Lv. 9"));
        assertTrue(text.contains("63%"));
        assertTrue(hasGlyph(hud, '\ue965', GAMEPLAY, null));
        assertTrue(hasGlyph(hud, '\ue940', PLAYER, NamedTextColor.AQUA));
        assertTrue(hasGlyph(hud, '\ue942', CLASS, NamedTextColor.LIGHT_PURPLE));
        assertTrue(hasGlyph(hud, '剣', CLASS_NAME, NamedTextColor.AQUA));
        assertNull(hud.font());
        assertEquals(details, hud.children().getLast());
    }

    @Test
    public void skipsUnavailableResourcesAndKeepsARealZeroValue() {
        var profile = new Profile(1, "取扱範囲外😀", 1, null, null);
        Component hud = StatusHud.render(HALF, null, new Gauge(0, 0), profile, Component.empty(), false, 0);

        String text = visibleText(hud);
        assertTrue(text.contains("\ue9020/0"));
        assertFalse(text.contains("\ue901"));
        assertFalse(text.contains("\ue941"));
        assertFalse(text.contains("\ue943"));
        assertFalse(text.contains("😀"));
        assertTrue(text.contains("\ue942 Lv. 1"));
        assertTrue(hasGlyph(hud, '\ue910', GAMEPLAY, null));
        assertTrue(hasGlyph(hud, '\ue915', GAMEPLAY, null));
    }

    @Test
    public void onlyPulsesTheHealthGaugeDuringLowHealth() {
        var health = new Gauge(5, 100);
        var tickZero = StatusHud.render(health, null, null, null, Component.empty(), true, 0);
        var tickTen = StatusHud.render(health, null, null, null, Component.empty(), true, 10);
        assertTrue(hasGlyph(tickZero, '\ue961', GAMEPLAY, TextColor.color(0xffb092)));
        assertTrue(hasGlyph(tickTen, '\ue961', GAMEPLAY, TextColor.color(0xe35f73)));
    }

    @Test
    public void preservesFractionalResourceValuesToOneDecimalPlace() {
        var hud = StatusHud.render(new Gauge(219.4, 220), new Gauge(0.16, 18.3), new Gauge(79.99, 80),
                null, Component.empty(), true, 0);

        String text = visibleText(hud);
        assertTrue(text.contains("\ue900219.4/220"));
        assertTrue(text.contains("\ue9010.2/18.3"));
        assertTrue(text.contains("\ue90280/80"));
        assertTrue(hasGlyph(hud, '.', GAMEPLAY, NamedTextColor.WHITE));
    }

    @Test
    public void usesTheSmallestDrawableUnitForAPositiveAmountBelowTheRoundingThreshold() {
        var hud = StatusHud.render(new Gauge(0.04, 220), new Gauge(0, 50), new Gauge(0.001, 15),
                null, Component.empty(), true, 0);

        String text = visibleText(hud);
        assertTrue(text.contains("\ue9000.1/220"));
        assertTrue(text.contains("\ue9010/50"));
        assertTrue(text.contains("\ue9020.1/15"));
    }

    @Test
    public void centersResourcesAboveTheTwentyFourGlyphCastBar() {
        var castBar = Component.text("█".repeat(12), NamedTextColor.GREEN)
                .append(Component.text("█".repeat(12), NamedTextColor.GRAY));
        Component hud = StatusHud.render(HALF, null, null, null, castBar, true, 0);

        var overlay = (TextComponent) hud.children().getFirst();
        int leftFromCastBar = overlay.content().codePoints().map(glyph -> 1 << (glyph - 0xe950)).sum();
        // 26.3のクライアントで詠唱行は120px。HPゲージは53pxなので左端は中央から26px。
        assertEquals(-26, -120 / 2 + leftFromCastBar);
        assertEquals(castBar, hud.children().getLast());
    }

    private static String visibleText(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component).replaceAll("[\ue950-\ue959]", "");
    }

    private static boolean hasGlyph(Component component, char glyph, Key font, TextColor color) {
        return hasGlyph(component, glyph, font, color, null);
    }

    private static boolean hasGlyph(Component component, char glyph, Key font, TextColor color, Key inheritedFont) {
        Key effectiveFont = component.font() == null ? inheritedFont : component.font();
        if (component instanceof TextComponent text && text.content().indexOf(glyph) >= 0
                && font.equals(effectiveFont) && (color == null || color.equals(component.color()))) return true;
        return component.children().stream().anyMatch(child -> hasGlyph(child, glyph, font, color, effectiveFont));
    }
}
