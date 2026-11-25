package io.github.maaasu.astralRecord.feature.hud.view;

import io.github.maaasu.astralRecord.feature.buff.model.ActiveBuff;
import io.github.maaasu.astralRecord.feature.buff.model.BuffType;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonSidebarInfo;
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
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenHudLayoutTest {
    private static final Key LEGACY_LOCATION_FONT = Key.key("astralrecord", "location_hud_text");
    private static final Key PIXEL_LOCATION_FONT = Key.key("astralrecord", "quest_hud_pixel_text");
    private static final Key SPACE_FONT = Key.key("astralrecord", "quest_hud_space");
    private static final Key LOCATION_ICON_FONT = Key.key("astralrecord", "location_hud_icons");

    // HUD design 10-hud: visibility filters do not reserve disabled display rows.
    @Test
    void hidingEveryOrdinaryRowProducesNoOverlay() {
        for (var format : Format.values()) {
            var rows = layout(null, null, null, List.of(), format);
            assertEquals(List.of(), rows);
            assertEquals(Component.empty(), LocationHudGlyphs.render(rows, format));
        }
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
    void pixelVersionsUseTheQuestPixelWidthsForLayoutAndCursorCancellation() {
        String world = "i".repeat(60);
        for (int version : List.of(4, 5)) {
            var format = Format.forPack(version);
            var rows = layout(world, null, null, List.of(), format);
            assertEquals(2, rows.size());
            var letters = LocationHudGlyphs.render(rows, format).children().stream()
                    .filter(child -> !SPACE_FONT.equals(child.font())).toList();
            assertTrue(letters.stream().allMatch(child -> LEGACY_LOCATION_FONT.equals(child.font())));
        }
        for (int version : List.of(6, 7)) {
            var format = Format.forPack(version);
            var rows = layout(world, null, null, List.of(), format);
            assertEquals(1, rows.size());
            var children = LocationHudGlyphs.render(rows, format).children();
            var first = children.stream().filter(child -> PIXEL_LOCATION_FONT.equals(child.font())).findFirst().orElseThrow();
            assertEquals(TextColor.color(0, 46, 0), first.color());
            assertEquals("\uE002", ((TextComponent) children.get(children.indexOf(first) + 1)).content());
        }
    }

    @Test
    void backgroundMarkersCoverOnlyContentRowsAndPrecedeTheForeground() {
        var world = layout("i W", null, null, List.of(), Format.PIXEL_V6).getFirst();
        var blank = new LocationHudGlyphs.Row(List.of(), 0);
        var icon = new LocationHudGlyphs.Row(List.of(), 0xEA00);
        var rows = List.of(world, blank, icon);
        var legacy = LocationHudGlyphs.render(rows, Format.PIXEL_V6);
        assertEquals(legacy, LocationHudGlyphs.render(rows, Format.PIXEL_ICONS_V7));
        var children = legacy.children().stream()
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

    @Test
    void versionSevenAnchorsHeadingIconsAndBackgroundsToTheFirstVisibleGlyph() {
        var skills = List.of(new SkillCooldownHudEntry(3, "Skill", 30, SkillCooldownHudEntry.State.COOLDOWN));
        for (int version : List.of(4, 5, 6, 7)) {
            var format = Format.forPack(version);
            var rows = layout("World", "Area", null, skills, format);
            var children = LocationHudGlyphs.render(rows, format).children();
            var icons = children.stream().filter(child -> LOCATION_ICON_FONT.equals(child.font())).toList();
            if (version < 7) {
                assertEquals(List.of(), icons);
                continue;
            }
            assertEquals(List.of("\uEB00", "\uEB01", "\uEB02"), icons.stream().map(ScreenHudLayoutTest::glyph).toList());
            assertEquals(List.of(0, 1, 3), icons.stream().map(ScreenHudLayoutTest::rowIndex).toList());
            for (Component icon : icons) {
                int row = rowIndex(icon);
                int firstText = children.stream().filter(child -> PIXEL_LOCATION_FONT.equals(child.font())
                                && rowIndex(child) == row)
                        .mapToInt(child -> child.color().green()).min().orElseThrow();
                int backgroundLeft = children.stream().filter(child -> glyph(child).equals("\uE010") && rowIndex(child) == row)
                        .mapToInt(child -> child.color().green()).min().orElseThrow();
                assertEquals(firstText - 12, icon.color().green());
                assertEquals(icon.color().green() - 2, backgroundLeft);
                assertEquals("\uE00B", glyph(children.get(children.indexOf(icon) + 1)));
            }
            assertTrue(children.stream().noneMatch(child -> glyph(child).equals("\uE010") && rowIndex(child) == 2));
        }
    }

    @Test
    void reservesIconSpaceForLongNamesAndDrawsTheCompassOnlyOnTheFirstLine() {
        String world = "i".repeat(75);
        String area = "W".repeat(40);
        assertEquals(2, layout(world, area, null, List.of(), Format.PIXEL_V6).size());
        var format = Format.PIXEL_ICONS_V7;
        var rows = layout(world, area, null, List.of(), format);
        assertEquals(3, rows.size());
        var children = LocationHudGlyphs.render(rows, format).children();
        var icons = children.stream().filter(child -> LOCATION_ICON_FONT.equals(child.font())).toList();
        assertEquals(List.of("\uEB00", "\uEB01"), icons.stream().map(ScreenHudLayoutTest::glyph).toList());
        assertEquals(List.of(0, 2), icons.stream().map(ScreenHudLayoutTest::rowIndex).toList());
        assertEquals(10, icons.getFirst().color().green());
        assertTrue(icons.stream().allMatch(icon -> icon.color().green() >= 10));
        assertTrue(children.stream().anyMatch(child -> glyph(child).equals("…") && rowIndex(child) == 2));
    }

    @Test
    void wrapsIntoAThirdWorldLineOnlyWhenTheFirstTwoLinesAreFull() {
        var format = Format.PIXEL_ICONS_V7;
        assertEquals(1, layout("W".repeat(24), null, null, List.of(), format).size());
        assertEquals(2, layout("W".repeat(25), null, null, List.of(), format).size());
        assertEquals(2, layout("W".repeat(50), null, null, List.of(), format).size());
        String world = "W".repeat(51);
        var rows = layout(world, null, null, List.of(), format);
        assertEquals(3, rows.size());
        var glyphs = LocationHudGlyphs.render(rows, format).children();
        assertEquals(51, glyphs.stream().filter(child -> PIXEL_LOCATION_FONT.equals(child.font())
                && glyph(child).equals("W")).count());
        assertEquals(List.of(0), glyphs.stream().filter(child -> LOCATION_ICON_FONT.equals(child.font()))
                .map(ScreenHudLayoutTest::rowIndex).toList());
        assertEquals(2, layout(world, null, null, List.of(), Format.PIXEL_V6).size());

        var longerRows = layout("W".repeat(77), null, null, List.of(), format);
        assertEquals(3, longerRows.size());
        assertEquals(List.of(2), LocationHudGlyphs.render(longerRows, format).children().stream()
                .filter(child -> PIXEL_LOCATION_FONT.equals(child.font()) && glyph(child).equals("…"))
                .map(ScreenHudLayoutTest::rowIndex).toList());
    }

    @Test
    void worldClockKeepsItsWidthOnTheHeadingRowWhenTheNameWraps() {
        String world = "W".repeat(45);
        String time = "06:00";
        for (int version : List.of(4, 5, 6, 7)) {
            var format = Format.forPack(version);
            var rows = LocationHudGlyphs.layout(world, time, null, 0, null, null, null, new SidebarBuffPageState(),
                    List.of(), false, null, LocalDateTime.of(2026, 11, 16, 0, 0), List.of(), format);
            assertTrue(rows.size() > 1);
            var children = LocationHudGlyphs.render(rows, format).children();
            Key font = version < 6 ? LEGACY_LOCATION_FONT : PIXEL_LOCATION_FONT;
            var glyphs = children.stream().filter(child -> font.equals(child.font())).toList();
            var clock = glyphs.stream().filter(child -> time.contains(glyph(child))).toList();
            assertEquals(time, clock.stream().map(ScreenHudLayoutTest::glyph).collect(Collectors.joining()));
            assertTrue(clock.stream().allMatch(child -> rowIndex(child) == 0));
            int lastNameGlyph = glyphs.stream().filter(child -> rowIndex(child) == 0 && glyph(child).equals("W"))
                    .mapToInt(child -> child.color().green()).max().orElseThrow();
            assertTrue(lastNameGlyph < clock.getFirst().color().green());
            assertTrue(glyphs.stream().anyMatch(child -> rowIndex(child) > 0 && glyph(child).equals("W")));
            assertEquals(version == 7 ? List.of(0) : List.of(), children.stream()
                    .filter(child -> LOCATION_ICON_FONT.equals(child.font())).map(ScreenHudLayoutTest::rowIndex).toList());
        }
    }

    @Test
    void worldClockFormatsMinecraftTimeAcrossMidnightAndDawn() {
        assertEquals("06:00", PlayerHudView.formatWorldTime(0L));
        assertEquals("12:00", PlayerHudView.formatWorldTime(6_000L));
        assertEquals("18:00", PlayerHudView.formatWorldTime(12_000L));
        assertEquals("23:59", PlayerHudView.formatWorldTime(17_999L));
        assertEquals("00:00", PlayerHudView.formatWorldTime(18_000L));
        assertEquals("05:59", PlayerHudView.formatWorldTime(23_999L));
        assertEquals("06:00", PlayerHudView.formatWorldTime(24_000L));
    }

    @Test
    void thirdWorldLineKeepsTheCombinedHudWithinTheThirtyTwoRowLimit() {
        var format = Format.PIXEL_ICONS_V7;
        var skills = IntStream.range(0, SkillCooldownHudEntry.MAX_ENTRIES)
                .mapToObj(slot -> new SkillCooldownHudEntry(slot, "Skill", 30, SkillCooldownHudEntry.State.COOLDOWN)).toList();
        var participants = IntStream.range(0, 6).mapToObj(index -> "W".repeat(16) + index).toList();
        var dungeon = new DungeonSidebarInfo("Dungeon", 0, 3, 0, 3, participants, -1);
        var now = LocalDateTime.of(2026, 11, 16, 0, 0);
        var buffs = IntStream.range(0, 6).mapToObj(index -> {
            var type = new BuffType("buff" + index, "BUFF", "Buff", 200, true, false, null, List.of());
            return new ActiveBuff(type, now, now.plusMinutes(1));
        }).toList();
        var rows = LocationHudGlyphs.layout("W".repeat(51), null, "Area", 10, perf(true, true), null, dungeon,
                new SidebarBuffPageState(), buffs, true, new BuffHudIcons(), now, skills, format);
        assertEquals(32, rows.size());
        assertTrue(LocationHudGlyphs.render(rows, format).children().stream()
                .anyMatch(child -> glyph(child).equals("\uE010") && child.color().red() == 159 && rowIndex(child) == 31));
    }

    private static String glyph(Component component) {
        return ((TextComponent) component).content();
    }

    private static int rowIndex(Component glyph) {
        return glyph.color().blue() & 31;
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
        return LocationHudGlyphs.layout(world, null, area, 10, performance, null, null, new SidebarBuffPageState(), List.of(),
                false, null, LocalDateTime.of(2026, 11, 16, 0, 0), skills, format);
    }
}
