package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SkillTreeUnlockFlowTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID();
    private final CharacterRuntimeFixtureTest.Server authority = new CharacterRuntimeFixtureTest.Server();
    private final JsonObject saved = new JsonObject();
    private JsonObject receipt;
    private boolean receiptVisible;
    private int posts;

    @Test public void firstRootSpendsOnceDespiteALostReplyAndModifiersReadBackAfterwards() throws Exception {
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
        CharacterRuntimeFixtureTest.writeConfig(config, """
                {"rootNodeId":"1","nodes":[{"nodeId":"1","name":"Start","icon":"BOOK","pointType":"PASSIVE_POINT",
                  "pointCost":1,"unlockCondition":{},"effects":[],"statusChoice":{"modifierType":"FLAT","value":2,
                  "options":[{"status":"strength"},{"status":"vitality"}]}}],
                 "positions":[{"nodeId":"1","world":"skill_tree","x":0,"y":64,"z":0}],
                 "edges":[],"classes":{"adventurer":{}}}
                """);
        // 現行DEV-01と同じ、初期ポイントが省略された設定で動かす。
        saved.addProperty("accountId", account.toString());
        saved.addProperty("isSaved", false);
        saved.addProperty("version", 0);
        saved.add("unlockedNodes", new JsonArray());
        var character = new CharacterState(player, account, "Fixture", 0, 0,
                1, 0, "adventurer", "Adventurer", 1, 0, 0, 0, 0, 0, false,
                Map.of(), List.of(), Map.of(), List.of(), List.of(), new CharacterHealth(30d, Map.of()));
        var api = new AstralApi(root, this::respond);
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var offer = api.readSkillTreeOffer(character, lease, "1").orElseThrow();
            assertEquals(0, offer.version());
            assertEquals(AstralApi.SkillTreeUnlockResult.REJECTED,
                    api.commitSkillTreeSelection(character, lease, offer, null, "invalid"));
            assertEquals(0, posts);
            assertEquals(AstralApi.SkillTreeUnlockResult.SETTLING,
                    api.commitSkillTreeSelection(character, lease, offer, null, "strength"));
            assertEquals(AstralApi.SkillTreeUnlockResult.SETTLING,
                    api.commitSkillTreeSelection(character, lease, offer, null, "vitality"));
            assertTrue(api.readSkillTreeModifiers(character, lease).orElseThrow().isEmpty());
            assertEquals(AstralApi.SkillTreeUnlockResult.SETTLING, api.recheckSkillTreeSelection(account));
            var afterRestart = new AstralApi(root, this::respond);
            assertEquals(AstralApi.SkillTreeUnlockResult.SETTLING, afterRestart.recheckSkillTreeSelection(account));
            assertEquals(1, posts);
            receiptVisible = true;
            assertEquals(AstralApi.SkillTreeUnlockResult.APPLIED, api.recheckSkillTreeSelection(account));
            assertEquals(2d, api.readSkillTreeModifiers(character, lease).orElseThrow().get("STRENGTH").flat(), 0);
            assertEquals(AstralApi.SkillTreeUnlockResult.REJECTED, api.recheckSkillTreeSelection(account));
            assertEquals(1, posts);
        } finally {
            api.stopCharacterRuntime();
        }
    }

    private AstralApi.Reply respond(HttpRequest req) throws IOException {
        String path = req.uri().getPath();
        if (path.equals("/api/account-skilltree/" + account)) return new AstralApi.Reply(200, saved.toString());
        if (path.endsWith("/login-patch")) {
            var request = CharacterRuntimeFixtureTest.body(req);
            assertFalse(request.get("apply").getAsBoolean());
            return new AstralApi.Reply(200, """
                    {"status":"CURRENT","stateVersion":%d,"definitionGenerationId":"%s"}
                    """.formatted(saved.get("version").getAsInt(), request.get("definitionGenerationId").getAsString()));
        }
        var internal = authority.handle(req);
        if (internal != null) return internal;
        if (path.equals("/api/User/" + player)) return new AstralApi.Reply(200, """
                {"uuid":"%s","accountId":"%s","isDeleted":false}
                """.formatted(player, account));
        if (path.equals("/api/Account")) return new AstralApi.Reply(200, """
                [{"uuid":"%s","userId":"%s","mode":0,"isActive":false,"isDeleted":false,"slotIndex":0,
                  "classId":"adventurer","level":1,"classLevel":1,"highestLevel":1,
                  "classProgresses":[{"classId":"adventurer","level":1}]}]
                """.formatted(account, player));
        if (path.equals("/api/player-state/snapshots") && req.method().equals("POST")) {
            posts++;
            var data = CharacterRuntimeFixtureTest.body(req);
            var section = data.getAsJsonObject("skillTree");
            assertEquals(0, section.get("expectedVersion").getAsInt());
            assertEquals(1, section.get("targetVersion").getAsInt());
            assertEquals("strength", section.getAsJsonArray("unlockedNodes").get(0).getAsJsonObject()
                    .get("selectedStatus").getAsString());
            saved.addProperty("isSaved", true);
            saved.addProperty("version", 1);
            saved.add("definitionGenerationId", section.get("definitionGenerationId"));
            saved.add("unlockedNodes", section.get("unlockedNodes"));
            receipt = new JsonObject();
            receipt.add("snapshotId", data.get("snapshotId"));
            receipt.add("accountId", data.get("accountId"));
            receipt.add("skillTree", JsonParser.parseString("{\"version\":1,\"clientRevision\":1,\"operation\":null}"));
            throw new HttpTimeoutException("fixture: lost successful response");
        }
        if (path.startsWith("/api/player-state/snapshots/") && req.method().equals("GET")) {
            assertTrue(path.endsWith(receipt.get("snapshotId").getAsString()));
            return receiptVisible ? new AstralApi.Reply(200, "{\"status\":\"COMPLETED\",\"ack\":" + receipt + "}")
                    : new AstralApi.Reply(404, "");
        }
        throw new AssertionError(path);
    }
}
