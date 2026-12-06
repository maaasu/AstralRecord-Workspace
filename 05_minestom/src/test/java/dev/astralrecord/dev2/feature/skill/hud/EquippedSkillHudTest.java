package dev.astralrecord.dev2.feature.skill.hud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.skill.hud.EquippedSkillHud.Entry;
import dev.astralrecord.dev2.feature.skill.hud.EquippedSkillHud.Performance;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.junit.Test;

public final class EquippedSkillHudTest {
    private static final Key TEXT_FONT = Key.key("astralrecord", "quest_hud_pixel_text");
    private static final Key ICON_FONT = Key.key("astralrecord", "location_hud_icons");
    private static final Key BACKGROUND_FONT = Key.key("astralrecord", "quest_hud");

    @Test
    public void showsOnlyEnabledMetricsThatHaveBeenMeasured() throws Exception {
        var messages = MessageCatalog.load(Path.of("."), "");
        assertEquals(Component.empty(),
                EquippedSkillHud.render(List.of(), new Performance(false, false, 7.2, 48), messages, "ja", 7));
        assertEquals(Component.empty(),
                EquippedSkillHud.render(List.of(), new Performance(true, true, Double.NaN, -1), messages, "ja", 7));
        assertEquals(Component.empty(),
                EquippedSkillHud.render(List.of(), new Performance(true, true, 7.2, 48), messages, "ja", 0));
        assertEquals("MSPT7.2", row(EquippedSkillHud.render(
                List.of(), new Performance(true, false, 7.2, 48), messages, "ja", 6), 0));
        assertEquals("MSPT7.2", row(EquippedSkillHud.render(
                List.of(), new Performance(true, true, 7.2, -1), messages, "ja", 7), 0));
        assertEquals("PING0ms", row(EquippedSkillHud.render(
                List.of(), new Performance(false, true, 7.2, 0), messages, "ja", 7), 0));
        assertEquals("PING0ms", row(EquippedSkillHud.render(
                List.of(), new Performance(true, true, Double.NaN, 0), messages, "ja", 7), 0));
    }

    @Test public void restoresLocationRowsBeforePerformanceAndHonorsIndependentSettings() throws Exception {
        var messages = MessageCatalog.load(Path.of("."), "");
        var sample = new dev.astralrecord.dev2.feature.world.Worlds.HudLocation("&bNOX", "BASE", 0L);
        var metrics = new Performance(true, false, 7.2, -1);
        var shown = EquippedSkillHud.Location.of(sample, true, true);
        assertEquals("06:00", shown.time());
        assertEquals("00:00", EquippedSkillHud.formatWorldTime(18000));
        var hud = EquippedSkillHud.render(List.of(), metrics, messages, "ja", 7, shown);
        assertEquals("NOX06:00", row(hud, 0));
        assertEquals("BASE", row(hud, 1));
        assertEquals("MSPT7.2", row(hud, 2));
        var areaOnly = EquippedSkillHud.Location.of(sample, false, true);
        assertNull(areaOnly.world());
        assertNull(areaOnly.time());
        assertEquals("BASE", row(EquippedSkillHud.render(List.of(), metrics, messages, "ja", 7, areaOnly), 0));
        var frozen = new dev.astralrecord.dev2.feature.world.Worlds.HudLocation("NOX", "BASE", null);
        assertNull(EquippedSkillHud.Location.of(frozen, true, false).time());
    }

    @Test
    public void usesOnePanelForPerformanceAndSkillRows() throws Exception {
        var messages = MessageCatalog.load(Path.of("."), "");
        var skills = List.of(new Entry(1, "FIRE", 20, EquippedSkillHud.State.COOLDOWN));
        var hidden = new Performance(false, false, 7.2, 48);
        var visible = new Performance(true, true, 7.2, 48);

        var skillsOnly = EquippedSkillHud.render(skills, hidden, messages, "ja", 7);
        assertEquals("装備スキルCT", row(skillsOnly, 0));
        assertEquals("1.FIRE1.0s", row(skillsOnly, 1));

        for (int version : List.of(6, 7)) {
            var hud = EquippedSkillHud.render(skills, visible, messages, "ja", version);
            assertEquals("MSPT7.2PING48ms", row(hud, 0));
            assertEquals("", row(hud, 1));
            assertEquals("装備スキルCT", row(hud, 2));
            assertEquals("1.FIRE1.0s", row(hud, 3));
            assertEquals(Set.of(0, 2, 3), glyphs(hud, BACKGROUND_FONT).stream()
                    .map(EquippedSkillHudTest::rowIndex).collect(Collectors.toSet()));
            assertTrue(glyphs(hud, BACKGROUND_FONT).stream().allMatch(glyph -> glyph.color().red() == 131));
            assertTrue(glyphs(hud, TEXT_FONT).stream().allMatch(glyph ->
                    glyph.color().red() / 8 == 1 && (glyph.color().blue() & 128) != 0));
            assertEquals(version == 7 ? List.of(2) : List.of(),
                    glyphs(hud, ICON_FONT).stream().map(EquippedSkillHudTest::rowIndex).toList());
        }
    }

    private static String row(Component panel, int index) {
        return glyphs(panel, TEXT_FONT).stream().filter(glyph -> rowIndex(glyph) == index)
                .sorted(Comparator.comparingInt(glyph -> glyph.color().green()))
                .map(TextComponent::content).collect(Collectors.joining());
    }

    private static int rowIndex(TextComponent glyph) {
        return glyph.color().blue() & 31;
    }

    private static List<TextComponent> glyphs(Component panel, Key font) {
        return panel.children().stream().filter(TextComponent.class::isInstance).map(TextComponent.class::cast)
                .filter(glyph -> font.equals(glyph.font())).toList();
    }
}
