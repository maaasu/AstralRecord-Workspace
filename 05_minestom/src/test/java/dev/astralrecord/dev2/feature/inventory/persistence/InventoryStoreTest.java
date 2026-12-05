package dev.astralrecord.dev2.feature.inventory.persistence;

import static dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.*;
import static org.junit.Assert.*;

import com.google.gson.*;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.*;
import java.util.*;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

public class InventoryStoreTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void legacyBagCapacityDoesNotShrinkLevelDerivedStorage() throws Exception {
        var item = row("BAG", 1, "potion", "consumable", null, 1, null);
        var old = new Container(UUID.randomUUID(), "BAG", 32, null, VERSION, List.of(item));
        int normal = InventoryStore.bagSlots(25, 1, null);
        var v =
                new View(
                        USER,
                        ACCOUNT,
                        25,
                        1,
                        "test",
                        InventoryStoreTest::master,
                        Map.of("BAG", old),
                        Map.of(),
                        Map.of(),
                        normal);
        assertEquals(41, v.bagCapacity());
        var p = new InventoryStorePlan(v, UUID.randomUUID());
        p.move(BAG1, new Slot("BAG", 41));
        assertEquals(
                item.id(), uuid(rowAt(inventory(p.payload(), old.id()), 41), "inventoryEntryId"));
        assertThrows(
                IOException.class,
                () -> new InventoryStorePlan(v, UUID.randomUUID()).move(BAG1, new Slot("BAG", 42)));
    }

    private static final UUID USER = UUID.randomUUID(),
            ACCOUNT = UUID.randomUUID(),
            ACTIVE = UUID.randomUUID(),
            PRESET = UUID.randomUUID();
    private static final String VERSION = "2026-12-04T23:00:00.1234567Z";
    private static final Slot BAG1 = new Slot("BAG", 1),
            BAG2 = new Slot("BAG", 2),
            HOT1 = new Slot("HOTBAR", 1),
            HEAD = new Slot("HEAD", 0);
    private static final String CUSTOM = "{\"uses\":8}";

    private static Entry row(
            String type,
            int index,
            String item,
            String category,
            UUID instance,
            long amount,
            String metadata) {
        return new Entry(
                UUID.randomUUID(),
                type,
                index,
                item,
                category,
                instance,
                instance == null ? null : "EQUIPMENT",
                amount,
                metadata,
                VERSION);
    }

    private static Container container(String type, Entry... items) {
        return new Container(UUID.randomUUID(), type, null, null, VERSION, List.of(items));
    }

    private static JsonObject master(String item) {
        var j = new JsonObject();
        j.addProperty("maxStack", item.equals("potion") ? 64 : 1);
        if (!item.equals("potion")) {
            var g = new JsonObject();
            g.addProperty(
                    "slot",
                    item.equals("sword") ? "WEAPON" : item.equals("charm") ? "ACCESSORY" : "HEAD");
            g.addProperty("tag", item.equals("charm") ? "CHARM" : item.equals("sword") ? "SWORD" : "");
            g.addProperty("requiredLevel", item.equals("locked") ? 100 : 1);
            g.add("requiredClasses", new JsonArray());
            g.add("requiredStatuses", new JsonArray());
            j.add("equipment", g);
        }
        return j;
    }

    private static View view(Collection<Container> cs, List<Loadout> ls, Map<UUID, String> items)
            throws IOException {
        Map<String, Container> containers = new LinkedHashMap<>();
        cs.forEach(c -> containers.put(c.type(), c));
        Map<UUID, Loadout> loadouts = new LinkedHashMap<>();
        ls.forEach(l -> loadouts.put(l.preset().id(), l));
        return new View(
                USER,
                ACCOUNT,
                10,
                1,
                "test",
                InventoryStoreTest::master,
                containers,
                loadouts,
                items,
                38);
    }

    private static Loadout set(UUID id, boolean active, Map<Slot, UUID> slots) {
        return new Loadout(new Preset(id, "test", active), VERSION, slots);
    }

    private static JsonObject inventory(JsonObject body, UUID id) {
        return body.getAsJsonArray("inventories").asList().stream()
                .map(JsonElement::getAsJsonObject)
                .filter(i -> i.get("inventoryId").getAsString().equals(id.toString()))
                .findFirst()
                .orElseThrow();
    }

    private static JsonObject rowAt(JsonObject inventory, int slot) {
        return inventory.getAsJsonArray("entries").asList().stream()
                .map(JsonElement::getAsJsonObject)
                .filter(e -> e.get("slotIndex").getAsInt() == slot)
                .findFirst()
                .orElseThrow();
    }

    private static Set<UUID> ids(JsonObject i, String section) {
        var ids = new HashSet<UUID>();
        for (var e : i.getAsJsonArray(section))
            ids.add(uuid(e.getAsJsonObject(), "inventoryEntryId"));
        return ids;
    }

    @Test
    public void physicalSwapRetainsOwnerRowQuantityMetadataAndWholeBaselines() throws Exception {
        UUID sword = UUID.randomUUID();
        var a = row("BAG", 1, "sword", "equipment", sword, 1, CUSTOM);
        var extra = row("BAG", 2, "potion", "consumable", null, 3, "{}");
        var b = row("HOTBAR", 1, "potion", "consumable", null, 12, null);
        var bag = container("BAG", a, extra);
        var hot = container("HOTBAR", b);
        var v = view(List.of(bag, hot), List.of(), Map.of(sword, "sword"));
        var p = new InventoryStorePlan(v, UUID.randomUUID());
        p.move(BAG1, HOT1);
        var req = p.payload();
        var src = inventory(req, bag.id());
        var dst = inventory(req, hot.id());
        assertEquals(Set.of(a.id(), extra.id()), ids(src, "expectedEntries"));
        assertEquals(Set.of(b.id()), ids(dst, "expectedEntries"));
        assertEquals(Set.of(b.id(), extra.id()), ids(src, "entries"));
        assertEquals(Set.of(a.id()), ids(dst, "entries"));
        assertEquals(sword, uuid(rowAt(dst, 1), "instanceId"));
        assertEquals(CUSTOM, text(rowAt(dst, 1), "metadataJson"));
        assertEquals(VERSION, text(rowAt(dst, 1), "expectedUpdatedAt"));
        assertEquals(12, rowAt(src, 1).get("quantity").getAsLong());
        assertEquals("{}", text(rowAt(src, 2), "metadataJson"));
        assertEquals(Set.of("inventories"), req.keySet());
    }

    @Test
    public void stackingAndSplittingPreserveQuantityAndUseRepeatableNewIds() throws Exception {
        var a = row("BAG", 1, "potion", "consumable", null, 80, CUSTOM);
        var b = row("HOTBAR", 1, "potion", "consumable", null, 50, CUSTOM);
        var bag = container("BAG", a);
        var hot = container("HOTBAR", b);
        var v = view(List.of(bag, hot), List.of(), Map.of());
        assertTrue(v.canMerge(a, b));
        var plan = new InventoryStorePlan(v, UUID.randomUUID());
        plan.move(BAG1, HOT1);
        var req = plan.payload();
        assertEquals(66, rowAt(inventory(req, bag.id()), 1).get("quantity").getAsLong());
        assertEquals(64, rowAt(inventory(req, hot.id()), 1).get("quantity").getAsLong());
        var id = UUID.randomUUID();
        var one = new InventoryStorePlan(v, id);
        one.move(BAG1, new Slot("HOTBAR", 2));
        var first = one.payload();
        var two = new InventoryStorePlan(v, id);
        two.move(BAG1, new Slot("HOTBAR", 2));
        assertEquals(first, two.payload());
        var split = rowAt(inventory(first, hot.id()), 2);
        assertNull(text(split, "expectedUpdatedAt"));
        assertNotEquals(a.id(), uuid(split, "inventoryEntryId"));
        assertEquals(64, split.get("quantity").getAsInt());
        assertEquals(16, rowAt(inventory(first, bag.id()), 1).get("quantity").getAsInt());
    }

    @Test
    public void equippedAndPaperOverlayMoveInOneTransactionWithPresetUnchanged() throws Exception {
        var old = UUID.randomUUID();
        var replacement = UUID.randomUUID();
        var candidate = row("BAG", 1, "new-head", "equipment", replacement, 1, CUSTOM);
        var prior = row("EQUIP_SLOT", 2, "old-head", "equipment", old, 1, "{\"m\":5}");
        var pet =
                new Entry(
                        UUID.randomUUID(),
                        "EQUIP_SLOT",
                        7,
                        "pet",
                        "pet",
                        UUID.randomUUID(),
                        "PET",
                        1,
                        null,
                        VERSION);
        var bag = container("BAG", candidate);
        var holder = container("EQUIP_SLOT", prior, pet);
        var current = set(ACTIVE, true, Map.of(HEAD, old));
        var saved = set(PRESET, false, Map.of(HEAD, replacement));
        var v =
                view(
                        List.of(bag, holder),
                        List.of(current, saved),
                        Map.of(old, "old-head", replacement, "new-head"));
        var plan = new InventoryStorePlan(v, UUID.randomUUID());
        plan.preset(PRESET);
        var body = plan.payload();
        var b = inventory(body, bag.id());
        var h = inventory(body, holder.id());
        assertEquals(prior.id(), uuid(rowAt(b, 1), "inventoryEntryId"));
        assertEquals("{\"m\":5}", text(rowAt(b, 1), "metadataJson"));
        assertEquals(candidate.id(), uuid(rowAt(h, 2), "inventoryEntryId"));
        assertEquals(CUSTOM, text(rowAt(h, 2), "metadataJson"));
        assertEquals(pet.id(), uuid(rowAt(h, 7), "inventoryEntryId"));
        var l = body.getAsJsonArray("loadouts").get(0).getAsJsonObject();
        assertEquals(ACTIVE, uuid(l, "equipmentLoadoutId"));
        assertEquals(VERSION, text(l, "expectedUpdatedAt"));
        assertEquals(
                replacement,
                uuid(l.getAsJsonArray("slots").get(0).getAsJsonObject(), "equipmentInstanceId"));
        assertEquals(1, body.getAsJsonArray("loadouts").size());
        assertFalse(l.has("isActive"));
        var remove = new InventoryStorePlan(v, UUID.randomUUID());
        remove.move(HEAD, BAG2);
        var removed = remove.payload();
        assertEquals(prior.id(), uuid(rowAt(inventory(removed, bag.id()), 2), "inventoryEntryId"));
        assertEquals(Set.of(pet.id()), ids(inventory(removed, holder.id()), "entries"));
        assertTrue(
                removed.getAsJsonArray("loadouts")
                        .get(0)
                        .getAsJsonObject()
                        .getAsJsonArray("slots")
                        .isEmpty());
    }

    @Test
    public void wrongSlotAndUnownedPresetFailWithoutProposal() throws Exception {
        var charm = UUID.randomUUID();
        var locked = UUID.randomUUID();
        var a = row("BAG", 1, "charm", "equipment", charm, 1, null);
        var b = row("BAG", 2, "locked", "equipment", locked, 1, null);
        var v =
                view(
                        List.of(container("BAG", a, b)),
                        List.of(
                                set(ACTIVE, true, Map.of()),
                                set(PRESET, false, Map.of(HEAD, UUID.randomUUID()))),
                        Map.of(charm, "charm", locked, "locked"));
        assertThrows(
                IOException.class,
                () ->
                        new InventoryStorePlan(v, UUID.randomUUID())
                                .move(BAG1, new Slot("ACCESSORY", 1)));
        assertThrows(
                IOException.class,
                () -> new InventoryStorePlan(v, UUID.randomUUID()).move(BAG2, HEAD));
        assertThrows(
                IOException.class,
                () -> new InventoryStorePlan(v, UUID.randomUUID()).preset(PRESET));
        var ok = new InventoryStorePlan(v, UUID.randomUUID());
        ok.move(BAG1, new Slot("ACCESSORY", 4));
        assertEquals(
                charm,
                uuid(
                        ok.payload()
                                .getAsJsonArray("loadouts")
                                .get(0)
                                .getAsJsonObject()
                                .getAsJsonArray("slots")
                                .get(0)
                                .getAsJsonObject(),
                        "equipmentInstanceId"));
    }

    @Test
    public void equippingCompactsLaterBagRowsAndReturnsPreviousArmorAtTheEnd() throws Exception {
        UUID beforeId = UUID.randomUUID(), afterId = UUID.randomUUID();
        var first = row("BAG", 1, "potion", "consumable", null, 3, null);
        var selected = row("BAG", 2, "new-head", "equipment", afterId, 1, null);
        var after = row("BAG", 4, "potion", "consumable", null, 2, CUSTOM);
        var previous = row("EQUIP_SLOT", 2, "old-head", "equipment", beforeId, 1, CUSTOM);
        var bag = container("BAG", first, selected, after);
        var initial = view(List.of(bag, container("EQUIP_SLOT", previous)),
                List.of(set(ACTIVE, true, Map.of(HEAD, beforeId))),
                Map.of(beforeId, "old-head", afterId, "new-head"));

        var result = InventoryStore.moveLocal(initial, BAG2, HEAD, UUID.randomUUID());
        assertEquals(first.id(), result.entryAt(BAG1).id());
        assertEquals(after.id(), result.entryAt(BAG2).id());
        assertEquals(previous.id(), result.entryAt(new Slot("BAG", 3)).id());
        assertEquals(CUSTOM, result.entryAt(new Slot("BAG", 3)).metadata());
        assertEquals(afterId, result.equipped().getFirst().instanceId());
    }

    @Test
    public void nextBatchUsesConfirmedVersionsWhileTheWorkingRowsStayReadable() throws Exception {
        var first = row("BAG", 1, "potion", "consumable", null, 3, null);
        var second = row("BAG", 2, "potion", "consumable", null, 8, CUSTOM);
        var third = row("BAG", 3, "potion", "consumable", null, 2, null);
        var bag = container("BAG", first, second, third);
        var hotbar = container("HOTBAR");
        var start = view(List.of(bag, hotbar), List.of(), Map.of());
        var firstBatch = InventoryStore.moveLocal(start, BAG1, HOT1, UUID.randomUUID());
        var working = InventoryStore.moveLocal(firstBatch, BAG1, new Slot("HOTBAR", 2), UUID.randomUUID());
        var packet = InventoryStoreSnapshot.payload(start, firstBatch);
        assertEquals(second.id(), uuid(rowAt(inventory(packet, bag.id()), 1), "inventoryEntryId"));

        var response = new JsonObject();
        var parents = new JsonArray();
        for (var container : List.of(bag, hotbar)) {
            var parent = new JsonObject();
            parent.addProperty("inventoryId", container.id().toString());
            parent.addProperty("updatedAt", "confirmed");
            parents.add(parent);
        }
        var confirmedRows = new JsonArray();
        for (var item : List.of(first, second, third)) {
            var row = new JsonObject();
            row.addProperty("inventoryEntryId", item.id().toString());
            row.addProperty("updatedAt", "confirmed");
            row.addProperty("isDeleted", false);
            confirmedRows.add(row);
        }
        response.add("inventories", parents);
        response.add("entries", confirmedRows);
        var confirmed = InventoryStoreSnapshot.acknowledge(start, firstBatch, packet, response);
        var next = InventoryStoreSnapshot.payload(confirmed, working);

        assertEquals(VERSION, working.entryAt(new Slot("HOTBAR", 2)).updatedAt());
        assertEquals("confirmed", text(rowAt(inventory(next, hotbar.id()), 2), "expectedUpdatedAt"));
        assertEquals("confirmed", text(inventory(next, bag.id()), "expectedUpdatedAt"));
        assertEquals(third.id(), uuid(rowAt(inventory(next, bag.id()), 1), "inventoryEntryId"));
    }

    @Test
    public void discardPreviewLeavesTheSourceIntactAndOnlyTheChosenQuantityIsRemoved() throws Exception {
        var first = row("BAG", 1, "potion", "consumable", null, 9, CUSTOM);
        var selected = row("BAG", 2, "potion", "consumable", null, 4, null);
        var last = row("BAG", 3, "potion", "consumable", null, 1, CUSTOM);
        var initial = view(List.of(container("BAG", first, selected, last)), List.of(), Map.of());

        var result = InventoryStore.discard(initial, Map.of(first.id(), 2L, selected.id(), 4L));
        assertEquals(9, initial.row(first.id()).quantity());
        assertEquals(4, initial.row(selected.id()).quantity());
        assertEquals(7, result.row(first.id()).quantity());
        assertNull(result.row(selected.id()));
        assertEquals(last.id(), result.entryAt(BAG2).id());
    }

    @Test
    public void equipmentChangeAndOrbConsumptionShareTheSameSnapshot() throws Exception {
        UUID id = UUID.randomUUID();
        var resource = row("BAG", 1, "orb", "orb", null, 2, null);
        var gear = row("BAG", 2, "sword", "equipment", id, 1, null);
        var container = container("BAG", resource, gear);
        var individual = new JsonObject();
        individual.addProperty("equipmentInstanceId", id.toString());
        individual.addProperty("accountId", ACCOUNT.toString());
        individual.addProperty("itemId", "sword");
        individual.addProperty("enhanceLevel", 0);
        individual.addProperty("updatedAt", VERSION);
        var roll = new JsonObject();
        roll.addProperty("statRollId", UUID.randomUUID().toString());
        roll.addProperty("status", "DEFENSE");
        roll.addProperty("min", "2");
        roll.addProperty("max", "2");
        roll.addProperty("sortOrder", 0);
        var rolls = new JsonArray();
        rolls.add(roll);
        individual.add("statRolls", rolls);
        var source = view(List.of(container), List.of(), Map.of(id, "sword"))
                .withInstances(Map.of(id, individual));
        var enhanced = source.equipmentInstance(id);
        enhanced.addProperty("enhanceLevel", 1);
        var working = InventoryStore.discard(source, Map.of(resource.id(), 1L)).withEquipment(id, enhanced);
        var body = InventoryStoreSnapshot.payload(source, working);
        assertEquals(Set.of("inventories", "equipment"), body.keySet());
        assertEquals(1L, rowAt(inventory(body, container.id()), 1).get("quantity").getAsLong());
        var saved = body.getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertEquals(VERSION, text(saved, "expectedUpdatedAt"));
        assertEquals(id, uuid(saved, "equipmentInstanceId"));
        assertEquals(1, saved.get("enhanceLevel").getAsInt());
        assertFalse(saved.has("itemId"));
        assertFalse(saved.has("statRolls"));
        assertEquals(0, source.equipmentInstance(id).get("enhanceLevel").getAsInt());
        var ack = new JsonObject();
        var inventories = new JsonArray();
        inventories.add(confirmed("inventoryId", container.id()));
        ack.add("inventories", inventories);
        var entries = new JsonArray();
        for (var item : List.of(resource, gear)) {
            var row = confirmed("inventoryEntryId", item.id());
            row.addProperty("isDeleted", false);
            entries.add(row);
        }
        ack.add("entries", entries);
        var equipment = new JsonArray();
        equipment.add(confirmed("equipmentInstanceId", id));
        ack.add("equipment", equipment);
        var durable = InventoryStoreSnapshot.acknowledge(source, working, body, ack);
        assertEquals("confirmed", text(durable.equipmentInstance(id), "updatedAt"));
        assertEquals(rolls, durable.equipmentInstance(id).getAsJsonArray("statRolls"));
        assertEquals(1, durable.row(resource.id()).quantity());
        assertTrue(InventoryStoreSnapshot.payload(durable, working).isEmpty());
    }

    private static JsonObject confirmed(String idKey, UUID id) {
        var row = new JsonObject();
        row.addProperty(idKey, id.toString());
        row.addProperty("updatedAt", "confirmed");
        return row;
    }

    @Test
    public void localHotbarAndEquipmentChangesUpdateTheNormalAttackSource() throws Exception {
        UUID weapon = UUID.randomUUID();
        var item = row("BAG", 1, "sword", "equipment", weapon, 1, null);
        var instance = new JsonObject();
        instance.addProperty("equipmentInstanceId", weapon.toString());
        instance.addProperty("accountId", ACCOUNT.toString());
        instance.addProperty("itemId", "sword");
        instance.addProperty("durabilityMax", 4);
        instance.addProperty("durabilityValue", 3);
        instance.addProperty("updatedAt", VERSION);
        var view = view(List.of(container("BAG", item), container("HOTBAR")), List.of(), Map.of(weapon, "sword"))
                .withInstances(Map.of(weapon, instance));
        var character = new CharacterState(USER, ACCOUNT, "確認用", 0, 0, 10, 0, "test", "確認用", 1,
                0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(), List.of(), List.of(),
                new CharacterHealth(30, Map.of()));
        assertNull(view.project(character).combat().weapon(0));

        var held = InventoryStore.moveLocal(view, BAG1, HOT1, UUID.randomUUID());
        assertEquals(weapon, held.project(character).combat().weapon(0).instanceId());
        var broken = held.equipmentInstance(weapon);
        broken.addProperty("durabilityValue", 0);
        assertNull(held.withEquipment(weapon, broken).project(character).combat().weapon(0));
    }

    @Test
    public void retainedChangeCanUseNewVersionsAfterAnIndependentRowUpdate() throws Exception {
        var paying = row("BAG", 1, "potion", "consumable", null, 4, null);
        var unrelated = row("BAG", 2, "potion", "consumable", null, 8, CUSTOM);
        var bag = container("BAG", paying, unrelated);
        var baseline = view(List.of(bag), List.of(), Map.of());
        var local = InventoryStore.discard(baseline, Map.of(paying.id(), 1L));
        var editedRemotely = unrelated.at(BAG2, 10, unrelated.id()).withVersion("remote-row");
        var fresh = baseline.withContainers(Map.of("BAG", new Container(bag.id(), bag.type(),
                bag.capacity(), bag.metadata(), "remote-bag", List.of(paying.withVersion("remote-payer"), editedRemotely))));

        var rebased = InventoryStoreRebase.merge(baseline, local, fresh);
        assertEquals(3, rebased.contents().row(paying.id()).quantity());
        assertEquals(10, rebased.contents().row(unrelated.id()).quantity());
        assertEquals(8, local.row(unrelated.id()).quantity());
        var replacement = inventory(InventoryStoreSnapshot.payload(rebased.baseline(), rebased.contents()), bag.id());
        assertEquals("remote-bag", text(replacement, "expectedUpdatedAt"));
        assertEquals("remote-payer", text(rowAt(replacement, 1), "expectedUpdatedAt"));
        assertEquals("remote-row", text(rowAt(replacement, 2), "expectedUpdatedAt"));
    }

    @Test
    public void independentConsumesOfTheSameInventoryRowRemainInConflict() throws Exception {
        var row = row("BAG", 1, "potion", "consumable", null, 4, null);
        var bag = container("BAG", row);
        var baseline = view(List.of(bag), List.of(), Map.of());
        var local = InventoryStore.discard(baseline, Map.of(row.id(), 1L));
        var remote = row.at(BAG1, 3, row.id()).withVersion("remote-row");
        var latest = baseline.withContainers(Map.of("BAG", bag.withRows(List.of(remote))));

        assertThrows(IOException.class, () -> InventoryStoreRebase.merge(baseline, local, latest));
        assertEquals(3, local.row(row.id()).quantity());
        assertEquals(VERSION, local.row(row.id()).updatedAt());
        assertEquals("remote-row", latest.row(row.id()).updatedAt());
    }

    @Test
    public void independentRowsCannotBothClaimTheSamePreviouslyEmptySlot() throws Exception {
        var first = row("BAG", 1, "potion", "consumable", null, 4, null);
        var second = row("BAG", 2, "potion", "consumable", null, 8, CUSTOM);
        var bag = container("BAG", first, second);
        var hotbar = container("HOTBAR");
        var baseline = view(List.of(bag, hotbar), List.of(), Map.of());
        var firstShare = first.at(HOT1, 1, UUID.randomUUID());
        var secondShare = second.at(HOT1, 1, UUID.randomUUID()).withVersion("remote-row");
        var local = baseline.withContainers(Map.of(
                "BAG", bag.withRows(List.of(first.at(BAG1, 3, first.id()), second)),
                "HOTBAR", hotbar.withRows(List.of(firstShare))));
        var latest = baseline.withContainers(Map.of(
                "BAG", bag.withRows(List.of(first, second.at(BAG2, 7, second.id()))),
                "HOTBAR", hotbar.withRows(List.of(secondShare))));

        assertThrows(IOException.class, () -> InventoryStoreRebase.merge(baseline, local, latest));
        assertEquals(firstShare.id(), local.entryAt(HOT1).id());
        assertEquals(secondShare.id(), latest.entryAt(HOT1).id());
    }

    @Test
    public void aConfirmedMissingReceiptAllowsAReplacementSnapshotAfterAnIndependentEdit() throws Exception {
        var fixture = new StorageTransportFixture();
        var payment = fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 4);
        var other = fixture.addItem(Kind.BAG, 2, StorageTransportFixture.ORE, 8);
        var api = fixture.connect(temporary.newFolder().toPath());
        try {
            api.startCharacterRuntime();
            UUID lease = fixture.join(api);
            var definitions = StorageTransportFixture.masterData();
            definitions.refresh();
            var masters = definitions.snapshot();
            var store = new InventoryStore(api);
            var memory = new InventoryMemory();
            memory.initialize(store.load(fixture.playerId(), fixture.accountId(), masters));
            var baseline = memory.view();
            memory.replace(baseline, InventoryStore.discard(baseline, Map.of(payment, 1L)));
            fixture.updateQuantityOutsideSession(other, 10);

            memory.saveOne(store, lease, masters);

            var operations = fixture.postedSnapshotIds();
            assertEquals(2, operations.size());
            assertNotEquals(operations.get(0), operations.get(1));
            assertEquals(List.of(operations.getFirst()), fixture.probedSnapshotIds());
            assertEquals(1, fixture.commitCount());
            assertFalse(memory.dirty());
            assertEquals(3, memory.view().row(payment).quantity());
            assertEquals(10, memory.view().row(other).quantity());
            var stored = store.load(fixture.playerId(), fixture.accountId(), masters);
            assertEquals(3, stored.row(payment).quantity());
            assertEquals(10, stored.row(other).quantity());

            var afterRebase = memory.view();
            var secondConsume = InventoryStore.discard(afterRebase, Map.of(payment, 1L));
            memory.replace(afterRebase, secondConsume);
            fixture.updateQuantityOutsideSession(payment, 2);
            assertThrows(IOException.class, () -> memory.saveOne(store, lease, masters));
            assertThrows(IOException.class, () -> memory.saveOne(store, lease, masters));
            assertSame(secondConsume, memory.view());
            assertTrue(memory.blocked());
            assertTrue(memory.dirty());
            assertEquals(3, fixture.postCount());
            assertEquals(1, fixture.commitCount());
            String conflictedId = fixture.postedSnapshotIds().getLast();
            assertEquals(List.of(operations.getFirst(), conflictedId, conflictedId), fixture.probedSnapshotIds());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    @Test
    public void paperHeadIsArrayIndexTwoAndOtherNbtSurvivesByteForByte() throws Exception {
        UUID instance = UUID.randomUUID();
        var pdc =
                CompoundBinaryTag.builder()
                        .putString("astralrecord:equipment_instance_id", instance.toString())
                        .build();
        var custom = CompoundBinaryTag.builder().put("PublicBukkitValues", pdc).build();
        var components = CompoundBinaryTag.builder().put("minecraft:custom_data", custom).build();
        var nbt = CompoundBinaryTag.builder().put("components", components).build();
        var bytes = new ByteArrayOutputStream();
        BinaryTagIO.writer().write(nbt, bytes, BinaryTagIO.Compression.GZIP);
        byte[] head = bytes.toByteArray();
        byte[] various = {7, 9, 3};
        var in = encode(new byte[][] {various, {}, head, {}, various, {}, {}, {}});
        var result = InventoryStorePaperMetadata.remove(in, HEAD.mirror().index(), instance);
        assertEquals(encode(new byte[][] {various, {}, {}, {}, various, {}, {}, {}}), result);
        assertThrows(
                IOException.class,
                () -> InventoryStorePaperMetadata.remove(in, 2, UUID.randomUUID()));
    }

    private static String encode(byte[][] slots) throws IOException {
        var b = new ByteArrayOutputStream();
        var out = new DataOutputStream(b);
        out.writeByte(1);
        out.writeInt(slots.length);
        for (byte[] slot : slots) {
            out.writeInt(slot.length);
            out.write(slot);
        }
        var j = new JsonObject();
        j.addProperty("format", "bukkit_inventory_nbt_v1");
        j.addProperty("contents", Base64.getEncoder().encodeToString(b.toByteArray()));
        j.addProperty("extra", "keep");
        return j.toString();
    }
}
