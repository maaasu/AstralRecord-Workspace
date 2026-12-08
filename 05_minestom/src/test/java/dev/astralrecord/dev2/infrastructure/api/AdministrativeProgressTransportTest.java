package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AdministrativeProgressTransportTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID(), operation = UUID.randomUUID();
    private final CharacterRuntimeFixtureTest.Server runtime = new CharacterRuntimeFixtureTest.Server();
    private final AtomicBoolean current = new AtomicBoolean(true);
    private int posts, lookups, receiptVersion = 10;
    private boolean loseResponse, hideReceipt, changeSelectedBeforePost;
    private JsonObject sent, ack;

    @Test public void savesOnlyTheProgressSectionUnderTheSelectedLease() throws Exception {
        var api = api();
        try {
            var lease = api.openCharacterRuntime(player, account);
            api.saveAdministrativeProgress(player, account, operation, lease, progress(), current::get);
            assertEquals(1, posts);
            assertEquals(0, lookups);
            assertEquals(Set.of("accountId", "snapshotId", "updatedBy", "runtimeAuthority", "accountProgress"), sent.keySet());
            assertEquals(player.toString(), sent.get("updatedBy").getAsString());
            assertEquals(lease.toString(), sent.getAsJsonObject("runtimeAuthority").get("accountSessionId").getAsString());
            assertEquals(progress(), sent.getAsJsonObject("accountProgress"));
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void wrongOwnerStaleGenerationAndWrongLeaseDoNotPost() throws Exception {
        var api = api();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var wrong = progress();
            wrong.addProperty("accountId", UUID.randomUUID().toString());
            assertThrows(IOException.class,
                    () -> api.saveAdministrativeProgress(player, account, operation, lease, wrong, current::get));
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.saveAdministrativeProgress(player, account, operation, UUID.randomUUID(), progress(), current::get));
            changeSelectedBeforePost = true;
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.saveAdministrativeProgress(player, account, operation, lease, progress(), current::get));
            assertEquals(0, posts);
            assertEquals(0, lookups);
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void lostResponseLooksUpSameOperationAndDoesNotResubmit() throws Exception {
        var api = api();
        try {
            var lease = api.openCharacterRuntime(player, account);
            loseResponse = true;
            api.saveAdministrativeProgress(player, account, operation, lease, progress(), current::get);
            assertEquals(1, posts);
            assertEquals(1, lookups);
            hideReceipt = true;
            assertThrows(IOException.class,
                    () -> api.saveAdministrativeProgress(player, account, operation, lease, progress(), current::get));
            assertEquals(2, posts);
            assertEquals(2, lookups);
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void wrongProgressVersionNeverReturnsSuccess() throws Exception {
        var api = api();
        try {
            var lease = api.openCharacterRuntime(player, account);
            receiptVersion = 11;
            assertThrows(IOException.class,
                    () -> api.saveAdministrativeProgress(player, account, operation, lease, progress(), current::get));
            assertEquals(1, posts);
            assertEquals(0, lookups);
        } finally {
            api.stopCharacterRuntime();
        }
    }

    private JsonObject progress() {
        var section = new JsonObject();
        section.addProperty("accountId", account.toString());
        section.addProperty("expectedProgressVersion", 9);
        section.addProperty("clientRevision", 10);
        section.addProperty("level", 10);
        section.addProperty("totalExperience", 5556);
        section.addProperty("classId", "hunter");
        section.addProperty("classLevel", 1);
        section.addProperty("classExperience", 0);
        return section;
    }

    private AstralApi api() throws Exception {
        var root = folder.getRoot().toPath();
        var config = Files.createDirectories(root.resolve("config"));
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000","force":false}
                """);
        CharacterRuntimeFixtureTest.writeConfig(config);
        var api = new AstralApi(root, this::respond);
        api.startCharacterRuntime();
        return api;
    }

    private AstralApi.Reply respond(HttpRequest req) throws IOException {
        var internal = runtime.handle(req);
        if (internal != null) return internal;
        String path = req.uri().getPath();
        if (path.equals("/api/User/" + player)) return new AstralApi.Reply(200, """
                {"uuid":"%s","accountId":"%s","isDeleted":false}
                """.formatted(player, account));
        if (path.equals("/api/Account")) {
            if (changeSelectedBeforePost) current.set(false);
            return new AstralApi.Reply(200, """
                    [{"uuid":"%s","userId":"%s","mode":0,"isActive":false,"isDeleted":false,"slotIndex":0}]
                    """.formatted(account, player));
        }
        if (path.equals("/api/player-state/snapshots/" + operation)) {
            lookups++;
            assertEquals("accountId=" + account, req.uri().getQuery());
            if (hideReceipt) return new AstralApi.Reply(404, "");
            var result = new JsonObject();
            result.add("ack", ack);
            return new AstralApi.Reply(200, result.toString());
        }
        if (!req.method().equals("POST") || !path.equals("/api/player-state/snapshots"))
            throw new AssertionError(path);
        posts++;
        sent = CharacterRuntimeFixtureTest.body(req);
        assertEquals(operation.toString(), sent.get("snapshotId").getAsString());
        ack = new JsonObject();
        for (String key : List.of("snapshotId", "accountId")) ack.add(key, sent.get(key));
        var savedProgress = new JsonObject();
        savedProgress.addProperty("clientRevision", 10);
        savedProgress.addProperty("progressVersion", receiptVersion);
        ack.add("accountProgress", savedProgress);
        if (loseResponse) throw new IOException("応答が途切れました");
        return new AstralApi.Reply(200, ack.toString());
    }
}
