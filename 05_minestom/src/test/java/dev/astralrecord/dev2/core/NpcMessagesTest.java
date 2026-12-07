package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Files;
import java.util.List;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class NpcMessagesTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void restoresColoredMiraDialogueOnlyForItsDefinedClick() throws Exception {
        var root = folder.getRoot().toPath();
        Files.writeString(Files.createDirectories(root.resolve("config/lang")).resolve("ja.json"),
                "{\"P_5940\":\"&7[AstralRecord]\"}");
        var messages = MessageCatalog.load(root, "", "P_5940");
        var npc = JsonParser.parseString("""
                {"interactions":{"leftClick":[
                    {"id":"message","params":{"message":"&b職業案内人ミラ&7: 進みたい道を選んでみて。"}},
                    {"id":"command","params":{"command":"not_a_dialogue"}},
                    {"id":"message","params":{"message":"  "}},
                    {"id":"message","params":{"message":42}}
                  ],"rightClick":[{"id":"gui","params":{"type":"CLASS"}}]}}
                """).getAsJsonObject();
        var lines = NpcMessages.render(npc, "leftClick", messages, "ja");
        var plain = PlainTextComponentSerializer.plainText();
        assertEquals(List.of("[AstralRecord] 職業案内人ミラ: 進みたい道を選んでみて。"),
                lines.stream().map(plain::serialize).toList());
        var body = lines.getFirst().children().getLast();
        assertTrue(body.color() == NamedTextColor.AQUA
                || body.children().stream().anyMatch(segment -> segment.color() == NamedTextColor.AQUA));
        assertTrue(NpcMessages.render(npc, "rightClick", messages, "ja").isEmpty());
        assertEquals(NavigationNpcActions.Action.CLASS, NavigationNpcActions.resolve(npc, "rightClick"));
    }
}
