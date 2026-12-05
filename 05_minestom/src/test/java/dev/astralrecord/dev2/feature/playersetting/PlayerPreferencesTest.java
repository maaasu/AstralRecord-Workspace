package dev.astralrecord.dev2.feature.playersetting;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PlayerPreferencesTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void absentFileAndSavedJapaneseAreDistinct() throws IOException {
        var preferences = new PlayerPreferences(directory.getRoot().toPath());
        var user = UUID.randomUUID();
        assertNull(preferences.savedLanguage(user));
        assertEquals("ja", preferences.language(user));

        preferences.save(user, "ja");
        assertEquals("ja", preferences.savedLanguage(user));
        preferences.save(user, "en");
        assertEquals("en", preferences.savedLanguage(user));
    }

    @Test public void legacyFileIsConfirmedAndOnlyMatchingChoiceCanBeAcknowledged() throws IOException {
        var root = directory.getRoot().toPath();
        var preferences = new PlayerPreferences(root);
        var user = UUID.randomUUID();
        var file = Files.createDirectories(root.resolve("data/player-settings")).resolve(user + ".json");
        Files.writeString(file, "{\"language\":\"en\"}");
        assertEquals(new PlayerPreferences.Saved("en", false), preferences.read(user));
        preferences.save(user, "ja", true);
        preferences.acknowledge(user, "en");
        assertEquals(new PlayerPreferences.Saved("ja", true), preferences.read(user));
        preferences.acknowledge(user, "ja");
        assertEquals(new PlayerPreferences.Saved("ja", false), preferences.read(user));
    }
}
