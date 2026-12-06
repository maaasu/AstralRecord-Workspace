package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.*;
import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryMemory;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStoreFixtures;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.*;
import java.util.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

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
    private boolean loseCommittedSettlementReply;
    private JsonObject settlementReceipt;
    private JsonObject waystoneReceipt;

    @Test public void changingClassUsesVersionedAuthorityAndRefusesStaleProgressAndWrongAccount() throws Exception {
        var progress = JsonParser.parseString("""
                {"accountId":"%s","classId":"hunter","level":15,"totalExperience":100,
                 "classLevel":2,"classExperience":55,"clientRevision":8,"expectedProgressVersion":7}
                """.formatted(account)).getAsJsonObject();
        api.saveClassSelection(owner, account, operation, lease, progress);
        assertEquals(1, writes.size());
        conflict = true;
        assertThrows(AstralApi.SnapshotConflict.class,
                () -> api.saveClassSelection(owner, account, UUID.randomUUID(), lease, progress));
        assertEquals(2, writes.size());
        switched = true;
        assertThrows(AstralApi.SnapshotConflict.class,
                () -> api.saveClassSelection(owner, account, UUID.randomUUID(), lease, progress));
        assertEquals(2, writes.size());
    }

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
        if (waystoneReceipt != null && path.equals("/api/player-state/snapshots/"
                + waystoneReceipt.get("snapshotId").getAsString())) {
            if (checks++ == 0) throw new IOException("初回照会の応答も喪失");
            var response = new JsonObject();
            response.add("ack", waystoneReceipt);
            return ok(response);
        }
        if (path.equals("/api/player-state/snapshots/" + operation)) {
            checks++;
            if (settlementReceipt != null) {
                if (checks == 1) return new AstralApi.Reply(403, "");
                var record = new JsonObject();
                record.add("ack", settlementReceipt);
                return ok(record);
            }
            return new AstralApi.Reply(404, "");
        }
        if (!r.method().equals("POST") || !path.equals("/api/player-state/snapshots"))
            throw new AssertionError(path);
        writes.add(r);
        var p = CharacterRuntimeFixtureTest.body(r);
        if (p.has("accountProgress")) {
            assertEquals(Set.of("accountId", "snapshotId", "updatedBy", "runtimeAuthority", "accountProgress"), p.keySet());
            assertEquals(lease.toString(), p.getAsJsonObject("runtimeAuthority").get("accountSessionId").getAsString());
            assertEquals(owner.toString(), p.get("updatedBy").getAsString());
            var row = p.getAsJsonObject("accountProgress");
            assertEquals(account.toString(), row.get("accountId").getAsString());
            assertEquals("hunter", row.get("classId").getAsString());
            assertFalse(row.has("mode"));
            if (conflict) return new AstralApi.Reply(409, "");
            var ack = new JsonObject();
            ack.add("snapshotId", p.get("snapshotId"));
            ack.add("accountId", p.get("accountId"));
            var confirmed = new JsonObject();
            confirmed.add("clientRevision", row.get("clientRevision"));
            confirmed.addProperty("progressVersion", row.get("expectedProgressVersion").getAsInt() + 1);
            ack.add("accountProgress", confirmed);
            return ok(ack);
        }
        if (p.has("waystones")) {
            assertNull(waystoneReceipt);
            waystoneReceipt = waystoneReceipt(p);
            throw new IOException("ウェイストーン解放の確定後に応答を喪失");
        }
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
            if (writes.size() == 1 && !loseCommittedSettlementReply) throw new IOException("テスト用の応答中断");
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
            if (loseCommittedSettlementReply) {
                settlementReceipt = ack;
                throw new IOException("確定後の応答を喪失");
            }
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
        var view = InventoryStoreFixtures.movement(owner, account);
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

    @Test
    public void paidWaystoneUsesACombinedReceiptAndHoldsTheBalanceUntilConfirmed() throws Exception {
        var memory = new InventoryMemory();
        var coin = new InventoryStore.Entry(UUID.randomUUID(), "CURRENCY", null, "99a00001", "currency",
                null, null, 20, null, "old");
        var currency = new InventoryStore.Container(UUID.randomUUID(), "CURRENCY", null, null, "old", List.of(coin));
        var view = InventoryStoreFixtures.movement(owner, account).withContainers(Map.of("CURRENCY", currency));
        memory.initialize(view, false);
        assertTrue(memory.reserveWaystoneUnlock());
        var paid = GoldCurrency.change(view, -5, operation);
        var store = new InventoryStore(api);

        assertThrows(IOException.class, () -> memory.saveWaystoneUnlock(store, lease, null, view, paid, "ws-existing"));
        memory.releaseWaystoneUnlock();
        assertTrue(memory.blocked());
        assertTrue(memory.waystoneUnlockPending());
        assertEquals(20, GoldCurrency.balance(memory.view()));
        assertEquals(1, writes.size());
        memory.saveOne(store, lease, null);
        assertFalse(memory.blocked());
        assertFalse(memory.waystoneUnlockPending());
        assertEquals(15, GoldCurrency.balance(memory.view()));
        assertEquals(1, memory.recoveryRevision());
        assertEquals(1, writes.size());
        assertEquals(2, checks);
    }

    private static JsonObject waystoneReceipt(JsonObject request) {
        assertEquals(Set.of("updatedBy", "snapshotId", "accountId", "runtimeAuthority", "inventories", "waystones"),
                request.keySet());
        var submitted = request.getAsJsonArray("inventories");
        assertEquals(1, submitted.size());
        var inventory = submitted.get(0).getAsJsonObject();
        assertEquals(15, inventory.getAsJsonArray("entries").get(0).getAsJsonObject().get("quantity").getAsInt());
        var section = request.getAsJsonObject("waystones");
        assertEquals("ws-existing", section.getAsJsonArray("unlockedWaystoneIds").get(0).getAsString());

        var parentAck = new JsonObject();
        parentAck.add("inventoryId", inventory.get("inventoryId"));
        parentAck.addProperty("updatedAt", "next");
        var entryAck = new JsonObject();
        entryAck.add("inventoryEntryId",
                inventory.getAsJsonArray("entries").get(0).getAsJsonObject().get("inventoryEntryId"));
        entryAck.addProperty("updatedAt", "next");
        entryAck.addProperty("isDeleted", false);
        var parents = new JsonArray();
        parents.add(parentAck);
        var entries = new JsonArray();
        entries.add(entryAck);
        var ack = new JsonObject();
        ack.add("snapshotId", request.get("snapshotId"));
        ack.add("accountId", request.get("accountId"));
        ack.add("waystones", section);
        ack.add("inventories", parents);
        ack.add("entries", entries);
        return ack;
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
    public void paidSnapshotRemainsPendingWhenItsReceiptReadIsTemporarilyDenied() throws Exception {
        loseCommittedSettlementReply = true;
        var view = InventoryStoreFixtures.movement(owner, account);
        var destination = new InventoryStore.Slot("HOTBAR", 3);
        var working = InventoryStore.moveLocal(view, new InventoryStore.Slot("BAG", 1), destination, operation);
        var prepared = new InventoryStore(api).prepareSettlement(view, working, operation);

        assertThrows(AstralApi.CommerceUncertain.class, () -> prepared.commit(lease, false));
        assertThrows(AstralApi.CommerceUncertain.class, () -> prepared.commit(lease, true));
        var confirmed = prepared.commit(lease, true);

        assertEquals(1, writes.size());
        assertEquals(2, checks);
        assertEquals("next", confirmed.entryAt(destination).updatedAt());
    }

    @Test
    public void pendingPaymentWaitsForTheLeaseWhenItsReceiptIsNotYetAvailable() throws Exception {
        var view = InventoryStoreFixtures.movement(owner, account);
        var destination = new InventoryStore.Slot("HOTBAR", 3);
        var working = InventoryStore.moveLocal(view, new InventoryStore.Slot("BAG", 1), destination, operation);
        var prepared = new InventoryStore(api).prepareSettlement(view, working, operation);

        assertThrows(AstralApi.CommerceUncertain.class, () -> prepared.commit(lease, false));
        assertThrows(AstralApi.CommerceUncertain.class, () -> prepared.commit(UUID.randomUUID(), true));
        assertEquals(1, writes.size());
        assertEquals("next", prepared.commit(lease, true).entryAt(destination).updatedAt());
        assertEquals(2, writes.size());
        assertEquals(CharacterRuntimeFixtureTest.body(writes.getFirst()), CharacterRuntimeFixtureTest.body(writes.getLast()));
    }

    @Test
    public void wrongLeaseAndSwitchedCharacterCannotWrite() throws Exception {
        assertThrows(
                AstralApi.SnapshotConflict.class,
                () -> api.saveControls(owner, account, UUID.randomUUID(), operation, 7, 6, 0, 0));
        switched = true;
        assertTrue(assertThrows(AstralApi.SnapshotConflict.class, this::save).selectionChanged());
        assertTrue(writes.isEmpty());
    }
}
