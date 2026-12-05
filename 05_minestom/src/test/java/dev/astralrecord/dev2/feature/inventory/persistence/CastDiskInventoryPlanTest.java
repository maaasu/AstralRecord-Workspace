package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.disk.CastDiskSettings;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public final class CastDiskInventoryPlanTest {
    private static final UUID PLAYER = new UUID(0, 11);
    private static final UUID ACCOUNT = new UUID(0, 12);
    private static final UUID INVENTORY = new UUID(0, 13);
    private static final UUID ROW = new UUID(0, 14);
    private static final UUID INSTANCE = new UUID(0, 15);
    private static final String BEFORE = "2026-12-05T01:02:03.1234567Z";
    private static final String METADATA = "{\"enchantAppearance\":{\"tint\":7},\"castDisk\":{\"actionSlot\":1}}";

    @BeforeClass public static void init() { MinecraftServer.init(); }

    @Test public void projectsSettingsAndInstanceWithoutLosingUnrelatedRowChanges() throws IOException {
        var disk = disk(INSTANCE, 3);
        var baseline = view(disk, "SKILL_CAST_DISK");
        var holder = baseline.container("HOTBAR");
        var other = holder.rows().get(1);
        var moved = other.at(new InventoryStore.Slot("HOTBAR", 8), other.quantity(), other.id());
        var draft = baseline.withContainers(Map.of("HOTBAR", holder.withRows(List.of(disk, moved))));
        var configured = InventoryStore.configureSkillDisk(draft, disk, new CastDiskSettings(10, 5), 12);

        assertEquals(8, configured.row(other.id()).slot().intValue());
        assertEquals(METADATA, baseline.row(ROW).metadata());
        var projected = configured.project(character()).hotbar().get(3);
        assertEquals(new CastDiskSettings(10, 5), CastDiskSettings.read(projected.metadata()));
        assertEquals(INSTANCE.toString(), projected.instance().get("equipmentInstanceId").getAsString());
        assertEquals(7, JsonParser.parseString(projected.metadata()).getAsJsonObject()
                .getAsJsonObject("enchantAppearance").get("tint").getAsInt());

        var payload = InventoryStoreSnapshot.payload(baseline, configured);
        var inventory = payload.getAsJsonArray("inventories").get(0).getAsJsonObject();
        assertEquals(INVENTORY.toString(), inventory.get("inventoryId").getAsString());
        assertEquals(BEFORE, inventory.get("expectedUpdatedAt").getAsString());
        assertEquals(2, inventory.getAsJsonArray("entries").size());
        assertFalse(payload.has("equipment"));
    }

    @Test public void rejectsStaleOrWrongDiskAndLockedActionSlots() throws IOException {
        var disk = disk(INSTANCE, 3);
        var context = view(disk, "SKILL_CAST_DISK");
        var desired = new CastDiskSettings(7, 5);
        assertThrows(IOException.class, () -> InventoryStore.configureSkillDisk(context, disk(INSTANCE, 9), desired, 8));
        assertThrows(IOException.class, () -> InventoryStore.configureSkillDisk(context, disk(UUID.randomUUID(), 3), desired, 8));
        assertThrows(IOException.class, () -> InventoryStore.configureSkillDisk(view(disk, "DODGE_CAST_DISK"), disk, desired, 8));
        assertThrows(InventoryStore.InvalidMove.class, () -> InventoryStore.configureSkillDisk(context, disk,
                new CastDiskSettings(9, 5), 8));
    }

    @Test public void onlySuccessfulCompletionWearsLocalDiskAndSavesTheEquipmentDelta() throws IOException {
        var disk = disk(INSTANCE, 3);
        var baseline = view(disk, "SKILL_CAST_DISK");
        var visible = new AtomicReference<>(baseline);
        var caster = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public java.net.SocketAddress getRemoteAddress() {
                return new java.net.InetSocketAddress("127.0.0.1", 0);
            }
        }, new GameProfile(PLAYER, "fixture"));
        var definition = new SkillDefinition(JsonParser.parseString("{\"id\":\"fixture\",\"name\":\"fixture\"}").getAsJsonObject());
        var resolved = definition.resolve(new CharacterState.Skill("fixture", 1), ignored -> null);
        var casting = new SkillCasting();
        java.util.function.Consumer<SkillCasting.Result> wear = result -> {
            if (result != SkillCasting.Result.ACCEPTED) return;
            try {
                visible.set(InventoryStore.wearSkillDisk(visible.get(), disk));
            } catch (IOException invalid) {
                throw new UncheckedIOException(invalid);
            }
        };
        assertEquals(SkillCasting.Result.FAILED,
                casting.start(caster, definition, resolved, Map.of(), () -> true, () -> new SkillEffects.Execution(false, 0), wear));
        assertSame(baseline, visible.get());
        assertEquals(SkillCasting.Result.ACCEPTED,
                casting.start(caster, definition, resolved, Map.of(), () -> true, () -> new SkillEffects.Execution(true, 0), wear));
        assertEquals(1, visible.get().equipmentInstance(INSTANCE).get("durabilityValue").getAsInt());
        assertEquals(3, baseline.equipmentInstance(INSTANCE).get("durabilityValue").getAsInt());
        var payload = InventoryStoreSnapshot.payload(baseline, visible.get());
        assertEquals(1, payload.size());
        var equipment = payload.getAsJsonArray("equipment").get(0).getAsJsonObject();
        assertEquals(INSTANCE.toString(), equipment.get("equipmentInstanceId").getAsString());
        assertEquals(BEFORE, equipment.get("expectedUpdatedAt").getAsString());
        assertEquals(1, equipment.get("durabilityValue").getAsInt());
        assertEquals(4, equipment.get("enhanceLevel").getAsInt());
    }

    private static CharacterState character() {
        return new CharacterState(PLAYER, ACCOUNT, "fixture", 1, 0, 5, 0, "adventurer", "fixture",
                1, 0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(), List.of(), List.of(),
                new CharacterHealth(30, Map.of()));
    }

    private static Entry disk(UUID instance, int slot) {
        return new Entry(ROW, "HOTBAR", slot, "20a00067", "equipment", instance, "EQUIPMENT", 1, METADATA, BEFORE);
    }

    private static View view(Entry disk, String tag) throws IOException {
        var master = JsonParser.parseString("""
                {"id":"20a00067","category":"equipment","name":"fixture","icon":"PAPER",
                 "equipment":{"slot":"TOOL","tag":"%s","durability":{"consume":2}}}
                """.formatted(tag)).getAsJsonObject();
        var instance = JsonParser.parseString("""
                {"accountId":"%s","equipmentInstanceId":"%s","itemId":"20a00067","updatedAt":"%s",
                 "durabilityMax":50,"durabilityValue":3,"enhanceLevel":4,"runeMaxSlots":1,"transcendenceRank":2,
                 "statRolls":[],"enchants":[],"runes":[]}
                """.formatted(ACCOUNT, INSTANCE, BEFORE)).getAsJsonObject();
        var other = new Entry(UUID.randomUUID(), "HOTBAR", 5, "fixture_weapon", "equipment",
                UUID.randomUUID(), "EQUIPMENT", 1, null, BEFORE);
        var container = new Container(INVENTORY, "HOTBAR", 10, "{\"keep\":true}", BEFORE, List.of(disk, other));
        return new View(PLAYER, ACCOUNT, 5, 1, "adventurer", id -> id.equals("20a00067") ? master : null,
                Map.of("HOTBAR", container), Map.of(), Map.of(), 18).withInstances(Map.of(INSTANCE, instance));
    }
}
