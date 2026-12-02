package io.github.maaasu.astralRecord.shared.gui;

import io.github.maaasu.astralRecord.feature.item.model.ItemEquipment;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.infrastructure.util.MaterialNameResolver;
import io.github.maaasu.astralRecord.shared.masterdata.tag.MasterTagIds;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/** 装備条件不足と破損の両方に使用する、装備種別ごとのアイコンです。 */
enum EquipmentUnavailableIcon {
    SWORD, HAMMER, SPEAR, BOW, SHORTBOW, LONGBOW, WAND, STAFF,
    FISHING_ROD, PICKAXE, AXE, HOE,
    HELMET, CHESTPLATE, LEGGINGS, BOOTS,
    AMULET, CHARM, TALISMAN, CORE, RELIC,
    OFFHAND, SKILLBOOK, SPECIAL_TOOL, GENERIC;

    /** 装備枠と用途タグを優先し、旧マスターのタグなし装備はアイコン素材から分類します。 */
    static EquipmentUnavailableIcon resolve(ItemEquipment equipment, String iconName) {
        ItemEquipmentSlot slot = equipment.getSlot();
        return switch (slot == null ? ItemEquipmentSlot.UNKNOWN : slot) {
            case HEAD -> HELMET;
            case CHEST -> CHESTPLATE;
            case LEGS -> LEGGINGS;
            case FEET -> BOOTS;
            case SUBWEAPON -> OFFHAND;
            case SKILLBOOK -> SKILLBOOK;
            case WEAPON, TOOL, ACCESSORY, UNKNOWN -> {
                EquipmentUnavailableIcon tagged = fromTag(equipment.getTag());
                yield tagged != null ? tagged : fromMaterial(MaterialNameResolver.match(iconName),
                    slot == ItemEquipmentSlot.TOOL ? SPECIAL_TOOL : GENERIC);
            }
        };
    }

    /** 配布パックの台帳から選ぶ役割名を返します。 */
    String role(boolean broken) {
        String prefix = broken ? "equipment_broken_" : "equipment_unavailable_";
        return prefix + name().toLowerCase(Locale.ROOT);
    }

    /** 装備の用途タグを表示種別に対応させます。 */
    private static @Nullable EquipmentUnavailableIcon fromTag(@Nullable String tag) {
        if (tag == null) return null;
        return switch (tag.trim().toUpperCase(Locale.ROOT)) {
            case MasterTagIds.Equipment.SWORD -> SWORD;
            case MasterTagIds.Equipment.HAMMER -> HAMMER;
            case MasterTagIds.Equipment.SPEAR -> SPEAR;
            case MasterTagIds.Equipment.BOW -> BOW;
            case MasterTagIds.Equipment.SHORTBOW -> SHORTBOW;
            case MasterTagIds.Equipment.LONGBOW -> LONGBOW;
            case MasterTagIds.Equipment.WAND -> WAND;
            case MasterTagIds.Equipment.STAFF -> STAFF;
            case MasterTagIds.Equipment.FISHING_ROD -> FISHING_ROD;
            case MasterTagIds.Equipment.PICKAXE -> PICKAXE;
            case MasterTagIds.Equipment.AXE -> AXE;
            case MasterTagIds.Equipment.HOE -> HOE;
            case MasterTagIds.Equipment.AMULET -> AMULET;
            case MasterTagIds.Equipment.CHARM -> CHARM;
            case MasterTagIds.Equipment.TALISMAN -> TALISMAN;
            case MasterTagIds.Equipment.CORE -> CORE;
            case MasterTagIds.Equipment.RELIC -> RELIC;
            case MasterTagIds.Equipment.CARTOGRAPH, MasterTagIds.Equipment.HOOKSHOT,
                MasterTagIds.Equipment.SKILL_CAST_DISK, MasterTagIds.Equipment.DODGE_CAST_DISK,
                MasterTagIds.Equipment.MAIN_MENU -> SPECIAL_TOOL;
            default -> null;
        };
    }

    /** 用途タグのない装備に、代表素材と素材名の種類から表示種別を割り当てます。 */
    private static EquipmentUnavailableIcon fromMaterial(@Nullable Material material, EquipmentUnavailableIcon fallback) {
        if (material == null) return fallback;
        return switch (material) {
            case BOW -> BOW;
            case TRIDENT -> SPEAR;
            case MACE -> HAMMER;
            case BLAZE_ROD -> WAND;
            case END_ROD -> STAFF;
            case SHIELD -> OFFHAND;
            case BOOK, WRITABLE_BOOK, WRITTEN_BOOK, ENCHANTED_BOOK -> SKILLBOOK;
            case FISHING_ROD -> FISHING_ROD;
            case CROSSBOW, COMPASS, RECOVERY_COMPASS, MAP, FILLED_MAP -> SPECIAL_TOOL;
            default -> {
                String name = material.name();
                if (name.endsWith("_SWORD")) yield SWORD;
                if (name.endsWith("_SPEAR")) yield SPEAR;
                if (name.endsWith("_PICKAXE")) yield PICKAXE;
                if (name.endsWith("_AXE")) yield AXE;
                if (name.endsWith("_HOE")) yield HOE;
                if (name.endsWith("_HELMET")) yield HELMET;
                if (name.endsWith("_CHESTPLATE")) yield CHESTPLATE;
                if (name.endsWith("_LEGGINGS")) yield LEGGINGS;
                if (name.endsWith("_BOOTS")) yield BOOTS;
                yield fallback;
            }
        };
    }
}
