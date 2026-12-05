package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.feature.item.ItemEnhancement;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.BeforeClass;
import org.junit.Test;

public final class ItemEnhancementTest {
    private static final String ITEM = "test-blade";
    private static final String VERSION = "2026-12-05T01:00:00";
    private static MasterData.Snapshot masters;

    private final UUID player = UUID.randomUUID();
    private final UUID account = UUID.randomUUID();
    private final UUID blade = UUID.randomUUID();

    @BeforeClass
    public static void definitions() throws IOException {
        String revision = UUID.randomUUID().toString();
        masters = new MasterData(path -> {
            if (path.startsWith("Class/details") || path.startsWith("Skill/details"))
                return json("{\"generation\":\"test\",\"total\":0,\"items\":[]}");
            if (path.startsWith("Item/details"))
                return json("""
                        {"generation":"test","total":1,"items":[{"master":{
                          "schemaVersion":1,"id":"test-blade","name":"&aTraining Sword","category":"equipment",
                          "equipment":{"slot":"WEAPON","enhance":{"maxLevel":2,"levels":[
                            {"level":5,"durabilityBonus":11},{"level":2,"durabilityBonus":7},
                            {"level":1,"durabilityBonus":5},{"level":3}]},
                            "transcendence":[{"rank":1,"overrides":{"name":"&#AABBCCAscended Sword",
                              "enhance":{"maxLevel":5}}}]}
                        }}]}
                        """);
            return switch (path) {
                case "master-data/health" -> json("""
                        {"lastSeedRunStatus":"SUCCEEDED","lastSeedRunId":"%s","lastSucceededAt":"%s"}
                        """.formatted(revision, VERSION));
                case "master-data/runtime-filebase" -> json("{\"schemaVersion\":1,\"files\":[]}");
                default -> throw new AssertionError(path);
            };
        }).refresh();
    }

    @Test
    public void selectsOnlyOwnedBagEntriesInSlotOrder() throws IOException {
        UUID first = UUID.randomUUID(), foreign = UUID.randomUUID(), hotbar = UUID.randomUUID();
        var view = view(List.of(entry("BAG", 8, blade), entry("BAG", 2, first), entry("BAG", 9, foreign)),
                List.of(entry("HOTBAR", 1, hotbar)),
                Map.of(blade, instance(blade, account, 1, 0), first, instance(first, account, 1, 0),
                        foreign, instance(foreign, UUID.randomUUID(), 1, 0), hotbar, instance(hotbar, account, 1, 1)));
        var candidates = ItemEnhancement.candidates(view, masters);

        assertEquals(List.of("[2] Training Sword", "[8] Training Sword"),
                candidates.stream().map(ItemEnhancement.Candidate::selection).toList());
        assertEquals(first, ItemEnhancement.find(candidates, "training sword").instanceId());
        assertEquals(blade, ItemEnhancement.find(candidates, "[08]   TRAINING SWORD").instanceId());
        assertNull(ItemEnhancement.find(candidates, "[9] Training Sword"));
        assertNull(ItemEnhancement.find(candidates, "[2] Ascended Sword"));
        assertNull(ItemEnhancement.find(candidates, "Ascended Sword"));
    }

    @Test
    public void changesAndSavesTheSameInstanceWithinTheContiguousRankLimit() throws IOException {
        JsonObject original = instance(blade, account, 1, 1);
        var view = view(List.of(entry("BAG", 1, blade)), List.of(), Map.of(blade, original));
        var change = ItemEnhancement.apply(view, masters, "[1] Ascended Sword", "+99999999999999999999999");

        assertEquals("Ascended Sword", change.name());
        assertEquals(1, change.previousLevel());
        assertEquals(3, change.level());
        assertEquals(3, change.maxLevel());
        var updated = change.view().equipmentInstance(blade);
        var expected = original.deepCopy();
        expected.addProperty("enhanceLevel", 3);
        expected.addProperty("durabilityMax", 107);
        expected.addProperty("durabilityValue", 47);
        assertEquals(expected, updated);
        assertEquals(original, view.equipmentInstance(blade));
        assertEquals(view.entries(), change.view().entries());

        var payload = InventoryStoreSnapshot.payload(view, change.view());
        assertFalse(payload.has("inventories"));
        var writes = payload.getAsJsonArray("equipment");
        assertEquals(1, writes.size());
        var write = writes.get(0).getAsJsonObject();
        assertEquals(blade.toString(), write.get("equipmentInstanceId").getAsString());
        assertEquals(VERSION, write.get("expectedUpdatedAt").getAsString());
        assertEquals(3, write.get("enhanceLevel").getAsInt());
        assertEquals(107, write.get("durabilityMax").getAsInt());
        assertEquals(47, write.get("durabilityValue").getAsInt());
        assertFalse(write.has("statRolls"));
        assertEquals(original.get("enchants"), write.get("enchants"));
        assertEquals(original.get("runes"), write.get("runes"));
    }

    @Test
    public void handlesAbsoluteAndRelativeValuesAndSkipsANoOp() throws IOException {
        var view = view(List.of(entry("BAG", 1, blade)), List.of(), Map.of(blade, instance(blade, account, 1, 0)));
        assertNull(ItemEnhancement.apply(view, masters, "Training Sword", "1.0"));
        assertSame(view, ItemEnhancement.apply(view, masters, "Training Sword", "1").view());
        assertEquals(2, ItemEnhancement.apply(view, masters, "Training Sword", "20").level());

        var lowered = ItemEnhancement.apply(view, masters, "Training Sword", "-99999999999999999999999");
        assertEquals(0, lowered.level());
        assertEquals(95, lowered.view().equipmentInstance(blade).get("durabilityMax").getAsInt());
        assertEquals(35, lowered.view().equipmentInstance(blade).get("durabilityValue").getAsInt());
    }

    @Test
    public void savesNullDurabilityWhenLoweringEnhancementRemovesAllDurability() throws IOException {
        var original = instance(blade, account, 1, 0);
        original.addProperty("durabilityMax", 5);
        original.addProperty("durabilityValue", 5);
        var view = view(List.of(entry("BAG", 1, blade)), List.of(), Map.of(blade, original));
        var changed = ItemEnhancement.apply(view, masters, "Training Sword", "0").view();
        assertEquals(0, changed.equipmentInstance(blade).get("durabilityMax").getAsInt());
        assertEquals(0, changed.equipmentInstance(blade).get("durabilityValue").getAsInt());

        var payload = InventoryStoreSnapshot.payload(view, changed);
        var write = payload.getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertEquals(0, write.get("enhanceLevel").getAsInt());
        assertTrue(write.get("durabilityMax").isJsonNull());
        assertTrue(write.get("durabilityValue").isJsonNull());
    }

    @Test
    public void rebasesAnUpgradeFromZeroDurabilityOnTheSavedNullsWithoutLosingRolls() throws IOException {
        var empty = instance(blade, account, 0, 0);
        empty.addProperty("durabilityMax", 0);
        empty.addProperty("durabilityValue", 0);
        var baseline = view(List.of(entry("BAG", 1, blade)), List.of(), Map.of(blade, empty));
        var local = ItemEnhancement.apply(baseline, masters, "Training Sword", "1").view();

        String version = "2026-12-05T01:00:01";
        var saved = empty.deepCopy();
        saved.addProperty("updatedAt", version);
        saved.add("durabilityMax", JsonNull.INSTANCE);
        saved.add("durabilityValue", JsonNull.INSTANCE);
        var latest = baseline.withInstances(Map.of(blade, saved));
        var rebased = InventoryStoreRebase.merge(baseline, local, latest);
        var updated = rebased.contents().equipmentInstance(blade);
        assertEquals(5, updated.get("durabilityMax").getAsInt());
        assertEquals(5, updated.get("durabilityValue").getAsInt());
        assertEquals(empty.get("statRolls"), updated.get("statRolls"));
        var payload = InventoryStoreSnapshot.payload(rebased.baseline(), rebased.contents());
        var write = payload.getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertEquals(version, write.get("expectedUpdatedAt").getAsString());

        var conflicting = saved.deepCopy();
        conflicting.getAsJsonArray("statRolls").get(0).getAsJsonObject().addProperty("max", 6);
        var changedRoll = baseline.withInstances(Map.of(blade, conflicting));
        assertThrows(IOException.class, () -> InventoryStoreRebase.merge(baseline, local, changedRoll));
    }

    @Test
    public void leavesLegacyNullDurabilityWithoutABonusAndRejectsOverflow() throws IOException {
        var legacy = instance(blade, account, 2, 1);
        legacy.add("durabilityMax", JsonNull.INSTANCE);
        legacy.add("durabilityValue", JsonNull.INSTANCE);
        var view = view(List.of(entry("BAG", 1, blade)), List.of(), Map.of(blade, legacy));
        var changed = ItemEnhancement.apply(view, masters, "Ascended Sword", "+1").view().equipmentInstance(blade);
        assertTrue(changed.get("durabilityMax").isJsonNull());
        assertTrue(changed.get("durabilityValue").isJsonNull());

        var overflowing = instance(blade, account, 1, 1);
        overflowing.addProperty("durabilityMax", Integer.MAX_VALUE);
        var overflowingView = view(List.of(entry("BAG", 1, blade)), List.of(), Map.of(blade, overflowing));
        assertThrows(IOException.class, () -> ItemEnhancement.apply(overflowingView, masters, "Ascended Sword", "+1"));
        assertEquals(overflowing, overflowingView.equipmentInstance(blade));
    }

    private View view(List<Entry> bag, List<Entry> bar, Map<UUID, JsonObject> instances) throws IOException {
        var containers = Map.of(
                "BAG", new Container(UUID.randomUUID(), "BAG", 36, null, VERSION, bag),
                "HOTBAR", new Container(UUID.randomUUID(), "HOTBAR", 10, null, VERSION, bar));
        return new View(player, account, 1, 1, "adventurer", masters::item, containers, Map.of(), Map.of(), 36)
                .withInstances(instances);
    }

    private static Entry entry(String container, int slot, UUID id) {
        return new Entry(UUID.randomUUID(), container, slot, ITEM, "equipment", id, "EQUIPMENT", 1, null, VERSION);
    }

    private static JsonObject instance(UUID id, UUID owner, int level, int rank) {
        return json("""
                {"equipmentInstanceId":"%s","accountId":"%s","itemId":"test-blade","updatedAt":"%s",
                 "enhanceLevel":%d,"transcendenceRank":%d,"durabilityMax":100,"durabilityValue":40,"runeMaxSlots":2,
                 "statRolls":[{"status":"MAX_HEALTH","min":3,"max":5,"sortOrder":0}],
                 "enchants":[{"enchantId":"enchant","slotIndex":0,"status":"MAX_HEALTH","value":5}],
                 "runes":[{"runeId":"rune","slotIndex":1,"itemId":"test-rune"}]}
                """.formatted(id, owner, VERSION, level, rank));
    }

    private static JsonObject json(String value) {
        return JsonParser.parseString(value).getAsJsonObject();
    }
}
