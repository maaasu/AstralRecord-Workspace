package dev.astralrecord.dev2.shared.text;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentIteratorType;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.junit.Assert.*;

public class MessageCatalogTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void fallbackIsPerKeyAndCopiesCannotMutateTheCatalog() throws Exception {
        Path root = temporary.getRoot().toPath();
        Path dir = Files.createDirectories(root.resolve("config/lang"));
        Files.writeString(dir.resolve("quest-ja.json"), "{\"hello\":\"ようこそ\",\"back\":\"戻る\",\"blank\":\"既定値\"}");
        assertEquals("ようこそ", MessageCatalog.load(root,"quest").text("en","hello"));
        Files.writeString(dir.resolve("quest-en.json"), "{\"hello\":\"Welcome\",\"blank\":\"\"}");
        MessageCatalog messages = MessageCatalog.load(root,"quest","hello","back");
        assertEquals("Welcome", messages.text("en","hello"));
        assertEquals("戻る", messages.text("en","back"));
        assertEquals("", messages.text("en","blank"));
        assertEquals("ようこそ", messages.text("ja","hello"));
        assertEquals("ようこそ", messages.text("fr","hello"));
        messages.japaneseMessages().remove("hello");
        assertEquals("ようこそ", messages.text("ja","hello"));
        assertThrows(IllegalArgumentException.class, () -> messages.text("en","missing"));
    }

    @Test public void malformedOrMissingRequiredConfigurationIdentifiesTheFile() throws Exception {
        Path root = temporary.getRoot().toPath();
        Path dir = Files.createDirectories(root.resolve("config/lang"));
        for (String invalid : new String[]{"[]","null","{unquoted:1}","{\"bad\":false}","{\"a\":\"x\",\"a\":\"y\"}","{} {}"}) {
            Files.writeString(dir.resolve("ja.json"),invalid);
            IOException error = assertThrows(IOException.class, () -> MessageCatalog.load(root,""));
            assertTrue(error.getMessage(),error.getMessage().contains("ja.json"));
        }
        Files.writeString(dir.resolve("ja.json"),"{\"ok\":\"確認\"}");
        assertThrows(IOException.class, () -> MessageCatalog.load(root,"","missing"));
        Files.writeString(dir.resolve("en.json"),"{\"ok\":null}");
        IOException error = assertThrows(IOException.class, () -> MessageCatalog.load(root,""));
        assertTrue(error.getMessage(),error.getMessage().contains("en.json"));
        assertThrows(IOException.class, () -> MessageCatalog.load(root,"inventory"));
    }

    @Test public void valuesAreLiteralAndUnknownPlaceholdersStayVisible() throws Exception {
        Path root = temporary.getRoot().toPath();
        Path dir = Files.createDirectories(root.resolve("config/lang"));
        Files.writeString(dir.resolve("inventory-ja.json"),"{\"count\":\"{name}: {n}/{unknown} ({name})\"}");
        MessageCatalog messages = MessageCatalog.load(root,"inventory");
        String value = "$1\\{n}&a旅人";
        String expected = value + ": 3/{unknown} (" + value + ")";
        assertEquals(expected, messages.format("ja","count","name",value,"n",3));
        assertEquals(expected, messages.format("ja","count",Map.of("name",value,"n",3)));
        assertThrows(IllegalArgumentException.class, () -> messages.format("ja","count","name"));
        Component name = Component.text("&a{1}",NamedTextColor.RED).clickEvent(ClickEvent.runCommand("/astral"));
        Component result = MessageCatalog.insert(Component.text("{0} {1} {2} {99999999999999999999}"),
                name, Component.text("完了"));
        assertEquals("&a{1} 完了 {2} {99999999999999999999}",PlainTextComponentSerializer.plainText().serialize(result));
        assertTrue(result.children().contains(name));
    }

    @Test public void systemMessagesUsePaperColorsAndPreserveStyledArguments() throws Exception {
        var messages = MessageCatalog.load(Path.of(""), "");
        var item = Component.text("&e鉱石", NamedTextColor.BLUE);
        var result = messages.system("en", "P_5253", item, Component.text("2"));
        assertEquals("[AstralRecord] &e鉱石 (+2)", PlainTextComponentSerializer.plainText().serialize(result));
        var components = result.iterable(ComponentIteratorType.DEPTH_FIRST);
        assertTrue(StreamSupport.stream(components.spliterator(), false).anyMatch(item::equals));
        assertTrue(StreamSupport.stream(components.spliterator(), false).anyMatch(component ->
                component instanceof TextComponent text
                        && "AstralRecord".equals(text.content()) && text.color() == NamedTextColor.GOLD));
    }
}
