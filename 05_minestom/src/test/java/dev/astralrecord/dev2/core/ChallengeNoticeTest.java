package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.Notice;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Files;
import java.nio.file.Path;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ChallengeNoticeTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void oldDictionaryUsesTheStandardJapaneseChallengeNotices() throws Exception {
        Path root = directory.getRoot().toPath();
        Path catalog = Files.createDirectories(root.resolve("config/lang")).resolve("ja.json");
        Files.writeString(catalog, "{}");
        var stale = MessageCatalog.load(root, "");
        var current = MessageCatalog.load(Path.of("."), "");
        for (var notice : new Notice[] {Notice.COUNTDOWN_START, Notice.DOORS_OPENED}) {
            var expected = ChallengeActions.timedRunNotice(current, "ja", notice, 10);
            var actual = ChallengeActions.timedRunNotice(stale, "ja", notice, 10);
            var plain = PlainTextComponentSerializer.plainText();
            assertEquals(plain.serialize(expected), plain.serialize(actual));
            assertTrue(plain.serialize(actual).startsWith("[AstralRecord] "));
        }
    }

    @Test public void systemPrefixKeepsLiteralArgumentsAndComponentsUnchanged() throws Exception {
        var messages = MessageCatalog.load(Path.of("."), "");
        var argument = Component.text("モルグラス&c{0}", NamedTextColor.DARK_GREEN);
        var notice = ChallengeActions.playerNotice(messages, "ja", "challenge_entry_arrived", argument);
        var plain = PlainTextComponentSerializer.plainText().serialize(notice);
        assertTrue(plain.startsWith("[AstralRecord] "));
        assertTrue(plain.contains("モルグラス&c{0}"));
        var clickable = messages.component("ja", "dungeon_branch_emergency_join")
                .clickEvent(ClickEvent.runCommand("/dungeon emergency join fixture 4"));
        var announcement = messages.system("ja", "dungeon_branch_emergency_announcement",
                Component.text("Tester"), Component.text(4), clickable);
        assertTrue(PlainTextComponentSerializer.plainText().serialize(announcement).contains("［合流する］"));
        assertEquals(1, clicks(announcement));
    }

    private static int clicks(Component component) {
        return (component.clickEvent() == null ? 0 : 1) + component.children().stream().mapToInt(ChallengeNoticeTest::clicks).sum();
    }
}
