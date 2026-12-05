package dev.astralrecord.dev2.feature.skill.disk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import java.io.IOException;
import java.util.UUID;
import org.junit.Test;

public final class CastDiskDurabilityTest {
    private static final UUID ACCOUNT = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final UUID INSTANCE = UUID.fromString("00000000-0000-0000-0000-000000000012");
    private static final String BEFORE = "2026-12-05T01:02:03.1234567Z";
    private static final String AFTER = "2026-12-05T01:02:03.1234568Z";
    private final InventoryStore.Entry disk = new InventoryStore.Entry(UUID.randomUUID(), "HOTBAR", 3, "20a00067",
            "equipment", INSTANCE, "EQUIPMENT", 1, "{\"castDisk\":{\"actionSlot\":9}}", BEFORE);

    @Test
    public void savesAnExistingIndividualWithTheOtherEquipmentFieldsPreserved() throws IOException {
        var instance = instance();
        var plan = CastDiskDurability.prepare(ACCOUNT, disk, instance, master("SKILL_CAST_DISK"));
        assertEquals(0, plan.remaining());
        var equipment = plan.body().getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertEquals(INSTANCE.toString(), equipment.get("equipmentInstanceId").getAsString());
        assertEquals(BEFORE, equipment.get("expectedUpdatedAt").getAsString());
        assertFalse(equipment.has("nexusOrigin"));
        assertFalse(equipment.has("itemId"));
        for (var field : new String[]{"enhanceLevel", "runeMaxSlots", "transcendenceRank", "durabilityMax", "isProtected", "statRolls"}) {
            assertEquals(instance.get(field), equipment.get(field));
        }
        assertEquals("spell_strength", equipment.getAsJsonArray("enchants").get(0).getAsJsonObject()
                .get("effectId").getAsString());
        assertEquals("20r00001", equipment.getAsJsonArray("runes").get(0).getAsJsonObject()
                .get("itemId").getAsString());
        assertEquals(0, equipment.get("durabilityValue").getAsInt());
        assertEquals(1, instance.get("durabilityValue").getAsInt());
        assertEquals(0, plan.save(request -> {
            assertEquals(plan.body(), request);
            return ack(ACCOUNT, INSTANCE, AFTER);
        }));
    }

    @Test
    public void rejectsAnotherIndividualAndAnUnconfirmedOrStaleWrite() throws IOException {
        var plan = CastDiskDurability.prepare(ACCOUNT, disk, instance(), master("SKILL_CAST_DISK"));
        assertThrows(IOException.class, () -> plan.requireAcknowledgement(ack(ACCOUNT, INSTANCE, BEFORE)));
        assertThrows(IOException.class, () -> plan.requireAcknowledgement(ack(ACCOUNT, UUID.randomUUID(), AFTER)));
        assertThrows(IOException.class, () -> plan.requireAcknowledgement(ack(UUID.randomUUID(), INSTANCE, AFTER)));
        var otherOwner = instance();
        otherOwner.addProperty("accountId", UUID.randomUUID().toString());
        assertThrows(IOException.class, () -> CastDiskDurability.prepare(ACCOUNT, disk, otherOwner, master("SKILL_CAST_DISK")));
        assertThrows(IOException.class, () -> CastDiskDurability.prepare(ACCOUNT, disk, instance(), master("DODGE_CAST_DISK")));
        var mismatchedRune = instance();
        mismatchedRune.getAsJsonArray("runes").get(0).getAsJsonObject().addProperty("equipmentInstanceId", UUID.randomUUID().toString());
        assertThrows(IOException.class, () -> CastDiskDurability.prepare(ACCOUNT, disk, mismatchedRune, master("SKILL_CAST_DISK")));
    }

    private static JsonObject master(String tag) {
        return JsonParser.parseString("""
                {"id":"20a00067","category":"equipment","equipment":{"tag":"%s","slot":"TOOL",
                 "durability":{"consume":2}}}
                """.formatted(tag)).getAsJsonObject();
    }

    private static JsonObject instance() {
        return JsonParser.parseString("""
                {"accountId":"%s","equipmentInstanceId":"%s","itemId":"20a00067","updatedAt":"%s",
                 "durabilityMax":200,"durabilityValue":1,"enhanceLevel":4,"runeMaxSlots":2,"transcendenceRank":3,
                 "isProtected":true,"nexusOrigins":["unrelated"],
                 "statRolls":[{"statRollId":"00000000-0000-0000-0000-000000000023","status":"VIT",
                               "min":"2.1","max":"2.6","sortOrder":0}],
                 "enchants":[{"enchantId":"00000000-0000-0000-0000-000000000024","equipmentInstanceId":"%s",
                              "slotIndex":0,"enchantMasterId":"ench_test","effectId":"spell_strength","status":"INT",
                              "type":"ADD","isLocked":true,"value":2.4}],
                 "runes":[{"runeId":"00000000-0000-0000-0000-000000000025","equipmentInstanceId":"%s",
                            "slotIndex":0,"itemId":"20r00001"}]}
                """.formatted(ACCOUNT, INSTANCE, BEFORE, INSTANCE, INSTANCE)).getAsJsonObject();
    }

    private static JsonObject ack(UUID account, UUID instance, String version) {
        return JsonParser.parseString("""
                {"accountId":"%s","equipment":[{"equipmentInstanceId":"%s","updatedAt":"%s"}]}
                """.formatted(account, instance, version)).getAsJsonObject();
    }
}
