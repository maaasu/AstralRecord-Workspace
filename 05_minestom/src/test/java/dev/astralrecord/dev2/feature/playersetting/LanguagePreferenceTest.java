package dev.astralrecord.dev2.feature.playersetting;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LanguagePreferenceTest {
    @Test public void pendingChoiceWinsOverSharedAndLocal() {
        assertEquals(new LanguagePreference.Decision("ja", LanguagePreference.Source.SELECTION),
                LanguagePreference.resolve("ja", "en", "en"));
    }

    @Test public void sharedLanguageWinsOverLocal() {
        assertEquals(new LanguagePreference.Decision("en", LanguagePreference.Source.SHARED),
                LanguagePreference.resolve(null, "en", "ja"));
    }

    @Test public void existingLocalLanguageIsMigrated() {
        assertEquals(new LanguagePreference.Decision("en", LanguagePreference.Source.LOCAL),
                LanguagePreference.resolve(null, null, "en"));
    }

    @Test public void absentLanguageLeavesTheDefaultImplicit() {
        assertEquals(new LanguagePreference.Decision(null, LanguagePreference.Source.NONE),
                LanguagePreference.resolve(null, null, null));
    }
}
