package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.quest.service.QuestCatalog;
import dev.astralrecord.dev2.feature.quest.service.QuestRewardProgress;
import dev.astralrecord.dev2.feature.quest.service.QuestService.RewardUnavailable;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class QuestRewardSnapshotTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void lostSnapshotResponseIsConfirmedOnceWithAllRewards() throws Exception {
        var wire = new StorageTransportFixture();
        var currentQuest = wire.startQuestFixture();
        wire.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        var api = wire.connect(folder.getRoot().toPath());
        api.startCharacterRuntime();
        try {
            UUID lease = wire.join(api);
            var masters = StorageTransportFixture.masterData().refresh();
            InventoryStore store = new InventoryStore(api);
            var memory = new InventoryMemory();
            memory.initialize(store.load(wire.playerId(), wire.accountId(), masters));
            var progress = QuestRewardProgress.plan(wire.accountId(), api.inventoryAccount(wire.playerId(), wire.accountId()),
                    masters.characterClass("test"), 120);
            assertEquals(2, progress.level());
            assertEquals(2, progress.classLevel());
            assertEquals(723, progress.experience());

            UUID operation = UUID.randomUUID();
            assertTrue(memory.reserveQuestReward());
            var baseline = memory.questRewardBaseline();
            var reward = InventoryQuestRewards.plan(baseline, hunt(), progress, operation)
                    .withProgress(progress, masters.characterClass("test"));
            var updates = new AtomicInteger();
            var quest = completion(currentQuest);
            wire.loseNextAcknowledgementAndLookup();
            assertThrows(IOException.class, () -> memory.saveQuestReward(store, masters, reward, lease, operation, quest,
                    progress.snapshot(), confirmed -> updates.incrementAndGet()));
            assertTrue(memory.questRewardPending());
            assertTrue(memory.blocked());
            assertTrue(memory.dirty());
            assertFalse(memory.reserveQuestReward());
            assertEquals(0, updates.get());
            assertEquals(3, amount(memory.view(), "BAG", StorageTransportFixture.ORE));

            memory.saveOne(store, lease, masters);
            assertFalse(memory.questRewardPending());
            assertFalse(memory.blocked());
            assertFalse(memory.dirty());
            assertEquals(1, updates.get());
            assertEquals(1, wire.postCount());
            assertEquals(List.of(operation.toString(), operation.toString()), wire.probedSnapshotIds());
            var sent = wire.lastPostedSnapshot();
            assertTrue(sent.has("questState") && sent.has("accountProgress") && sent.has("inventories"));
            assertEquals(5, amount(memory.view(), "BAG", StorageTransportFixture.ORE));
            assertEquals(5, amount(memory.view(), "CURRENCY", "99a00001"));
            assertEquals(7, amount(memory.view(), "CURRENCY", "99a00002"));
            assertEquals(1, api.loadQuestState(wire.accountId()).getAsJsonArray("completions").size());
            assertEquals(723, api.inventoryAccount(wire.playerId(), wire.accountId()).get("totalExperience").getAsLong());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void staleExperienceRejectsTheWholeRewardTransaction() throws Exception {
        var wire = new StorageTransportFixture();
        var currentQuest = wire.startQuestFixture();
        wire.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        var api = wire.connect(folder.getRoot().toPath());
        api.startCharacterRuntime();
        try {
            UUID lease = wire.join(api);
            var masters = StorageTransportFixture.masterData().refresh();
            InventoryStore store = new InventoryStore(api);
            var memory = new InventoryMemory();
            memory.initialize(store.load(wire.playerId(), wire.accountId(), masters));
            var account = api.inventoryAccount(wire.playerId(), wire.accountId());
            account.addProperty("progressVersion", 2);
            var progress = QuestRewardProgress.plan(wire.accountId(), account, masters.characterClass("test"), 120);

            UUID operation = UUID.randomUUID();
            assertTrue(memory.reserveQuestReward());
            var reward = InventoryQuestRewards.plan(memory.questRewardBaseline(), hunt(), progress, operation);
            assertThrows(AstralApi.SnapshotConflict.class, () -> memory.saveQuestReward(store, masters, reward, lease,
                    operation, completion(currentQuest), progress.snapshot(), confirmed -> fail("競合した報酬が反映されました")));
            assertFalse(memory.blocked());
            assertEquals(0, wire.commitCount());
            assertEquals(3, amount(memory.view(), "BAG", StorageTransportFixture.ORE));
            assertEquals(1, api.loadQuestState(wire.accountId()).getAsJsonArray("activeQuests").size());
            assertEquals(603, api.inventoryAccount(wire.playerId(), wire.accountId()).get("totalExperience").getAsLong());
            assertNull(store.load(wire.playerId(), wire.accountId(), masters).container("CURRENCY"));
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void staleInventoryRefreshesTheViewAndRequiresAnotherReport() throws Exception {
        var wire = new StorageTransportFixture();
        var currentQuest = wire.startQuestFixture();
        UUID bagRow = wire.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        UUID goldRow = wire.addItem(Kind.CURRENCY, null, "99a00001", 1);
        var api = wire.connect(folder.getRoot().toPath());
        api.startCharacterRuntime();
        try {
            UUID lease = wire.join(api);
            var masters = StorageTransportFixture.masterData().refresh();
            InventoryStore store = new InventoryStore(api);
            var memory = new InventoryMemory();
            memory.initialize(store.load(wire.playerId(), wire.accountId(), masters));
            var progress = QuestRewardProgress.plan(wire.accountId(), api.inventoryAccount(wire.playerId(), wire.accountId()),
                    masters.characterClass("test"), 120);

            UUID firstReport = UUID.randomUUID();
            assertTrue(memory.reserveQuestReward());
            var originalReward = InventoryQuestRewards.plan(memory.questRewardBaseline(), hunt(), progress, firstReport);
            wire.updateQuantityOutsideSession(bagRow, 4);
            wire.updateQuantityOutsideSession(goldRow, 11);
            var conflict = assertThrows(AstralApi.SnapshotConflict.class, () -> memory.saveQuestReward(
                    store, masters, originalReward, lease, firstReport, completion(currentQuest), progress.snapshot(),
                    confirmed -> fail("拒否された報酬が反映されました")));
            assertTrue(conflict.staleInventoryVersion());
            assertFalse(memory.dirty());
            assertFalse(memory.blocked());
            assertEquals(1, memory.recoveryRevision());
            assertEquals(1, wire.postCount());
            assertEquals(0, wire.commitCount());
            assertEquals(4, amount(memory.view(), "BAG", StorageTransportFixture.ORE));
            assertEquals(11, amount(memory.view(), "CURRENCY", "99a00001"));
            assertEquals(1, api.loadQuestState(wire.accountId()).getAsJsonArray("activeQuests").size());

            UUID secondReport = UUID.randomUUID();
            assertTrue(memory.reserveQuestReward());
            var latestReward = InventoryQuestRewards.plan(memory.questRewardBaseline(), hunt(), progress, secondReport);
            var applied = new AtomicInteger();
            memory.saveQuestReward(store, masters, latestReward, lease, secondReport, completion(currentQuest),
                    progress.snapshot(), confirmed -> applied.incrementAndGet());
            assertEquals(List.of(firstReport.toString(), secondReport.toString()), wire.postedSnapshotIds());
            assertEquals(1, wire.commitCount());
            assertEquals(1, applied.get());
            assertEquals(6, amount(memory.view(), "BAG", StorageTransportFixture.ORE));
            assertEquals(16, amount(memory.view(), "CURRENCY", "99a00001"));
            assertEquals(7, amount(memory.view(), "CURRENCY", "99a00002"));
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test public void fullBagRejectsBeforeQuestOrCurrencyCanChange() throws Exception {
        var wire = new StorageTransportFixture();
        wire.startQuestFixture();
        for (int slot = 1; slot <= 36; slot++) wire.addItem(Kind.BAG, slot, StorageTransportFixture.ORE, 64);
        var api = wire.connect(folder.getRoot().toPath());
        var masters = StorageTransportFixture.masterData().refresh();
        var source = new InventoryStore(api).load(wire.playerId(), wire.accountId(), masters);
        assertThrows(RewardUnavailable.class, () -> InventoryQuestRewards.plan(source, hunt(), null, UUID.randomUUID()));
        assertEquals(0, wire.postCount());
        assertNull(source.container("CURRENCY"));
        assertEquals(1, api.loadQuestState(wire.accountId()).getAsJsonArray("activeQuests").size());
    }

    private static QuestCatalog.Quest hunt() {
        return new QuestCatalog.Quest("hunt", "討伐", List.of(), "PAPER", "ONCE", 0, "NPC", "village_elder",
                List.of(), List.of(), 120, 75,
                List.of(new QuestCatalog.Item(StorageTransportFixture.ORE, "fixture", 2, false)));
    }

    private static JsonObject completion(JsonObject before) {
        var completed = new JsonObject();
        completed.add("accountId", before.get("accountId"));
        completed.add("expectedVersion", before.get("version"));
        completed.addProperty("clientRevision", 5);
        completed.add("activeQuests", new JsonArray());
        completed.add("cooldowns", new JsonArray());
        var completions = new JsonArray();
        var row = new JsonObject();
        row.addProperty("questId", "hunt");
        row.addProperty("completedAtEpochMillis", 1);
        completions.add(row);
        completed.add("completions", completions);
        return completed;
    }

    private static long amount(InventoryStore.View view, String container, String item) {
        var holder = view.container(container);
        return holder == null ? 0 : holder.rows().stream().filter(row -> item.equals(row.itemId()))
                .mapToLong(InventoryStore.Entry::quantity).sum();
    }
}
