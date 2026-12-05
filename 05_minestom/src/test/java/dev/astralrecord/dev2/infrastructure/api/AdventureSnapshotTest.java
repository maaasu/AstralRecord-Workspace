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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class AdventureSnapshotTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID(), operation = UUID.randomUUID();
    private final CharacterRuntimeFixtureTest.Server runtime = new CharacterRuntimeFixtureTest.Server();
    private int posts, probes;
    private JsonObject request, ack;

    @Test public void recordsAndExperienceCommitOnceAfterLostReply() throws Exception {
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
            var view = InventoryStoreFixtures.movement(player, account);
            memory.initialize(view);
            assertTrue(memory.reserveQuestReward());
            var bag = view.container("BAG");
            var original = bag.rows().getFirst();
            var granted = original.at(new InventoryStore.Slot("BAG", 1), 7, original.id());
            var working = view.withContainers(Map.of("BAG", new InventoryStore.Container(bag.id(), bag.type(),
                    bag.capacity(), bag.metadata(), bag.version(), List.of(granted))));
            var adventure = new JsonObject();
            adventure.addProperty("accountId", account.toString());
            adventure.addProperty("clientRevision", 31);
            var mobs = new JsonArray();
            var mob = new JsonObject();
            mob.addProperty("mobId", "enemy");
            mob.addProperty("mobCategory", "ENEMY");
            mob.addProperty("delta", 1);
            mobs.add(mob);
            adventure.add("mobDefeatDeltas", mobs);
            adventure.add("dungeonClearDeltas", new JsonArray());
            var progress = new JsonObject();
            progress.addProperty("accountId", account.toString());
            progress.addProperty("expectedProgressVersion", 4);
            progress.addProperty("clientRevision", 5);
            progress.addProperty("totalExperience", 123);
            AtomicInteger applied = new AtomicInteger();
            assertThrows(IOException.class, () -> memory.saveAdventureReward(store, null, working, lease,
                    operation, adventure, progress, confirmed -> applied.incrementAndGet()));
            assertTrue(memory.rewardPending(operation));
            assertTrue(memory.blocked());
            assertEquals(0, applied.get());
            assertEquals(adventure, request.get("adventureRecords"));
            assertEquals(progress, request.get("accountProgress"));
            assertTrue(request.has("inventories"));
            assertEquals(2, memory.view().container("BAG").rows().getFirst().quantity());

            memory.saveOne(store, lease, null);
            assertFalse(memory.dirty());
            assertFalse(memory.blocked());
            assertEquals(1, posts);
            assertEquals(2, probes);
            assertEquals(1, applied.get());
            assertEquals(7, memory.view().container("BAG").rows().getFirst().quantity());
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
        var savedAdventure = new JsonObject();
        savedAdventure.add("clientRevision", request.getAsJsonObject("adventureRecords").get("clientRevision"));
        ack.add("adventureRecords", savedAdventure);
        var savedProgress = new JsonObject();
        savedProgress.add("clientRevision", request.getAsJsonObject("accountProgress").get("clientRevision"));
        savedProgress.addProperty("progressVersion", 5);
        ack.add("accountProgress", savedProgress);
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
