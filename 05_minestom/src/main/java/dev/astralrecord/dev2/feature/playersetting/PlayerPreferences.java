package dev.astralrecord.dev2.feature.playersetting;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

public final class PlayerPreferences {
    private final Path directory;

    public PlayerPreferences(Path root) {
        directory = root.resolve("data/player-settings");
    }

    public String language(UUID uuid) throws IOException {
        String saved = savedLanguage(uuid);
        return saved == null ? "ja" : saved;
    }

    public String savedLanguage(UUID uuid) throws IOException {
        var value = read(uuid);
        return value == null ? null : value.language();
    }

    public record Saved(String language, boolean pending) {}

    public Saved read(UUID uuid) throws IOException {
        try {
            JsonObject preferences = JsonParser.parseString(Files.readString(file(uuid))).getAsJsonObject();
            String language = preferences.has("language") && "en".equals(preferences.get("language").getAsString()) ? "en" : "ja";
            return new Saved(language, preferences.has("pending") && preferences.get("pending").getAsBoolean());
        } catch (NoSuchFileException missing) {
            return null;
        } catch (RuntimeException invalid) {
            throw new IOException("個人設定ファイルの形式が不正です", invalid);
        }
    }

    public void save(UUID uuid, String language) throws IOException {
        save(uuid, language, false);
    }

    public synchronized void acknowledge(UUID uuid, String language) throws IOException {
        var saved = read(uuid);
        if (saved != null && saved.pending() && saved.language().equals(language)) save(uuid, language);
    }

    public synchronized void save(UUID uuid, String language, boolean pending) throws IOException {
        if (!"ja".equals(language) && !"en".equals(language)) {
            throw new IOException("未対応の言語です");
        }
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, uuid.toString(), ".tmp");
        try {
            JsonObject preferences = new JsonObject();
            preferences.addProperty("language", language);
            if (pending) preferences.addProperty("pending", true);
            ByteBuffer data = StandardCharsets.UTF_8.encode(preferences + "\n");
            try (FileChannel out = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                while (data.hasRemaining()) out.write(data);
                out.force(true);
            }
            Files.move(temp, file(uuid), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private Path file(UUID uuid) {
        return directory.resolve(uuid + ".json");
    }
}
