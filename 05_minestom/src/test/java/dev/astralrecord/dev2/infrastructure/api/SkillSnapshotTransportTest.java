package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.dev2.feature.character.CharacterState;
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
    private final CharacterRuntimeFixtureTest.Server runtime = new CharacterRuntimeFixtureTest.Server();
    private final CharacterState character = new CharacterState(player, account, "fixture", 1, 0, 1, 0,
            "test", "test", 1, 0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(), List.of(), List.of(),
            new CharacterHealth(30, Map.of()));
    private AstralApi api;
    private UUID lease;
    private JsonObject post, receipt;
    private final Set<String> consumedRows = new HashSet<>();
    private boolean dropAcknowledgement, invalidAcknowledgement, conflict;
    private int posts, probes;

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

    @Test public void combinesOwnedMaterialsAndNewSkillInOneRetriableSnapshot() throws IOException {
        var masters = masters();
        var view = new InventoryStore(api).load(player, account, masters);
        var initial = api.loadSkillLoadout(character);
        assertThrows(InventoryStore.InvalidMove.class, () -> api.learnSkill(character, lease, UUID.randomUUID(),
                initial, view, masters, "known"));
        assertThrows(InventoryStore.InvalidMove.class, () -> api.learnSkill(character, lease, UUID.randomUUID(),
                initial, view, masters, "expensive"));
        assertEquals(0, posts);
        UUID operation = UUID.randomUUID();
        dropAcknowledgement = true;
        var saved = api.learnSkill(character, lease, operation, initial, view, masters, "spark");
        assertEquals(1, posts);
        assertEquals(1, probes);
        var skill = saved.skills().stream().filter(row -> row.id().equals("spark")).findFirst().orElseThrow();
        assertEquals(1, skill.level());
        assertEquals(1, skill.version());
        assertEquals(8, saved.learned(learnedId.toString()).version());
        assertEquals(1, saved.learned(learnedId.toString()).sigils().size());

        var inventory = post.getAsJsonArray("inventories").get(0).getAsJsonObject();
        assertEquals("DELTA", inventory.get("entryMode").getAsString());
        assertEquals(materialId.toString(), inventory.getAsJsonArray("expectedEntries").get(0)
                .getAsJsonObject().get("inventoryEntryId").getAsString());
        assertTrue(inventory.getAsJsonArray("deletedEntryIds").isEmpty());
        assertEquals(1, inventory.getAsJsonArray("entries").get(0).getAsJsonObject().get("quantity").getAsLong());
        assertEquals(skill.learnedId().toString(), post.getAsJsonObject("learnedSkills").getAsJsonArray("skills").get(1)
                .getAsJsonObject().get("learnedSkillId").getAsString());
    }

    @Test public void attachesAndReturnsSigilsWithTheExactInventoryRows() throws IOException {
        var masters = masters();
        var view = new InventoryStore(api).load(player, account, masters);
        var initial = api.loadSkillLoadout(character);
        assertThrows(InventoryStore.InvalidMove.class, () -> api.attachSkillSigil(character, lease, UUID.randomUUID(),
                initial, view, masters, learnedId, detachOrb, sigilItem));
        var added = api.attachSkillSigil(character, lease, UUID.randomUUID(), initial, view, masters,
                learnedId, attachOrb, sigilItem);
        var attachment = added.learned(learnedId.toString()).sigils().get(1);
        assertEquals("new-sigil", attachment.id());
        assertEquals(1, attachment.slotIndex());
        var paid = post.getAsJsonArray("inventories").get(0).getAsJsonObject().getAsJsonArray("deletedEntryIds");
        assertEquals(2, paid.size());
        assertTrue(paid.contains(new JsonPrimitive(attachOrb.toString())));
        assertTrue(paid.contains(new JsonPrimitive(sigilItem.toString())));

        var updatedView = new InventoryStore(api).load(player, account, masters);
        var removed = api.detachSkillSigil(character, lease, UUID.randomUUID(), added, updatedView, masters,
                learnedId, detachOrb, attachment.learnedSigilId());
        assertEquals(1, removed.learned(learnedId.toString()).sigils().size());
        var inventory = post.getAsJsonArray("inventories").get(0).getAsJsonObject();
        assertEquals(detachOrb.toString(), inventory.getAsJsonArray("deletedEntryIds").get(0).getAsString());
        var returned = inventory.getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals("new-sigil", returned.get("itemId").getAsString());
        assertEquals("sigil", returned.get("itemCategory").getAsString());
        assertTrue(returned.get("expectedUpdatedAt").isJsonNull());
    }

    @Test public void conflictsDoNotPublishAnUpgradeAndForgettingDisablesExistingBindings() throws IOException {
        var masters = masters();
        var initial = api.loadSkillLoadout(character);
        var view = new InventoryStore(api).load(player, account, masters);
        conflict = true;
        assertThrows(AstralApi.SnapshotConflict.class, () -> api.levelUpSkill(character, lease, UUID.randomUUID(),
                initial, view, masters, learnedId));
        assertEquals(7, api.loadSkillLoadout(character).learned(learnedId.toString()).version());
        assertNull(receipt);

        conflict = false;
        var forgotten = api.forgetSkill(character, lease, UUID.randomUUID(), initial, learnedId);
        var deletion = post.getAsJsonObject("learnedSkills").getAsJsonArray("deletedSkills").get(0).getAsJsonObject();
        assertEquals(7, deletion.get("expectedVersion").getAsInt());
        assertFalse(post.has("inventories"));
        assertEquals(learnedId.toString(), forgotten.selectedPreset().active().getFirst());
        assertNull(forgotten.learned(forgotten.selectedPreset().active().getFirst()));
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
        if (path.equals("/api/account-skills/" + account)) return ok("""
                [{"accountId":"%s","learnedSkillId":"%s","skillId":"known","level":2,"version":7,
                  "sigils":[{"learnedSkillSigilId":"%s","sigilId":"fixture-sigil","equipGroupId":"fixture","slotIndex":0}]}]
                """.formatted(account, learnedId, learnedId));
        if (path.equals("/api/skill-bind-presets")) {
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
            return ok(rows.toString());
        }
        if (path.equals("/api/equipment/loadouts")) return ok("[]");
        if (path.equals(SNAPSHOTS) && request.method().equals("POST")) {
            posts++;
            post = CharacterRuntimeFixtureTest.body(request);
            if (conflict) return new AstralApi.Reply(409, "{}");
            receipt = acknowledge(post);
            if (dropAcknowledgement) throw new IOException("テスト用の保存応答中断");
            return ok(receipt.toString());
        }
        assertEquals(SNAPSHOTS + "/" + post.get("snapshotId").getAsString(), path);
        assertEquals("accountId=" + account, request.uri().getQuery());
        probes++;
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
        if (request.has("inventories")) {
            var inventories = new JsonArray();
            var entries = new JsonArray();
            for (var value : request.getAsJsonArray("inventories")) {
                var inventory = value.getAsJsonObject();
                var parent = new JsonObject();
                parent.add("inventoryId", inventory.get("inventoryId"));
                inventories.add(parent);
                for (var kept : inventory.getAsJsonArray("entries")) {
                    entries.add(inventoryAck(kept.getAsJsonObject().get("inventoryEntryId").getAsString(), false));
                }
                for (var deleted : inventory.getAsJsonArray("deletedEntryIds")) {
                    consumedRows.add(deleted.getAsString());
                    entries.add(inventoryAck(deleted.getAsString(), true));
                }
            }
            ack.add("inventories", inventories);
            ack.add("entries", entries);
        }
        return ack;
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
