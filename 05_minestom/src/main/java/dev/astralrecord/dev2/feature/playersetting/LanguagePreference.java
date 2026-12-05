package dev.astralrecord.dev2.feature.playersetting;

public final class LanguagePreference {
    private LanguagePreference() {}

    public record Decision(String language, boolean editShared) {}

    public static Decision resolve(String pending, String shared, String local) {
        if (pending != null) return new Decision(pending, true);
        if (shared != null) return new Decision(shared, false);
        if (local != null) return new Decision(local, true);
        return new Decision(null, false);
    }
}
