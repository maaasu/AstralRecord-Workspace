package dev.astralrecord.dev2.feature.playersetting;

import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.*;
import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public class PlayerSettingsTest {
    private final UUID user = UUID.randomUUID();

    @Test public void holdSelectAcceptsBothWrappersAndRawValues() throws IOException {
        for (String json : new String[]{"{\"enabled\":true}", "{\"value\":true}", "true"}) {
            JsonArray rows = new JsonArray();
            rows.add(row(ACTION_RING_HOLD_SELECT.name(), json));
            assertEquals("ON", new PlayerSettings(user, rows).value(ACTION_RING_HOLD_SELECT));
        }
        assertEquals("OFF", new PlayerSettings(user, new JsonArray()).value(ACTION_RING_HOLD_SELECT));
    }

    @Test public void snapshotKeepsOpaqueRowsAndVerifiesEveryAcknowledgedVersion() throws IOException {
        var opaque = row("FUTURE_SETTING", "{ \"payload\": [1, 2] }");
        var rows = new JsonArray();
        rows.add(opaque);
        rows.add(row(PERFORMANCE_INFO_DISPLAY.name(), "{\"enabled\":true}"));
        var settings = new PlayerSettings(user, rows);
        assertEquals("ON", settings.value(PING_DISPLAY));
        var account = UUID.randomUUID();
        settings.edit(Map.of(PERFORMANCE_INFO_DISPLAY, "OFF", SPAWNER_VISUAL_MODE, "LIGHT"));
        var sent = settings.nextSnapshot(account);
        assertEquals(user.toString(), sent.section().get("userId").getAsString());
        var updates = new JsonArray();
        for (var entry : sent.section().getAsJsonArray("settings")) {
            var row = entry.getAsJsonObject();
            String json = row.get("settingValueJson").getAsString();
            switch (row.get("settingKey").getAsString()) {
                case "FUTURE_SETTING" -> {
                    assertEquals(opaque.get("settingValueJson"), row.get("settingValueJson"));
                    assertEquals(opaque.get("userSettingId"), row.get("userSettingId"));
                    assertEquals(7, row.get("expectedVersion").getAsInt());
                }
                case "SPAWNER_VISUAL_MODE" -> assertEquals("{\"value\":\"LIGHT\"}", json);
                case "PING_DISPLAY", "MSPT_DISPLAY", "PERFORMANCE_INFO_DISPLAY" -> assertEquals("{\"enabled\":false}", json);
            }
            var result = row.deepCopy();
            result.addProperty("version", row.has("expectedVersion") ? 8 : 1);
            updates.add(result);
        }
        assertEquals(29, updates.size());
        var section = new JsonObject();
        section.add("settings", updates);
        section.add("clientRevision", sent.section().get("clientRevision"));
        var ack = new JsonObject();
        ack.add("playerSettings", section);
        var unknown = updates.get(0).getAsJsonObject();
        unknown.addProperty("version", 99);
        assertThrows(IOException.class, () -> settings.acknowledge(sent, ack));
        assertSame(sent, settings.nextSnapshot(account));
        unknown.addProperty("version", 8);
        settings.acknowledge(sent, ack);
        assertEquals("LIGHT", settings.value(SPAWNER_VISUAL_MODE));
        assertEquals("OFF", settings.value(PING_DISPLAY));
        settings.edit(Map.of(ACTION_RING_HOLD_SELECT, "ON"));
        var next = settings.nextSnapshot(account);
        assertEquals(8, next.section().getAsJsonArray("settings").get(0).getAsJsonObject().get("expectedVersion").getAsInt());
    }

    @Test public void existingKeysKeepTheirJsonFormats() {
        int existing = 0;
        for (var key : PlayerSettingKey.values()) {
            if (key == LANGUAGE) continue;
            existing++;
            for (String value : key.choices()) {
                String json = switch (key) {
                    case DAMAGE_NUMBER_SIZE, PARTICLE_DENSITY, SPAWNER_VISUAL_MODE -> "{\"value\":\"" + value + "\"}";
                    default -> "{\"enabled\":" + "ON".equals(value) + "}";
                };
                assertEquals(key.name(), json, key.encode(value));
                assertEquals(key.name(), value, key.decode(json));
            }
        }
        assertEquals(28, existing);
    }

    @Test public void languageDecodesLowercaseValuesAndDefaultsUnsupportedValues() throws IOException {
        assertEquals("{\"value\":\"ja\"}", LANGUAGE.encode("ja"));
        assertEquals("en", LANGUAGE.parse(" EN "));
        assertNull(LANGUAGE.parse("TRUE"));
        assertEquals("ja", LANGUAGE.decode("{\"enabled\":\"en\"}"));
        assertEquals("en", LANGUAGE.decode("{\"enabled\":false,\"value\":\"en\"}"));
        for (String value : new String[]{"ja", "en", "fr"}) {
            var rows = new JsonArray();
            rows.add(row("LANGUAGE", "{\"value\":\"" + value + "\"}"));
            assertEquals("en".equals(value) ? "en" : "ja", new PlayerSettings(user, rows).explicit(LANGUAGE));
        }
    }

    @Test public void languageEditStaysExplicitThroughSnapshotAndRebase() throws IOException {
        var settings = new PlayerSettings(user, new JsonArray());
        assertNull(settings.explicit(LANGUAGE));
        assertEquals("ja", settings.value(LANGUAGE));

        settings.edit(Map.of(LANGUAGE, "en"));
        assertEquals("en", settings.explicit(LANGUAGE));
        var account = UUID.randomUUID();
        var sent = settings.nextSnapshot(account);
        assertEquals("en", settings.explicit(LANGUAGE));
        assertEquals("{\"value\":\"en\"}", languageRow(sent).get("settingValueJson").getAsString());
        assertFalse(languageRow(sent).has("expectedVersion"));

        var rows = new JsonArray();
        rows.add(row("LANGUAGE", "{\"value\":\"ja\"}"));
        settings.rebase(new PlayerSettings(user, rows));
        assertEquals("en", settings.explicit(LANGUAGE));
        var retried = languageRow(settings.nextSnapshot(account));
        assertEquals("{\"value\":\"en\"}", retried.get("settingValueJson").getAsString());
        assertEquals(rows.get(0).getAsJsonObject().get("userSettingId"), retried.get("userSettingId"));
        assertEquals(7, retried.get("expectedVersion").getAsInt());
    }

    private static JsonObject languageRow(PlayerSettings.Snapshot snapshot) {
        return snapshot.section().getAsJsonArray("settings").asList().stream()
                .map(entry -> entry.getAsJsonObject())
                .filter(row -> row.get("settingKey").getAsString().equals("LANGUAGE"))
                .findFirst().orElseThrow();
    }

    @Test public void migrationYieldsToConcurrentLanguageRowAndRetainsOtherEdits() throws IOException {
        var settings = new PlayerSettings(user, new JsonArray());
        var account = UUID.randomUUID();
        settings.editIfAbsent(Map.of(LANGUAGE, "en"));
        settings.nextSnapshot(account);
        settings.edit(Map.of(NIGHT_VISION, "ON"));
        var latest = new JsonArray();
        latest.add(row("LANGUAGE", LANGUAGE.encode("ja")));
        settings.rebase(new PlayerSettings(user, latest));

        assertEquals("ja", settings.explicit(LANGUAGE));
        var retried = settings.nextSnapshot(account);
        assertEquals(Map.of(NIGHT_VISION, "ON"), retried.changes());
        assertEquals(LANGUAGE.encode("ja"), languageRow(retried).get("settingValueJson").getAsString());
    }

    @Test public void migrationIsRetriedWhileLanguageRowIsAbsent() throws IOException {
        var settings = new PlayerSettings(user, new JsonArray());
        var account = UUID.randomUUID();
        settings.editIfAbsent(Map.of(LANGUAGE, "en"));
        settings.nextSnapshot(account);
        settings.rebase(new PlayerSettings(user, new JsonArray()));
        assertEquals(Map.of(LANGUAGE, "en"), settings.nextSnapshot(account).changes());
    }

    @Test public void explicitEditAfterMigrationSurvivesRebase() throws IOException {
        var settings = new PlayerSettings(user, new JsonArray());
        var account = UUID.randomUUID();
        settings.editIfAbsent(Map.of(LANGUAGE, "en"));
        settings.nextSnapshot(account);
        settings.edit(Map.of(LANGUAGE, "ja"));
        var latest = new JsonArray();
        latest.add(row("LANGUAGE", LANGUAGE.encode("en")));
        settings.rebase(new PlayerSettings(user, latest));
        assertEquals("ja", settings.explicit(LANGUAGE));
        assertEquals(Map.of(LANGUAGE, "ja"), settings.nextSnapshot(account).changes());
    }

    private JsonObject row(String key, String json) {
        var row = new JsonObject();
        row.addProperty("settingKey", key);
        row.addProperty("userSettingId", UUID.randomUUID().toString());
        row.addProperty("userId", user.toString());
        row.addProperty("version", 7);
        row.addProperty("isDeleted", false);
        row.addProperty("settingValueJson", json);
        return row;
    }
}
