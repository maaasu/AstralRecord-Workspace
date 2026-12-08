package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryMemory;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.skill.SkillLoadout;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class SkillSnapshotTransportTest {
    private static final String SNAPSHOTS = "/api/player-state/snapshots";
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID(), learnedId = UUID.randomUUID();
    private final UUID bagId = UUID.randomUUID(), materialId = UUID.randomUUID();
    private final UUID attachOrb = UUID.randomUUID(), detachOrb = UUID.randomUUID(), sigilItem = UUID.randomUUID();
    private final UUID rewardId = UUID.randomUUID();
    private final CharacterRuntimeFixtureTest.Server runtime = new CharacterRuntimeFixtureTest.Server();
    private final CharacterState character = new CharacterState(player, account, "fixture", 1, 0, 1, 0,
            "test", "test", 1, 0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(), List.of(), List.of(),
            new CharacterHealth(30, Map.of()));
    private AstralApi api;
    private UUID lease;
    private JsonObject post, receipt;
    private final Set<String> consumedRows = new HashSet<>();
    private boolean dropReceipt;
    private boolean invalidInventoryAck, staleInventory, rewardAddedRemotely;
    private boolean lostBeforeReceipt, denySkillSave;
    private boolean dropAcknowledgement, invalidAcknowledgement, conflict;
    private int posts, probes;
    private int learnedReads, presetReads, learnedFailures, presetFailures;
    private int skillFailureStatus = 503;

    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Before public void open() throws IOException {
        var root = directory.getRoot().toPath();
        var config = Files.createDirectories(root.resolve("config"));
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        CharacterRuntimeFixtureTest.writeConfig(config);
        api = new AstralApi(root, this::respond);
        api.startCharacterRuntime();
        lease = api.openCharacterRuntime(character);
    }

    @After public void stop() {
        if (api != null) api.stopCharacterRuntime();
    }

    @Test public void readsSkillRelatedSettingsThroughDedicatedRoutes() throws IOException {
        assertEquals("ACTION_RING_HOLD_SELECT",
                api.playerSkillSettings(player).get(0).getAsJsonObject().get("settingKey").getAsString());
        assertEquals("fixture", api.resourcePackManifest().getAsJsonObject("java").get("actionRingPanel").getAsString());
        assertThrows(IOException.class, () -> api.readMaster("player-setting?user_id=" + player));
        assertThrows(IOException.class, () -> api.readMaster("resource-packs/manifest"));
    }

    @Test public void transientSkillReadErrorsRetryEachAffectedReadOnlyEndpoint() throws IOException {
        learnedFailures = 1;
        presetFailures = 1;
        var loaded = api.loadSkillLoadout(character);
        assertEquals(2, loaded.selectedPresetIndex());
        assertEquals(learnedId, loaded.skills().getFirst().learnedId());
        assertEquals(2, learnedReads);
        assertEquals(2, presetReads);
        assertEquals(0, posts);
    }

    @Test public void persistentOrForbiddenSkillReadsAreNotRetriedIndefinitely() throws IOException {
        learnedFailures = 5;
        assertThrows(IOException.class, () -> api.loadSkillLoadout(character));
        assertEquals(2, learnedReads);
        assertEquals(0, presetReads);
        learnedReads = 0;
        skillFailureStatus = 403;
        assertEquals(403, assertThrows(AstralApi.RequestRejected.class,
                () -> api.loadSkillLoadout(character)).status());
        assertEquals(1, learnedReads);
        assertEquals(0, posts);
    }

    @Test public void retainsPresetIdentityAndRecoversLostAcknowledgement() throws IOException {
        var initial = api.loadSkillLoadout(character);
        assertEquals(2, initial.selectedPresetIndex());
        assertEquals(learnedId, initial.skills().getFirst().learnedId());
        assertEquals(7, initial.skills().getFirst().version());
        assertEquals("fixture-sigil", initial.skills().getFirst().sigils().getFirst().id());
        assertEquals(SkillLoadout.NORMAL_ATTACK, initial.presets().getFirst().leftClick());
        assertNull(initial.selectedPreset().leftClick());
        assertThrows(IllegalArgumentException.class, () -> initial.select(4));
        assertThrows(IllegalArgumentException.class, () -> initial.bind(2, SkillLoadout.Slot.ACTIVE, 9, learnedId.toString()));

        var proposed = initial.bind(2, SkillLoadout.Slot.ACTIVE, 8, learnedId.toString());
        UUID operation = UUID.randomUUID();
        dropAcknowledgement = true;
        var saved = api.saveSkillLoadout(character, lease, operation, proposed);
        assertEquals(1, posts);
        assertEquals(1, probes);
        assertEquals(5, saved.selectedPreset().version());
        assertEquals(learnedId.toString(), saved.selectedPreset().active().get(8));

        var section = post.getAsJsonObject("skillBindPresets");
        assertEquals(operation.toString(), post.get("snapshotId").getAsString());
        assertEquals(Set.of("snapshotId", "accountId", "updatedBy", "runtimeAuthority", "skillBindPresets"), post.keySet());
        assertEquals(9, section.getAsJsonArray("presets").size());
        var selected = section.getAsJsonArray("presets").get(1).getAsJsonObject();
        assertEquals(4, selected.get("expectedVersion").getAsInt());
        assertEquals(12, selected.getAsJsonArray("activeSkillSlots").size());
        assertTrue(selected.get("leftClickSkillId").isJsonNull());

        invalidAcknowledgement = true;
        dropAcknowledgement = false;
        assertThrows(IOException.class, () -> api.saveSkillLoadout(character, lease, UUID.randomUUID(), saved.select(1)));
    }

    @Test public void combinesLocalMovesAndSkillMaterialsInOneRetriableSnapshot() throws IOException {
        var masters = masters();
        var store = new InventoryStore(api);
        var memory = loaded(store, masters);
        var initial = api.loadSkillLoadout(character);
        var starting = memory.view();
        var shown = withUnrelatedDraft(starting);
        memory.replace(starting, shown);
        assertThrows(InventoryStore.InvalidMove.class,
                () -> api.prepareLearnSkill(character, UUID.randomUUID(), initial, shown, masters, "known"));
        assertThrows(InventoryStore.InvalidMove.class,
                () -> api.prepareLearnSkill(character, UUID.randomUUID(), initial, shown, masters, "expensive"));
        assertEquals(0, posts);

        UUID operation = UUID.randomUUID();
        dropAcknowledgement = true;
        dropReceipt = true;
        var pending = memory.stageSkill(shown, api.prepareLearnSkill(character, operation, initial, shown, masters, "spark"), operation);
        assertThrows(IOException.class, () -> memory.saveOne(store, lease, masters));
        assertTrue(memory.blocked());
        assertSame(shown, memory.view());
        assertEquals(4, memory.view().row(materialId).quantity());
        assertFalse(pending.isDone());
        assertThrows(IOException.class, () -> memory.replace(shown, starting));

        dropReceipt = false;
        memory.saveOne(store, lease, masters);
        var saved = pending.join();
        assertEquals(1, posts);
        assertEquals(2, probes);
        assertFalse(memory.dirty());
        assertFalse(memory.blocked());
        assertEquals(1, memory.view().row(materialId).quantity());
        assertEquals("{\"localDraft\":true}", memory.view().row(attachOrb).metadata());
        var skill = saved.skills().stream().filter(row -> row.id().equals("spark")).findFirst().orElseThrow();
        assertEquals(1, skill.level());
        assertEquals(1, skill.version());
        assertEquals(8, saved.learned(learnedId.toString()).version());
        assertEquals(1, saved.learned(learnedId.toString()).sigils().size());

        assertEquals(operation.toString(), post.get("snapshotId").getAsString());
        var contents = post.getAsJsonArray("inventories").get(0).getAsJsonObject().getAsJsonArray("entries");
        assertTrue(contents.asList().stream().anyMatch(row -> materialId.toString().equals(
                row.getAsJsonObject().get("inventoryEntryId").getAsString())
                && row.getAsJsonObject().get("quantity").getAsLong() == 1));
        assertEquals(skill.learnedId().toString(), post.getAsJsonObject("learnedSkills").getAsJsonArray("skills").get(1)
                .getAsJsonObject().get("learnedSkillId").getAsString());
    }

    @Test public void requiresBothAcknowledgementSectionsAndTheCurrentLease() throws IOException {
        var masters = masters();
        var store = new InventoryStore(api);
        var memory = loaded(store, masters);
        var before = memory.view();
        UUID operation = UUID.randomUUID();
        var initial = api.loadSkillLoadout(character);
        var applied = memory.stageSkill(before,
                api.prepareLearnSkill(character, operation, initial, before, masters, "spark"), operation);
        assertThrows(IOException.class, () -> memory.saveOne(store, UUID.randomUUID(), masters));
        assertEquals(0, posts);

        invalidInventoryAck = true;
        assertThrows(IOException.class, () -> memory.saveOne(store, lease, masters));
        assertEquals(1, posts);
        assertFalse(applied.isDone());
        assertSame(before, memory.view());

        invalidInventoryAck = false;
        receipt = acknowledge(post);
        memory.saveOne(store, lease, masters);
        assertEquals(1, posts);
        assertEquals(1, memory.view().row(materialId).quantity());
        assertTrue(applied.join().skills().stream().anyMatch(skill -> skill.id().equals("spark")));
    }

    @Test public void keepsTheSameSkillBatchPendingAfterUncertainReceiptAndPermissionLoss() throws IOException {
        var masters = masters();
        var store = new InventoryStore(api);
        var memory = loaded(store, masters);
        var before = memory.view();
        UUID operation = UUID.randomUUID();
        var initial = api.loadSkillLoadout(character);
        var applied = memory.stageSkill(before,
                api.prepareLearnSkill(character, operation, initial, before, masters, "spark"), operation);

        lostBeforeReceipt = true;
        assertThrows(IOException.class, () -> memory.saveOne(store, lease, masters));
        assertTrue(memory.skillPending());
        lostBeforeReceipt = false;
        denySkillSave = true;
        assertThrows(IOException.class, () -> memory.saveOne(store, lease, masters));
        assertEquals(operation.toString(), post.get("snapshotId").getAsString());
        assertFalse(applied.isDone());
        assertTrue(memory.blocked());
        assertSame(before, memory.view());

        denySkillSave = false;
        memory.saveOne(store, lease, masters);
        assertEquals(operation.toString(), post.get("snapshotId").getAsString());
        assertTrue(applied.join().skills().stream().anyMatch(skill -> skill.id().equals("spark")));
        assertFalse(memory.blocked());
        assertEquals(1, memory.view().row(materialId).quantity());
    }

    @Test public void attachesAndReturnsSigilsWithTheExactInventoryRows() throws IOException {
        var masters = masters();
        var store = new InventoryStore(api);
        var memory = loaded(store, masters);
        var initial = api.loadSkillLoadout(character);
        UUID attach = UUID.randomUUID();
        assertThrows(InventoryStore.InvalidMove.class, () -> api.prepareAttachSkillSigil(character, attach, initial,
                memory.view(), masters, learnedId, detachOrb, sigilItem));
        var added = commit(store, memory, masters, attach, api.prepareAttachSkillSigil(character, attach, initial,
                memory.view(), masters, learnedId, attachOrb, sigilItem));
        var attachment = added.learned(learnedId.toString()).sigils().get(1);
        assertEquals("new-sigil", attachment.id());
        assertEquals(1, attachment.slotIndex());
        assertNull(memory.view().row(attachOrb));
        assertNull(memory.view().row(sigilItem));

        UUID detach = UUID.randomUUID();
        var removed = commit(store, memory, masters, detach, api.prepareDetachSkillSigil(character, detach, added,
                memory.view(), masters, learnedId, detachOrb, attachment.learnedSigilId()));
        assertEquals(1, removed.learned(learnedId.toString()).sigils().size());
        assertNull(memory.view().row(detachOrb));
        var returned = memory.view().entries().stream().filter(row -> "new-sigil".equals(row.itemId())).findFirst().orElseThrow();
        assertEquals("sigil", returned.category());
        assertEquals(1, returned.quantity());
        assertNotEquals(sigilItem, returned.id());
    }

    @Test public void rejectedSkillPreservesUnrelatedDraftAndForgettingKeepsTheDisabledBinding() throws IOException {
        var masters = masters();
        var initial = api.loadSkillLoadout(character);
        var store = new InventoryStore(api);
        var memory = loaded(store, masters);
        var shown = withUnrelatedDraft(memory.view());
        memory.replace(memory.view(), shown);
        conflict = true;
        var refused = memory.stageSkill(shown,
                api.prepareLevelUpSkill(character, initial, shown, masters, learnedId), UUID.randomUUID());
        assertThrows(AstralApi.SnapshotConflict.class, () -> memory.saveOne(store, lease, masters));
        assertTrue(refused.isCompletedExceptionally());
        assertSame(shown, memory.view());
        assertTrue(memory.dirty());
        assertFalse(memory.blocked());
        assertEquals(7, api.loadSkillLoadout(character).learned(learnedId.toString()).version());
        assertNull(receipt);

        conflict = false;
        var forgotten = commit(store, memory, masters, UUID.randomUUID(),
                api.prepareForgetSkill(character, initial, shown, learnedId));
        var deletion = post.getAsJsonObject("learnedSkills").getAsJsonArray("deletedSkills").get(0).getAsJsonObject();
        assertEquals(7, deletion.get("expectedVersion").getAsInt());
        assertEquals("{\"localDraft\":true}", memory.view().row(attachOrb).metadata());
        assertEquals(learnedId.toString(), forgotten.selectedPreset().active().getFirst());
        assertNull(forgotten.learned(forgotten.selectedPreset().active().getFirst()));
    }

    @Test public void skillBatchesShareInventoryWithQuestRewardsAndWaystoneUnlocks() throws IOException {
        var masters = masters();
        var store = new InventoryStore(api);
        var memory = loaded(store, masters);
        var shown = withUnrelatedDraft(memory.view());
        memory.replace(memory.view(), shown);
        var initial = api.loadSkillLoadout(character);
        UUID operation = UUID.randomUUID();
        var learn = api.prepareLearnSkill(character, operation, initial, shown, masters, "spark");

        assertTrue(memory.reserveQuestReward());
        assertThrows(IOException.class, () -> memory.stageSkill(shown, learn, operation));
        memory.releaseQuestReward();
        assertTrue(memory.reserveWaystoneUnlock());
        assertThrows(IOException.class, () -> memory.stageSkill(shown, learn, operation));
        memory.releaseWaystoneUnlock();
        var learned = memory.stageSkill(shown, learn, operation);
        assertFalse(memory.reserveQuestReward());
        assertFalse(memory.reserveWaystoneUnlock());
        memory.saveOne(store, lease, masters);
        assertTrue(learned.isDone());
        assertTrue(memory.reserveWaystoneUnlock());
        memory.releaseWaystoneUnlock();

        assertTrue(memory.reserveQuestReward());
        var baseline = memory.questRewardBaseline();
        assertEquals(1, baseline.row(materialId).quantity());
        assertEquals("{\"localDraft\":true}", baseline.row(attachOrb).metadata());
        assertEquals("2026-12-01T00:01:00Z", baseline.row(materialId).updatedAt());
        var bag = baseline.container("BAG");
        var rows = new java.util.ArrayList<>(bag.rows());
        rows.add(new InventoryStore.Entry(rewardId, "BAG", rows.size() + 1, "reward", "material",
                null, null, 2, null, null));
        var working = baseline.withContainers(Map.of("BAG", new InventoryStore.Container(
                bag.id(), bag.type(), bag.capacity(), bag.metadata(), bag.version(), rows, bag.enabled())));
        var quest = new JsonObject();
        quest.addProperty("accountId", account.toString());
        quest.addProperty("clientRevision", 1);
        quest.addProperty("expectedVersion", 4);
        for (var key : List.of("activeQuests", "completions", "cooldowns")) quest.add(key, new JsonArray());

        var reward = new java.util.concurrent.atomic.AtomicReference<InventoryStore.View>();
        memory.saveQuestReward(store, masters, working, lease, UUID.randomUUID(), quest, null, reward::set);
        assertSame(reward.get(), memory.view());
        assertEquals(2, reward.get().row(rewardId).quantity());
        assertEquals(1, reward.get().row(materialId).quantity());
        assertEquals("{\"localDraft\":true}", reward.get().row(attachOrb).metadata());
        assertFalse(memory.dirty());
        assertEquals(2, posts);
        assertFalse(post.has("learnedSkills"));
    }

    @Test public void staleSkillInventoryRebasesTheUnrelatedDraftAndPreservesTheLatestReward() throws IOException {
        var masters = masters();
        var store = new InventoryStore(api);
        var memory = loaded(store, masters);
        var shown = withUnrelatedDraft(memory.view());
        memory.replace(memory.view(), shown);
        var initial = api.loadSkillLoadout(character);
        UUID operation = UUID.randomUUID();
        var refused = memory.stageSkill(shown,
                api.prepareLearnSkill(character, operation, initial, shown, masters, "spark"), operation);
        staleInventory = true;
        assertTrue(assertThrows(AstralApi.SnapshotConflict.class,
                () -> memory.saveOne(store, lease, masters)).staleInventoryVersion());
        assertTrue(refused.isCompletedExceptionally());
        assertSame(shown, memory.view());
        assertTrue(memory.dirty());
        assertTrue(memory.blocked());

        staleInventory = false;
        rewardAddedRemotely = true;
        memory.saveOne(store, lease, masters);
        assertFalse(memory.dirty());
        assertFalse(memory.blocked());
        assertEquals(2, memory.view().row(rewardId).quantity());
        assertEquals(4, memory.view().row(materialId).quantity());
        assertEquals("{\"localDraft\":true}", memory.view().row(attachOrb).metadata());
        assertFalse(post.has("learnedSkills"));
    }

    private InventoryMemory loaded(InventoryStore store, MasterData.Snapshot masters) throws IOException {
        var memory = new InventoryMemory();
        memory.initialize(store.load(player, account, masters));
        return memory;
    }

    private SkillLoadout commit(InventoryStore store, InventoryMemory memory, MasterData.Snapshot masters,
            UUID operation, AstralApi.SkillWrite write) throws IOException {
        var applied = memory.stageSkill(memory.view(), write, operation);
        memory.saveOne(store, lease, masters);
        return applied.join();
    }

    private InventoryStore.View withUnrelatedDraft(InventoryStore.View view) throws IOException {
        var bag = view.container("BAG");
        var rows = bag.rows().stream().map(row -> row.id().equals(attachOrb)
                ? new InventoryStore.Entry(row.id(), row.container(), row.slot(), row.itemId(), row.category(),
                        row.instanceId(), row.instanceType(), row.quantity(), "{\"localDraft\":true}",
                        row.updatedAt(), row.createdAt()) : row).toList();
        return view.withContainers(Map.of("BAG", new InventoryStore.Container(
                bag.id(), bag.type(), bag.capacity(), bag.metadata(), bag.version(), rows, bag.enabled())));
    }

    private AstralApi.Reply respond(HttpRequest request) throws IOException {
        var reply = runtime.handle(request);
        if (reply != null) return reply;
        String path = request.uri().getPath();
        if (path.equals("/api/player-setting")) {
            assertEquals("user_id=" + player, request.uri().getQuery());
            return ok("[{\"settingKey\":\"ACTION_RING_HOLD_SELECT\"}]");
        }
        if (path.equals("/api/resource-packs/manifest")) return ok("{\"java\":{\"actionRingPanel\":\"fixture\"}}");
        if (path.equals("/api/User/" + player)) return ok("""
                {"uuid":"%s","accountId":"%s","isDeleted":false}
                """.formatted(player, account));
        if (path.equals("/api/Account")) return ok("""
                [{"uuid":"%s","userId":"%s","isDeleted":false,"isActive":true,"slotIndex":0,
                  "mode":0,"level":1,"classLevel":1,"classId":"test"}]
                """.formatted(account, player));
        if (path.equals("/api/account-skills/" + account)) {
            learnedReads++;
            if (learnedFailures > 0) {
                learnedFailures--;
                return new AstralApi.Reply(skillFailureStatus, "{}");
            }
            return ok("""
                [{"accountId":"%s","learnedSkillId":"%s","skillId":"known","level":2,"version":7,
                  "sigils":[{"learnedSkillSigilId":"%s","sigilId":"fixture-sigil","equipGroupId":"fixture","slotIndex":0}]}]
                """.formatted(account, learnedId, learnedId));
        }
        if (path.equals("/api/skill-bind-presets")) {
            presetReads++;
            if (presetFailures > 0) {
                presetFailures--;
                return new AstralApi.Reply(skillFailureStatus, "{}");
            }
            var rows = new JsonArray();
            for (int index = 9; index >= 1; index--) {
                var row = new JsonObject();
                row.addProperty("accountId", account.toString());
                row.addProperty("presetIndex", index);
                row.addProperty("version", index == 2 ? 4 : 0);
                row.addProperty("isUnlocked", index <= 3);
                row.addProperty("isSelected", index == 2);
                if (index == 2) {
                    row.add("leftClickSkillId", JsonNull.INSTANCE);
                    var active = new JsonArray();
                    active.add(learnedId.toString());
                    row.add("activeSkillSlots", active);
                }
                rows.add(row);
            }
            return ok(rows.toString());
        }
        if (path.equals("/api/Inventory")) return ok("""
                [{"inventoryId":"%s","accountId":"%s","inventoryType":"BAG","inventoryProfile":"GAME",
                  "isDeleted":false,"isEnabled":true,"updatedAt":"2026-12-01T00:00:00Z"}]
                """.formatted(bagId, account));
        if (path.equals("/api/Inventory/" + bagId + "/entries")) {
            var rows = new JsonArray();
            inventoryRow(rows, materialId, "ore", "material", 4);
            inventoryRow(rows, attachOrb, "attach-orb", "orb", 1);
            inventoryRow(rows, detachOrb, "detach-orb", "orb", 1);
            inventoryRow(rows, sigilItem, "new-sigil", "sigil", 1);
            if (rewardAddedRemotely) inventoryRow(rows, rewardId, "reward", "material", 2);
            return ok(rows.toString());
        }
        if (path.equals("/api/equipment/loadouts")) return ok("[]");
        if (path.equals(SNAPSHOTS) && request.method().equals("POST")) {
            posts++;
            post = CharacterRuntimeFixtureTest.body(request);
            if (lostBeforeReceipt) throw new IOException("テスト用の保存要求中断");
            if (denySkillSave) return new AstralApi.Reply(403, "{}");
            if (staleInventory) return new AstralApi.Reply(409, "Inventory entry baseline snapshot is stale.");
            if (conflict) return new AstralApi.Reply(409, "{}");
            receipt = acknowledge(post);
            if (dropAcknowledgement) throw new IOException("テスト用の保存応答中断");
            return ok(receipt.toString());
        }
        assertTrue(path.startsWith(SNAPSHOTS + "/"));
        assertEquals("accountId=" + account, request.uri().getQuery());
        if (receipt == null || !path.equals(SNAPSHOTS + "/" + receipt.get("snapshotId").getAsString()))
            return new AstralApi.Reply(404, "");
        probes++;
        if (dropReceipt) throw new IOException("テスト用の保存台帳照会中断");
        var result = new JsonObject();
        result.add("ack", receipt);
        return ok(result.toString());
    }

    private JsonObject acknowledge(JsonObject request) {
        assertEquals(account.toString(), request.get("accountId").getAsString());
        assertEquals("Dev2", request.getAsJsonObject("runtimeAuthority").get("serverId").getAsString());
        var ack = new JsonObject();
        ack.add("snapshotId", request.get("snapshotId"));
        ack.add("accountId", request.get("accountId"));
        if (request.has("skillBindPresets") || request.has("learnedSkills")) acknowledgeSkills(request, ack);
        if (request.has("questState")) {
            var state = request.getAsJsonObject("questState");
            var saved = new JsonObject();
            saved.add("clientRevision", state.get("clientRevision"));
            saved.addProperty("version", state.get("expectedVersion").getAsInt() + 1);
            ack.add("questState", saved);
        }
        if (request.has("inventories")) {
            var inventories = new JsonArray();
            var affected = new java.util.LinkedHashMap<String, Boolean>();
            for (var value : request.getAsJsonArray("inventories")) {
                var inventory = value.getAsJsonObject();
                var parent = new JsonObject();
                parent.add("inventoryId", inventory.get("inventoryId"));
                parent.addProperty("updatedAt", "2026-12-01T00:01:00Z");
                inventories.add(parent);
                for (var before : inventory.getAsJsonArray("expectedEntries"))
                    affected.putIfAbsent(before.getAsJsonObject().get("inventoryEntryId").getAsString(), true);
                for (var kept : inventory.getAsJsonArray("entries"))
                    affected.put(kept.getAsJsonObject().get("inventoryEntryId").getAsString(), false);
            }
            var entries = new JsonArray();
            affected.forEach((id, deleted) -> {
                if (deleted) consumedRows.add(id);
                entries.add(inventoryAck(id, deleted));
            });
            if (invalidInventoryAck) entries.remove(0);
            ack.add("inventories", inventories);
            ack.add("entries", entries);
        }
        return ack;
    }

    private void acknowledgeSkills(JsonObject request, JsonObject ack) {
        boolean bindings = request.has("skillBindPresets");
        String sectionKey = bindings ? "skillBindPresets" : "learnedSkills";
        var section = request.getAsJsonObject(sectionKey);
        var result = new JsonObject();
        result.add("clientRevision", section.get("clientRevision"));
        var rows = new JsonArray();
        String identity = bindings ? "presetIndex" : "learnedSkillId";
        for (var value : section.getAsJsonArray(bindings ? "presets" : "skills")) {
            var row = new JsonObject();
            row.add(identity, value.getAsJsonObject().get(identity));
            row.add("version", value.getAsJsonObject().get("targetVersion"));
            row.addProperty("isDeleted", false);
            rows.add(row);
        }
        if (invalidAcknowledgement) rows.remove(0);
        result.add("entries", rows);
        var deletedSkills = new JsonArray();
        if (!bindings) for (var deleted : section.getAsJsonArray("deletedSkills")) {
            deletedSkills.add(deleted.getAsJsonObject().get("learnedSkillId"));
        }
        result.add("deletedIds", deletedSkills);
        ack.add(sectionKey, result);
    }

    private void inventoryRow(JsonArray rows, UUID entryId, String itemId, String category, int quantity) {
        if (consumedRows.contains(entryId.toString())) return;
        rows.add(JsonParser.parseString("""
                {"inventoryId":"%s","inventoryEntryId":"%s","slotIndex":null,"itemId":"%s",
                  "itemCategory":"%s","quantity":%d,"updatedAt":"2026-12-01T00:00:00Z","isDeleted":false}
                """.formatted(bagId, entryId, itemId, category, quantity)));
    }

    private static JsonObject inventoryAck(String id, boolean deleted) {
        var row = new JsonObject();
        row.addProperty("inventoryEntryId", id);
        row.addProperty("updatedAt", "2026-12-01T00:01:00Z");
        row.addProperty("isDeleted", deleted);
        return row;
    }

    private MasterData.Snapshot masters() throws IOException {
        UUID seed = UUID.randomUUID();
        return new MasterData(path -> JsonParser.parseString(switch (path) {
            case "master-data/health" -> """
                    {"lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-01","lastSeedRunId":"%s"}
                    """.formatted(seed);
            case "master-data/runtime-filebase" -> "{\"schemaVersion\":1,\"files\":[]}";
            case String value when value.startsWith("Skill/details") -> """
                    {"generation":"fixture","total":3,"items":[
                      {"master":{"schemaVersion":1,"id":"spark","learnRequiredItems":[{"itemId":"ore","amount":3}]}},
                      {"master":{"schemaVersion":1,"id":"expensive","learnRequiredItems":[{"itemId":"ore","amount":5}]}},
                      {"master":{"schemaVersion":1,"id":"known","maxLevel":3,"sigilSlotsByLevel":[{"level":2,"slots":2}],
                        "levelUpRequiredItems":[{"itemId":"ore","amount":1}],
                        "allowedSigilIds":["new-sigil","fixture-sigil"]}}]}
                    """;
            case String value when value.startsWith("Item/details") -> """
                    {"generation":"fixture","total":3,"items":[
                      {"master":{"schemaVersion":1,"id":"attach-orb","category":"orb","orb":{"effect":{"type":"SIGIL_ATTACH"}}}},
                      {"master":{"schemaVersion":1,"id":"detach-orb","category":"orb","orb":{"effect":{"type":"SIGIL_DETACH"}}}},
                      {"master":{"schemaVersion":1,"id":"new-sigil","category":"sigil","maxStack":64,"sigil":{"equipGroupId":"new-group"}}}]}
                    """;
            default -> "{\"generation\":\"fixture\",\"total\":0,\"items\":[]}";
        })).refresh();
    }

    private static AstralApi.Reply ok(String response) {
        return new AstralApi.Reply(200, response);
    }
}
