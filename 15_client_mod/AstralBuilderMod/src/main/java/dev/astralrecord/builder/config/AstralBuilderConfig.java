package dev.astralrecord.builder.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** config/astral-builder.json（公開 Web の URL とビルダー個人トークンのみを保持）。 */
public final class AstralBuilderConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public String webBaseUrl = "https://astralrecord.com";
    public String builderToken = "";

    public boolean isConfigured() {
        return webBaseUrl != null && !webBaseUrl.isBlank()
                && builderToken != null && !builderToken.isBlank();
    }

    public static AstralBuilderConfig loadOrCreate(Path configDir) throws IOException {
        Path file = configDir.resolve("astral-builder.json");
        if (!Files.exists(file)) {
            Files.createDirectories(configDir);
            AstralBuilderConfig initial = new AstralBuilderConfig();
            Files.writeString(file, GSON.toJson(initial), StandardCharsets.UTF_8);
            return initial;
        }
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        AstralBuilderConfig parsed = GSON.fromJson(raw, AstralBuilderConfig.class);
        return parsed == null ? new AstralBuilderConfig() : parsed;
    }
}
