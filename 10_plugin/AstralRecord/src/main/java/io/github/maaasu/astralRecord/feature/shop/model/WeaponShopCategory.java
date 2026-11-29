package io.github.maaasu.astralRecord.feature.shop.model;

import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.shared.masterdata.tag.MasterTagIds;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/** 武器職人の商品を装備マスターの装備枠と種類に基づいて分類します。 */
public enum WeaponShopCategory {
    SWORD(MasterTagIds.Equipment.SWORD, "ソード", Material.IRON_SWORD, 11),
    HAMMER(MasterTagIds.Equipment.HAMMER, "ハンマー", Material.IRON_AXE, 13),
    SPEAR(MasterTagIds.Equipment.SPEAR, "スピア", Material.TRIDENT, 15),
    BOW(MasterTagIds.Equipment.BOW, "弓", Material.BOW, 20),
    SHORTBOW(MasterTagIds.Equipment.SHORTBOW, "ショートボウ", Material.BOW, 22),
    LONGBOW(MasterTagIds.Equipment.LONGBOW, "ロングボウ", Material.BOW, 24),
    WAND(MasterTagIds.Equipment.WAND, "ワンド", Material.STICK, 29),
    STAFF(MasterTagIds.Equipment.STAFF, "スタッフ", Material.BLAZE_ROD, 31),
    OFFHAND(null, ItemEquipmentSlot.SUBWEAPON.getDisplayName(), Material.SHIELD, 33);

    private static final String SHOP_ID = "weapon_craftsman_shop";

    private final String weaponTag;
    private final String displayName;
    private final Material icon;
    private final int selectorSlot;

    WeaponShopCategory(@Nullable String weaponTag, String displayName, Material icon, int selectorSlot) {
        this.weaponTag = weaponTag;
        this.displayName = displayName;
        this.icon = icon;
        this.selectorSlot = selectorSlot;
    }

    /**
     * @param shop 表示する店舗
     * @return 武器職人のカテゴリを使う店舗なら true
     */
    public static boolean appliesTo(@NotNull ShopDefinition shop) {
        return SHOP_ID.equals(shop.id());
    }

    /**
     * @param rawSlot 選択画面でクリックされたスロット
     * @return スロットに割り当てられたカテゴリ。カテゴリのないスロットでは null
     */
    public static @Nullable WeaponShopCategory fromSelectorSlot(int rawSlot) {
        for (WeaponShopCategory category : values()) {
            if (category.selectorSlot == rawSlot) {
                return category;
            }
        }
        return null;
    }

    /**
     * @param item 商品のマスター。未解決の場合は null
     * @return 武器の種別タグ、または補助装備の装備枠が一致するとき true
     */
    public boolean matches(@Nullable ItemModel item) {
        var equipment = item == null ? null : item.getEquipment();
        if (equipment == null) {
            return false;
        }
        if (this == OFFHAND) {
            return equipment.isOffhandEquipment();
        }
        String tag = equipment.getTag();
        return equipment.getSlot() == ItemEquipmentSlot.WEAPON && tag != null
            && weaponTag.equalsIgnoreCase(tag.trim());
    }

    /** @return カテゴリ選択と商品一覧に表示する名称 */
    public @NotNull String displayName() {
        return displayName;
    }

    /** @return カテゴリアイコンの基礎素材 */
    public @NotNull Material icon() {
        return icon;
    }

    /** @return 共通 GUI アイコン台帳で使う役割名 */
    public @NotNull String iconRole() {
        return "weapon_category_" + name().toLowerCase(Locale.ROOT);
    }

    /** @return カテゴリ選択画面の表示スロット */
    public int selectorSlot() {
        return selectorSlot;
    }
}
