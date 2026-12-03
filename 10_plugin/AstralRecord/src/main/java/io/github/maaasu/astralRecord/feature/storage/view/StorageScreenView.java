package io.github.maaasu.astralRecord.feature.storage.view;

import io.github.maaasu.astralRecord.feature.storage.model.StorageViewEntry;
import io.github.maaasu.astralRecord.feature.storage.model.StorageViewOptions;
import io.github.maaasu.astralRecord.feature.storage.model.StorageSortDirection;
import io.github.maaasu.astralRecord.feature.storage.model.StorageSortKey;
import io.github.maaasu.astralRecord.feature.storage.model.StorageCapacity;
import io.github.maaasu.astralRecord.feature.item.gui.ItemFilterPage;
import io.github.maaasu.astralRecord.feature.item.gui.ItemListFilter;
import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.model.ItemRarity;
import io.github.maaasu.astralRecord.feature.menu.view.screen.BaseMenuScreenView;
import io.github.maaasu.astralRecord.shared.gui.GuiItems;
import io.github.maaasu.astralRecord.shared.gui.GuiPagination;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

public final class StorageScreenView extends BaseMenuScreenView {
    public static final int CONTENT_SLOT_COUNT = StorageCapacity.PAGE_SIZE;
    public static final int PREVIOUS_SLOT = 45;
    public static final int CATEGORY_FILTER_SLOT = 46;
    public static final int RARITY_FILTER_SLOT = 47;
    public static final int SORT_KEY_SLOT = 48;
    public static final int SORT_DIRECTION_SLOT = 50;
    public static final int GUIDE_SLOT = 51;
    public static final int TAG_FILTER_SLOT = 52;
    public static final int NEXT_SLOT = 53;

    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final NamespacedKey contentPlaceholderKey;
    private final NamespacedKey entryIdKey;

    public StorageScreenView(@NotNull NamespacedKey contentPlaceholderKey, @NotNull NamespacedKey entryIdKey) {
        this.contentPlaceholderKey = contentPlaceholderKey;
        this.entryIdKey = entryIdKey;
    }

    /** ストレージの絞り込み・並べ替えの選択画面を定義します。 */
    public enum FilterType {
        CATEGORY(ItemListFilter.CATEGORY.title(), ItemListFilter.CATEGORY.color()),
        RARITY(ItemListFilter.RARITY.title(), ItemListFilter.RARITY.color()),
        TAG(ItemListFilter.TAG.title(), ItemListFilter.TAG.color()),
        SORT_KEY("並び替えを選択", NamedTextColor.YELLOW),
        SORT_DIRECTION("並び方向を選択", NamedTextColor.GREEN);

        private final String title;
        private final NamedTextColor color;

        FilterType(String title, NamedTextColor color) {
            this.title = title;
            this.color = color;
        }

        public @NotNull String title() { return title; }
        public @NotNull NamedTextColor color() { return color; }

        /** 選択可能な候補を描画順に固定する。タグは現在のマスターから受け取る。 */
        public @NotNull ItemFilterPage firstPage(@NotNull StorageViewOptions options, @NotNull List<String> tags) {
            return switch (this) {
                case CATEGORY -> ItemListFilter.CATEGORY.firstPage(ItemCategory.supportedApiValues(), options.categoryFilter());
                case RARITY -> ItemListFilter.RARITY.firstPage(ItemRarity.orderedValues(), options.rarityFilter());
                case TAG -> ItemListFilter.TAG.firstPage(tags, options.tagFilter());
                case SORT_KEY -> new ItemFilterPage(Arrays.stream(StorageSortKey.values())
                    .map(key -> new ItemFilterPage.Option(key.name(), key.getDisplayNameJa(), sortIcon(key)))
                    .toList(), options.sortKey().name(), 0);
                case SORT_DIRECTION -> new ItemFilterPage(Arrays.stream(StorageSortDirection.values())
                    .map(direction -> new ItemFilterPage.Option(direction.name(), direction.getDisplayNameJa(),
                        (name, lore) -> GuiItems.scrollButton(direction == StorageSortDirection.ASC, name, lore, 1, true)))
                    .toList(), options.sortDirection().name(), 0);
            };
        }
    }

    private static Material sortIcon(StorageSortKey key) {
        return switch (key) {
            case STORED_ORDER -> Material.CHEST;
            case ACQUIRED_ORDER -> Material.CLOCK;
            case RARITY -> Material.NETHER_STAR;
            case SALE_VALUE -> Material.GOLD_NUGGET;
        };
    }

    public void render(
        @NotNull Inventory inventory,
        @NotNull List<StorageViewEntry> entries,
        @NotNull StorageViewOptions options,
        int pageIndex
    ) {
        render(inventory, entries, options, pageIndex, StorageCapacity.BASE_PAGE_COUNT);
    }

    public void render(
        @NotNull Inventory inventory,
        @NotNull List<StorageViewEntry> entries,
        @NotNull StorageViewOptions options,
        int pageIndex,
        int maxPageCount
    ) {
        int normalizedPage = normalizePage(pageIndex, entries.size(), maxPageCount);
        clear(inventory);
        renderEntries(inventory, entries, normalizedPage);
        renderNavigation(inventory, entries.size(), normalizedPage, options, maxPageCount);
    }

    public int normalizePage(int pageIndex, int itemCount) {
        return normalizePage(pageIndex, itemCount, StorageCapacity.BASE_PAGE_COUNT);
    }

    public int normalizePage(int pageIndex, int itemCount, int maxPageCount) {
        return Math.max(0, Math.min(pageIndex, totalPages(itemCount, maxPageCount) - 1));
    }

    public int totalPages(int itemCount) {
        return totalPages(itemCount, StorageCapacity.BASE_PAGE_COUNT);
    }

    public int totalPages(int itemCount, int maxPageCount) {
        return Math.min(
            Math.max(1, maxPageCount),
            GuiPagination.totalPages(itemCount, CONTENT_SLOT_COUNT)
        );
    }

    public boolean hasPreviousPage(int pageIndex) {
        return GuiPagination.hasPreviousPage(pageIndex);
    }

    public boolean hasNextPage(int pageIndex, int itemCount) {
        return hasNextPage(pageIndex, itemCount, StorageCapacity.BASE_PAGE_COUNT);
    }

    public boolean hasNextPage(int pageIndex, int itemCount, int maxPageCount) {
        return pageIndex + 1 < totalPages(itemCount, maxPageCount);
    }

    public boolean isContentPlaceholder(@Nullable ItemStack itemStack) {
        return GuiItems.hasMarker(itemStack, Material.GRAY_STAINED_GLASS_PANE, contentPlaceholderKey);
    }

    public @Nullable UUID getEntryId(@Nullable ItemStack itemStack) {
        if (itemStack == null || !itemStack.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = itemStack.getItemMeta();
        if (meta == null) {
            return null;
        }
        String value = meta.getPersistentDataContainer().get(entryIdKey, PersistentDataType.STRING);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private void clear(@NotNull Inventory inventory) {
        for (int slot = 0; slot < CONTENT_SLOT_COUNT; slot++) {
            inventory.setItem(slot, createContentPlaceholder());
        }
        ItemStack spacer = createItem(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int slot = CONTENT_SLOT_COUNT; slot < SIZE; slot++) {
            inventory.setItem(slot, spacer);
        }
    }

    private void renderEntries(@NotNull Inventory inventory, @NotNull List<StorageViewEntry> entries, int pageIndex) {
        int start = GuiPagination.pageStart(pageIndex, CONTENT_SLOT_COUNT);
        int end = GuiPagination.pageEnd(pageIndex, entries.size(), CONTENT_SLOT_COUNT);
        for (int index = start; index < end; index++) {
            inventory.setItem(index - start, createEntryIcon(entries.get(index)));
        }
    }

    private void renderNavigation(
        @NotNull Inventory inventory,
        int itemCount,
        int pageIndex,
        @NotNull StorageViewOptions options,
        int maxPageCount
    ) {
        inventory.setItem(PREVIOUS_SLOT, GuiItems.previousPageButton(
            Component.text("前のページ", NamedTextColor.WHITE),
            List.of(Component.text(pageIndex + " / " + totalPages(itemCount, maxPageCount), NamedTextColor.GRAY)),
            hasPreviousPage(pageIndex)
        ));
        inventory.setItem(CATEGORY_FILTER_SLOT, ItemListFilter.CATEGORY.button(options.categoryFilter()));
        inventory.setItem(RARITY_FILTER_SLOT, ItemListFilter.RARITY.button(options.rarityFilter()));
        inventory.setItem(TAG_FILTER_SLOT, ItemListFilter.TAG.button(options.tagFilter()));
        inventory.setItem(SORT_KEY_SLOT, createItem(
            Material.COMPASS,
            Component.text("並び替え ┃ " + options.sortKey().getDisplayNameJa(), NamedTextColor.YELLOW),
            List.of(Component.text("クリックして並び順を選択", NamedTextColor.GRAY))
        ));
        inventory.setItem(SORT_DIRECTION_SLOT, GuiItems.scrollButton(options.sortDirection() == StorageSortDirection.ASC,
            Component.text("方向 ┃ " + options.sortDirection().getDisplayNameJa(), NamedTextColor.GREEN),
            List.of(Component.text("クリックして並び方向を選択", NamedTextColor.GRAY)), 1, true));
        inventory.setItem(GUIDE_SLOT, createItem(
            Material.PAPER,
            Component.text("ストレージガイド", NamedTextColor.YELLOW),
            List.of(
                Component.text("下の所持品クリックで収納", NamedTextColor.GRAY),
                Component.text("上の一覧クリックで取り出し", NamedTextColor.GRAY),
                Component.text("左: 1個 / 右: 半分", NamedTextColor.GRAY),
                Component.text("Shift+左: 1スタック / Shift+右: 全部", NamedTextColor.GRAY),
                Component.text("容量: 最大 " + Math.max(1, maxPageCount) + "ページ", NamedTextColor.AQUA)
            )
        ));
        inventory.setItem(NEXT_SLOT, GuiItems.nextPageButton(
            Component.text("次のページ", NamedTextColor.WHITE),
            List.of(Component.text(
                (pageIndex + 2) + " / " + totalPages(itemCount, maxPageCount),
                NamedTextColor.GRAY
            )),
            hasNextPage(pageIndex, itemCount, maxPageCount)
        ));
    }

    private @NotNull ItemStack createEntryIcon(@NotNull StorageViewEntry entry) {
        ItemStack itemStack = cloneWithStorageAmountLore(entry.itemStack());
        ItemMeta meta = itemStack.getItemMeta();
        if (meta == null) {
            return itemStack;
        }

        List<Component> lore = meta.hasLore() && meta.lore() != null
            ? new ArrayList<>(meta.lore())
            : new ArrayList<>();
        lore.add(Component.text("獲得: " + DATE_TIME_FORMATTER.format(entry.acquiredAt()), NamedTextColor.DARK_GRAY));
        meta.lore(lore);
        meta.getPersistentDataContainer().set(
            entryIdKey,
            PersistentDataType.STRING,
            entry.entry().getInventoryEntryId().toString()
        );
        itemStack.setItemMeta(meta);
        return itemStack;
    }

    private @NotNull ItemStack cloneWithStorageAmountLore(@NotNull ItemStack itemStack) {
        ItemStack displayItem = itemStack.clone();
        ItemMeta meta = displayItem.getItemMeta();
        if (meta == null) {
            return displayItem;
        }

        List<Component> lore = meta.hasLore() && meta.lore() != null
            ? new ArrayList<>(meta.lore())
            : new ArrayList<>();
        lore.add(Component.text(DISPLAY_AMOUNT_LORE_PREFIX + displayItem.getAmount(), NamedTextColor.GRAY));
        meta.lore(lore.stream().map(GuiItems::noItalic).toList());
        displayItem.setItemMeta(meta);
        return displayItem;
    }

    private @NotNull ItemStack createContentPlaceholder() {
        return GuiItems.placeholder(contentPlaceholderKey);
    }
}
