package dev.astralrecord.dev2.infrastructure.api;

import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.*;
import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SpawnerVisualSettingsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void savesThePaperSettingAndChecksAnUnconfirmedWrite() throws IOException {
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(temporary.getRoot().toPath());
        var user = fixture.playerId();
        try {
            api.startCharacterRuntime();
            var lease = fixture.join(api);
            var settings = api.loadPlayerSettings(user);
            assertEquals("NORMAL", settings.value(SPAWNER_VISUAL_MODE));
            fixture.loseNextAcknowledgement();
            for (String mode : new String[]{"LIGHT", "OFF"}) {
                settings.edit(Map.of(SPAWNER_VISUAL_MODE, mode));
                var sent = settings.nextSnapshot(fixture.accountId());
                var ack = api.savePlayerSettings(user, fixture.accountId(), lease, sent.id(), sent.section());
                settings.acknowledge(sent, ack);
                assertEquals(mode, api.loadPlayerSettings(user).value(SPAWNER_VISUAL_MODE));
            }
            assertEquals(2, fixture.commitCount());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void rejectsMissingAndStaleRowsAndKeepsANewerEditWhenAnAckWasLost() throws IOException {
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(temporary.getRoot().toPath());
        var user = fixture.playerId();
        var account = fixture.accountId();
        try {
            api.startCharacterRuntime();
            var lease = fixture.join(api);
            fixture.updateSettingOutsideSession("PAPER_ONLY", "{\"future\":1}");
            var settings = api.loadPlayerSettings(user);
            settings.edit(Map.of(ACTION_RING_HOLD_SELECT, "ON"));
            var first = settings.nextSnapshot(account);
            var omitted = first.section().deepCopy();
            omitted.getAsJsonArray("settings").remove(0);
            assertThrows(AstralApi.SnapshotConflict.class, () -> api.savePlayerSettings(user, account, lease,
                    UUID.randomUUID(), omitted));
            fixture.updateSettingOutsideSession("PAPER_ONLY", "{\"future\":2}");
            assertThrows(AstralApi.SnapshotConflict.class, () -> api.savePlayerSettings(user, account, lease,
                    first.id(), first.section()));
            settings.rebase(api.loadPlayerSettings(user));
            var retry = settings.nextSnapshot(account);
            assertNotEquals(first.id(), retry.id());
            fixture.loseNextAcknowledgementAndLookup();
            assertThrows(IOException.class, () -> api.savePlayerSettings(user, account, lease, retry.id(), retry.section()));
            settings.edit(Map.of(ACTION_RING_HOLD_SELECT, "OFF", NIGHT_VISION, "ON"));
            assertSame(retry, settings.nextSnapshot(account));
            settings.acknowledge(retry, api.findInventorySnapshot(account, retry.id()));
            assertEquals("OFF", settings.value(ACTION_RING_HOLD_SELECT));
            var next = settings.nextSnapshot(account);
            assertEquals(Map.of(ACTION_RING_HOLD_SELECT, "OFF", NIGHT_VISION, "ON"), next.changes());
            settings.acknowledge(next, api.savePlayerSettings(user, account, lease, next.id(), next.section()));
            assertFalse(settings.pending());
            assertEquals(2, fixture.commitCount());
            assertEquals("ON", api.loadPlayerSettings(user).value(NIGHT_VISION));
            assertEquals("{\"future\":2}", next.section().getAsJsonArray("settings").get(0)
                    .getAsJsonObject().get("settingValueJson").getAsString());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void rejectsAnotherUsersSettingBeforeWriting() {
        JsonObject record = new JsonObject();
        record.addProperty("userId", UUID.randomUUID().toString());
        JsonArray rows = new JsonArray();
        rows.add(record);
        assertThrows(IOException.class, () -> new PlayerSettings(UUID.randomUUID(), rows));
    }

    @Test public void adminModeUsesTheSameSnapshotWithoutGameplayInventoryAuthority() throws IOException {
        var fixture = new StorageTransportFixture();
        fixture.characterMode(2);
        var api = fixture.connect(temporary.getRoot().toPath());
        try {
            api.startCharacterRuntime();
            var character = api.loadCharacter(fixture.playerId(), StorageTransportFixture.masterData().refresh()).state();
            assertFalse(character.gameplay());
            assertThrows(IOException.class, () -> api.openCharacterRuntime(character));
            var lease = api.openSettingsRuntime(character.playerId(), character.accountId());
            var settings = api.loadPlayerSettings(fixture.playerId());
            settings.edit(Map.of(SPAWNER_VISUAL_MODE, "OFF"));
            var sent = settings.nextSnapshot(fixture.accountId());
            settings.acknowledge(sent, api.savePlayerSettings(fixture.playerId(), fixture.accountId(), lease,
                    sent.id(), sent.section()));
            assertEquals("OFF", api.loadPlayerSettings(fixture.playerId()).value(SPAWNER_VISUAL_MODE));
            assertThrows(IOException.class, () -> api.inventoryAccount(fixture.playerId(), fixture.accountId()));
        } finally {
            api.stopCharacterRuntime();
        }
    }
}
