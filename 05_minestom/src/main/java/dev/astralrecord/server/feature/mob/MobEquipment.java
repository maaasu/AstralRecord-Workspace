package dev.astralrecord.server.feature.mob;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.ArmorTrim;

/** マスタの表示用装備を通常Mobと挑戦Mobに共通で適用する。 */
record MobEquipment(Map<EquipmentSlot, ItemStack> slots) {
    static final MobEquipment EMPTY = new MobEquipment(Map.of());

    private static final Map<String, EquipmentSlot> NAMES = Map.of(
            "mainHand", EquipmentSlot.MAIN_HAND, "offHand", EquipmentSlot.OFF_HAND,
            "helmet", EquipmentSlot.HELMET, "chestplate", EquipmentSlot.CHESTPLATE,
            "leggings", EquipmentSlot.LEGGINGS, "boots", EquipmentSlot.BOOTS);

    MobEquipment { slots = Map.copyOf(slots); }

    static MobEquipment from(JsonObject source) {
        if (!(source.get("equipment") instanceof JsonObject equipment)) return EMPTY;
        var result = new EnumMap<EquipmentSlot, ItemStack>(EquipmentSlot.class);
        var trim = trim(equipment);
        NAMES.forEach((id, slot) -> {
            var key = key(equipment, id);
            var material = key == null ? null : Material.fromKey(key);
            if (material == null || material == Material.AIR) return;
            // 最大HPや防御等はMobマスタで決まる。装備のバニラ属性は加算しない。
            var stack = ItemStack.of(material).without(DataComponents.ATTRIBUTE_MODIFIERS);
            if (trim != null && slot.isArmor()) stack = stack.with(DataComponents.TRIM, trim);
            result.put(slot, stack);
        });
        return result.isEmpty() ? EMPTY : new MobEquipment(result);
    }

    void project(CombatMob mob) { slots.forEach(mob::setEquipment); }

    private static ArmorTrim trim(JsonObject equipment) {
        if (!(equipment.get("trim") instanceof JsonObject value)) return null;
        var material = key(value, "material");
        var pattern = key(value, "pattern");
        if (material == null || pattern == null) return null;
        var materialRef = MinecraftServer.getTrimMaterialRegistry().getKey(material);
        var patternRef = MinecraftServer.getTrimPatternRegistry().getKey(pattern);
        return materialRef == null || patternRef == null ? null : new ArmorTrim(materialRef, patternRef);
    }

    private static Key key(JsonObject row, String field) {
        if (!(row.get(field) instanceof JsonPrimitive value) || !value.isString()) return null;
        String normalized = value.getAsString().strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) return null;
        try {
            return Key.key(normalized);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
