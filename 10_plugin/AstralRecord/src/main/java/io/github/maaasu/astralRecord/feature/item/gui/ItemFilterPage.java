package io.github.maaasu.astralRecord.feature.item.gui;

import io.github.maaasu.astralRecord.shared.gui.GuiItems;
import io.github.maaasu.astralRecord.shared.gui.GuiPagination;
import io.github.maaasu.astralRecord.shared.gui.navigation.GuiNavigationDestination;
import io.github.maaasu.astralRecord.shared.gui.paging.PagedGuiView;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;

/** 描画とクリック判定で同じ候補スナップショットを使うフィルター選択画面。 */
public record ItemFilterPage(@NotNull List<Option> options, @Nullable String selectedValue, int pageIndex) {
    private static final PagedGuiView PAGING = new PagedGuiView();

    public ItemFilterPage {
        options = List.copyOf(options);
        pageIndex = PAGING.normalizePage(pageIndex, options.size());
    }

    /** 候補の保存値、表示名、アイコン。解除は null 値の候補として表す。 */
    public record Option(@Nullable String value, @NotNull String label,
                         @NotNull BiFunction<Component, List<Component>, ItemStack> icon) {
        public Option(@Nullable String value, @NotNull String label, @NotNull Material material) {
            this(value, label, (name, lore) -> GuiItems.create(material, name, lore));
        }

        private ItemStack render(boolean selected, NamedTextColor color) {
            Component name = Component.text((selected ? "✔ " : "") + label, selected ? NamedTextColor.GREEN : color);
            List<Component> lore = List.of(selected ? Component.text("選択中", NamedTextColor.GREEN)
                : Component.text("クリックで適用", NamedTextColor.GRAY));
            ItemStack item = icon.apply(name, lore);
            if (selected) {
                item.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
            }
            return item;
        }
    }

    /** 現在のページに描画した候補を返す。空欄・操作欄・下段は候補外。 */
    public @Nullable Option optionAt(int slot) {
        if (slot < 0 || slot >= PagedGuiView.CONTENT_SLOT_COUNT) return null;
        int index = GuiPagination.pageStart(pageIndex, PagedGuiView.CONTENT_SLOT_COUNT) + slot;
        return index < options.size() ? options.get(index) : null;
    }

    /** 前後のページに移れるときだけ、そのページを返す。 */
    public @Nullable ItemFilterPage moveAt(int slot) {
        if (slot == PagedGuiView.PREVIOUS_SLOT && PAGING.hasPreviousPage(pageIndex)) {
            return new ItemFilterPage(options, selectedValue, pageIndex - 1);
        }
        if (slot == PagedGuiView.NEXT_SLOT && PAGING.hasNextPage(pageIndex, options.size())) {
            return new ItemFilterPage(options, selectedValue, pageIndex + 1);
        }
        return null;
    }

    /** 選択中の候補、ページ送り、適用せず一覧に戻るボタンを描画する。 */
    public void render(@NotNull Inventory inventory, @NotNull NamedTextColor color,
                       @NotNull GuiNavigationDestination returnTo) {
        PAGING.render(inventory, options, pageIndex,
            option -> option.render(Objects.equals(option.value(), selectedValue), color));
        inventory.setItem(PagedGuiView.BACK_SLOT, GuiItems.backButton(returnTo));
    }
}
