package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.util.Set;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SkillTreePreparedSaveTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID(), operation = UUID.randomUUID();
    private String generation;
    private final CharacterRuntimeFixtureTest.Server runtime = new CharacterRuntimeFixtureTest.Server();
    private final JsonObject saved = JsonParser.parseString("""
            {"isSaved":true,"version":3,"unlockedNodes":[
                {"nodeId":"root","selectedStatus":"strength"},
                {"nodeId":"existing","consumedClassId":"hunter","selectedStatus":"dexterity"}]}
            """).getAsJsonObject();
    private final AstralApi.PreparedSkillTreeNode selected =
            new AstralApi.PreparedSkillTreeNode("node_next", "wizard", "intelligence");
    private int posts, lookups;
    private boolean dropResponse, conflict;
    private JsonObject sent;

    @Test public void preservesExistingNodesAndPersistsExactlyTheChosenNodeAndAuthority() throws Exception {
        var api = api();
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var ack = api.savePreparedSkillTreeUnlock(player, account, lease, operation, generation, 3, 19, selected);
            assertEquals(new AstralApi.SkillTreeCommitReceipt(4, 19), ack);
            assertEquals(1, posts);
            assertEquals(0, lookups);
            assertEquals(Set.of("snapshotId","accountId","updatedBy","runtimeAuthority","skillTree"), sent.keySet());
            var section = sent.getAsJsonObject("skillTree");
            var authority = sent.getAsJsonObject("runtimeAuthority");
            assertEquals(Set.of("serverId","serverSessionId","definitionGenerationId","accountSessionId","accountLeaseToken",
                    "accountId","expectedVersion","targetVersion","clientRevision","unlockedNodes"), section.keySet());
            authority.entrySet().forEach(e -> assertEquals(e.getValue(), section.get(e.getKey())));
            assertEquals(lease.toString(), authority.get("accountSessionId").getAsString());
            assertEquals(3, section.get("expectedVersion").getAsInt());
            assertEquals(4, section.get("targetVersion").getAsInt());
            var sentNodes = section.getAsJsonArray("unlockedNodes");
            assertEquals(3, sentNodes.size());
            for (int i = 0; i < 2; i++) assertEquals(saved.getAsJsonArray("unlockedNodes").get(i), sentNodes.get(i));
            assertEquals(JsonParser.parseString("""
                    {"nodeId":"node_next","consumedClassId":"wizard","selectedStatus":"intelligence"}
                    """), sentNodes.get(2));
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void rejectsStaleVersionGenerationLeaseOrAlreadyUnlockedNodeBeforePosting() throws Exception {
        var api = api();
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.savePreparedSkillTreeUnlock(player, account, lease, operation, generation, 2, 19, selected));
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.savePreparedSkillTreeUnlock(player, account, lease, operation, "old", 3, 19, selected));
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.savePreparedSkillTreeUnlock(player, account, UUID.randomUUID(), operation, generation, 3, 19, selected));
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.savePreparedSkillTreeUnlock(player, account, lease, operation, generation, 3, 19,
                            new AstralApi.PreparedSkillTreeNode("root", null, null)));
            api.closeCharacterRuntime(account, lease);
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.savePreparedSkillTreeUnlock(player, account, lease, operation, generation, 3, 19, selected));
            assertEquals(0, posts);
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void apiVersionConflictDoesNotRetryAndReloginRejectsOldBaseline() throws Exception {
        var api = api();
        api.startCharacterRuntime();
        try {
            var firstLease = api.openCharacterRuntime(player, account);
            conflict = true;
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.savePreparedSkillTreeUnlock(player, account, firstLease, operation, generation, 3, 19, selected));
            assertEquals(1, posts);
            assertEquals(0, lookups);
            api.closeCharacterRuntime(account, firstLease);

            saved.addProperty("version", 4);
            saved.getAsJsonArray("unlockedNodes").add(JsonParser.parseString(
                    "{\"nodeId\":\"node_next\",\"consumedClassId\":\"wizard\",\"selectedStatus\":\"intelligence\"}"));
            var nextLease = api.openCharacterRuntime(player, account);
            assertNotEquals(firstLease, nextLease);
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.savePreparedSkillTreeUnlock(player, account, firstLease, operation, generation, 3, 19, selected));
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.savePreparedSkillTreeUnlock(player, account, nextLease, operation, generation, 3, 19, selected));
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.savePreparedSkillTreeUnlock(player, account, nextLease, UUID.randomUUID(), generation, 4, 20, selected));
            assertEquals(1, posts);
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void lostResponseRequiresReadbackAndIsNeverAutomaticallyPostedAgain() throws Exception {
        var api = api();
        dropResponse = true;
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            assertThrows(IOException.class,
                    () -> api.savePreparedSkillTreeUnlock(player, account, lease, operation, generation, 3, 19, selected));
            assertEquals(1, posts);
            assertEquals(0, lookups);
            assertTrue(api.findSkillTreeCommit(account, operation, 4, 19).isEmpty());
            assertEquals(new AstralApi.SkillTreeCommitReceipt(4, 19),
                    api.findSkillTreeCommit(account, operation, 4, 19).orElseThrow());
            assertEquals(1, posts);
            assertEquals(2, lookups);
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void completedReceiptRequiresExactAuthoritativeNodeBeforeRefreshingLease() throws Exception {
        var api = api();
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var selected = new dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewEvaluation.UnlockChoice(
                    "node_next", "wizard", "intelligence");
            var validated = new CharacterRuntime.ValidatedSkillTreeUnlock(player, account, lease, generation, 3, selected);
            var receipt = api.saveValidatedSkillTreeUnlock(operation, 19, validated);
            assertFalse(api.adoptSkillTreeUnlock(validated, receipt));
            saved.addProperty("version", 4);
            var row = JsonParser.parseString("""
                    {"nodeId":"node_next","consumedClassId":"wizard","selectedStatus":"strength"}
                    """).getAsJsonObject();
            saved.getAsJsonArray("unlockedNodes").add(row);
            assertFalse(api.adoptSkillTreeUnlock(validated, receipt));
            row.addProperty("selectedStatus", "intelligence");
            assertTrue(api.adoptSkillTreeUnlock(validated, receipt));
            assertFalse(api.adoptSkillTreeUnlock(validated, receipt));
            assertThrows(AstralApi.SnapshotConflict.class,
                    () -> api.saveValidatedSkillTreeUnlock(UUID.randomUUID(), 20, validated));
            assertEquals(1, posts);
        } finally {
            api.stopCharacterRuntime();
        }
    }

    private AstralApi api() throws IOException {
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
        generation = JsonParser.parseString(Files.readString(config.resolve("skilltree-runtime.json")))
                .getAsJsonObject().get("generation").getAsString();
        saved.addProperty("accountId", account.toString());
        saved.addProperty("accountSkillTreeStateId", UUID.randomUUID().toString());
        saved.addProperty("definitionGenerationId", generation);
        return new AstralApi(root, this::respond);
    }

    private AstralApi.Reply respond(HttpRequest request) throws IOException {
        var path = request.uri().getPath();
        if (path.equals("/api/account-skilltree/" + account)) return new AstralApi.Reply(200, saved.toString());
        var internal = runtime.handle(request);
        if (internal != null) return internal;
        if (path.equals("/api/User/" + player)) return new AstralApi.Reply(200, """
                {"uuid":"%s","accountId":"%s","isDeleted":false}
                """.formatted(player, account));
        if (path.equals("/api/Account")) return new AstralApi.Reply(200, """
                [{"uuid":"%s","userId":"%s","mode":0,"isActive":false,"isDeleted":false,"slotIndex":0}]
                """.formatted(account, player));
        var ack = """
                {"snapshotId":"%s","accountId":"%s","skillTree":{"version":4,"clientRevision":19,"operation":null}}
                """.formatted(operation, account);
        if (path.equals("/api/player-state/snapshots")) {
            assertEquals("POST", request.method());
            posts++;
            sent = CharacterRuntimeFixtureTest.body(request);
            if (conflict) return new AstralApi.Reply(409, "skillTree section conflicts with current state.");
            if (dropResponse) throw new java.net.http.HttpTimeoutException("fixture: commit response lost");
            return new AstralApi.Reply(200, ack);
        }
        assertEquals("/api/player-state/snapshots/" + operation, path);
        assertEquals("GET", request.method());
        assertEquals("accountId=" + account, request.uri().getQuery());
        return ++lookups == 1 ? new AstralApi.Reply(404, "") : new AstralApi.Reply(200,
                "{\"status\":\"COMPLETED\",\"ack\":" + ack + "}");
    }
}
