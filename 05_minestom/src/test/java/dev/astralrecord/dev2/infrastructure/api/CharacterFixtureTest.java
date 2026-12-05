package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.*;
import dev.astralrecord.dev2.feature.character.CharacterLoad;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public final class CharacterFixtureTest {
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ACCOUNT = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000003");

    @Test public void verifiesCharacterLoad() throws Exception { main(new String[0]); }

    public static void main(String[] ignored) throws Exception {
        JsonObject user = new JsonObject(), a = new JsonObject();
        user.addProperty("uuid", USER.toString());
        user.addProperty("isDeleted", false);
        user.addProperty("accountId", ACCOUNT.toString());
        a.addProperty("uuid", ACCOUNT.toString());
        a.addProperty("userId", USER.toString());
        a.addProperty("isDeleted", false);
        a.addProperty("isActive", false);
        a.addProperty("slotIndex", 0);
        a.addProperty("mode", 0);
        JsonArray accounts = new JsonArray(); accounts.add(a);
        var io = new CharacterLoader((path, missing) -> path.startsWith("User/") ? user : accounts, null);
        require(io.select(USER).status() == CharacterLoad.Status.READY);
        user.add("accountId",JsonNull.INSTANCE);
        require(io.select(USER).status() == CharacterLoad.Status.NO_SELECTION);
        a.addProperty("isActive",true);
        require(io.select(USER).status() == CharacterLoad.Status.READY);
        user.addProperty("accountId",ACCOUNT.toString());
        a.addProperty("isDeleted",true);
        require(io.select(USER).status() == CharacterLoad.Status.SELECTED_UNAVAILABLE);
        a.addProperty("isDeleted",false);
        a.addProperty("userId",OTHER.toString());
        require(io.select(USER).status() == CharacterLoad.Status.OWNER_MISMATCH);
        a.addProperty("userId",USER.toString());
        user.addProperty("isDeleted",true);
        require(io.select(USER).status() == CharacterLoad.Status.USER_NOT_FOUND);
        user.addProperty("isDeleted",false);
        try {
            new CharacterLoader((path,missing) -> { throw new IOException("fixture"); },null).load(USER);
            throw new AssertionError("途中失敗が成功になりました");
        } catch (IOException expected) { require("fixture".equals(expected.getMessage())); }

        // 入出力はローカルの模擬Transportだけで完結し、ソケット・実API・ゲームDBを使用しない。
        Path root = Files.createTempDirectory("astral-character-fixture-");
        try {
            Files.createDirectories(root.resolve("config/lang"));
            Files.writeString(root.resolve("config/api.json"), """
                    {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                    """);
            Files.writeString(root.resolve("config/lang/ja.json"),"{}");
            Files.writeString(root.resolve("config/resource-pack.json"),"{\"url\":\"https://example.invalid/p.zip\",\"sha1\":\""+"0".repeat(40)+"\",\"force\":false}");
            CharacterRuntimeFixtureTest.writeConfig(root.resolve("config"));
            var setApi = new AstralApi(root, request -> {
                require("/api/seteffect/debug_armor_set".equals(request.uri().getPath()));
                require("GET".equals(request.method()));
                return new AstralApi.Reply(200, "{\"id\":\"debug_armor_set\",\"pieces\":[]}");
            });
            require("debug_armor_set".equals(setApi.readMaster("seteffect/debug_armor_set")
                    .getAsJsonObject().get("id").getAsString()));
            checkSave(root,user,accounts, false);
            checkSave(root,user,accounts, true);
            checkConflict(root,user,accounts);
        } finally {
            try (var paths = Files.walk(root)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static JsonObject section() {
        var q = new JsonObject();
        q.addProperty("accountId", ACCOUNT.toString());
        q.addProperty("expectedVersion",4);
        q.addProperty("clientRevision",3);
        for (var k : List.of("activeQuests","completions","cooldowns")) q.add(k,new JsonArray());
        return q;
    }

    private static AstralApi.Reply read(HttpRequest request, JsonObject user, JsonArray accounts) {
        String path=request.uri().getPath();
        if (path.equals("/api/User/"+USER)) return new AstralApi.Reply(200,user.toString());
        if (path.equals("/api/Account") && request.uri().getQuery().equals("user_id="+USER))
            return new AstralApi.Reply(200,accounts.toString());
        return null;
    }

    private static void checkSave(Path root, JsonObject user, JsonArray accounts, boolean recorded) throws IOException {
        var id = UUID.randomUUID();
        var ack = new JsonObject();
        ack.addProperty("snapshotId",id.toString());
        ack.addProperty("accountId",ACCOUNT.toString());
        ack.add("questState",JsonParser.parseString("{\"clientRevision\":3,\"version\":5}"));
        var completed = new JsonObject(); completed.add("ack",ack);
        var posts = new ArrayList<HttpRequest>();
        var probes = new AtomicInteger();
        var runtime = new CharacterRuntimeFixtureTest.Server();
        var api = new AstralApi(root, req -> {
            var runtimeReply = runtime.handle(req);
            if (runtimeReply != null) return runtimeReply;
            var current = read(req,user,accounts);
            if (current != null) return current;
            if (req.method().equals("POST") && req.uri().getPath().equals("/api/player-state/snapshots")) {
                posts.add(req);
                var body=CharacterRuntimeFixtureTest.body(req);
                require(body.keySet().equals(Set.of("snapshotId","accountId","updatedBy","questState","runtimeAuthority")));
                require(body.getAsJsonObject("runtimeAuthority").get("serverId").getAsString().equals("Dev2"));
                if (posts.size()==1) throw new IOException("テスト用の応答中断");
                return new AstralApi.Reply(200,ack.toString());
            }
            require(req.method().equals("GET") && req.uri().getPath().equals("/api/player-state/snapshots/"+id)
                    && req.uri().getQuery().equals("accountId="+ACCOUNT));
            probes.incrementAndGet();
            return recorded ? new AstralApi.Reply(200,completed.toString()) : new AstralApi.Reply(404,"");
        });
        try {
            api.startCharacterRuntime();
            UUID lease=api.openCharacterRuntime(playable());
            api.saveQuestSnapshot(USER,ACCOUNT,id,section(),lease);
        } finally { api.stopCharacterRuntime(); }
        require(probes.get()==1 && posts.size()==(recorded?1:2));
        if (!recorded) require(posts.get(0)==posts.get(1));
    }

    private static void checkConflict(Path root, JsonObject user, JsonArray accounts) throws IOException {
        var posts = new AtomicInteger();
        var runtime = new CharacterRuntimeFixtureTest.Server();
        var api = new AstralApi(root, req -> {
            var runtimeReply = runtime.handle(req);
            if (runtimeReply != null) return runtimeReply;
            var current = read(req,user,accounts);
            if (current != null) return current;
            require(req.method().equals("POST"));
            posts.incrementAndGet();
            return new AstralApi.Reply(409,"");
        });
        try {
            api.startCharacterRuntime();
            UUID lease=api.openCharacterRuntime(playable());
            try {
                api.saveQuestSnapshot(USER,ACCOUNT,UUID.randomUUID(),section(),lease);
                throw new AssertionError("競合が成功になりました");
            } catch (AstralApi.SnapshotConflict expected) { require(posts.get()==1); }
            accounts.get(0).getAsJsonObject().addProperty("mode",2);
            try {
                api.saveQuestSnapshot(USER,ACCOUNT,UUID.randomUUID(),section(),lease);
                throw new AssertionError("運営モードで保存できました");
            } catch (AstralApi.SnapshotConflict expected) { require(posts.get()==1); }
        } finally { api.stopCharacterRuntime(); }
    }

    private static CharacterState playable() {
        return new CharacterState(USER,ACCOUNT,"fixture",1,0,1,0,"test","test",1,0,0,0,0,0,false,
                Map.of(),List.of(),Map.of(),List.of(),List.of(),new CharacterHealth(30d, Map.of()));
    }

    private static void require(boolean condition) { if (!condition) throw new AssertionError(); }
}
