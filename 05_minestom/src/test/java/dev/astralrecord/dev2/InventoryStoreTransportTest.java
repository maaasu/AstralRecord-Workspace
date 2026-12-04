package dev.astralrecord.dev2;

import static org.junit.Assert.*;

import com.google.gson.*;

import org.junit.*;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.*;
import java.util.*;

public final class InventoryStoreTransportTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private final UUID owner = UUID.randomUUID(),
            account = UUID.randomUUID(),
            operation = UUID.randomUUID();
    private final CharacterRuntimeFixtureTest.Server runtime =
            new CharacterRuntimeFixtureTest.Server();
    private final List<HttpRequest> writes = new ArrayList<>();
    private AstralApi api;
    private UUID lease;
    private boolean conflict = false, switched = false;
    private int checks = 0;

    @Before
    public void setup() throws Exception {
        Path root = temp.getRoot().toPath();
        Path config = root.resolve("config");
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(
                config.resolve("api.json"),
                "{\"api_base\":\"http://127.0.0.1/api\",\"placement_base\":\"http://127.0.0.1/api\",\"api_key\":\"fixture\"}");
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(
                config.resolve("resource-pack.json"),
                "{\"url\":\"https://example.invalid/p.zip\",\"sha1\":\""
                        + "0".repeat(40)
                        + "\",\"force\":false}");
        CharacterRuntimeFixtureTest.writeConfig(config);
        api = new AstralApi(root, this::respond);
        api.startCharacterRuntime();
        lease = api.openCharacterRuntime(owner, account);
    }

    @After
    public void stop() {
        if (api != null) api.stopCharacterRuntime();
    }

    private AstralApi.Reply respond(HttpRequest r) throws IOException {
        var rt = runtime.handle(r);
        if (rt != null) return rt;
        String path = r.uri().getPath();
        if (path.equals("/api/User/" + owner)) {
            var u = new JsonObject();
            u.addProperty("uuid", owner.toString());
            u.addProperty("isDeleted", false);
            u.addProperty("accountId", (switched ? UUID.randomUUID() : account).toString());
            return ok(u);
        }
        if (path.equals("/api/Account")) {
            var a = new JsonObject();
            a.addProperty("uuid", account.toString());
            a.addProperty("userId", owner.toString());
            a.addProperty("mode", 0);
            a.addProperty("isActive", false);
            a.addProperty("isDeleted", false);
            a.addProperty("slotIndex", 0);
            var arr = new JsonArray();
            arr.add(a);
            return ok(arr);
        }
        if (path.equals("/api/player-state/snapshots/" + operation)) {
            checks++;
            return new AstralApi.Reply(404, "");
        }
        if (!r.method().equals("POST") || !path.equals("/api/player-state/snapshots"))
            throw new AssertionError(path);
        writes.add(r);
        var p = CharacterRuntimeFixtureTest.body(r);
        if (p.has("inventories")) {
            assertEquals(
                    Set.of(
                            "updatedBy",
                            "snapshotId",
                            "accountId",
                            "runtimeAuthority",
                            "inventories"),
                    p.keySet());
            assertEquals(2, p.getAsJsonArray("inventories").size());
            if (writes.size() == 1) throw new IOException("テスト用の応答中断");
            var ack = new JsonObject();
            ack.add("snapshotId", p.get("snapshotId"));
            ack.add("accountId", p.get("accountId"));
            var parents = new JsonArray();
            var entries = new JsonArray();
            for (var raw : p.getAsJsonArray("inventories")) {
                var inv = raw.getAsJsonObject();
                var parent = new JsonObject();
                parent.add("inventoryId", inv.get("inventoryId"));
                parent.addProperty("updatedAt", "next");
                parents.add(parent);
                for (var rawEntry : inv.getAsJsonArray("entries")) {
                    var e = rawEntry.getAsJsonObject();
                    var row = new JsonObject();
                    row.add("inventoryEntryId", e.get("inventoryEntryId"));
                    row.addProperty("updatedAt", "next");
                    row.addProperty("isDeleted", false);
                    entries.add(row);
                }
            }
            ack.add("inventories", parents);
            ack.add("entries", entries);
            return ok(ack);
        }
        assertEquals(
                Set.of(
                        "updatedBy",
                        "snapshotId",
                        "accountId",
                        "accountControls",
                        "runtimeAuthority"),
                p.keySet());
        assertEquals(operation.toString(), p.get("snapshotId").getAsString());
        assertEquals(owner.toString(), p.get("updatedBy").getAsString());
        assertEquals(
                lease.toString(),
                p.getAsJsonObject("runtimeAuthority").get("accountSessionId").getAsString());
        var c = p.getAsJsonObject("accountControls");
        assertEquals(7, c.get("expectedVersion").getAsInt());
        assertEquals(6, c.get("selectedHotbarSlot").getAsInt());
        assertEquals(-180f, c.get("viewYaw").getAsFloat(), 0);
        assertEquals(-45f, c.get("viewPitch").getAsFloat(), 0);
        if (conflict) return new AstralApi.Reply(409, "");
        if (writes.size() == 1) throw new IOException("テスト用の応答中断");
        var ack = new JsonObject();
        ack.addProperty("snapshotId", operation.toString());
        ack.addProperty("accountId", account.toString());
        var v = new JsonObject();
        v.addProperty("version", 8);
        v.addProperty("accountId", account.toString());
        ack.add("accountControls", v);
        return ok(ack);
    }

    private static AstralApi.Reply ok(JsonElement e) {
        return new AstralApi.Reply(200, e.toString());
    }

    @Test
    public void inventoryAckAndInvalidMoveAreDistinguishable() throws Exception {
        var master = JsonParser.parseString("{\"maxStack\":64}").getAsJsonObject();
        var item =
                new InventoryStore.Entry(
                        UUID.randomUUID(),
                        "BAG",
                        1,
                        "health",
                        "consumable",
                        null,
                        null,
                        2,
                        null,
                        "old");
        var view =
                new InventoryStore.View(
                        owner,
                        account,
                        1,
                        1,
                        "test",
                        id -> master,
                        Map.of(
                                "BAG",
                                new InventoryStore.Container(
                                        UUID.randomUUID(), "BAG", null, null, "old", List.of(item)),
                                "HOTBAR",
                                new InventoryStore.Container(
                                        UUID.randomUUID(), "HOTBAR", 10, null, "old", List.of())),
                        Map.of(),
                        Map.of(),
                        36);
        var store = new InventoryStore(api);
        assertThrows(
                InventoryStore.InvalidMove.class,
                () ->
                        store.move(
                                view,
                                new InventoryStore.Slot("BAG", 1),
                                new InventoryStore.Slot("HEAD", 0),
                                lease,
                                operation));
        assertTrue(writes.isEmpty());
        store.move(
                view,
                new InventoryStore.Slot("BAG", 1),
                new InventoryStore.Slot("HOTBAR", 3),
                lease,
                operation);
        assertEquals(2, writes.size());
        assertSame(writes.get(0), writes.get(1));
        assertEquals(1, checks);
    }

    private int save() throws IOException {
        return api.saveControls(owner, account, lease, operation, 7, 6, 540, -45);
    }

    @Test
    public void controlsUseOriginalRequestAndAckVersionWhenReplyIsLost() throws Exception {
        assertEquals(8, save());
        assertEquals(1, checks);
        assertEquals(2, writes.size());
        assertSame(writes.get(0), writes.get(1));
    }

    @Test
    public void staleControlsAreNotOverwritten() throws Exception {
        conflict = true;
        assertThrows(AstralApi.SnapshotConflict.class, this::save);
        assertEquals(1, writes.size());
        assertEquals(0, checks);
    }

    @Test
    public void wrongLeaseAndSwitchedCharacterCannotWrite() throws Exception {
        assertThrows(
                AstralApi.SnapshotConflict.class,
                () -> api.saveControls(owner, account, UUID.randomUUID(), operation, 7, 6, 0, 0));
        switched = true;
        assertThrows(AstralApi.SnapshotConflict.class, this::save);
        assertTrue(writes.isEmpty());
    }
}
