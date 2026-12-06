package dev.astralrecord.dev2.feature.quest.hud;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class QuestBedrockLayoutTest {
    @Test public void matchesOldPanelRowsAndClearsAnEmptyPanel() {
        var lines = List.of(
                new QuestTrackingHud.Row(QuestTrackingHud.Kind.TITLE, "森の調査", "1/2", -1),
                new QuestTrackingHud.Row(QuestTrackingHud.Kind.OBJECTIVE, "オオカミ", "2/3", 66),
                new QuestTrackingHud.Row(QuestTrackingHud.Kind.COMPLETE, "採取", "3/3", 100),
                new QuestTrackingHud.Row(QuestTrackingHud.Kind.OVERFLOW, "ほか1件", "", -1));
        assertEquals("§6森の調査  1/2\n§f◇ オオカミ  2/3\n§a◆ 採取  3/3\n§7ほか1件", QuestTrackingHud.bedrockText(lines));
        assertEquals(" ", QuestTrackingHud.bedrockText(List.of()));
        assertEquals(10, QuestTrackingHud.bedrockText(java.util.Collections.nCopies(20, lines.getFirst())).lines().count());
    }

    @Test public void subtitlesCannotAddAnotherRowOrDisplaceTheRemainingCount() {
        var overflowing = new QuestTrackingHud.Row(QuestTrackingHud.Kind.OBJECTIVE, "長".repeat(30) + "🐺", "19/20", 95);
        var newline = new QuestTrackingHud.Row(QuestTrackingHud.Kind.TITLE, "森\r\nの調査\tほか", "", -1);
        var text = QuestTrackingHud.bedrockText(List.of(newline, overflowing));
        assertEquals(2, text.lines().count());
        assertEquals("§6森  の調査 ほか", text.lines().findFirst().orElseThrow());
        assertTrue(text.endsWith("..  19/20"));
    }
}
