package dev.astralrecord.dev2.feature.quest.hud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.quest.hud.QuestTrackingHud.Kind;
import dev.astralrecord.dev2.feature.quest.hud.QuestTrackingHud.Objective;
import dev.astralrecord.dev2.feature.quest.hud.QuestTrackingHud.Quest;
import dev.astralrecord.dev2.feature.quest.hud.QuestTrackingHud.Row;
import dev.astralrecord.dev2.shared.hud.HudGlyphs;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import org.junit.BeforeClass;
import org.junit.Test;

public final class QuestTrackingHudTest {
    private static final Key SHAPES = Key.key("astralrecord", "quest_hud");
    private static final Key PIXELS = Key.key("astralrecord", "quest_hud_pixel_text");
    private static final Key SPACE = Key.key("astralrecord", "quest_hud_space");
    private static MessageCatalog messages;

    @BeforeClass
    public static void loadMessages() throws IOException {
        messages = MessageCatalog.load(Path.of(""), "quest");
    }

    @Test
    public void tracksInAcceptanceOrderAndShowsCompletedConditionsAndTurnIn() {
        List<Row> rows = QuestTrackingHud.rows(List.of(
                new Quest("アルネリアの討伐依頼", false, List.of(
                        new Objective("モスシェル", 13, 30), new Objective("グラスボア", 20, 20))),
                new Quest("花の採集", true, List.of(new Objective("花", 3, 3)))), messages, "ja");

        assertEquals(List.of(new Row(Kind.TITLE, "アルネリアの討伐依頼", "1/2", -1),
                new Row(Kind.OBJECTIVE, "モスシェル", "13/30", 43),
                new Row(Kind.COMPLETE, "グラスボア", "20/20", 100),
                new Row(Kind.TITLE, "花の採集", "報告できます", -1),
                new Row(Kind.COMPLETE, "花", "3/3", 100)), rows);
    }

    @Test
    public void keepsBothOverflowCountsWithinTenRowsAndDisplaysAtMostThreeQuests() {
        List<Objective> many = IntStream.rangeClosed(1, 12)
                .mapToObj(i -> new Objective("条件" + i, 0, 2)).toList();
        Quest shortQuest = new Quest("討伐", false, List.of(new Objective("目標", 0, 2)));
        List<Row> longest = QuestTrackingHud.rows(List.of(new Quest("依頼", false, many), shortQuest), messages, "ja");

        assertEquals(10, longest.size());
        assertEquals("他5件の条件", longest.get(8).label());
        assertEquals("他1件の依頼", longest.get(9).label());

        List<Row> several = QuestTrackingHud.rows(List.of(shortQuest, shortQuest, shortQuest, shortQuest), messages, "ja");
        assertEquals(7, several.size());
        assertEquals("他1件の依頼", several.getLast().label());
        assertEquals(Component.empty(), QuestTrackingHud.glyphs(List.of()));
    }

    @Test
    public void usesThePackMarkersAndCancelsEveryGlyphAdvance() {
        assertTrue(HudGlyphs.available());
        var rendered = QuestTrackingHud.glyphs(List.of(
                new Row(Kind.TITLE, "アルネリア", "", -1),
                new Row(Kind.OBJECTIVE, "苔", "2/10", 20)));
        List<Component> parts = rendered.children();
        assertEquals(0, parts.size() % 2);
        int progressGlyphs = 0;
        for (int i = 0; i < parts.size(); i += 2) {
            TextComponent glyph = (TextComponent) parts.get(i);
            TextComponent space = (TextComponent) parts.get(i + 1);
            int advance = SHAPES.equals(glyph.font()) ? 7 : HudGlyphs.pixelWidth(glyph.content());
            assertEquals(SPACE, space.font());
            assertEquals(0xE000 + advance, space.content().codePointAt(0));
            if (SHAPES.equals(glyph.font()) && (glyph.color().red() == 222 || glyph.color().red() == 223)) {
                progressGlyphs++;
            }
        }
        assertEquals(2, progressGlyphs);
        assertEquals(TextColor.color(224, 32, 0), parts.getFirst().color());
        Component firstLetter = parts.get(2);
        assertEquals(PIXELS, firstLetter.font());
        assertEquals(TextColor.color(184, 26, 0), firstLetter.color());
        assertEquals(ShadowColor.shadowColor(0xffb81a20), firstLetter.shadowColor());
    }

    @Test
    public void fitsLongLabelsToThePixelWidthAndReturnsTheirInkExtent() {
        var component = HudGlyphs.builder();
        int bound = HudGlyphs.pixelWidth("ア…");
        int right = HudGlyphs.appendPixelText(component, "アルネリア", bound, 31, 185, 1, true);
        var parts = component.build().children();

        assertEquals(List.of("ア", "…"), IntStream.of(0, 2)
                .mapToObj(i -> ((TextComponent) parts.get(i)).content()).toList());
        assertEquals(4, parts.size());
        assertEquals(31 + bound - 1, right);
    }
}
