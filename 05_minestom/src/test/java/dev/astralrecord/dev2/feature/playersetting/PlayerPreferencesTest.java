package dev.astralrecord.dev2.feature.playersetting;

import static org.junit.Assert.*;

import java.io.IOException;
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
}
