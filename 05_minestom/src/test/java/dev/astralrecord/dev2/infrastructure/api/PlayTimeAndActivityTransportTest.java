package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PlayTimeAndActivityTransportTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID(), snapshot = UUID.randomUUID();
    private final CharacterRuntimeFixtureTest.Server runtime = new CharacterRuntimeFixtureTest.Server();
    private JsonObject payload;

    private AstralApi api(AstralApi.Transport transport) throws IOException {
        var root = folder.getRoot().toPath();
        var config = Files.createDirectories(root.resolve("config"));
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000","force":false}
                """);
        CharacterRuntimeFixtureTest.writeConfig(config);
        return new AstralApi(root, transport);
    }

    @Test public void playTimeSnapshotContainsOnlyDeltaAndCommonFields() throws Exception {
        var api = api(this::respond);
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var result = api.savePlayTime(player, account, lease, snapshot, 61L);
            assertEquals(Set.of("snapshotId", "accountId", "updatedBy", "runtimeAuthority", "playTime"), payload.keySet());
            assertEquals(snapshot.toString(), payload.get("snapshotId").getAsString());
            assertEquals(player.toString(), payload.get("updatedBy").getAsString());
            assertEquals(account.toString(), payload.get("accountId").getAsString());
            assertEquals(lease.toString(), payload.getAsJsonObject("runtimeAuthority").get("accountSessionId").getAsString());
            var expected = new JsonObject();
            expected.addProperty("accountId", account.toString());
            expected.addProperty("deltaSeconds", 61L);
            assertEquals(expected, payload.get("playTime"));
            assertEquals(90L, result.getAsJsonObject("playTime").get("totalSeconds").getAsLong());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void fieldDeathUnknownResponseUsesOnlyTheOriginalReceiptAndNeverPostsAgain() throws Exception {
        var posts = new AtomicInteger();
        var lookups = new AtomicInteger();
        var api = api(request -> {
            var path = request.uri().getPath();
            if (path.equals("/api/player-state/snapshots")) {
                assertEquals("POST", request.method());
                posts.incrementAndGet();
                payload = CharacterRuntimeFixtureTest.body(request);
                throw new IOException("fixture lost the reply after committing");
            }
            if (path.equals("/api/player-state/snapshots/" + snapshot)) {
                assertEquals("GET", request.method());
                assertEquals("accountId=" + account, request.uri().getQuery());
                int lookup = lookups.incrementAndGet();
                if (lookup == 1) return new AstralApi.Reply(404, "");
                return new AstralApi.Reply(200, """
                        {"ack":{"snapshotId":"%s","accountId":"%s","accountProgress":{"clientRevision":8,"progressVersion":%d}}}
                        """.formatted(snapshot, account, lookup == 2 ? 9 : 8));
            }
            return respond(request);
        });
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var progress = fieldDeathProgress();
            assertThrows(IOException.class, () -> api.savePreparedFieldDeathExperience(player, account, lease, snapshot, progress, () -> {}));
            assertEquals(1, posts.get());
            assertEquals(0, lookups.get());
            assertEquals(Set.of("snapshotId", "accountId", "updatedBy", "runtimeAuthority", "accountProgress"), payload.keySet());
            assertEquals(snapshot.toString(), payload.get("snapshotId").getAsString());
            assertEquals(progress, payload.getAsJsonObject("accountProgress"));
            assertFalse(api.findFieldDeathExperienceCommit(account, snapshot, 7, 8));
            assertThrows(IOException.class, () -> api.findFieldDeathExperienceCommit(account, snapshot, 7, 8));
            assertTrue(api.findFieldDeathExperienceCommit(account, snapshot, 7, 8));
            assertEquals(1, posts.get());
            assertEquals(3, lookups.get());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void fieldDeathJournalExistsBeforePostAndRecoveryCannotSubmitAgain() throws Exception {
        var posts = new AtomicInteger();
        var replyAvailable = new java.util.concurrent.atomic.AtomicBoolean();
        var root = folder.getRoot().toPath();
        var journal = new FieldDeathExperienceJournal(root);
        var api = api(request -> {
            var path = request.uri().getPath();
            if (path.equals("/api/Account"))
                return new AstralApi.Reply(200, """
                        [{"uuid":"%s","userId":"%s","mode":0,"isActive":false,"isDeleted":false,"slotIndex":0,
                          "progressVersion":7,"level":1,"totalExperience":255,"classId":"adventurer",
                          "classLevel":3,"classExperience":240}]
                        """.formatted(account, player));
            if (path.equals("/api/player-state/snapshots")) {
                posts.incrementAndGet();
                assertEquals(snapshot, journal.read(account).orElseThrow().operation());
                payload = CharacterRuntimeFixtureTest.body(request);
                throw new IOException("fixture lost the reply");
            }
            if (path.equals("/api/player-state/snapshots/" + snapshot)) {
                if (!replyAvailable.get()) return new AstralApi.Reply(404, "");
                return new AstralApi.Reply(200, """
                        {"ack":{"snapshotId":"%s","accountId":"%s","accountProgress":{"clientRevision":8,"progressVersion":8}}}
                        """.formatted(snapshot, account));
            }
            return respond(request);
        });
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var save = new FieldDeathExperienceSave(api, journal);
            assertThrows(IOException.class, () -> save.apply(player, account, UUID.randomUUID(), snapshot));
            assertTrue(journal.read(account).isEmpty());
            assertEquals(0, posts.get());

            assertThrows(IOException.class, () -> save.apply(player, account, lease, snapshot));
            assertEquals(230L, payload.getAsJsonObject("accountProgress").get("totalExperience").getAsLong());
            var restarted = new FieldDeathExperienceSave(api, new FieldDeathExperienceJournal(root));
            assertEquals(FieldDeathExperienceSave.Outcome.PENDING, restarted.apply(player, account, lease, UUID.randomUUID()));
            assertEquals(1, posts.get());
            replyAvailable.set(true);
            assertEquals(FieldDeathExperienceJournal.Recovery.CONFIRMED, restarted.recover(account));
            assertTrue(journal.read(account).isEmpty());
            assertEquals(FieldDeathExperienceSave.Outcome.ALREADY_APPLIED, restarted.apply(player, account, lease, snapshot));
            assertTrue(journal.read(account).isEmpty());
            assertEquals(1, posts.get());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void unrecognisedExistingReceiptNeverCausesANewFieldDeathWrite() throws Exception {
        var api = api(request -> {
            var path = request.uri().getPath();
            if (path.equals("/api/player-state/snapshots/" + snapshot))
                return new AstralApi.Reply(200, """
                        {"ack":{"snapshotId":"%s","accountId":"%s","accountProgress":{"clientRevision":7,"progressVersion":8}}}
                        """.formatted(snapshot, account));
            assertNotEquals("Do not POST after an ambiguous receipt", "/api/player-state/snapshots", path);
            return respond(request);
        });
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var journal = new FieldDeathExperienceJournal(folder.getRoot().toPath());
            var save = new FieldDeathExperienceSave(api, journal);
            assertThrows(IOException.class, () -> save.apply(player, account, lease, snapshot));
            assertTrue(journal.read(account).isEmpty());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void onlyDefinitiveProgressRejectionClearsThePendingDeath() throws Exception {
        var posts = new AtomicInteger();
        var api = api(request -> {
            var path = request.uri().getPath();
            if (path.equals("/api/Account"))
                return new AstralApi.Reply(200, """
                        [{"uuid":"%s","userId":"%s","mode":0,"isActive":false,"isDeleted":false,"slotIndex":0,
                          "progressVersion":7,"level":1,"totalExperience":255,"classId":"adventurer",
                          "classLevel":3,"classExperience":240}]
                        """.formatted(account, player));
            if (path.startsWith("/api/player-state/snapshots/")) return new AstralApi.Reply(404, "");
            if (path.equals("/api/player-state/snapshots")) {
                if (posts.incrementAndGet() == 1) return new AstralApi.Reply(409, """
                        {"status":409,"title":"Player state snapshot conflict","detail":"accountProgress section conflicts with current state."}
                        """);
                return new AstralApi.Reply(409, """
                        {"status":409,"title":"Player state snapshot conflict","detail":"snapshotId is already associated with another payload."}
                        """);
            }
            return respond(request);
        });
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var journal = new FieldDeathExperienceJournal(folder.getRoot().toPath());
            var save = new FieldDeathExperienceSave(api, journal);
            assertEquals(FieldDeathExperienceSave.Outcome.PROGRESS_REJECTED, save.apply(player, account, lease, snapshot));
            assertTrue(journal.read(account).isEmpty());
            assertEquals(1, posts.get());

            var next = UUID.randomUUID();
            assertThrows(IOException.class, () -> save.apply(player, account, lease, next));
            assertEquals(next, journal.read(account).orElseThrow().operation());
            assertEquals(2, posts.get());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void fieldDeathGameGatewayReturnsPersistedProgressOnlyForTheCurrentCharacter() throws Exception {
        var experience = new AtomicInteger(255);
        var posts = new AtomicInteger();
        var api = api(request -> {
            var path = request.uri().getPath();
            if (path.equals("/api/Account"))
                return new AstralApi.Reply(200, """
                        [{"uuid":"%s","userId":"%s","mode":0,"isActive":false,"isDeleted":false,"slotIndex":0,
                          "progressVersion":7,"level":1,"totalExperience":%d,"classId":"adventurer",
                          "classLevel":3,"classExperience":240}]
                        """.formatted(account, player, experience.get()));
            if (path.startsWith("/api/player-state/snapshots/")) return new AstralApi.Reply(404, "");
            if (path.equals("/api/player-state/snapshots")) {
                posts.incrementAndGet();
                var requestBody = CharacterRuntimeFixtureTest.body(request);
                experience.set(requestBody.getAsJsonObject("accountProgress").get("totalExperience").getAsInt());
                return new AstralApi.Reply(200, """
                        {"snapshotId":"%s","accountId":"%s","accountProgress":{"clientRevision":8,"progressVersion":8}}
                        """.formatted(snapshot, account));
            }
            return respond(request);
        });
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var checks = new AtomicInteger();
            assertThrows(IOException.class, () -> api.applyFieldDeathExperience(player, account, lease, snapshot,
                    () -> checks.incrementAndGet() < 3));
            assertEquals(0, posts.get());
            var result = api.applyFieldDeathExperience(player, account, lease, snapshot, () -> true).orElseThrow();
            assertEquals(1, result.level());
            assertEquals(230L, result.experience());
            assertEquals(1, posts.get());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    private JsonObject fieldDeathProgress() {
        var progress = new JsonObject();
        progress.addProperty("accountId", account.toString());
        progress.addProperty("expectedProgressVersion", 7);
        progress.addProperty("clientRevision", 8);
        progress.addProperty("level", 1);
        progress.addProperty("totalExperience", 230);
        progress.addProperty("classId", "adventurer");
        progress.addProperty("classLevel", 3);
        progress.addProperty("classExperience", 240);
        return progress;
    }

    private AstralApi.Reply respond(HttpRequest request) throws IOException {
        var internal = runtime.handle(request);
        if (internal != null) return internal;
        var path = request.uri().getPath();
        if (path.equals("/api/User/" + player)) return new AstralApi.Reply(200, """
                {"uuid":"%s","accountId":"%s","isDeleted":false}
                """.formatted(player, account));
        if (path.equals("/api/Account")) return new AstralApi.Reply(200, """
                [{"uuid":"%s","userId":"%s","mode":0,"isActive":false,"isDeleted":false,"slotIndex":0}]
                """.formatted(account, player));
        assertEquals("/api/player-state/snapshots", path);
        assertEquals("POST", request.method());
        payload = CharacterRuntimeFixtureTest.body(request);
        return new AstralApi.Reply(200, """
                {"snapshotId":"%s","accountId":"%s","playTime":{"accountId":"%s","totalSeconds":90}}
                """.formatted(snapshot, account, account));
    }

    @Test public void historyUsesConfiguredApiPathAndKeyAndExposesStatus() throws Exception {
        var batch = new JsonObject();
        batch.addProperty("batchId", snapshot.toString());
        var api = api(request -> {
            assertEquals("/api/history/activity/batch", request.uri().getPath());
            assertEquals("POST", request.method());
            assertEquals("fixture", request.headers().firstValue("X-Api-Key").orElseThrow());
            assertEquals("application/json", request.headers().firstValue("Content-Type").orElseThrow());
            assertEquals(batch, CharacterRuntimeFixtureTest.body(request));
            return new AstralApi.Reply(429, "");
        });
        assertEquals(429, api.sendActivityBatch(batch));
    }
}
