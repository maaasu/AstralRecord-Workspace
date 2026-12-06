package dev.astralrecord.dev2.feature.inventory.persistence;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot;
import dev.astralrecord.dev2.feature.quest.service.QuestRewardProgress;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class GatheringRewardSnapshotTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void noPartialGatheringLootIsWrittenWhenBagIsFull() throws Exception {
        var wire = new StorageTransportFixture();
        for (int i = 1; i <= 36; i++) wire.addItem(Kind.BAG, i, StorageTransportFixture.ORE, 64);
        var api = wire.connect(folder.newFolder().toPath());
        var masters = StorageTransportFixture.masterData().refresh();
        var store = new InventoryStore(api);
        var baseline = store.load(wire.playerId(), wire.accountId(), masters);
        assertThrows(IOException.class, () -> InventoryQuestRewards.planGathering(baseline,
                List.of(new ChallengeLoot.Reward(StorageTransportFixture.ORE, 2)), 75, null,
                UUID.randomUUID(), null, false));
        assertEquals(0, wire.postCount());
        assertNull(baseline.container("CURRENCY"));
    }

    @Test public void capturedToolWearsOnceInsideTheSameSyntheticSnapshotEvenAfterSwitchingSlots() throws Exception {
        var wire = new StorageTransportFixture();
        var used = UUID.randomUUID();
        var held = UUID.randomUUID();
        wire.addEquipment(Kind.BAG, 1, used, "fixture-hoe", null);
        wire.addEquipment(Kind.HOTBAR, 1, held, "fixture-hoe", null);
        wire.setEquipmentDurability(used, 30, 10);
        wire.setEquipmentDurability(held, 30, 15);
        var master = com.google.gson.JsonParser.parseString("""
                {"schemaVersion":1,"id":"fixture-hoe","category":"equipment","name":"採集道具","maxStack":1,
                 "equipment":{"slot":"TOOL","tag":"HOE","durability":{"max":30,"consume":3},"stats":[]}}
                """).getAsJsonObject();
        var api = wire.connect(folder.newFolder().toPath());
        api.startCharacterRuntime();
        try {
            var lease = wire.join(api);
            var masters = StorageTransportFixture.masterDataWithItems(List.of(master)).refresh();
            var store = new InventoryStore(api);
            var baseline = store.load(wire.playerId(), wire.accountId(), masters);
            assertSame(baseline, InventoryStore.wearGatheringTool(baseline, used, false));
            var working = InventoryStore.wearGatheringTool(baseline, used, true);
            assertEquals(7, working.equipmentInstance(used).get("durabilityValue").getAsInt());
            assertEquals(15, working.equipmentInstance(held).get("durabilityValue").getAsInt());
            var prepared = store.prepareGatheringReward(baseline, working, UUID.randomUUID(), null, null);
            var refreshed = prepared.submit(lease);
            assertEquals(7, refreshed.equipmentInstance(used).get("durabilityValue").getAsInt());
            assertEquals(15, refreshed.equipmentInstance(held).get("durabilityValue").getAsInt());
            assertEquals(1, wire.commitCount());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void oneSyntheticSnapshotCommitsLootExperienceAndQuestAndRecoveryNeverPosts() throws Exception {
        var wire = new StorageTransportFixture();
        var currentQuest = wire.startQuestFixture();
        wire.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        var api = wire.connect(folder.getRoot().toPath());
        api.startCharacterRuntime();
        try {
            var lease = wire.join(api);
            var masters = StorageTransportFixture.masterData().refresh();
            var store = new InventoryStore(api);
            var baseline = store.load(wire.playerId(), wire.accountId(), masters);
            var progress = QuestRewardProgress.plan(wire.accountId(), api.inventoryAccount(wire.playerId(), wire.accountId()),
                    masters.characterClass("test"), 120);
            var operation = UUID.randomUUID();
            var updated = InventoryQuestRewards.planGathering(baseline,
                    List.of(new ChallengeLoot.Reward(StorageTransportFixture.ORE, 2)), 75, progress,
                    operation, null, false).withProgress(progress, masters.characterClass("test"));
            var quest = new JsonObject();
            quest.add("accountId", currentQuest.get("accountId"));
            quest.add("expectedVersion", currentQuest.get("version"));
            quest.addProperty("clientRevision", 5);
            quest.add("activeQuests", currentQuest.getAsJsonArray("activeQuests").deepCopy());
            quest.add("completions", new JsonArray());
            quest.add("cooldowns", new JsonArray());
            var prepared = store.prepareGatheringReward(baseline, updated, operation, quest, progress.snapshot());
            wire.loseNextAcknowledgementAndLookup();
            assertThrows(IOException.class, () -> prepared.submit(lease));
            assertEquals(1, wire.commitCount());
            assertEquals(1, wire.postCount());
            assertThrows(IOException.class, prepared::reconcile);
            assertNotNull(prepared.reconcile());
            assertEquals(1, wire.postCount());
            var sent = wire.lastPostedSnapshot();
            assertTrue(sent.has("inventories") && sent.has("accountProgress") && sent.has("questState"));
            assertFalse(sent.has("adventureRecords"));
        } finally {
            api.stopCharacterRuntime();
        }
    }
}
