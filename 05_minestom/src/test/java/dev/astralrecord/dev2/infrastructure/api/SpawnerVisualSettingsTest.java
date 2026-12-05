package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.mob.SpawnerDisplays.Mode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SpawnerVisualSettingsTest {
    private static final UUID USER = UUID.randomUUID();
    private static final UUID SETTING = UUID.randomUUID();

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void acceptsTheApiCreatedResponse() throws IOException {
        Path root = temporary.getRoot().toPath();
        Path config = Files.createDirectories(root.resolve("config/lang")).getParent();
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://localhost/api","placement_base":"http://localhost/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/dev2.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        Files.writeString(config.resolve("lang/ja.json"), "{}");

        var row = new JsonObject();
        row.addProperty("userId", USER.toString());
        row.addProperty("userSettingId", SETTING.toString());
        row.addProperty("settingKey", "SPAWNER_VISUAL_MODE");
        row.addProperty("settingValueJson", "{\"value\":\"LIGHT\"}");
        row.addProperty("isDeleted", false);
        row.addProperty("version", 1);
        var api = new AstralApi(root, request -> {
            assertEquals("/api/player-setting", request.uri().getPath());
            assertEquals("fixture", request.headers().firstValue("X-Api-Key").orElseThrow());
            if ("GET".equals(request.method())) {
                assertEquals("user_id=" + USER, request.uri().getQuery());
                return new AstralApi.Reply(200, "[]");
            }
            assertEquals("POST", request.method());
            return new AstralApi.Reply(201, row.toString());
        });
        api.spawnerVisualSettings().save(USER, Mode.LIGHT);
    }

    @Test
    public void savesThePaperSettingAndChecksAnUnconfirmedWrite() throws IOException {
        var transport = new Transport();
        var settings = new SpawnerVisualSettings(transport::send);
        assertEquals(Mode.NORMAL, settings.read(USER));

        transport.loseResponse = true;
        settings.save(USER, Mode.LIGHT);
        assertEquals(1, transport.creates);
        assertEquals(Mode.LIGHT, settings.read(USER));

        transport.loseResponse = false;
        settings.save(USER, Mode.OFF);
        assertEquals(1, transport.creates);
        assertEquals(Mode.OFF, settings.read(USER));
        assertEquals(2, transport.row.get("version").getAsInt());
    }

    @Test
    public void rejectsAnotherUsersSettingBeforeWriting() throws IOException {
        var transport = new Transport();
        var settings = new SpawnerVisualSettings(transport::send);
        settings.save(USER, Mode.NORMAL);
        transport.row.addProperty("userId", UUID.randomUUID().toString());
        assertThrows(IOException.class, () -> settings.save(USER, Mode.LIGHT));
        assertEquals(1, transport.row.get("version").getAsInt());
    }

    private static final class Transport {
        JsonObject row;
        int creates;
        boolean loseResponse;

        JsonElement send(String method, String path, JsonObject body) throws IOException {
            if ("GET".equals(method)) {
                assertEquals("player-setting?user_id=" + USER, path);
                JsonArray settings = new JsonArray();
                if (row != null) settings.add(row.deepCopy());
                return settings;
            }
            if ("POST".equals(method)) {
                assertEquals("player-setting", path);
                assertEquals(USER.toString(), body.get("createdBy").getAsString());
                assertEquals("SPAWNER_VISUAL_MODE", body.get("settingKey").getAsString());
                creates++;
                row = new JsonObject();
                row.add("userId", body.get("userId"));
                row.add("settingKey", body.get("settingKey"));
                row.addProperty("userSettingId", SETTING.toString());
                row.addProperty("isDeleted", false);
                row.addProperty("version", 1);
            } else {
                assertEquals("PUT", method);
                assertEquals("player-setting/" + SETTING, path);
                assertEquals(USER.toString(), body.get("updatedBy").getAsString());
                assertEquals(row.get("version"), body.get("expectedVersion"));
                row.addProperty("version", row.get("version").getAsInt() + 1);
            }
            String value = body.get("settingValueJson").getAsString();
            Mode.valueOf(JsonParser.parseString(value).getAsJsonObject().get("value").getAsString());
            row.addProperty("settingValueJson", value);
            if (loseResponse) throw new IOException("模擬応答喪失");
            return row.deepCopy();
        }
    }
}
