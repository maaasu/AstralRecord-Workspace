package io.github.maaasu.astralRecord.feature.worldplacement.repository;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import io.github.maaasu.astralRecord.feature.mob.model.NpcPlacement;
import io.github.maaasu.astralRecord.feature.teleporter.model.WaystoneDefinition;
import org.junit.jupiter.api.Test;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorldPlacementRepositoryTest {
    /**
     * スラッシュを含む物理ワールド名と既存ウェイストーンIDを保持し、無効行は除外し、未知アイコンと空の作成者は既定表示へ戻す。
     */
    @Test
    void keepsPhysicalWorldAndWaystoneIdentityButOmitsDisabledPlacement() {
        String json = """
            {"schemaVersion":1,"revision":"42","placements":[
              {"placementId":"s1","kind":"spawner","worldId":"base","worldName":"plugins/AstralRecord/worlds/base/starlit_nox","templateId":"wolf","x":1,"y":64,"z":2,"yaw":0,"pitch":0,"enabled":true,"waystone":null},
              {"placementId":"n1","kind":"npc","worldId":"base","worldName":"plugins/AstralRecord/worlds/base/starlit_nox","templateId":"guide","x":1.5,"y":65,"z":2.5,"yaw":90,"pitch":0,"enabled":false,"waystone":null},
              {"placementId":"w1","kind":"waystone","worldId":"base","worldName":"plugins/AstralRecord/worlds/base/starlit_nox","templateId":null,"x":3,"y":64,"z":4,"yaw":0,"pitch":0,"enabled":true,
                "waystone":{"id":"ws-20260801163308-waystone","name":"拠点","lockEnabled":false,"unlockGold":0,"icon":"UNKNOWN_ICON","createdAt":"2026-08-01T16:33:08.928898200Z","createdBy":""}}
            ]}
            """;

        WorldPlacementRepository.Snapshot snapshot = WorldPlacementRepository.parseSnapshot(json);

        assertEquals("42", snapshot.revision());
        assertEquals("plugins/AstralRecord/worlds/base/starlit_nox", snapshot.spawners().getFirst().worldName());
        assertEquals(0, snapshot.npcs().size());
        assertEquals("ws-20260801163308-waystone", snapshot.waystones().getFirst().id());
        assertEquals(Instant.parse("2026-08-01T16:33:08.928898200Z"), snapshot.waystones().getFirst().createdAt());
        assertEquals("system", snapshot.waystones().getFirst().createdBy());
        assertEquals(Material.BEACON, snapshot.waystones().getFirst().displayIcon());
    }

    /**
     * 不正行が一件でもあれば一括スナップショットを拒否し、部分的な公開値を返さない。
     */
    @Test
    void rejectsEntireSnapshotForInvalidDisabledRow() {
        String json = """
            {"schemaVersion":1,"revision":"1","placements":[
              {"placementId":"s1","kind":"spawner","worldId":"base","worldName":"world","templateId":"wolf","x":1,"y":64,"z":2,"yaw":0,"pitch":0,"enabled":true,"waystone":null},
              {"placementId":"x1","kind":"unknown","worldId":"base","worldName":"world","templateId":null,"x":0,"y":0,"z":0,"yaw":0,"pitch":0,"enabled":false,"waystone":null}
            ]}
            """;

        assertThrows(IllegalStateException.class, () -> WorldPlacementRepository.parseSnapshot(json));
    }

    /**
     * 現行 Dev revision を指定して単件更新を送り、更新キーは書き込みだけに含める。
     */
    @Test
    void writesOneWaystoneWithCurrentDevRevision() throws IOException {
        var requests = new ConcurrentLinkedQueue<RecordedRequest>();
        assertTrue(registerAgainstLoopback(200, true, requests));

        var calls = List.copyOf(requests);
        assertEquals(2, calls.size());
        var read = calls.getFirst();
        var write = calls.getLast();
        assertEquals("GET", read.method());
        assertEquals("/api/world-placements/dev", read.path());
        assertEquals("test-api-key", read.apiKey());
        assertNull(read.writeKey());
        assertEquals("PUT", write.method());
        assertEquals("test-api-key", write.apiKey());
        assertEquals("test-write-key", write.writeKey());

        var body = JsonParser.parseString(write.body()).getAsJsonObject();
        var placement = body.getAsJsonObject("placement");
        var waystone = placement.getAsJsonObject("waystone");
        assertEquals("42", body.get("expectedRevision").getAsString());
        assertEquals(read.path() + "/" + placement.get("placementId").getAsString(), write.path());
        assertEquals("logical-id", placement.get("worldId").getAsString());
        assertEquals("plugins/world", placement.get("worldName").getAsString());
        assertTrue(placement.get("templateId").isJsonNull());
        assertEquals("ws-test", waystone.get("id").getAsString());
        assertEquals("道標", waystone.get("name").getAsString());
        assertEquals(9_007_199_254_740_991L, waystone.get("unlockGold").getAsLong());
        assertTrue(waystone.get("icon").isJsonNull());
    }

    /**
     * revision 競合を成功とせず自動再送もしない。成功応答に登録行がなければ保存確認としない。
     */
    @Test
    void treatsConflictAndUnconfirmedResponseAsSeparateOutcomes() throws IOException {
        var requests = new ConcurrentLinkedQueue<RecordedRequest>();
        assertFalse(registerAgainstLoopback(409, false, requests));
        assertEquals(2, requests.size());
        requests.clear();
        assertThrows(IllegalStateException.class, () -> registerAgainstLoopback(200, false, requests));
        assertEquals(2, requests.size());
    }

    /**
     * チャンネルの API モードでは、更新キーを設定していてもゲーム内から登録できない。
     */
    @Test
    void refusesRegistrationInChannelsEvenWithWriteKey() {
        var repository = configuredRepository("channels", "", 30_000L);
        var error = assertThrows(IllegalStateException.class,
            () -> repository.createDevWaystone("logical-id", testWaystone()));
        assertEquals("Dev world placement write is disabled", error.getMessage());
    }

    /** NPC の座標と向き、論理ワールド ID を保持した単件 PUT を送ります。 */
    @Test
    void writesOneNpcWithCurrentDevRevision() throws IOException {
        var requests = new ConcurrentLinkedQueue<RecordedRequest>();
        assertTrue(putAgainstLoopback(200, "43", true, requests,
            repository -> repository.createDevNpc("logical-id", testNpc())));

        var calls = List.copyOf(requests);
        assertEquals(2, calls.size());
        var read = calls.getFirst();
        var write = calls.getLast();
        assertEquals("GET", read.method());
        assertEquals("/api/world-placements/dev", read.path());
        assertNull(read.writeKey());
        assertEquals("PUT", write.method());
        assertEquals("test-api-key", write.apiKey());
        assertEquals("test-write-key", write.writeKey());
        var body = JsonParser.parseString(write.body()).getAsJsonObject();
        var row = body.getAsJsonObject("placement");
        assertEquals("42", body.get("expectedRevision").getAsString());
        String placementId = row.get("placementId").getAsString();
        assertEquals(placementId, UUID.fromString(placementId).toString());
        assertEquals(read.path() + "/" + placementId, write.path());
        assertEquals("npc", row.get("kind").getAsString());
        assertEquals("guide", row.get("templateId").getAsString());
        assertEquals("logical-id", row.get("worldId").getAsString());
        assertEquals("plugins/world", row.get("worldName").getAsString());
        assertEquals(-2.5, row.get("x").getAsDouble());
        assertEquals(64.25, row.get("y").getAsDouble());
        assertEquals(8.75, row.get("z").getAsDouble());
        assertEquals(45F, row.get("yaw").getAsFloat());
        assertEquals(-10F, row.get("pitch").getAsFloat());
        assertTrue(row.get("enabled").getAsBoolean());
        assertTrue(row.get("waystone").isJsonNull());
    }

    /** NPC の登録では競合を返し、行または新 revision を確認できない成功応答を拒否します。 */
    @Test
    void rejectsConflictOrUnconfirmedNpcRegistration() throws IOException {
        var requests = new ConcurrentLinkedQueue<RecordedRequest>();
        Function<WorldPlacementRepository, Boolean> register = repository -> repository.createDevNpc("logical-id", testNpc());
        assertFalse(putAgainstLoopback(409, "43", false, requests, register));
        assertEquals(2, requests.size());
        requests.clear();
        assertThrows(IllegalStateException.class, () -> putAgainstLoopback(200, "43", false, requests, register));
        requests.clear();
        assertThrows(IllegalStateException.class, () -> putAgainstLoopback(200, "42", true, requests, register));
    }

    /** 有効な対象 NPC だけを、直前の応答から得た revision で順次削除します。 */
    @Test
    void deletesEnabledNpcPlacementsUsingEachReturnedRevision() throws IOException {
        var requests = new ConcurrentLinkedQueue<RecordedRequest>();
        var first = placementRow("npc:a", "npc", "guide", true, 1);
        var second = placementRow("npc-b", "npc", "guide", true, 2);
        var disabled = placementRow("npc-c", "npc", "guide", false, 3);
        var differentNpc = placementRow("npc-d", "npc", "other", true, 4);
        var spawner = placementRow("spawner-e", "spawner", "guide", true, 5);
        var result = removeAgainstLoopback(requests,
            new ApiResponse(200, snapshot("42", first, second, disabled, differentNpc, spawner)),
            new ApiResponse(200, snapshot("47", second, disabled, differentNpc, spawner)),
            new ApiResponse(200, snapshot("51", disabled, differentNpc, spawner)));

        assertEquals(new WorldPlacementRepository.NpcRemovalResult(2, false), result);
        var calls = List.copyOf(requests);
        assertEquals(3, calls.size());
        assertEquals(new RecordedRequest("GET", "/api/world-placements/dev", null, "test-api-key", null, ""),
            calls.getFirst());
        assertDelete(calls.get(1), "npc:a", "42");
        assertDelete(calls.get(2), "npc-b", "47");
    }

    /** 対象が無効な配置だけなら DELETE を送りません。 */
    @Test
    void skipsDeleteWhenNoEnabledNpcMatches() throws IOException {
        var requests = new ConcurrentLinkedQueue<RecordedRequest>();
        var result = removeAgainstLoopback(requests,
            new ApiResponse(200, snapshot("42", placementRow("npc-a", "npc", "guide", false, 1))));

        assertEquals(new WorldPlacementRepository.NpcRemovalResult(0, false), result);
        assertEquals(1, requests.size());
    }

    /** 途中で競合した場合は後続の DELETE を中止し、確認済みの削除件数を保持します。 */
    @Test
    void stopsNpcDeletionAtConflictAndReportsConfirmedProgress() throws IOException {
        var requests = new ConcurrentLinkedQueue<RecordedRequest>();
        var first = placementRow("npc-a", "npc", "guide", true, 1);
        var second = placementRow("npc-b", "npc", "guide", true, 2);
        var third = placementRow("npc-c", "npc", "guide", true, 3);
        var result = removeAgainstLoopback(requests,
            new ApiResponse(200, snapshot("42", first, second, third)),
            new ApiResponse(200, snapshot("43", second, third)),
            new ApiResponse(409, ""));

        assertEquals(new WorldPlacementRepository.NpcRemovalResult(1, true), result);
        var calls = List.copyOf(requests);
        assertEquals(3, calls.size());
        assertDelete(calls.get(2), "npc-b", "43");
    }

    /** 200 の応答でも行の消失と revision 更新を確認できるまで削除成功としません。 */
    @Test
    void rejectsUnconfirmedNpcDeletion() throws IOException {
        var requests = new ConcurrentLinkedQueue<RecordedRequest>();
        var original = new ApiResponse(200, snapshot("42", placementRow("npc-a", "npc", "guide", true, 1)));
        var disabled = placementRow("npc-a", "npc", "guide", false, 1);
        assertThrows(IllegalStateException.class, () -> removeAgainstLoopback(requests,
            original, new ApiResponse(200, snapshot("43", disabled))));
        assertEquals(2, requests.size());
        requests.clear();
        assertThrows(IllegalStateException.class, () -> removeAgainstLoopback(requests,
            original, new ApiResponse(200, snapshot("42"))));
        assertEquals(2, requests.size());
    }

    /** 無効な認証ヘッダーを例外からログへ露出させません。 */
    @Test
    void rejectsInvalidApiKeyWithoutExposingItsValue() {
        var repository = configuredRepository("dev", "http://127.0.0.1:1", 1000L, "invalid\nkey");

        var error = assertThrows(IllegalStateException.class, () -> repository.createDevNpc("logical-id", testNpc()));
        assertEquals("Invalid world placement API key", error.getMessage());
        assertNull(error.getCause());
    }

    /**
     * 応答ヘッダーを受信しても本文が完了しない配置要求を期限で取り消す。
     */
    @Test
    void timesOutWhenResponseBodyStallsAfterHeaders() throws IOException {
        var releaseResponse = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/world-placements/dev", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 100);
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
                releaseResponse.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try {
            var repository = configuredRepository("dev", "http://127.0.0.1:" + server.getAddress().getPort(), 1000L);
            var error = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertThrows(IllegalStateException.class,
                () -> repository.createDevWaystone("logical-id", testWaystone())));
            assertEquals("World placements request timed out", error.getMessage());
        } finally {
            releaseResponse.countDown();
            server.stop(0);
        }
    }

    /** loopback で Dev の revision 取得と登録への応答を再現します。 */
    private static boolean registerAgainstLoopback(int writeStatus, boolean includeSavedPlacement,
            ConcurrentLinkedQueue<RecordedRequest> requests) throws IOException {
        return putAgainstLoopback(writeStatus, "43", includeSavedPlacement, requests,
            repository -> repository.createDevWaystone("logical-id", testWaystone()));
    }

    private static boolean putAgainstLoopback(int writeStatus, String writeRevision, boolean includeSavedPlacement,
            ConcurrentLinkedQueue<RecordedRequest> requests, Function<WorldPlacementRepository, Boolean> register)
            throws IOException {
        return withLoopback(requests, call -> {
            if (!call.method().equals("PUT")) {
                return new ApiResponse(200, snapshot("42"));
            }
            String response = includeSavedPlacement
                ? snapshot(writeRevision, JsonParser.parseString(call.body()).getAsJsonObject().getAsJsonObject("placement"))
                : snapshot(writeRevision);
            return new ApiResponse(writeStatus, response);
        }, register);
    }

    private static WorldPlacementRepository.NpcRemovalResult removeAgainstLoopback(
            ConcurrentLinkedQueue<RecordedRequest> requests, ApiResponse... responses) throws IOException {
        var pending = new ArrayDeque<>(List.of(responses));
        return withLoopback(requests, call -> pending.isEmpty() ? new ApiResponse(500, "") : pending.removeFirst(),
            repository -> repository.removeDevNpcs("guide"));
    }

    /** loopback で実際の HTTP 要求を記録し、用意した応答を返します。 */
    private static <T> T withLoopback(ConcurrentLinkedQueue<RecordedRequest> requests,
            Function<RecordedRequest, ApiResponse> respond, Function<WorldPlacementRepository, T> action) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/world-placements/dev", exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                var call = new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestURI().getQuery(),
                    exchange.getRequestHeaders().getFirst("X-Api-Key"),
                    exchange.getRequestHeaders().getFirst("X-World-Placement-Key"), body);
                requests.add(call);
                var reply = respond.apply(call);
                byte[] response = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(reply.status(), response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            var repository = configuredRepository("dev", "http://127.0.0.1:" + server.getAddress().getPort() + "/api/",
                30_000L);
            return action.apply(repository);
        } finally {
            server.stop(0);
        }
    }

    /** 実行環境から独立した最小の API 設定を作ります。 */
    private static WorldPlacementRepository configuredRepository(String environment, String baseUrl, long timeoutMillis) {
        return configuredRepository(environment, baseUrl, timeoutMillis, "test-api-key");
    }

    private static WorldPlacementRepository configuredRepository(String environment, String baseUrl, long timeoutMillis,
            String apiKey) {
        var plugin = mock(Plugin.class);
        var config = new YamlConfiguration();
        config.set("worldPlacements.mode", "api");
        config.set("worldPlacements.environment", environment);
        config.set("worldPlacements.baseUrl", baseUrl);
        config.set("worldPlacements.writeKey", "test-write-key");
        config.set("api.auth.apiKey", apiKey);
        config.set("api.timeout", timeoutMillis);
        when(plugin.getConfig()).thenReturn(config);
        return new WorldPlacementRepository(plugin);
    }

    /** 配置マスターを読み込まずテスト用の定義を作ります。 */
    private static WaystoneDefinition testWaystone() {
        return new WaystoneDefinition("ws-test", "道標", "plugins/world", -2, 64, 8, 45, -10,
            true, 9_007_199_254_740_991L, null, Instant.EPOCH, "test-admin");
    }

    private static NpcPlacement testNpc() {
        return new NpcPlacement("guide", "plugins/world", -2.5, 64.25, 8.75, 45, -10);
    }

    private static void assertDelete(RecordedRequest call, String placementId, String revision) {
        assertEquals(new RecordedRequest("DELETE", "/api/world-placements/dev/" + placementId,
            "expectedRevision=" + revision, "test-api-key", "test-write-key", ""), call);
    }

    private static String snapshot(String revision, JsonObject... rows) {
        var snapshot = new JsonObject();
        snapshot.addProperty("schemaVersion", 1);
        snapshot.addProperty("revision", revision);
        var placements = new JsonArray();
        for (JsonObject row : rows) {
            placements.add(row);
        }
        snapshot.add("placements", placements);
        return snapshot.toString();
    }

    private static JsonObject placementRow(String id, String kind, String templateId, boolean enabled, int x) {
        return JsonParser.parseString("""
            {"placementId":"%s","kind":"%s","templateId":"%s","worldId":"logical-id","worldName":"world",
             "x":%d,"y":64,"z":0,"yaw":0,"pitch":0,"enabled":%b,"waystone":null}
            """.formatted(id, kind, templateId, x, enabled)).getAsJsonObject();
    }

    private record RecordedRequest(String method, String path, String query, String apiKey, String writeKey, String body) {}
    private record ApiResponse(int status, String body) {}
}
