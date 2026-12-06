package dev.astralrecord.dev2.feature.quest.hud;

import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.junit.Test;
import static org.junit.Assert.*;

public class QuestTrackingHudGuideTest {
    @Test public void guideDoesNotRequireAnActiveQuestAndUsesThePackGuideSection() throws Exception {
        var messages = MessageCatalog.load(Path.of("."), "");
        assertEquals(Component.empty(), QuestTrackingHud.render(null, messages, "ja", null));
        var guide = new QuestTrackingHud.Guide("冒険", "スキルを装備する", 1, 3);
        var hud = QuestTrackingHud.render(null, messages, "ja", guide);
        assertNotEquals(Component.empty(), hud);
        var icons = hud.children().stream().filter(c -> c instanceof TextComponent text && text.font() != null
                && "astralrecord:quest_hud".equals(text.font().asString()) && c.color() != null
                && c.color().red() == 224).toList();
        assertEquals(2, icons.size());
        assertEquals(16, icons.get(0).color().blue());
        assertEquals(17, icons.get(1).color().blue());
    }
}
