package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.teleporter.WaystoneDefinition;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Pos;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class WorldPlacementTransportTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void initialRuntimeKeepsRawRowsAndFiltersOnlyRuntimeProjections() throws IOException {
        var detailsRead = new java.util.concurrent.atomic.AtomicInteger();
        var api = api(request -> {
            return switch (request.uri().getPath()) {
                case "/api/World" -> reply("[{\"id\":\"starlit_nox\"}]");
                case "/api/World/starlit_nox" -> reply(
                        """
                        {"id":"starlit_nox","worldType":"BASE","baseWorldPath":"./plugins/AstralRecord/worlds/base/starlit_nox",
                         "spawnLocation":{"x":1,"y":65,"z":1,"yaw":0,"pitch":0}}
                        """);
                case "/api/world-placements/dev" -> reply(
                        """
                        {"schemaVersion":1,"revision":"3","placements":[
                          {"placementId":"npc-on","kind":"npc","worldId":"starlit_nox","worldName":"starlit_nox",
                           "enabled":true,"templateId":"merchant","x":2,"y":65,"z":2,"yaw":46,"pitch":2},
                          {"placementId":"npc-second","kind":"npc","worldId":"starlit_nox","worldName":"starlit_nox",
                           "enabled":true,"templateId":"merchant","x":4,"y":65,"z":4,"yaw":90,"pitch":0},
                          {"placementId":"spawn-on","kind":"spawner","worldId":"starlit_nox","enabled":true},
                          {"placementId":"npc-other","kind":"npc","worldId":"unloaded","enabled":true},
                          {"placementId":"waystone-on","kind":"waystone","worldId":"starlit_nox","worldName":"legacy-name",
                           "enabled":true,"x":2,"y":65,"z":3,"yaw":47,"pitch":4,
                           "waystone":{"id":"ws-stable","name":"広場","lockEnabled":true,"unlockGold":3,"icon":"BEACON"}}
                        ]}
                        """);
                case "/api/Mob" -> reply("""
                        [{"id":"merchant","category":"NPC","name":"商人","entityType":"PLAYER"},
                         {"id":"not_placed","category":"NPC","name":"未配置","entityType":"PLAYER"}]
                        """);
                case "/api/Mob/merchant" -> {
                    assertEquals("GET", request.method());
                    detailsRead.incrementAndGet();
                    yield reply("""
                        {"id":"merchant","category":"NPC","name":"商人","entityType":"PLAYER",
                         "skin":{"texture":"fixture-texture","signature":"fixture-signature"},
                         "interactions":{"rightClick":[{"id":"command","params":{"command":"menu guide"}}]},
                         "ai":{"idle":{"behavior":"WANDER","wanderRadius":8,"speed":0.6}}}
                        """);
                }
                default -> throw new AssertionError(request.uri());
            };
        });
        var bootstrap = api.bootstrap(List.of("starlit_nox"), api.worldDefinitions());
        var world = bootstrap.getAsJsonArray("worlds").get(0).getAsJsonObject();
        assertEquals("starlit_nox", world.get("id").getAsString());
        assertEquals(2, bootstrap.getAsJsonArray("npcs").size());
        var npc = bootstrap.getAsJsonArray("npcs").get(0).getAsJsonObject();
        assertEquals("fixture-texture", npc.getAsJsonObject("skin").get("texture").getAsString());
        assertEquals("WANDER", npc.get("idle_behavior").getAsString());
        assertEquals(8d, npc.get("idle_wander_radius").getAsDouble(), 0d);
        assertEquals(.6d, npc.get("idle_wander_speed").getAsDouble(), 0d);
        assertEquals("menu guide", npc.getAsJsonObject("interactions").getAsJsonArray("rightClick").get(0)
                .getAsJsonObject().getAsJsonObject("params").get("command").getAsString());
        assertEquals(1, detailsRead.get());
        assertEquals(46, npc.get("yaw").getAsInt());
        assertEquals(1, bootstrap.getAsJsonArray("spawners").size());
        var snapshot = bootstrap.getAsJsonObject("placementSnapshot");
        assertEquals(5, snapshot.getAsJsonArray("placements").size());
        var stone = WaystoneDefinition.fromSnapshot(snapshot).get("ws-stable");
        assertEquals("legacy-name", stone.worldName());
        assertEquals("waystone-on", stone.placementId());
        assertEquals(47, stone.position().yaw(), 0);
        assertEquals(4, stone.position().pitch(), 0);
    }

    @Test
    public void saveUsesVersionAndRecoversAcknowledgementWithoutRepeatingTheWrite() throws IOException {
        var stone = WaystoneDefinition.capture("広場", "starlit_nox", "starlit_nox",
                new Pos(11.5, 65.25, -3.5, 22.3f, -8.37f), true, 42, null);
        UUID actor = UUID.randomUUID();
        JsonObject placement = stone.placement(actor);
        var calls = new java.util.ArrayList<String>();
        var api = api(request -> {
            calls.add(request.method());
            if (request.method().equals("PUT")) {
                assertEquals("/api/world-placements/dev/" + stone.placementId(), request.uri().getPath());
                assertEquals("fixture", request.headers().firstValue("X-Api-Key").orElseThrow());
                assertEquals("fixture-write", request.headers().firstValue("X-World-Placement-Key").orElseThrow());
                var body = CharacterRuntimeFixtureTest.body(request);
                assertEquals("3", body.get("expectedRevision").getAsString());
                assertEquals(JsonParser.parseString(placement.toString()), body.get("placement"));
                throw new IOException("保存後の応答が失われた");
            }
            assertEquals("/api/world-placements/dev", request.uri().getPath());
            return reply("""
                    {"schemaVersion":1,"revision":"4","placements":[%s]}
                    """.formatted(placement));
        });
        var saved = api.saveWaystonePlacement("3", placement);
        assertEquals("4", saved.get("revision").getAsString());
        assertEquals(List.of("PUT", "GET"), calls);
        var roundTrip = WaystoneDefinition.fromSnapshot(saved).get(stone.id());
        assertEquals(stone, roundTrip);
        assertEquals(-4, roundTrip.position().blockZ());
    }

    @Test
    public void successfulWriteAcceptsDecimalYawAndPitchDirectly() throws IOException {
        var stone = WaystoneDefinition.capture("広場", "starlit_nox", "starlit_nox",
                new Pos(11.5, 65.25, -3.5, 22.3f, -8.37f), false, 0, null);
        JsonObject placement = stone.placement(UUID.randomUUID());
        var api = api(request -> {
            assertEquals("PUT", request.method());
            return reply("""
                    {"schemaVersion":1,"revision":"4","placements":[%s]}
                    """.formatted(placement));
        });
        assertEquals("4", api.saveWaystonePlacement("3", placement).get("revision").getAsString());
    }

    @Test
    public void staleDeleteDoesNotRetryWithAnotherRevision() throws IOException {
        var api = api(request -> {
            assertEquals("DELETE", request.method());
            assertEquals("/api/world-placements/dev/placement", request.uri().getPath());
            assertEquals("expectedRevision=3", request.uri().getQuery());
            return new AstralApi.Reply(409, "");
        });
        assertThrows(AstralApi.SnapshotConflict.class, () -> api.deleteWaystonePlacement("3", "placement"));
    }

    private AstralApi api(AstralApi.Transport transport) throws IOException {
        var root = temporary.getRoot().toPath();
        var config = Files.createDirectories(root.resolve("config/lang")).getParent();
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api",
                 "api_key":"fixture","placement_write_key":"fixture-write"}
                """);
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/p.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        return new AstralApi(root, transport);
    }

    private static AstralApi.Reply reply(String body) {
        return new AstralApi.Reply(200, JsonParser.parseString(body).toString());
    }
}
