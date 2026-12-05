package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.feature.skill.disk.CastDiskSettings;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class CastDiskInventoryPlanTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final UUID ACCOUNT = UUID.fromString("00000000-0000-0000-0000-000000000012");
    private static final UUID INVENTORY = UUID.fromString("00000000-0000-0000-0000-000000000013");
    private static final UUID ROW = UUID.fromString("00000000-0000-0000-0000-000000000014");
    private static final UUID INSTANCE = UUID.fromString("00000000-0000-0000-0000-000000000015");
    private static final String BEFORE = "2026-12-05T01:02:03.1234567Z";
    private static final String AFTER = "2026-12-05T01:02:03.1234568Z";
    private static final String METADATA = "{\"enchantAppearance\":{\"tint\":7},\"castDisk\":{\"actionSlot\":1}}";

    @Test
    public void plansOnlyTheExistingVersionedHotbarRow() throws IOException {
        var current = disk(INSTANCE, 3);
        var context = view(current, "SKILL_CAST_DISK");
        assertEquals(current, InventoryStore.requireCastDisk(context, PLAYER, ACCOUNT, current));
        String metadata = new CastDiskSettings(10, 5).write(current.metadata());
        JsonObject plan = InventoryStorePlan.castDiskMetadataPayload(context.containers.get("HOTBAR"), current, metadata);
        assertEquals(1, plan.size());
        var inventory = plan.getAsJsonArray("inventories").get(0).getAsJsonObject();
        assertEquals(INVENTORY.toString(), inventory.get("inventoryId").getAsString());
        assertEquals("DELTA", inventory.get("entryMode").getAsString());
        assertFalse(inventory.has("metadataDirty"));
        assertEquals(1, inventory.getAsJsonArray("entries").size());
        assertEquals(1, inventory.getAsJsonArray("expectedEntries").size());
        var row = inventory.getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals(ROW.toString(), row.get("inventoryEntryId").getAsString());
        assertEquals(INSTANCE.toString(), row.get("instanceId").getAsString());
        assertEquals("EQUIPMENT", row.get("instanceType").getAsString());
        assertEquals(3, row.get("slotIndex").getAsInt());
        assertEquals(1, row.get("quantity").getAsInt());
        assertEquals(BEFORE, row.get("expectedUpdatedAt").getAsString());
        assertEquals(7, JsonParser.parseString(row.get("metadataJson").getAsString()).getAsJsonObject()
                .getAsJsonObject("enchantAppearance").get("tint").getAsInt());
    }

    @Test
    public void rejectsChangedOwnerSlotIndividualOrUnavailableActionSlotBeforeSending() throws IOException {
        var current = disk(INSTANCE, 3);
        var context = view(current, "SKILL_CAST_DISK");
        assertThrows(IOException.class, () -> InventoryStore.requireCastDisk(context, PLAYER, UUID.randomUUID(), current));
        assertThrows(IOException.class, () -> InventoryStore.requireCastDisk(context, PLAYER, ACCOUNT, disk(INSTANCE, 9)));
        assertThrows(IOException.class, () -> InventoryStore.requireCastDisk(context, PLAYER, ACCOUNT, disk(UUID.randomUUID(), 3)));
        assertThrows(IOException.class, () -> InventoryStore.requireCastDisk(view(current, "DODGE_CAST_DISK"), PLAYER, ACCOUNT, current));
        var fixture = new StorageTransportFixture();
        var store = new InventoryStore(fixture.connect(temp.getRoot().toPath()));
        assertThrows(InventoryStore.InvalidMove.class, () -> store.saveCastDiskSettings(context, PLAYER, ACCOUNT,
                UUID.randomUUID(), UUID.randomUUID(), current, new CastDiskSettings(9, 5), 8));
        assertEquals(0, fixture.postCount());
    }

    @Test
    public void rejectsAnAcknowledgementForADeletedOrUnchangedOrDifferentRow() throws IOException {
        var current = disk(INSTANCE, 3);
        var container = view(current, "SKILL_CAST_DISK").containers.get("HOTBAR");
        InventoryStore.requireCastDiskAcknowledgement(container, current, acknowledgement(ROW, AFTER, false));
        assertThrows(IOException.class, () -> InventoryStore.requireCastDiskAcknowledgement(container, current, acknowledgement(ROW, AFTER, true)));
        assertThrows(IOException.class, () -> InventoryStore.requireCastDiskAcknowledgement(container, current, acknowledgement(ROW, BEFORE, false)));
        assertThrows(IOException.class, () -> InventoryStore.requireCastDiskAcknowledgement(container, current, acknowledgement(UUID.randomUUID(), AFTER, false)));
    }

    private static Entry disk(UUID instance, int slot) {
        return new Entry(ROW, "HOTBAR", slot, "20a00067", "equipment", instance, "EQUIPMENT", 1, METADATA, BEFORE);
    }

    private static View view(Entry disk, String tag) throws IOException {
        var master = JsonParser.parseString("""
                {"id":"20a00067","category":"equipment","equipment":{"slot":"TOOL","tag":"%s"}}
                """.formatted(tag)).getAsJsonObject();
        var other = new Entry(UUID.randomUUID(), "HOTBAR", 5, "weapon", "equipment",
                UUID.randomUUID(), "EQUIPMENT", 1, null, BEFORE);
        var container = new Container(INVENTORY, "HOTBAR", 10, "{\"keep\":true}", BEFORE, List.of(disk, other));
        return new View(PLAYER, ACCOUNT, 5, 1, "adventurer", ignored -> master, Map.of("HOTBAR", container),
                Map.of(), Map.of(), 18);
    }

    private static JsonObject acknowledgement(UUID row, String version, boolean deleted) {
        return JsonParser.parseString("""
                {"inventories":[{"inventoryId":"%s","updatedAt":"%s"}],
                 "entries":[{"inventoryEntryId":"%s","updatedAt":"%s","isDeleted":%b}]}
                """.formatted(INVENTORY, version, row, version, deleted)).getAsJsonObject();
    }
}
