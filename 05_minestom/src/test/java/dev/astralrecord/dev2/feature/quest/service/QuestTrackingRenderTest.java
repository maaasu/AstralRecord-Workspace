package dev.astralrecord.dev2.feature.quest.service;

import static org.junit.Assert.assertEquals;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.quest.hud.QuestTrackingHud;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Collectors;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.junit.Test;

public final class QuestTrackingRenderTest {
    private static final Key PIXELS = Key.key("astralrecord", "quest_hud_pixel_text");

    @Test
    public void rendersByAcceptanceTimeThenQuestIdEvenWhenApiOrderDiffers() throws IOException {
        var catalog = new QuestCatalog(Map.of("a", definition("Late"), "b", definition("Unknown"),
                "c", definition("First"), "d", definition("Second"), "e", definition("Third")),
                Map.of(), (npc, board) -> false, id -> null);
        var state = JsonParser.parseString("""
                {"activeQuests":[
                    {"questId":"a","acceptedAtEpochMillis":300,"readyToTurnIn":false,"objectiveProgress":[]},
                    {"questId":"b","readyToTurnIn":false,"objectiveProgress":[]},
                    {"questId":"e","acceptedAtEpochMillis":200,"readyToTurnIn":false,"objectiveProgress":[]},
                    {"questId":"d","acceptedAtEpochMillis":200,"readyToTurnIn":false,"objectiveProgress":[]},
                    {"questId":"c","acceptedAtEpochMillis":100,"readyToTurnIn":false,"objectiveProgress":[]}
                ]}
                """).getAsJsonObject();
        var messages = MessageCatalog.load(Path.of(""), "quest");
        var hud = QuestTrackingHud.render(new QuestService.Page(catalog, state, 5, ""), messages, "ja");

        assertEquals("First", line(hud, 0));
        assertEquals("Second", line(hud, 2));
        assertEquals("Third", line(hud, 4));
        assertEquals("…他2件の依頼", line(hud, 6));
    }

    private static JsonObject definition(String name) {
        JsonObject quest = JsonParser.parseString("""
                {"objectives":[{"type":"KILL_MOB","targetId":"dummy","label":"Test","amount":2}]}
                """).getAsJsonObject();
        quest.addProperty("name", name);
        return quest;
    }

    private static String line(Component hud, int row) {
        return hud.children().stream()
                .filter(component -> PIXELS.equals(component.font()) && (component.color().blue() & 15) == row)
                .map(component -> ((TextComponent) component).content()).collect(Collectors.joining());
    }
}
