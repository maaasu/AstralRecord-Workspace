package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.trainingdummy.TrainingDummies;
import dev.astralrecord.dev2.feature.world.NpcManagement;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandManager;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class PlacementManagementTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private Path root;

    @Before public void configure() throws IOException {
        root = temp.getRoot().toPath();
        Path config = root.resolve("config");
        Files.createDirectories(config.resolve("lang"));
        for (String name : List.of("ja.json", "npc-ja.json", "dummy-ja.json")) {
            Files.copy(Path.of("config/lang", name), config.resolve("lang").resolve(name));
        }
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/placement",
                 "api_key":"fixture","placement_write_key":"placement-fixture"}
                """);
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
    }

    @Test public void writesOnlyDevWithExpectedRevisionAndDedicatedKey() throws IOException {
        var placement = JsonParser.parseString("""
                {"kind":"npc","placementId":"00000000-0000-0000-0000-000000000001","templateId":"village_head",
                 "worldId":"starlit_nox","worldName":"starlit_nox","x":2.5,"y":63,"z":5.5,
                 "yaw":30,"pitch":0,"enabled":true}
                """).getAsJsonObject();
        JsonArray retained = JsonParser.parseString("""
                [{"kind":"spawner","placementId":"forest"},{"kind":"waystone","placementId":"arrival"},
                 {"kind":"npc","placementId":"disabled","templateId":"village_head","enabled":false}]
                """).getAsJsonArray();
        var saved = new JsonObject();
        saved.addProperty("schemaVersion", 1);
        saved.addProperty("revision", "8");
        var rows = retained.deepCopy();
        rows.add(placement);
        saved.add("placements", rows);
        var writes = new AtomicInteger();
        var reads = new AtomicInteger();
        var api = new AstralApi(root, request -> {
            if ("GET".equals(request.method())) {
                reads.incrementAndGet();
                assertEquals("/placement/world-placements/dev", request.uri().getPath());
                return new AstralApi.Reply(200, saved.toString());
            }
            writes.incrementAndGet();
            assertEquals("PUT", request.method());
            assertEquals("placement-fixture", request.headers().firstValue("X-World-Placement-Key").orElseThrow());
            JsonObject body = CharacterRuntimeFixtureTest.body(request);
            if (body.has("placement")) {
                assertEquals("7", body.get("expectedRevision").getAsString());
                assertEquals("/placement/world-placements/dev/00000000-0000-0000-0000-000000000001", request.uri().getPath());
                assertEquals(placement, body.getAsJsonObject("placement"));
                throw new IOException("更新応答の喪失");
            }
            assertEquals("8", body.get("expectedRevision").getAsString());
            assertEquals("/placement/world-placements/dev", request.uri().getPath());
            assertEquals(retained, body.getAsJsonArray("placements"));
            return new AstralApi.Reply(409, "");
        });
        assertEquals("8", api.saveNpcPlacement("7", placement).get("revision").getAsString());
        assertThrows(AstralApi.SnapshotConflict.class, () -> api.removeNpcPlacements(saved, "village_head"));
        assertEquals(2, writes.get());
        assertEquals(1, reads.get());
    }

    @Test public void confirmsLostRemovalReplyByOriginalPlacementIds() throws IOException {
        JsonObject before = JsonParser.parseString("""
                {"schemaVersion":1,"revision":"8","placements":[
                  {"kind":"npc","placementId":"old","templateId":"guide","enabled":true}]}
                """).getAsJsonObject();
        var writes = new AtomicInteger();
        var api = new AstralApi(root, request -> {
            if ("PUT".equals(request.method())) {
                writes.incrementAndGet();
                assertTrue(CharacterRuntimeFixtureTest.body(request).getAsJsonArray("placements").isEmpty());
                throw new IOException("削除応答の喪失");
            }
            assertEquals("GET", request.method());
            return new AstralApi.Reply(200, """
                    {"schemaVersion":1,"revision":"10","placements":[
                      {"kind":"npc","placementId":"concurrent","templateId":"guide","enabled":true}]}
                    """);
        });
        var removed = api.removeNpcPlacements(before, "guide");
        assertEquals(1, removed.count());
        assertEquals(1, writes.get());
        assertEquals("concurrent", removed.snapshot().getAsJsonArray("placements").get(0)
                .getAsJsonObject().get("placementId").getAsString());
    }

    @Test public void rejectsExtraArgumentsForRootAndNestedPlacementCommands() throws IOException {
        MinecraftServer.init();
        var commandManager = new CommandManager();
        var messages = new ArrayList<String>();
        var player = player(messages);
        var bootstrap = JsonParser.parseString("""
                {"npc_templates":[{"id":"guide","name":"案内人","entityType":"villager"}],"npcs":[]}
                """).getAsJsonObject();
        var api = new AstralApi(root, request -> { throw new AssertionError("構文に余分な引数があるため通信なし"); });
        // 構文拒否と未知 ID の処理はワールドを参照しない。
        try (var npcs = new NpcManagement(api, null, bootstrap, MessageCatalog.load(root, "npc"), p -> false, p -> true,
                     (p, action) -> action.run());
             var dummies = new TrainingDummies(root, null, MessageCatalog.load(root, "dummy"), p -> false,
                     (p, action) -> action.run())) {
            commandManager.register(npcs.command(), dummies.command());
            var mob = new Command("mob");
            mob.addSubcommand(npcs.command());
            commandManager.register(mob);
            for (String input : List.of("npc remove guide excess", "mob npc remove guide excess",
                    "dummy remove fixture excess")) {
                messages.clear();
                commandManager.execute(player, input);
                assertTrue(input, messages.getLast().contains("使い方"));
            }
            commandManager.execute(player, "mob npc remove missing");
            assertTrue(messages.getLast().contains("Mobテンプレートが見つかりません"));
            commandManager.execute(player, "dummy remove missing");
            assertTrue(messages.getLast().contains("配置が見つかりません"));
        }
    }

    @Test public void npcEditingReportsReadOnlyEnvironmentOrMissingDevKey() throws IOException {
        MinecraftServer.init();
        var messages = new ArrayList<String>();
        var player = player(messages);
        var bootstrap = JsonParser.parseString("""
                {"npc_templates":[],"npcs":[]}
                """).getAsJsonObject();
        var apiConfig = root.resolve("config/api.json");
        var settings = JsonParser.parseString(Files.readString(apiConfig)).getAsJsonObject();
        settings.addProperty("placement_environment", "channels");
        Files.writeString(apiConfig, settings.toString());
        assertNpcEditingBlocked(player, messages, bootstrap, "配置環境 channels は読み取り専用です。");

        settings.addProperty("placement_environment", "dev");
        settings.remove("placement_write_key");
        Files.writeString(apiConfig, settings.toString());
        assertNpcEditingBlocked(player, messages, bootstrap, "Dev 配置の更新キーが設定されていません。");
    }

    private void assertNpcEditingBlocked(Player player, List<String> messages, JsonObject bootstrap, String expected)
            throws IOException {
        var api = new AstralApi(root, request -> { throw new AssertionError("配置の編集が無効のため通信なし"); });
        var commandManager = new CommandManager();
        try (var npcs = new NpcManagement(api, null, bootstrap, MessageCatalog.load(root, "npc"), p -> true, p -> true,
                (p, action) -> action.run())) {
            commandManager.register(npcs.command());
            for (String input : List.of("npc place guide", "npc remove guide")) {
                messages.clear();
                commandManager.execute(player, input);
                assertEquals(input, 1, messages.size());
                assertTrue(messages.getFirst(), messages.getFirst().contains(expected));
            }
        }
    }

    private static Player player(List<String> messages) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        return new Player(connection, new GameProfile(UUID.randomUUID(), "editor")) {
            @Override public boolean isOnline() { return true; }
            @Override public void sendMessage(Component message) {
                messages.add(PlainTextComponentSerializer.plainText().serialize(message));
            }
        };
    }
}
