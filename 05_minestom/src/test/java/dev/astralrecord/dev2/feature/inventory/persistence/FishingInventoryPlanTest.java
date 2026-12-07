package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.Area;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.FishChance;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.LevelRange;
import dev.astralrecord.dev2.feature.fishing.service.FishingCatalog;
import dev.astralrecord.dev2.feature.fishing.service.FishingCatchOutbox;
import dev.astralrecord.dev2.feature.fishing.service.FishingFixtures;
import dev.astralrecord.dev2.feature.fishing.service.FishingSession;
import dev.astralrecord.dev2.feature.fishing.service.FishingFileJournal;
import dev.astralrecord.dev2.feature.fishing.service.FishingReceipt;
import dev.astralrecord.dev2.feature.fishing.service.FishingSettlement;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public class FishingInventoryPlanTest {
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID(), bagId = UUID.randomUUID();
    private final String item = FishingFixtures.FISH.caughtItemId();

    private FishingSession.Catch caught(JsonObject source) {
        var area = new Area(1,"bank","水辺","river",FishingFixtures.rules().id(),true,
                List.of(new LevelRange(1,2,List.of(new FishChance(FishingFixtures.FISH.id(),100)))));
        var catalog = new FishingCatalog(List.of(FishingFixtures.FISH), List.of(FishingFixtures.rules()), List.of(area),
                id -> source);
        return new FishingSession.Catch(UUID.randomUUID(),
                new FishingSession.Identity(player,account,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID()),
                catalog.find("river",1), FishingFixtures.FISH);
    }

    private JsonObject model() {
        var model = new JsonObject();
        model.addProperty("id", item);
        model.addProperty("category", "material");
        model.addProperty("maxStack", 64);
        return model;
    }

    private InventoryStore.View view(UUID owner, InventoryStore.Entry... existing) throws IOException {
        return new InventoryStore.View(player, owner, 1, 1, "novice", ignored -> null,
                Map.of("BAG", new InventoryStore.Container(bagId, "BAG", 1, null, "version", List.of(existing))),
                Map.of(), Map.of(), 2);
    }

    @Test public void identicalCatchPlansTheSameRowWithoutChangingTheBaseline() throws Exception {
        var baseline = view(account);
        var caught = caught(model());
        var first = FishingInventoryPlan.create(baseline, caught);
        var second = FishingInventoryPlan.create(baseline, caught);
        assertEquals(caught.operation(), first.operation());
        assertEquals(1, first.accepted());
        assertEquals(0, first.discarded());
        assertTrue(first.consumedBagSlot());
        assertEquals(0, first.remainingBagSlots());
        assertEquals(List.of(), baseline.container("BAG").rows());
        assertEquals(first.working().container("BAG").rows(), second.working().container("BAG").rows());
    }

    @Test public void durableCatchKeepsTheOriginalRewardAfterLosingTheInMemorySession() throws Exception {
        var root = java.nio.file.Files.createTempDirectory("fish-proof-");
        try {
            var original = caught(model());
            var outbox = new FishingCatchOutbox(root);
            var saved = outbox.reserve(original);
            assertEquals(saved, outbox.reserve(original));
            saved.itemDefinition().addProperty("maxStack", 1); // 防御コピーなので永続データは変わらない。
            var recovered = new FishingCatchOutbox(root).read(original.operation());
            assertNotNull(recovered);
            assertEquals(64, recovered.itemDefinition().get("maxStack").getAsInt());

            var changed = model();
            changed.addProperty("maxStack", 1);
            var newer = caught(changed);
            assertThrows(IOException.class, () -> outbox.reserve(new FishingSession.Catch(
                    original.operation(), original.identity(), newer.definition(), newer.fish())));

            var row = new InventoryStore.Entry(UUID.randomUUID(), "BAG", 1, item, "material", null, null, 63, null, null);
            var plan = FishingInventoryPlan.create(view(account, row), recovered);
            assertEquals(1, plan.accepted());
            assertEquals(64, plan.working().container("BAG").rows().getFirst().quantity());
            assertEquals(original.operation(), plan.operation());
            assertThrows(IOException.class, () -> FishingInventoryPlan.create(view(UUID.randomUUID()), recovered));
        } finally {
            try (var paths = java.nio.file.Files.walk(root)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList())
                    java.nio.file.Files.deleteIfExists(path);
            }
        }
    }

    @Test public void onlyTheMatchingTerminalReceiptCanRetireTheWaitRecord() throws Exception {
        var root = java.nio.file.Files.createTempDirectory("fish-proof-release-");
        try {
            var outbox = new FishingCatchOutbox(root);
            var proof = outbox.reserve(caught(model()));
            var intent = proof.intent();
            var unknown = new FishingSettlement.Entry(intent, FishingSettlement.State.PENDING, null);
            assertFalse(outbox.releaseAfterConfirmation(unknown));
            assertNotNull(outbox.read(intent.operation()));

            var wrong = new FishingSettlement.Intent(intent.operation(), UUID.randomUUID(), intent.lease(), item, 1);
            var receipt = new FishingReceipt(intent.operation(), Map.of(item, 1L), Map.of(), 0, true);
            assertThrows(IOException.class, () -> outbox.releaseAfterConfirmation(
                    new FishingSettlement.Entry(wrong, FishingSettlement.State.SAVED, receipt)));
            assertNotNull(outbox.read(intent.operation()));

            var confirmed = new FishingSettlement.Entry(intent, FishingSettlement.State.SAVED, receipt);
            assertTrue(outbox.releaseAfterConfirmation(confirmed));
            assertNull(outbox.read(intent.operation()));
            assertFalse(outbox.releaseAfterConfirmation(confirmed));
        } finally {
            try (var paths = java.nio.file.Files.walk(root)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList())
                    java.nio.file.Files.deleteIfExists(path);
            }
        }
    }

    @Test public void frozenStackLimitAllowsExistingStackInFullBagButNeverInventsAnExtraSlot() throws Exception {
        var source = model();
        var caught = caught(source);
        source.addProperty("maxStack", 1);
        var row = new InventoryStore.Entry(UUID.randomUUID(),"BAG",1,item,"material",null,null,63,null,null);
        var first = FishingInventoryPlan.create(view(account,row), caught);
        assertEquals(1, first.accepted());
        assertEquals(0, first.discarded());
        assertFalse(first.consumedBagSlot());
        assertEquals(64, first.working().container("BAG").rows().getFirst().quantity());
        var full = view(account,row.withQuantity(64));
        var second = FishingInventoryPlan.create(full,caught);
        assertSame(full, second.working());
        assertEquals(0, second.accepted());
        assertEquals(1, second.discarded());
    }

    @Test public void wrongAccountOrSubstitutedRewardItemIsRejectedBeforeSave() throws Exception {
        var source = model();
        var caught = caught(source);
        assertThrows(IOException.class, () -> FishingInventoryPlan.create(view(UUID.randomUUID()), caught));
        source.addProperty("id", "different");
        assertThrows(IllegalArgumentException.class, () -> caught(source));
    }

    private JsonObject acknowledgement(FishingInventorySnapshot saved) {
        var answer = new JsonObject();
        answer.addProperty("snapshotId", saved.operation().toString());
        answer.addProperty("accountId", saved.account().toString());
        var bodyBag = saved.body().getAsJsonArray("inventories").get(0).getAsJsonObject();
        var bag = new JsonObject();
        bag.add("inventoryId", bodyBag.get("inventoryId"));
        bag.addProperty("updatedAt", "new-version");
        answer.add("inventories", new com.google.gson.JsonArray());
        answer.getAsJsonArray("inventories").add(bag);
        var rows = new com.google.gson.JsonArray();
        for (var source : bodyBag.getAsJsonArray("entries")) {
            var row = new JsonObject();
            row.add("inventoryEntryId", source.getAsJsonObject().get("inventoryEntryId"));
            row.addProperty("isDeleted", false);
            row.addProperty("updatedAt", "new-row-version");
            rows.add(row);
        }
        answer.add("entries", rows);
        return answer;
    }

    @Test public void frozenSnapshotCanReadBackExactOperationAndBagAfterDetachedReload() throws Exception {
        var saved = FishingInventorySnapshot.from(FishingInventoryPlan.create(view(account), caught(model())));
        var json = new com.google.gson.Gson();
        var restored = json.fromJson(json.toJson(saved), FishingInventorySnapshot.class);
        assertEquals(saved, restored);
        var accidentalChange = restored.body();
        accidentalChange.remove("inventories");
        var receipt = restored.confirm(acknowledgement(saved));
        assertEquals(saved.operation(), receipt.operation());
        assertEquals(Map.of(item, 1L), receipt.accepted());
    }

    @Test public void wrongSnapshotAccountOrRowCannotConfirmAnyReward() throws Exception {
        var saved = FishingInventorySnapshot.from(FishingInventoryPlan.create(view(account), caught(model())));
        var wrongAccount = acknowledgement(saved);
        wrongAccount.addProperty("accountId", UUID.randomUUID().toString());
        assertThrows(IOException.class, () -> saved.confirm(wrongAccount));
        var wrongOperation = acknowledgement(saved);
        wrongOperation.addProperty("snapshotId", UUID.randomUUID().toString());
        assertThrows(IOException.class, () -> saved.confirm(wrongOperation));
        var deleted = acknowledgement(saved);
        deleted.getAsJsonArray("entries").get(0).getAsJsonObject().addProperty("isDeleted", true);
        assertThrows(IOException.class, () -> saved.confirm(deleted));
        var missing = acknowledgement(saved);
        missing.getAsJsonArray("entries").remove(0);
        assertThrows(IOException.class, () -> saved.confirm(missing));
    }

    @Test public void noBagChangeCannotInventAnUpstreamReceipt() throws Exception {
        var row = new InventoryStore.Entry(UUID.randomUUID(),"BAG",1,item,"material",null,null,64,null,null);
        var planned = FishingInventoryPlan.create(view(account,row), caught(model()));
        assertEquals(0, planned.accepted());
        assertThrows(IOException.class, () -> FishingInventorySnapshot.from(planned));
    }

    @Test public void fullBagIsTerminalWithoutPostAndCannotBeRegrantedAfterSpaceOpens() throws Exception {
        var root = java.nio.file.Files.createTempDirectory("fish-full-");
        try {
            var caught = caught(model());
            var intent = new FishingSettlement.Intent(caught.operation(),account,caught.identity().lease(), item,1);
            var files = new FishingSnapshotFiles(root);
            var transport = new FishingSettlement.Transport() {
                @Override public FishingSettlement.Reply submit(FishingSettlement.Intent sent) {
                    throw new AssertionError("full bag must not submit");
                }
                @Override public FishingReceipt find(FishingSettlement.Intent searched) {
                    throw new AssertionError("local disposition is already terminal");
                }
            };
            var lane = new FishingRewardLane(files,
                    new FishingSettlement(new FishingFileJournal(root),transport));
            var row = new InventoryStore.Entry(UUID.randomUUID(),"BAG",1,item,"material",null,null,64,null,null);
            var first = lane.accept(view(account,row),intent,() -> caught,intent.lease());
            assertEquals(FishingSettlement.State.DISCARDED,first.state());
            assertEquals(Map.of(item,1L),first.receipt().discarded());
            var recovered = new FishingRewardLane(new FishingSnapshotFiles(root),
                    new FishingSettlement(new FishingFileJournal(root),transport));
            assertEquals(first,recovered.accept(view(account),intent,() -> {
                throw new AssertionError("terminal catch must not be replanned");
            },intent.lease()));
            assertNull(files.read(intent.operation()));
        } finally {
            try (var paths = java.nio.file.Files.walk(root)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList())
                    java.nio.file.Files.deleteIfExists(path);
            }
        }
    }
}
