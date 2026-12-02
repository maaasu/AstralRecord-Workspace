package io.github.maaasu.astralRecord.shared.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** 所持品やスキルの使用状態を、共通の表示専用アイコンへ反映します。 */
public enum GuiItemState {
    AVAILABLE(null, null),
    UNAVAILABLE(Material.BARRIER, null),
    UNLEARNED(Material.BOOK, Component.text("未習得", NamedTextColor.GRAY));

    private static final NamespacedKey EQUIPMENT_ORIGINAL =
        new NamespacedKey("astralrecord", "gui_equipment_original");

    private final Material replacement;
    private final Component defaultReason;

    GuiItemState(@Nullable Material replacement, @Nullable Component defaultReason) {
        this.replacement = replacement;
        this.defaultReason = defaultReason;
    }

    /** 習得、許可、能力値・レベル条件から表示状態を選択します。 */
    public static GuiItemState skill(boolean learned, boolean permitted, boolean requirementsMet) {
        if (!learned) return UNLEARNED;
        return permitted && requirementsMet ? AVAILABLE : UNAVAILABLE;
    }

    /** 指定状態の素材。使えるときは元の素材を維持します。 */
    public Material material(Material original) {
        return replacement == null ? original : replacement;
    }

    /**
     * 使用状態を表示へ反映します。名前、既存の説明と識別用 PDC を引き継ぎます。
     * @param item 表示元のスタック。変更しません
     * @param reason 不可の理由。未習得の文言は既定で表示します
     * @return 使用状態を反映した表示スタック
     */
    public ItemStack render(ItemStack item, @Nullable Component reason) {
        ItemStack icon = renderReplacement(item, reason);
        return this == UNAVAILABLE ? GuiResourcePackIcons.apply(icon, "skill_unavailable") : icon;
    }

    /** 元の表示名と説明を引き継ぎ、状態アイコンを設定できるコピーを作ります。 */
    @SuppressWarnings("UnstableApiUsage")
    private ItemStack renderReplacement(ItemStack item, @Nullable Component reason) {
        if (replacement == null) return item;
        ItemStack icon = item.withType(replacement);
        ItemMeta meta = icon.getItemMeta();
        meta.setItemModel(null);
        meta.setCustomModelDataComponent(null);
        List<Component> lore = new ArrayList<>();
        Component firstLine = defaultReason == null ? reason : defaultReason;
        if (firstLine != null) lore.add(firstLine.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        if (meta.lore() != null) lore.addAll(meta.lore());
        meta.lore(lore);
        icon.setItemMeta(meta);
        return icon;
    }

    /**
     * 送信コピーに使用不可を表示し、元の装備を復元するための印を付けます。
     * @param display パケットの表示用スタック
     * @param original サーバーで操作・保存する元スタック
     * @param iconRole 装備種別と状態に対応する GUI 台帳の役割
     * @param reason 先頭に表示する理由
     * @return 使用不可の表示スタック
     */
    static ItemStack renderUnavailableEquipment(ItemStack display, ItemStack original, String iconRole,
                                                 Component reason) {
        ItemStack icon = UNAVAILABLE.renderReplacement(display, reason);
        icon.editMeta(meta -> meta.setEnchantmentGlintOverride(false));
        GuiResourcePackIcons.apply(icon, iconRole);
        rememberOriginalEquipment(icon, original);
        return icon;
    }

    /** 表示用スタックに、操作時に復元する元の装備を記録します。 */
    static void rememberOriginalEquipment(ItemStack display, ItemStack original) {
        ItemMeta meta = display.getItemMeta();
        meta.getPersistentDataContainer().set(EQUIPMENT_ORIGINAL, PersistentDataType.BYTE_ARRAY,
            original.serializeAsBytes());
        display.setItemMeta(meta);
    }

    /**
     * 操作境界で表示の印を検査し、印があれば元の装備へ戻します。
     * @param item 操作対象のスタック。null の場合は null
     * @return 元の装備または通常のスタック
     */
    public static @Nullable ItemStack restoreEquipment(@Nullable ItemStack item) {
        if (item == null || item.getType() != Material.BARRIER) return item;
        byte[] original = item.getPersistentDataContainer().get(EQUIPMENT_ORIGINAL, PersistentDataType.BYTE_ARRAY);
        return original == null ? item : ItemStack.deserializeBytes(original);
    }
}
