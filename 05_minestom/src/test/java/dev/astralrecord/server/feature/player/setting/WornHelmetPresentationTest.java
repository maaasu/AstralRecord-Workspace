package dev.astralrecord.server.feature.player.setting;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.core.ServerResourcePack;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.NetworkBuffer;
import net.minestom.server.network.packet.server.play.EntityEquipmentPacket;
import net.minestom.server.network.packet.server.play.SetCursorItemPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.network.packet.server.play.SetSlotPacket;
import net.minestom.server.network.packet.server.play.WindowItemsPacket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class WornHelmetPresentationTest {
    private static final String SHA1 = "0123456789abcdef0123456789abcdef01234567";
    private static final int MOSS_HELMET_CMD = 220462;
    private static final int MOSS_PLATE_CMD = 220463;

    @BeforeAll
    static void initMinestom() {
        if (MinecraftServer.process() == null) {
            MinecraftServer.init();
        }
    }

    @Test
    void parsesValidWornHelmetModelsAndRejectsMalformedArrays() {
        assertEquals(Set.of(1), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[1]")));
        assertEquals(Set.of(16777215), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[16777215]")));
        assertEquals(Set.of(220009, 220462),
                ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[220009, 220462]")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[]")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(null));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("{}")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[0]")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[-1]")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[16777216]")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[100000000]")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[220462, 220462]")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[220462.5]")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[220462.0]")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[1e5]")));
        assertEquals(Set.of(), ServerResourcePack.parseWornHelmetModels(JsonParser.parseString("[\"220462\"]")));
    }

    @Test
    void featuresAndPackExposeWornHelmetModelsOnlyForMatchingSha1() throws IOException {
        JsonArray models = new JsonArray();
        models.add(220009);
        models.add(MOSS_HELMET_CMD);

        JsonObject published = new JsonObject();
        published.addProperty("sha1", SHA1);
        published.add("wornHelmetModels", models);

        var matching = ServerResourcePack.features(SHA1, published);
        assertEquals(Set.of(220009, MOSS_HELMET_CMD), matching.wornHelmetModels());
        assertTrue(ServerResourcePack.features("ffffffffffffffffffffffffffffffffffffffff", published)
                .wornHelmetModels().isEmpty());

        JsonObject packConfig = new JsonObject();
        packConfig.addProperty("url", "https://example.invalid/pack.zip");
        packConfig.addProperty("sha1", SHA1);
        packConfig.add("published_features", published);
        assertEquals(Set.of(220009, MOSS_HELMET_CMD), new ServerResourcePack(packConfig).wornHelmetModels());
        assertEquals(Set.of(220009, MOSS_HELMET_CMD), new ServerResourcePack(packConfig, matching).wornHelmetModels());

        JsonObject otherPack = new JsonObject();
        otherPack.addProperty("url", "https://example.invalid/other.zip");
        otherPack.addProperty("sha1", "ffffffffffffffffffffffffffffffffffffffff");
        assertTrue(new ServerResourcePack(otherPack, matching).wornHelmetModels().isEmpty());
    }

    @Test
    void stripsAssetIdOnlyForMatchingJavaLeatherHelmetWithArmorVisible() {
        var helmet = leatherArmor(Material.LEATHER_HELMET, MOSS_HELMET_CMD, "astralrecord:moss_mail");
        var unknownHelmet = leatherArmor(Material.LEATHER_HELMET, 999999, "astralrecord:moss_mail");
        var chest = leatherArmor(Material.LEATHER_CHESTPLATE, MOSS_HELMET_CMD, "astralrecord:moss_mail");
        var plate = leatherArmor(Material.LEATHER_CHESTPLATE, MOSS_PLATE_CMD, "astralrecord:moss_mail");
        Set<Integer> supported = Set.of(MOSS_HELMET_CMD);

        var equipment = new EntityEquipmentPacket(7, Map.of(
                EquipmentSlot.HELMET, helmet,
                EquipmentSlot.CHESTPLATE, chest));
        var javaVisible = (EntityEquipmentPacket) PlayerSettingPresentation.render(
                equipment, false, false, false, supported);
        var renderedHelmet = javaVisible.equipments().get(EquipmentSlot.HELMET);
        assertNotNull(renderedHelmet.get(DataComponents.EQUIPPABLE));
        assertEquals(EquipmentSlot.HELMET, renderedHelmet.get(DataComponents.EQUIPPABLE).slot());
        assertNull(renderedHelmet.get(DataComponents.EQUIPPABLE).assetId());
        assertEquals("astralrecord:moss_mail",
                javaVisible.equipments().get(EquipmentSlot.CHESTPLATE).get(DataComponents.EQUIPPABLE).assetId());

        // Verify wire round-trip handles null assetId cleanly.
        NetworkBuffer buffer = NetworkBuffer.resizableBuffer();
        EntityEquipmentPacket.SERIALIZER.write(buffer, javaVisible);
        EntityEquipmentPacket decoded = EntityEquipmentPacket.SERIALIZER.read(buffer);
        var decodedHelmet = decoded.equipments().get(EquipmentSlot.HELMET);
        assertNotNull(decodedHelmet.get(DataComponents.EQUIPPABLE));
        assertNull(decodedHelmet.get(DataComponents.EQUIPPABLE).assetId());

        // Non-leather helmets, unsupported models, and Bedrock viewers keep assetId unchanged.
        var ironHelmet = leatherArmor(Material.IRON_HELMET, MOSS_HELMET_CMD, "astralrecord:moss_mail");
        var ironPacket = new EntityEquipmentPacket(7, Map.of(EquipmentSlot.HELMET, ironHelmet));
        assertSame(ironPacket, PlayerSettingPresentation.render(ironPacket, false, false, false, supported));
        var unknownPacket = new EntityEquipmentPacket(7, Map.of(EquipmentSlot.HELMET, unknownHelmet));
        assertSame(unknownPacket, PlayerSettingPresentation.render(unknownPacket, false, false, false, supported));
        assertSame(equipment, PlayerSettingPresentation.render(equipment, false, false, true, supported));

        // Armor hidden removes EQUIPPABLE for Java and sets Bedrock's hidden flag.
        var javaHidden = (EntityEquipmentPacket) PlayerSettingPresentation.render(
                equipment, true, false, false, supported);
        assertNull(javaHidden.equipments().get(EquipmentSlot.HELMET).get(DataComponents.EQUIPPABLE));
        var bedrockHidden = (EntityEquipmentPacket) PlayerSettingPresentation.render(
                equipment, true, false, true, supported);
        assertNull(bedrockHidden.equipments().get(EquipmentSlot.HELMET).get(DataComponents.EQUIPPABLE));
        assertEquals(List.of(true),
                bedrockHidden.equipments().get(EquipmentSlot.HELMET).get(DataComponents.CUSTOM_MODEL_DATA).flags());

        // Window, slot, player inventory slot, and cursor packets all apply the same rule.
        var window = (WindowItemsPacket) PlayerSettingPresentation.render(
                new WindowItemsPacket((byte) 0, 1, List.of(helmet, plate), helmet),
                false, false, false, supported);
        assertNull(window.items().getFirst().get(DataComponents.EQUIPPABLE).assetId());
        assertEquals("astralrecord:moss_mail", window.items().get(1).get(DataComponents.EQUIPPABLE).assetId());
        assertNull(window.carriedItem().get(DataComponents.EQUIPPABLE).assetId());

        var windowNoop = new WindowItemsPacket((byte) 0, 1, List.of(plate), ItemStack.AIR);
        assertSame(windowNoop, PlayerSettingPresentation.render(windowNoop, false, false, false, supported));

        var windowCursorOnly = (WindowItemsPacket) PlayerSettingPresentation.render(
                new WindowItemsPacket((byte) 0, 1, List.of(plate), helmet),
                false, false, false, supported);
        assertEquals("astralrecord:moss_mail", windowCursorOnly.items().getFirst().get(DataComponents.EQUIPPABLE).assetId());
        assertNull(windowCursorOnly.carriedItem().get(DataComponents.EQUIPPABLE).assetId());

        var slot = (SetSlotPacket) PlayerSettingPresentation.render(
                new SetSlotPacket((byte) 0, 1, (short) 5, helmet), false, false, false, supported);
        assertNull(slot.itemStack().get(DataComponents.EQUIPPABLE).assetId());

        var invSlot = (SetPlayerInventorySlotPacket) PlayerSettingPresentation.render(
                new SetPlayerInventorySlotPacket(39, helmet), false, false, false, supported);
        assertNull(invSlot.itemStack().get(DataComponents.EQUIPPABLE).assetId());

        var cursor = (SetCursorItemPacket) PlayerSettingPresentation.render(
                new SetCursorItemPacket(helmet), false, false, false, supported);
        assertNull(cursor.itemStack().get(DataComponents.EQUIPPABLE).assetId());
    }

    private static ItemStack leatherArmor(Material material, int cmd, String assetId) {
        var base = ItemStack.of(material);
        var equippable = base.get(DataComponents.EQUIPPABLE);
        assertNotNull(equippable);
        return base
                .with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of((float) cmd), List.of(), List.of(), List.of()))
                .with(DataComponents.EQUIPPABLE, equippable.withAssetId(assetId));
    }
}
