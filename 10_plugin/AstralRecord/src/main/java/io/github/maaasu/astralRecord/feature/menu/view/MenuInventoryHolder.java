package io.github.maaasu.astralRecord.feature.menu.view;

import io.github.maaasu.astralRecord.feature.menu.model.MenuScreen;
import io.github.maaasu.astralRecord.feature.item.gui.ItemFilterPage;
import io.github.maaasu.astralRecord.feature.menu.model.MenuIconDefinition;
import io.github.maaasu.astralRecord.feature.menu.view.screen.GuideScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.GuideScreenView.DetailChapter;
import io.github.maaasu.astralRecord.feature.menu.view.screen.ItemProtectionScreenView;
import io.github.maaasu.astralRecord.shared.gui.navigation.GuiNavigationDestination;
import io.github.maaasu.astralRecord.shared.gui.BedrockMenuInventory;
import io.github.maaasu.astralRecord.shared.gui.hotbar.HotbarShortcutGuiHolder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Bukkit インベントリをメニュー画面として識別し、統合版の共通チェストでのページ表示を有効にします。
 */
public record MenuInventoryHolder(
    MenuScreen screen,
    int shortcutSlotIndex,
    int pageIndex,
    @Nullable String contentId,
    @Nullable UUID equipmentTargetId,
    boolean equipmentReadOnly,
    List<String> chapterGuideIds,
    @Nullable ItemFilterPage storageFilterPage
) implements HotbarShortcutGuiHolder, BedrockMenuInventory.Page {
    MenuInventoryHolder(@NotNull MenuScreen screen) {
        this(screen, -1, 0, null, null, false);
    }

    MenuInventoryHolder(@NotNull MenuScreen screen, int shortcutSlotIndex) {
        this(screen, shortcutSlotIndex, 0, null, null, false);
    }

    public MenuInventoryHolder(@NotNull MenuScreen screen, int shortcutSlotIndex, int pageIndex) {
        this(screen, shortcutSlotIndex, pageIndex, null, null, false);
    }

    public MenuInventoryHolder(@NotNull MenuScreen screen, int shortcutSlotIndex, int pageIndex, @Nullable String contentId) {
        this(screen, shortcutSlotIndex, pageIndex, contentId, null, false);
    }

    /** ストレージの操作画面に、表示した時点の候補を保持します。 */
    MenuInventoryHolder(@NotNull String contentId, @NotNull ItemFilterPage page) {
        this(MenuScreen.STORAGE, -1, page.pageIndex(), contentId, null, false, List.of(), page);
    }

    /**
     * 装備画面の対象プレイヤーと編集可否を保持する holder を生成します。
     *
     * @param screen 装備画面種別
     * @param shortcutSlotIndex クラフトショートカットの slot。使用しない場合は -1
     * @param pageIndex ページ番号
     * @param contentId 画面固有の内容 ID
     * @param equipmentTargetId 装備表示対象プレイヤー ID
     * @param equipmentReadOnly 他プレイヤー参照時に編集を禁止する場合は true
     */
    public MenuInventoryHolder(
        @NotNull MenuScreen screen,
        int shortcutSlotIndex,
        int pageIndex,
        @Nullable String contentId,
        @Nullable UUID equipmentTargetId,
        boolean equipmentReadOnly
    ) {
        this(screen, shortcutSlotIndex, pageIndex, contentId, equipmentTargetId, equipmentReadOnly,
            GuideScreenView.CHAPTER_LIST.equals(contentId) ? new ArrayList<>() : List.of(), null);
    }

    /**
     * 一覧を描画した時点でスロットに表示した章のガイド ID を返します。
     * @param slot 選択されたインベントリのスロット
     * @return スロットに表示したガイド ID。章が表示されていない場合は null
     */
    public @Nullable String chapterGuideId(int slot) {
        return slot >= 0 && slot < chapterGuideIds.size() ? chapterGuideIds.get(slot) : null;
    }

    @Override
    @NotNull
    public MenuScreen screen() {
        return screen;
    }

    /**
     * GUI の履歴上の識別子を返します。第2章以降の詳細は次の手順が変わっても同じ画面として扱います。
     * @return 戻る履歴の画面 ID
     */
    @Override
    public @NotNull String getNavigationId() {
        DetailChapter chapter = screen == MenuScreen.GUIDE ? DetailChapter.fromContentId(contentId) : null;
        String navigationContent = chapter == null ? contentId : chapter.navigationContentId();
        String detailId = navigationContent == null ? "" : ":" + navigationContent;
        String equipmentTarget = equipmentTargetId == null ? "" : ":target=" + equipmentTargetId;
        String readOnly = equipmentReadOnly ? ":readonly" : "";
        return "menu:" + screen.name() + detailId + equipmentTarget + readOnly;
    }

    @Override
    public @NotNull GuiNavigationDestination getNavigationDestination() {
        return switch (screen) {
            case MAIN -> destination(MenuIconDefinition.MAIN_MENU, "メニュー");
            case BUFF -> new GuiNavigationDestination(Material.POTION, "バフ");
            case CLASS -> new GuiNavigationDestination(Material.EXPERIENCE_BOTTLE, "クラス");
            case EQUIPMENT_GUI -> destination(MenuIconDefinition.EQUIPMENT, "装備");
            case CURRENCY -> destination(MenuIconDefinition.CURRENCY, "カレンシー");
            case GUIDE -> destination(MenuIconDefinition.GUIDE, "ガイド");
            case ITEM_PROTECTION, ITEM_PROTECTION_ENABLE, ITEM_PROTECTION_DISABLE ->
                ItemProtectionScreenView.navigationDestination();
            case TRASH, TRASH_CONFIRM -> destination(MenuIconDefinition.TRASH, "ゴミ箱");
            case SELL, SELL_CONFIRM -> new GuiNavigationDestination(Material.EMERALD, "売却");
            case STORAGE -> new GuiNavigationDestination(Material.CHEST, "ストレージ");
        };
    }

    private static @NotNull GuiNavigationDestination destination(
        @NotNull MenuIconDefinition definition,
        @NotNull String screenName
    ) {
        return new GuiNavigationDestination(
            definition.getMaterial(),
            screenName,
            definition.getIconTexture()
        );
    }

    @Override
    public int getBackSlot() {
        return switch (screen) {
            case MAIN -> MenuView.BACK_SLOT;
            case CLASS, SELL, STORAGE, ITEM_PROTECTION_ENABLE, ITEM_PROTECTION_DISABLE -> -1;
            case TRASH_CONFIRM -> 14;
            case SELL_CONFIRM -> 22;
            default -> MenuView.BACK_SLOT;
        };
    }

    @Override
    public boolean isDirectBackNavigation() {
        return switch (screen) {
            case EQUIPMENT_GUI, TRASH, TRASH_CONFIRM, SELL_CONFIRM -> false;
            default -> true;
        };
    }

    @Override
    public boolean isAlwaysCloseNavigation() {
        return screen == MenuScreen.MAIN;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return Bukkit.createInventory(this, MenuView.SIZE);
    }
}
