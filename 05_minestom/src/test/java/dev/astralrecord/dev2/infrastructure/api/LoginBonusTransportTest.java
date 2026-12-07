package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryMemory;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStoreFixtures;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Set;
import com.google.gson.JsonParser;
import java.util.List;
import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.feature.loginbonus.LoginBonusRewards;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class LoginBonusTransportTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID(), operation = UUID.randomUUID();
    private final CharacterRuntimeFixtureTest.Server runtime = new CharacterRuntimeFixtureTest.Server();
    private int posts, probes;
    private LocalDate date = LocalDate.of(2026, 12, 6);
    private UUID storedOrbEntry;
    private JsonObject request, ack;

    @Test public void rewardAndReceiptCommitOnceAfterLostReply() throws Exception {
        verifyRewardAndReceipt(null);
    }

    @Test public void fridayStorageMergeAndReceiptCommitOnceAfterLostReply() throws Exception {
        date = LocalDate.of(2026, 12, 4);
        storedOrbEntry = UUID.randomUUID();
        var initial = InventoryStoreFixtures.fridayLoginReward(player, account, storedOrbEntry);
        verifyRewardAndReceipt(initial);
    }

    private void verifyRewardAndReceipt(InventoryStore.View initial) throws Exception {
        var root = folder.getRoot().toPath();
        var config = Files.createDirectories(root.resolve("config"));
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000","force":false}
                """);
        CharacterRuntimeFixtureTest.writeConfig(config);
        var api = new AstralApi(root, this::respond);
        api.startCharacterRuntime();
        try {
            UUID lease = api.openCharacterRuntime(player, account);
            var store = new InventoryStore(api);
            var memory = new InventoryMemory();
            var view = initial == null ? InventoryStoreFixtures.movement(player, account) : initial;
            memory.initialize(view);
            assertTrue(memory.reserveQuestReward());
            var working = LoginBonusRewards.prepare(view, date, 1);
            assertNotNull(working);
            assertEquals(1_000, GoldCurrency.balance(working));
            assertEquals(Set.of(date), api.loginBonusClaimDates(account, YearMonth.from(date)));
            AtomicInteger applied = new AtomicInteger();
            assertThrows(IOException.class, () -> memory.saveLoginBonus(store, null, working, lease,
                    operation, date, 31, confirmed -> applied.incrementAndGet(), () -> fail("save rejected")));
            assertTrue(memory.rewardPending(operation));
            assertTrue(memory.blocked());
            assertEquals(0, applied.get());
            assertEquals(LoginBonusSnapshot.section(date, 31), request.get("loginBonusClaims"));
            assertTrue(request.has("inventories"));
            assertEquals(0, GoldCurrency.balance(memory.view()));
            if (storedOrbEntry != null) {
                assertEquals(69, memory.view().container("STORAGE").rows().getFirst().quantity());
                var sent = request.getAsJsonArray("inventories").asList().stream()
                        .flatMap(section -> section.getAsJsonObject().getAsJsonArray("entries").asList().stream())
                        .map(row -> row.getAsJsonObject())
                        .filter(row -> row.get("inventoryEntryId").getAsString().equals(storedOrbEntry.toString()))
                        .findFirst().orElseThrow();
                assertEquals(70, sent.get("quantity").getAsInt());
            }

            memory.saveOne(store, lease, null);
            assertFalse(memory.dirty());
            assertFalse(memory.blocked());
            assertEquals(1, posts);
            assertEquals(2, probes);
            assertEquals(1, applied.get());
            assertEquals(1_000, GoldCurrency.balance(memory.view()));
            if (storedOrbEntry == null) {
                assertEquals(10, memory.view().container("CURRENCY").rows().stream()
                        .filter(row -> row.itemId().equals("99a00008"))
                        .mapToLong(InventoryStore.Entry::quantity).sum());
            } else {
                var stored = memory.view().container("STORAGE").rows().getFirst();
                assertEquals(storedOrbEntry, stored.id());
                assertEquals(70, stored.quantity());
            }
        } finally {
            api.stopCharacterRuntime();
        }
    }

    private AstralApi.Reply respond(HttpRequest req) throws IOException {
        var internal = runtime.handle(req);
        if (internal != null) return internal;
        String path = req.uri().getPath();
        if (path.equals("/api/User/" + player)) return new AstralApi.Reply(200, """
                {"uuid":"%s","accountId":"%s","isDeleted":false}
                """.formatted(player, account));
        if (path.equals("/api/Account")) return new AstralApi.Reply(200, """
                [{"uuid":"%s","userId":"%s","mode":0,"isActive":false,"isDeleted":false,"slotIndex":0}]
                """.formatted(account, player));
        if (path.equals("/api/login-bonus/claims")) {
            assertEquals("GET", req.method());
            assertEquals("account_id=" + account + "&from=2026-12-01&to=2026-12-31", req.uri().getQuery());
            return new AstralApi.Reply(200, "[{\"accountId\":\"" + account + "\",\"claimDate\":\"" + date + "\"}]");
        }
        if (path.equals("/api/player-state/snapshots/" + operation)) {
            if (++probes == 1) throw new IOException("受領照会への応答中断");
            var result = new JsonObject();
            result.add("ack", ack);
            return new AstralApi.Reply(200, result.toString());
        }
        if (!req.method().equals("POST") || !path.equals("/api/player-state/snapshots"))
            throw new AssertionError(path);
        posts++;
        request = CharacterRuntimeFixtureTest.body(req);
        assertEquals(operation.toString(), request.get("snapshotId").getAsString());
        ack = new JsonObject();
        for (String key : List.of("snapshotId", "accountId")) ack.add(key, request.get(key));
        String confirmation = """
                {"clientRevision":31,"claims":[{"claimDate":"%s","claimedAt":"2026-12-06T03:00:00Z",
                "loginBonusClaimId":"12121212-1212-1212-1212-121212121212"}]}
                """.formatted(date);
        ack.add("loginBonusClaims", JsonParser.parseString(confirmation));
        var inventories = new JsonArray();
        var entries = new JsonArray();
        for (var section : request.getAsJsonArray("inventories")) {
            var sent = section.getAsJsonObject();
            var parent = new JsonObject();
            parent.add("inventoryId", sent.get("inventoryId"));
            parent.addProperty("updatedAt", "new");
            inventories.add(parent);
            for (var item : sent.getAsJsonArray("entries")) {
                var saved = new JsonObject();
                saved.add("inventoryEntryId", item.getAsJsonObject().get("inventoryEntryId"));
                saved.addProperty("updatedAt", "new");
                saved.addProperty("isDeleted", false);
                entries.add(saved);
            }
        }
        ack.add("inventories", inventories);
        ack.add("entries", entries);
        throw new IOException("保存応答の中断");
    }
}
