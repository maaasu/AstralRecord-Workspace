package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.util.Set;
import java.util.UUID;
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
