package dev.astralrecord.dev2.feature.playersetting;

import java.util.Map;

public final class LanguagePreference {
    private LanguagePreference() {}

    public enum Source { SELECTION, SHARED, LOCAL, NONE }

    public record Decision(String language, Source source) {
        public void apply(PlayerSettings settings) {
            if (source == Source.SELECTION) settings.edit(Map.of(PlayerSettingKey.LANGUAGE, language));
            if (source == Source.LOCAL) settings.editIfAbsent(Map.of(PlayerSettingKey.LANGUAGE, language));
        }
    }

    public static Decision resolve(String pending, String shared, String local) {
        if (pending != null) return new Decision(pending, Source.SELECTION);
        if (shared != null) return new Decision(shared, Source.SHARED);
        if (local != null) return new Decision(local, Source.LOCAL);
        return new Decision(null, Source.NONE);
    }
}
