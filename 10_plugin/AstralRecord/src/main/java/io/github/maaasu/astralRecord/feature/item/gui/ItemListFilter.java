package io.github.maaasu.astralRecord.feature.item.gui;

import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.model.ItemRarity;
import io.github.maaasu.astralRecord.feature.item.model.ItemTags;
import io.github.maaasu.astralRecord.shared.masterdata.tag.MasterTagIds;
import io.github.maaasu.astralRecord.shared.gui.GuiItems;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** 管理アイテム一覧とストレージで共通に使う、絞り込みの表示。 */
public enum ItemListFilter {
    CATEGORY("カテゴリ", NamedTextColor.AQUA, Material.HOPPER),
    RARITY("レア度", NamedTextColor.LIGHT_PURPLE, Material.NETHER_STAR),
    TAG("タグ", NamedTextColor.GREEN, Material.NAME_TAG);

    private final String name;
    private final NamedTextColor color;
    private final Material defaultIcon;

    ItemListFilter(String name, NamedTextColor color, Material defaultIcon) {
        this.name = name;
        this.color = color;
        this.defaultIcon = defaultIcon;
    }

    public @NotNull String title() { return name + "を選択"; }
    public @NotNull NamedTextColor color() { return color; }

    /** 操作欄は条件ごとに決まったアイコンを使い、適用中の条件を光沢と名前で示す。 */
    public @NotNull ItemStack button(@Nullable String selected) {
        String current = selected == null ? "すべて" : label(selected);
        ItemStack item = GuiItems.create(defaultIcon, Component.text(name + " ┃ " + current, color),
            List.of(Component.text("クリックして" + name + "を選択", NamedTextColor.GRAY)));
        if (selected != null) {
            item.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        }
        return item;
    }

    /** 先頭の「すべて」で、この条件だけを解除できる。 */
    public @NotNull ItemFilterPage firstPage(@NotNull List<String> values, @Nullable String selected) {
        var choices = new ArrayList<ItemFilterPage.Option>();
        choices.add(new ItemFilterPage.Option(null, "すべて", Material.BARRIER));
        for (String value : values) {
            choices.add(new ItemFilterPage.Option(value, label(value), material(value)));
        }
        return new ItemFilterPage(choices, selected, 0);
    }

    private String label(String value) {
        return switch (this) {
            case CATEGORY -> ItemCategory.displayNameJa(value);
            case RARITY -> ItemRarity.displayNameJa(value);
            case TAG -> ItemTags.displayName(value);
        };
    }

    private Material material(String value) {
        return switch (this) {
            case CATEGORY -> switch (ItemCategory.fromApiValue(value)) {
                case BUNDLE -> Material.BUNDLE;
                case CURRENCY -> Material.GOLD_INGOT;
                case EQUIPMENT -> Material.DIAMOND_CHESTPLATE;
                case PET -> Material.SADDLE;
                case PET_EGG -> Material.EGG;
                case MATERIAL -> Material.IRON_INGOT;
                case ORB -> Material.END_CRYSTAL;
                case CONSUMABLE -> Material.APPLE;
                case RUNE -> Material.ENCHANTED_BOOK;
                case SIGIL -> Material.FIREWORK_STAR;
                case UNKNOWN -> Material.BARRIER;
            };
            case RARITY -> switch (ItemRarity.find(value)) {
                case COMMON -> Material.QUARTZ;
                case UNCOMMON -> Material.EMERALD;
                case RARE -> Material.DIAMOND;
                case EPIC -> Material.AMETHYST_SHARD;
                case LEGENDARY -> Material.GOLD_INGOT;
                case MYTHIC -> Material.NETHER_STAR;
                case null -> Material.PAPER;
            };
            case TAG -> switch (value) {
                case MasterTagIds.Item.SKILL_GEM -> Material.AMETHYST_SHARD;
                case MasterTagIds.Item.ORB -> Material.END_CRYSTAL;
                case MasterTagIds.Item.ENCHANT -> Material.ENCHANTED_BOOK;
                case MasterTagIds.Item.EQUIPMENT_ENHANCE -> Material.SMITHING_TABLE;
                case MasterTagIds.Item.REPAIR -> Material.ANVIL;
                case MasterTagIds.Item.TRANSCENDENCE -> Material.BREWING_STAND;
                case MasterTagIds.Item.RUNE -> Material.PRISMARINE_SHARD;
                case MasterTagIds.Item.SIGIL -> Material.FIREWORK_STAR;
                case MasterTagIds.Item.PET_REVIVE -> Material.TOTEM_OF_UNDYING;
                case MasterTagIds.Item.NEXUS_FUSION -> Material.WRITABLE_BOOK;
                default -> Material.NAME_TAG;
            };
        };
    }
}
