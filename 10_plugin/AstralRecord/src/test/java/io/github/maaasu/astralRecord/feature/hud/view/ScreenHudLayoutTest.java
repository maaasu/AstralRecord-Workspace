package io.github.maaasu.astralRecord.feature.hud.view;

import io.github.maaasu.astralRecord.feature.hud.model.SidebarBuffPageState;
import io.github.maaasu.astralRecord.feature.hud.view.LocationHudGlyphs.Format;
import io.github.maaasu.astralRecord.feature.skill.model.SkillCooldownHudEntry;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenHudLayoutTest {
    private static final Key LEGACY_LOCATION_FONT = Key.key("astralrecord", "location_hud_text");
    private static final Key PIXEL_LOCATION_FONT = Key.key("astralrecord", "quest_hud_pixel_text");
    private static final Key SPACE_FONT = Key.key("astralrecord", "quest_hud_space");

    // HUD design 10-hud: visibility filters do not reserve disabled display rows.
    @Test
    void hidingEveryOrdinaryRowProducesNoOverlay() {
        var rows = layout(null, null, null, List.of());
        assertEquals(List.of(), rows);
        assertEquals(Component.empty(), LocationHudGlyphs.render(rows, Format.PIXEL_V6));
    }

    @Test
    void worldAndAreaAreIndependentAndEquippedSkillsNeedNoLeadingBlankRow() {
        var worldOnly = layout("World", null, null, List.of());
        var areaOnly = layout(null, "Area", null, List.of());
        assertEquals(1, worldOnly.size());
        assertEquals(1, areaOnly.size());
        assertNotEquals(worldOnly, areaOnly);
        var equipped = new SkillCooldownHudEntry(3, "Skill", 30, SkillCooldownHudEntry.State.COOLDOWN);
        var onlySkills = layout(null, null, null, List.of(equipped));
        assertEquals(2, onlySkills.size());
        assertEquals(2, onlySkills.getFirst().labels().size());
        assertEquals(4, layout("World", null, null, List.of(equipped)).size());
    }

    @Test
    void eachPerformanceValueCanBeRenderedAlone() {
        var mspt = perf(true, false);
        var ping = perf(false, true);
        var both = perf(true, true);
        assertEquals(2, layout(null, null, mspt, List.of()).getFirst().labels().size());
        assertEquals(2, layout(null, null, ping, List.of()).getFirst().labels().size());
        assertEquals(4, layout(null, null, both, List.of()).getFirst().labels().size());
        assertNotEquals(layout(null, null, mspt, List.of()), layout(null, null, ping, List.of()));
    }

    @Test
    void onlyVersionSixUsesTheQuestPixelWidthsForLayoutAndCursorCancellation() {
        String world = "i".repeat(60);
        for (int version : List.of(4, 5)) {
            var format = Format.forPack(version);
            var rows = layout(world, null, null, List.of(), format);
            assertEquals(2, rows.size());
            var letters = LocationHudGlyphs.render(rows, format).children().stream()
                    .filter(child -> !SPACE_FONT.equals(child.font())).toList();
            assertTrue(letters.stream().allMatch(child -> LEGACY_LOCATION_FONT.equals(child.font())));
        }
        var format = Format.forPack(6);
        var rows = layout(world, null, null, List.of(), format);
        assertEquals(1, rows.size());
        var children = LocationHudGlyphs.render(rows, format).children();
        var first = children.stream().filter(child -> PIXEL_LOCATION_FONT.equals(child.font())).findFirst().orElseThrow();
        assertEquals(TextColor.color(0, 46, 0), first.color());
        assertEquals("\uE002", ((TextComponent) children.get(children.indexOf(first) + 1)).content());
    }

    @Test
    void backgroundMarkersCoverOnlyContentRowsAndPrecedeTheForeground() {
        var world = layout("i W", null, null, List.of(), Format.PIXEL_V6).getFirst();
        var blank = new LocationHudGlyphs.Row(List.of(), 0);
        var icon = new LocationHudGlyphs.Row(List.of(), 0xEA00);
        var children = LocationHudGlyphs.render(List.of(world, blank, icon), Format.PIXEL_V6).children().stream()
                .filter(child -> !SPACE_FONT.equals(child.font())).toList();
        assertEquals(List.of(
                TextColor.color(130, 152, 96), TextColor.color(130, 160, 64),
                TextColor.color(130, 164, 32), TextColor.color(130, 166, 0),
                TextColor.color(130, 8, 98), TextColor.color(130, 16, 66), TextColor.color(130, 20, 34)),
                children.subList(0, 7).stream().map(Component::color).toList());
        assertTrue(children.subList(0, 7).stream().allMatch(child -> ((TextComponent) child).content().equals("\uE010")));
        assertEquals(List.of(TextColor.color(8, 154, 0), TextColor.color(8, 160, 0), TextColor.color(15, 10, 2)),
                children.subList(7, children.size()).stream().map(Component::color).toList());
    }

    private static LocationHudGlyphs.Performance perf(boolean mspt, boolean ping) {
        return new LocationHudGlyphs.Performance(7.0, 36, NamedTextColor.GREEN, NamedTextColor.GREEN, mspt, ping);
    }

    private static List<LocationHudGlyphs.Row> layout(String world, String area, LocationHudGlyphs.Performance performance,
            List<SkillCooldownHudEntry> skills) {
        return layout(world, area, performance, skills, Format.PIXEL_V6);
    }

    private static List<LocationHudGlyphs.Row> layout(String world, String area, LocationHudGlyphs.Performance performance,
            List<SkillCooldownHudEntry> skills, Format format) {
        return LocationHudGlyphs.layout(world, area, 10, performance, null, null, new SidebarBuffPageState(), List.of(),
                false, null, LocalDateTime.of(2026, 11, 16, 0, 0), skills, format);
    }
}
