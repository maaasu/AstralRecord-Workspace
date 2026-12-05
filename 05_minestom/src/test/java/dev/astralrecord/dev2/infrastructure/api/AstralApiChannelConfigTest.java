package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class AstralApiChannelConfigTest {
    private static final String SNAPSHOT = "{\"schemaVersion\":1,\"revision\":\"1\",\"placements\":[]}";
    private static final String SERVER_ID = "Runtime-Blue_2";
    private static final String CHANNEL_NAME = "Blue-Channel_2";

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void configuredValuesAreUsedByRuntimeLoginAdmissionAndPlacements() throws IOException {
        var settings = new JsonObject();
        settings.addProperty("server_id", SERVER_ID);
        settings.addProperty("channel_name", CHANNEL_NAME);
        settings.addProperty("placement_environment", "channels");
        UUID player = UUID.randomUUID();
        UUID account = UUID.randomUUID();
        UUID operation = UUID.randomUUID();
        String runtimePath = "/api/skilltree/runtime/servers/" + SERVER_ID;
        var api = connect(settings, request -> {
            String path = request.uri().getPath();
            String query = request.uri().getRawQuery();
            return switch (request.method() + " " + path) {
                case "POST /api/web-auth/challenges" -> {
                    assertEquals(SERVER_ID, CharacterRuntimeFixtureTest.body(request).get("serverId").getAsString());
                    yield new AstralApi.Reply(201, """
                            {"challengeId":"%s","loginCode":"test","expiresAt":"2030-01-01T00:00:00Z","loginUrl":"https://example.invalid"}
                            """.formatted(UUID.randomUUID()));
                }
                case "GET /placement/world-placements/channels" -> reply(SNAPSHOT);
                case "POST /api/player-state/snapshots" -> {
                    var body = CharacterRuntimeFixtureTest.body(request);
                    assertEquals(SERVER_ID, body.getAsJsonObject("runtimeAuthority").get("serverId").getAsString());
                    yield reply("""
                            {"accountId":"%s","snapshotId":"%s"}
                            """.formatted(account, operation));
                }
                case "GET /api/Account" -> {
                    assertEquals("user_id=" + player, query);
                    yield reply("""
                            [{"uuid":"%s","userId":"%s","mode":0,"slotIndex":0,"isDeleted":false,"isActive":true}]
                            """.formatted(account, player));
                }
                default -> {
                    String route = request.method() + " " + path;
                    if (route.equals("PUT " + runtimePath) || route.equals("POST " + runtimePath + "/heartbeat")) {
                        assertEquals("fixture-runtime", request.headers().firstValue("X-SkillTree-Runtime-Key").orElseThrow());
                        var body = CharacterRuntimeFixtureTest.body(request);
                        body.addProperty("serverId", SERVER_ID);
                        yield reply(body.toString());
                    }
                    if (route.equals("POST " + runtimePath + "/accounts/heartbeat"))
                        yield reply("[{\"accountId\":\"" + account + "\",\"renewed\":true}]");
                    if (route.equals("POST " + runtimePath + "/accounts/" + account + "/sessions"))
                        yield reply("{\"acquired\":true}");
                    if (route.equals("POST " + runtimePath + "/accounts/" + account + "/session-close"))
                        yield reply("{\"closed\":true}");
                    if (route.equals("GET /api/account-skilltree/" + account)) {
                        assertEquals(SERVER_ID, request.headers().firstValue("X-SkillTree-Server").orElseThrow());
                        yield reply("""
                                {"accountId":"%s","definitionGenerationId":"%s"}
                                """.formatted(account, request.headers().firstValue("X-SkillTree-Generation").orElseThrow()));
                    }
                    if (route.equals("GET /api/User/" + player)) yield reply("""
                            {"uuid":"%s","accountId":"%s","isDeleted":false}
                            """.formatted(player, account));
                    if (route.equals("GET /api/network/admissions/" + player)) {
                        assertEquals("serverId=" + CHANNEL_NAME, query);
                        yield reply("""
                                {"uuid":"%s","settingsInitialized":true,"channelKnown":true,"admitted":true,
                                 "registered":true,"permission":0,"debugUser":false,"denyReason":null}
                                """.formatted(player));
                    }
                    throw new AssertionError(request);
                }
            };
        });
        assertEquals(SERVER_ID, api.serverId());
        assertEquals(CHANNEL_NAME, api.channelName());
        try {
            api.startCharacterRuntime();
            UUID lease = api.openCharacterRuntime(player, account);
            var section = new JsonObject();
            section.addProperty("userId", player.toString());
            assertEquals(operation.toString(), api.savePlayerSettings(player, account, lease, operation, section)
                    .get("snapshotId").getAsString());
            assertNotNull(api.issueWebLoginChallenge(player, "Fixture"));
            assertTrue(new UserManagementApi(api).admission(player).admitted());
            assertEquals(1L, api.worldPlacements().get("revision").getAsLong());
            assertFalse(api.canWriteWorldPlacements());
            var placement = new JsonObject();
            placement.addProperty("placementId", "fixture");
            assertThrows(IOException.class, () -> api.saveWaystonePlacement("1", placement));
            assertThrows(IOException.class, () -> api.deleteWaystonePlacement("1", "fixture"));
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void missingAndNullValuesUseLegacyDefaults() throws IOException {
        var explicitNull = new JsonObject();
        explicitNull.add("server_id", JsonNull.INSTANCE);
        explicitNull.add("channel_name", JsonNull.INSTANCE);
        explicitNull.add("placement_environment", JsonNull.INSTANCE);
        for (var settings : new JsonObject[] {new JsonObject(), explicitNull}) {
            var api = connect(settings, request -> {
                assertEquals("GET", request.method());
                assertEquals("/placement/world-placements/dev", request.uri().getPath());
                return reply(SNAPSHOT);
            });
            assertEquals("Dev2", api.serverId());
            assertEquals("Dev2", api.channelName());
            assertTrue(api.canWriteWorldPlacements());
            assertEquals(1L, api.worldPlacements().get("revision").getAsLong());
        }
    }

    @Test public void invalidValuesFailDuringConstruction() {
        for (String key : new String[] {"server_id", "channel_name"}) {
            for (var invalid : new JsonPrimitive[] {new JsonPrimitive(""), new JsonPrimitive("a".repeat(65)),
                    new JsonPrimitive("a/b"), new JsonPrimitive(12)}) {
                assertInvalidSetting(key, invalid);
            }
        }
        assertInvalidSetting("placement_environment", new JsonPrimitive("prod"));
        assertInvalidSetting("placement_environment", new JsonPrimitive("DEV"));
    }

    private void assertInvalidSetting(String key, JsonPrimitive invalid) {
        var settings = new JsonObject();
        settings.add(key, invalid);
        var failure = assertThrows(IOException.class, () -> connect(settings, request -> { throw new AssertionError(request); }));
        assertTrue(failure.getMessage(), failure.getMessage().contains(key));
    }

    private AstralApi connect(JsonObject overrides, AstralApi.Transport transport) throws IOException {
        Path root = temporary.newFolder().toPath();
        Path config = Files.createDirectories(root.resolve("config/lang")).getParent();
        var settings = JsonParser.parseString("""
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/placement",
                 "api_key":"fixture","placement_write_key":"fixture-write"}
                """).getAsJsonObject();
        overrides.entrySet().forEach(entry -> settings.add(entry.getKey(), entry.getValue()));
        Files.writeString(config.resolve("api.json"), settings.toString());
        Files.copy(Path.of("config/lang/ja.json"), config.resolve("lang/ja.json"));
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        CharacterRuntimeFixtureTest.writeConfig(config);
        return new AstralApi(root, transport);
    }

    private static AstralApi.Reply reply(String body) {
        return new AstralApi.Reply(200, body);
    }
}
