package dev.astralrecord.builder.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** config/astral-builder.json（公開 Web の URL・ビルダー個人トークン・表示設定を保持）。 */
public final class AstralBuilderConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static volatile boolean cachedShowPosSelection = true;
    private static volatile boolean cachedShowOtherTickets = true;

    public String webBaseUrl = "https://astralrecord.com";
    public String builderToken = "";
    public Boolean showPosSelection = Boolean.TRUE;
    public Boolean showOtherTickets = Boolean.TRUE;

    public boolean isConfigured() {
        return webBaseUrl != null && !webBaseUrl.isBlank()
                && builderToken != null && !builderToken.isBlank();
    }

    public boolean showPosSelectionEnabled() {
        return showPosSelection == null || showPosSelection;
    }

    public boolean showOtherTicketsEnabled() {
        return showOtherTickets == null || showOtherTickets;
    }

    public static boolean isShowPosSelection() {
        return cachedShowPosSelection;
    }

    public static boolean isShowOtherTickets() {
        return cachedShowOtherTickets;
    }

    public void syncCache() {
        cachedShowPosSelection = showPosSelectionEnabled();
        cachedShowOtherTickets = showOtherTicketsEnabled();
    }

    public void save(Path configDir) throws IOException {
        Files.createDirectories(configDir);
        syncCache();
        Files.writeString(configDir.resolve("astral-builder.json"), GSON.toJson(this), StandardCharsets.UTF_8);
    }

    public static AstralBuilderConfig loadOrCreate(Path configDir) throws IOException {
        Path file = configDir.resolve("astral-builder.json");
        if (!Files.exists(file)) {
            AstralBuilderConfig initial = new AstralBuilderConfig();
            initial.save(configDir);
            return initial;
        }
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        AstralBuilderConfig parsed = GSON.fromJson(raw, AstralBuilderConfig.class);
        if (parsed == null) {
            parsed = new AstralBuilderConfig();
        }
        if (parsed.showPosSelection == null) parsed.showPosSelection = Boolean.TRUE;
        if (parsed.showOtherTickets == null) parsed.showOtherTickets = Boolean.TRUE;
        parsed.syncCache();
        return parsed;
    }
}
