package dev.astralrecord.dev2.feature.playersetting;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LanguagePreferenceTest {
    @Test public void pendingChoiceWinsOverSharedAndLocal() {
        assertEquals(new LanguagePreference.Decision("ja", true),
                LanguagePreference.resolve("ja", "en", "en"));
    }

    @Test public void sharedLanguageWinsOverLocal() {
        assertEquals(new LanguagePreference.Decision("en", false),
                LanguagePreference.resolve(null, "en", "ja"));
    }

    @Test public void existingLocalLanguageIsMigrated() {
        assertEquals(new LanguagePreference.Decision("en", true),
                LanguagePreference.resolve(null, null, "en"));
    }

    @Test public void absentLanguageLeavesTheDefaultImplicit() {
        assertEquals(new LanguagePreference.Decision(null, false),
                LanguagePreference.resolve(null, null, null));
    }
}
