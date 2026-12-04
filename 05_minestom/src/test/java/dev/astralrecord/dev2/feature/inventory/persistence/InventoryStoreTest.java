package dev.astralrecord.dev2.feature.inventory.persistence;

import static dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.*;
import static org.junit.Assert.*;

import com.google.gson.*;
import java.io.*;
import java.util.*;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import org.junit.Test;

public class InventoryStoreTest {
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
            g.addProperty("tag", item.equals("charm") ? "CHARM" : "");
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
