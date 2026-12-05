package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class InventoryRewardGrantTest {
    @Test
    public void fillsExistingStackAndRetainsOverflow() throws Exception {
        var row = new InventoryStore.Entry(UUID.randomUUID(), "BAG", 1, "ore", "material",
                null, null, 7, null, "version");
        var view = view(2, List.of(row));
        var added = InventoryRewardGrant.add(view, "ore", 20);
        assertEquals(9, added.amount());
        assertEquals(List.of(8L, 8L), added.view().container("BAG").rows().stream()
                .map(InventoryStore.Entry::quantity).toList());
        var overflow = InventoryRewardGrant.add(added.view(), "ore", 11);
        assertEquals(0, overflow.amount());
        assertSame(added.view(), overflow.view());
    }

    @Test
    public void equipmentAndBagRowShareSnapshotAndSurviveRebase() throws Exception {
        var view = view(2, List.of());
        var earned = InventoryRewardGrant.add(view, "blade", 1).view();
        var row = earned.container("BAG").rows().getFirst();
        var payload = InventoryStoreSnapshot.payload(view, earned);
        var equipment = payload.getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertTrue(equipment.get("isNew").getAsBoolean());
        assertFalse(equipment.has("expectedUpdatedAt"));
        assertEquals(row.instanceId().toString(), equipment.get("equipmentInstanceId").getAsString());
        assertEquals(row.instanceId().toString(), payload.getAsJsonArray("inventories").get(0)
                .getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject().get("instanceId").getAsString());
        var roll = equipment.getAsJsonArray("statRolls").get(0).getAsJsonObject();
        assertEquals("7", roll.get("min").getAsString());
        assertEquals("7", roll.get("max").getAsString());
        var merged = InventoryStoreRebase.merge(view, earned, view);
        assertEquals(payload, InventoryStoreSnapshot.payload(merged.baseline(), merged.contents()));
    }

    @Test
    public void equipmentDiscardedBeforeFirstSaveEmitsNoOrphan() throws Exception {
        var view = view(2, List.of());
        var grant = InventoryRewardGrant.add(view, "blade", 1).view();
        UUID row = grant.container("BAG").rows().getFirst().id();
        var discarded = InventoryStore.discard(grant, Map.of(row, 1L));
        assertTrue(InventoryStoreSnapshot.payload(view, discarded).isEmpty());
    }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void lootRemainsUnavailableUntilReceiptIsConfirmed() throws Exception {
        var fixture = new StorageTransportFixture();
        fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        var api = fixture.connect(folder.getRoot().toPath());
        api.startCharacterRuntime();
        try {
            UUID lease = fixture.join(api);
            var masters = StorageTransportFixture.masterData().refresh();
            var store = new InventoryStore(api);
            var memory = new InventoryMemory();
            memory.initialize(store.load(fixture.playerId(), fixture.accountId(), masters));
            assertTrue(memory.reserveQuestReward());
            var baseline = memory.questRewardBaseline();
            var loot = InventoryRewardGrant.add(baseline, StorageTransportFixture.ORE, 2);
            assertEquals(2, loot.amount());
            var operation = UUID.randomUUID();
            var applied = new AtomicInteger();
            fixture.loseNextAcknowledgementAndLookup();
            assertThrows(IOException.class, () -> memory.saveChallengeLoot(store, masters, loot.view(), lease,
                    operation, confirmed -> applied.incrementAndGet(), () -> fail("受領台帳照会を続ける")));
            assertTrue(memory.rewardPending(operation));
            assertFalse(memory.reserveQuestReward());
            assertEquals(0, applied.get());
            assertEquals(3, memory.view().container("BAG").rows().getFirst().quantity());

            memory.saveOne(store, lease, masters);
            assertEquals(1, fixture.postCount());
            assertEquals(1, applied.get());
            assertEquals(5, memory.view().container("BAG").rows().getFirst().quantity());
            assertFalse(memory.rewardPending(operation));
        } finally {
            api.stopCharacterRuntime();
        }
    }

    private static InventoryStore.View view(int capacity, List<InventoryStore.Entry> rows) throws Exception {
        var ore = JsonParser.parseString("""
                {"id":"ore","category":"material","maxStack":8}
                """).getAsJsonObject();
        var blade = JsonParser.parseString("""
                {"id":"blade","category":"equipment","maxStack":1,
                 "equipment":{"durability":{"max":80},"rune":{"maxSlots":"1~2"},
                   "stats":[{"status":"MELEE_ATTACK","value":5,
                             "random":{"offsetMin":2,"offsetMax":2,"step":1}}]}}
                """).getAsJsonObject();
        var masters = Map.of("ore", ore, "blade", blade);
        var bag = new InventoryStore.Container(UUID.randomUUID(), "BAG", null, null, "version", rows);
        return new InventoryStore.View(UUID.randomUUID(), UUID.randomUUID(), 1, 1, "novice", masters::get,
                Map.of("BAG", bag), Map.of(), Map.of(), capacity);
    }
}
