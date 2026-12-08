package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class MorgrasScriptureGrantTest {
    private static final String ITEM = "20a00474";
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void sendsOriginAndMatchingBagRowAtomicallyAndOnlyForNewGear() throws Exception {
        var old = new InventoryStore.Entry(UUID.randomUUID(), "BAG", 1, "ore", "material",
                null, null, 64, null, "version");
        var baseline = new InventoryStore.View(UUID.randomUUID(), UUID.randomUUID(), 1, 1, "novice",
                item -> ITEM.equals(item) ? master() : null, Map.of("BAG",
                        new InventoryStore.Container(UUID.randomUUID(), "BAG", 1, null, "version", List.of(old))),
                Map.of(), Map.of(), 1);
        assertEquals(0, InventoryItemGrant.grant(baseline, master(), 1).amount());
        assertEquals(0, InventoryRewardGrant.add(baseline, ITEM, 1).amount());
        var operation = UUID.randomUUID();
        var plan = MorgrasScriptureGrant.plan(baseline, operation);
        var scripture = plan.container("BAG").rows().getLast();
        assertEquals("旧版同様、満杯でもオーバーフロー枠へ付与する", Integer.valueOf(2), scripture.slot());
        assertEquals(MorgrasScriptureGrant.instanceId(operation), scripture.instanceId());
        assertEquals(MorgrasScriptureGrant.entryId(operation), scripture.id());
        assertEquals("morgras", plan.equipmentInstances.get(scripture.instanceId()).getAsJsonArray("nexusOrigins").get(0).getAsString());
        var body = InventoryStoreSnapshot.payload(baseline, plan);
        var gear = body.getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertTrue(gear.get("isNew").getAsBoolean());
        assertEquals("morgras", gear.get("nexusOrigin").getAsString());
        assertFalse(gear.has("nexusOrigins"));
        var rows = body.getAsJsonArray("inventories").get(0).getAsJsonObject().getAsJsonArray("entries");
        assertTrue(java.util.stream.StreamSupport.stream(rows.spliterator(), false).anyMatch(row ->
                scripture.instanceId().toString().equals(InventoryStore.text(row.getAsJsonObject(), "instanceId"))));
        assertThrows(IOException.class, () -> MorgrasScriptureGrant.plan(plan, operation));

        var currentGear = plan.equipmentInstances.get(scripture.instanceId()).deepCopy();
        currentGear.addProperty("updatedAt", "saved");
        var saved = plan.withInstances(Map.of(scripture.instanceId(), currentGear));
        var changed = currentGear.deepCopy();
        changed.addProperty("isProtected", true);
        var update = InventoryStoreSnapshot.payload(saved, saved.withInstances(Map.of(scripture.instanceId(), changed)))
                .getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertFalse(update.has("nexusOrigin"));
        assertFalse(update.has("nexusOrigins"));
    }

    @Test
    public void lostSaveResponseDoesNotDuplicateAndReceiptMustContainBothAffectedIds() throws Exception {
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(folder.getRoot().toPath());
        api.startCharacterRuntime();
        try {
            var lease = fixture.join(api);
            var masters = StorageTransportFixture.masterDataWithItems(List.of(master())).refresh();
            var store = new InventoryStore(api);
            var memory = new InventoryMemory();
            memory.initialize(store.load(fixture.playerId(), fixture.accountId(), masters));
            assertTrue(memory.reserveQuestReward());
            var baseline = memory.questRewardBaseline();
            var operation = UUID.randomUUID();
            var plan = MorgrasScriptureGrant.plan(baseline, operation);
            var notified = new AtomicInteger();

            fixture.loseNextAcknowledgementAndLookup();
            assertThrows(IOException.class, () -> memory.saveChallengeLoot(store, masters, plan, lease,
                    operation, confirmed -> notified.incrementAndGet(), () -> fail("受領台帳照会を続ける")));
            assertEquals(0, notified.get());
            assertTrue(memory.rewardPending(operation));

            memory.saveOne(store, lease, masters);
            assertEquals(1, notified.get());
            assertEquals(1, fixture.postCount());
            var receipt = api.findInventorySnapshot(fixture.accountId(), operation);
            MorgrasScriptureGrant.confirmReceipt(receipt, fixture.accountId(), operation);
            var missingRow = receipt.deepCopy();
            missingRow.remove("entries");
            assertThrows(IOException.class, () -> MorgrasScriptureGrant.confirmReceipt(missingRow, fixture.accountId(), operation));
            var missingInstance = receipt.deepCopy();
            missingInstance.remove("equipment");
            assertThrows(IOException.class, () -> MorgrasScriptureGrant.confirmReceipt(missingInstance, fixture.accountId(), operation));
            assertEquals(1, memory.view().container("BAG").rows().stream().filter(row -> ITEM.equals(row.itemId())).count());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    private static JsonObject master() {
        return JsonParser.parseString("""
                {"schemaVersion":1,"id":"20a00474","category":"equipment","name":"ネクサスの聖典","maxStack":1,
                  "equipment":{"slot":"SKILLBOOK","stats":[]}}
                """).getAsJsonObject();
    }
}
