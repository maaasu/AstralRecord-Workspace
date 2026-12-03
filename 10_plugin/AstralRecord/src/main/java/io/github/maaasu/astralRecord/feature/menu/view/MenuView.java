package io.github.maaasu.astralRecord.feature.menu.view;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.currency.view.CurrencyGuiView;
import io.github.maaasu.astralRecord.feature.account.service.AccountDisplayNameFormatter;
import io.github.maaasu.astralRecord.feature.buff.model.ActiveBuff;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.guide.model.GuideAction;
import io.github.maaasu.astralRecord.feature.guide.model.GuideStep;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.feature.guide.model.GuideConditionType;
import io.github.maaasu.astralRecord.feature.guide.service.GuideService;
import io.github.maaasu.astralRecord.feature.inventory.model.AccessorySlotType;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentType;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.menu.model.MenuScreen;
import io.github.maaasu.astralRecord.feature.menu.model.MenuIconDefinition;
import io.github.maaasu.astralRecord.feature.menu.model.MenuShortcutSettings;
import io.github.maaasu.astralRecord.feature.menu.model.PlayerGuiRenderContext;
import io.github.maaasu.astralRecord.feature.menu.view.screen.BaseMenuScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.BuffScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.ClassScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.EquipmentMenuScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.GuideScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.GuideScreenView.DetailChapter;
import io.github.maaasu.astralRecord.feature.menu.view.screen.MainMenuScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.SellConfirmScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.TrashConfirmScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.TrashScreenView;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.playerclass.model.ClassViewEntry;
import io.github.maaasu.astralRecord.feature.sell.view.SellScreenView;
import io.github.maaasu.astralRecord.feature.storage.model.StorageViewEntry;
import io.github.maaasu.astralRecord.feature.storage.model.StorageViewOptions;
import io.github.maaasu.astralRecord.feature.storage.view.StorageScreenView;
import io.github.maaasu.astralRecord.feature.item.gui.ItemFilterPage;
import io.github.maaasu.astralRecord.shared.gui.navigation.GuiNavigationDestination;
import io.github.maaasu.astralRecord.shared.gui.BedrockMenuInventory;
import io.github.maaasu.astralRecord.shared.gui.paging.PagedGuiView;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

public class MenuView {
    public static final int SIZE = BaseMenuScreenView.SIZE;
    public static final int BACK_SLOT = BaseMenuScreenView.BACK_SLOT;
    public static final int STATUS_SLOT = MainMenuScreenView.STATUS_SLOT;
    public static final int QUEST_SLOT = MainMenuScreenView.QUEST_SLOT;
    public static final int PLAYER_SETTING_SLOT = MainMenuScreenView.PLAYER_SETTING_SLOT;
    public static final int EQUIPMENT_GUI_SLOT = MainMenuScreenView.EQUIPMENT_GUI_SLOT;
    public static final int ITEM_PROTECTION_SLOT = MainMenuScreenView.ITEM_PROTECTION_SLOT;
    public static final int TRASH_SLOT = MainMenuScreenView.TRASH_SLOT;
    public static final int GUIDE_SLOT = MainMenuScreenView.GUIDE_SLOT;
    public static final int RETURN_TO_BASE_SLOT = MainMenuScreenView.RETURN_TO_BASE_SLOT;
    public static final int SKILL_BIND_SLOT = MainMenuScreenView.SKILL_BIND_SLOT;
    public static final int CURRENCY_SLOT = MainMenuScreenView.CURRENCY_SLOT;
    public static final int PARTY_SLOT = MainMenuScreenView.PARTY_SLOT;
    public static final int PLAYER_INFO_SLOT = MainMenuScreenView.PLAYER_INFO_SLOT;
    public static final int ADVENTURE_RECORD_SLOT = MainMenuScreenView.ADVENTURE_RECORD_SLOT;
    public static final int MAIL_SLOT = MainMenuScreenView.MAIL_SLOT;
    public static final int EQUIPMENT_PLAYER_STATUS_SLOT = EquipmentMenuScreenView.PLAYER_STATUS_SLOT;
    public static final int EQUIPMENT_BACK_SLOT = EquipmentMenuScreenView.EQUIPMENT_BACK_SLOT;
    public static final int EQUIPMENT_MAIN_HAND_SLOT = EquipmentMenuScreenView.EQUIPMENT_MAIN_HAND_SLOT;
    public static final int EQUIPMENT_HEAD_SLOT = EquipmentMenuScreenView.EQUIPMENT_HEAD_SLOT;
    public static final int EQUIPMENT_SKILLBOOK_SLOT = EquipmentMenuScreenView.EQUIPMENT_SKILLBOOK_SLOT;
    public static final int EQUIPMENT_CHEST_SLOT = EquipmentMenuScreenView.EQUIPMENT_CHEST_SLOT;
    public static final int EQUIPMENT_LEGS_SLOT = EquipmentMenuScreenView.EQUIPMENT_LEGS_SLOT;
    public static final int EQUIPMENT_FEET_SLOT = EquipmentMenuScreenView.EQUIPMENT_FEET_SLOT;
    public static final int EQUIPMENT_OFF_HAND_SLOT = EquipmentMenuScreenView.EQUIPMENT_OFF_HAND_SLOT;
    public static final int EQUIPMENT_AMULET_SLOT = EquipmentMenuScreenView.EQUIPMENT_AMULET_SLOT;
    public static final int EQUIPMENT_TALISMAN_1_SLOT = EquipmentMenuScreenView.EQUIPMENT_TALISMAN_1_SLOT;
    public static final int EQUIPMENT_TALISMAN_2_SLOT = EquipmentMenuScreenView.EQUIPMENT_TALISMAN_2_SLOT;
    public static final int EQUIPMENT_CHARM_1_SLOT = EquipmentMenuScreenView.EQUIPMENT_CHARM_1_SLOT;
    public static final int EQUIPMENT_CHARM_2_SLOT = EquipmentMenuScreenView.EQUIPMENT_CHARM_2_SLOT;
    public static final int EQUIPMENT_CHARM_3_SLOT = EquipmentMenuScreenView.EQUIPMENT_CHARM_3_SLOT;
    public static final int EQUIPMENT_CORE_SLOT = EquipmentMenuScreenView.EQUIPMENT_CORE_SLOT;
    public static final int EQUIPMENT_RELIC_1_SLOT = EquipmentMenuScreenView.EQUIPMENT_RELIC_1_SLOT;
    public static final int EQUIPMENT_RELIC_2_SLOT = EquipmentMenuScreenView.EQUIPMENT_RELIC_2_SLOT;
    public static final int PAGING_PREVIOUS_SLOT = PagedGuiView.PREVIOUS_SLOT;
    public static final int PAGING_BACK_SLOT = PagedGuiView.BACK_SLOT;
    public static final int PAGING_NEXT_SLOT = PagedGuiView.NEXT_SLOT;
    public static final int TRASH_PREVIOUS_SLOT = TrashScreenView.PREVIOUS_SLOT;
    public static final int TRASH_GUIDE_SLOT = TrashScreenView.GUIDE_SLOT;
    public static final int TRASH_CONFIRM_SLOT = TrashScreenView.CONFIRM_SLOT;
    public static final int TRASH_NEXT_SLOT = TrashScreenView.NEXT_SLOT;
    public static final int TRASH_CONFIRM_PREVIOUS_SLOT = TrashConfirmScreenView.PREVIOUS_SLOT;
    public static final int TRASH_CONFIRM_DISPOSE_SLOT = TrashConfirmScreenView.DISPOSE_SLOT;
    public static final int TRASH_CONFIRM_RETURN_SLOT = TrashConfirmScreenView.RETURN_TO_TRASH_SLOT;
    public static final int TRASH_CONFIRM_NEXT_SLOT = TrashConfirmScreenView.NEXT_SLOT;
    public static final int SELL_PREVIOUS_SLOT = SellScreenView.PREVIOUS_SLOT;
    public static final int SELL_GUIDE_SLOT = SellScreenView.GUIDE_SLOT;
    public static final int SELL_CONFIRM_SLOT = SellScreenView.CONFIRM_SLOT;
    public static final int SELL_NEXT_SLOT = SellScreenView.NEXT_SLOT;
    public static final int SELL_CONFIRM_RETURN_SLOT = SellConfirmScreenView.RETURN_TO_SELL_SLOT;
    public static final int SELL_CONFIRM_SELL_SLOT = SellConfirmScreenView.SELL_SLOT;
    public static final int STORAGE_PREVIOUS_SLOT = StorageScreenView.PREVIOUS_SLOT;
    public static final int STORAGE_CATEGORY_FILTER_SLOT = StorageScreenView.CATEGORY_FILTER_SLOT;
    public static final int STORAGE_RARITY_FILTER_SLOT = StorageScreenView.RARITY_FILTER_SLOT;
    public static final int STORAGE_TAG_FILTER_SLOT = StorageScreenView.TAG_FILTER_SLOT;
    public static final int STORAGE_SORT_KEY_SLOT = StorageScreenView.SORT_KEY_SLOT;
    public static final int STORAGE_SORT_DIRECTION_SLOT = StorageScreenView.SORT_DIRECTION_SLOT;
    public static final int STORAGE_GUIDE_SLOT = StorageScreenView.GUIDE_SLOT;
    public static final int STORAGE_NEXT_SLOT = StorageScreenView.NEXT_SLOT;
    public static final int CRAFT_RESULT_RAW_SLOT = CraftShortcutView.CRAFT_RESULT_RAW_SLOT;
    public static final int CRAFT_SHORTCUT_RAW_SLOT_START = CraftShortcutView.CRAFT_SHORTCUT_RAW_SLOT_START;

    private static final Component MAIN_TITLE = Component.text("AstralRecord メニュー", NamedTextColor.DARK_AQUA);
    private static final Component EQUIPMENT_TITLE = Component.text("装備", NamedTextColor.GOLD);
    private static final Component BUFF_TITLE = Component.text("バフ", NamedTextColor.AQUA);
    private static final String CURRENCY_TITLE = "通貨";

    private final AstralRecord plugin;
    private final MainMenuScreenView mainMenuScreenView;
    private final EquipmentMenuScreenView equipmentMenuScreenView;
    private final BuffScreenView buffScreenView;
    private final ClassScreenView classScreenView;
    private final CurrencyGuiView currencyGuiView;
    private final GuideScreenView guideScreenView;
    private final TrashScreenView trashScreenView;
    private final TrashConfirmScreenView trashConfirmScreenView;
    private final SellScreenView sellScreenView;
    private final SellConfirmScreenView sellConfirmScreenView;
    private final StorageScreenView storageScreenView;
    private final CraftShortcutView craftShortcutView;
    private final GuideService guideService;

    /**
     * メニュー画面とチャプター表示を初期化します。
     * @param plugin プラグイン本体
     * @param guideService チャプター定義とプレイヤーの進行を扱うサービス
     */
    public MenuView(
        @NotNull AstralRecord plugin,
        @NotNull GuideService guideService
    ) {
        this.plugin = plugin;
        this.guideService = guideService;
        NamespacedKey craftShortcutKey = new NamespacedKey(plugin, "menu_shortcut_slot");
        NamespacedKey craftActionKey = new NamespacedKey(plugin, "menu_shortcut_action");
        NamespacedKey equipmentPlaceholderKey = new NamespacedKey(plugin, "equipment_placeholder");
        NamespacedKey classIdKey = new NamespacedKey(plugin, "menu_class_id");
        NamespacedKey trashPlaceholderKey = new NamespacedKey(plugin, "trash_content_placeholder");
        NamespacedKey sellPlaceholderKey = new NamespacedKey(plugin, "sell_content_placeholder");
        NamespacedKey storagePlaceholderKey = new NamespacedKey(plugin, "storage_content_placeholder");
        NamespacedKey storageEntryIdKey = new NamespacedKey(plugin, "storage_entry_id");
        ItemService itemService = plugin.getItemService();
        this.mainMenuScreenView = new MainMenuScreenView();
        this.equipmentMenuScreenView = new EquipmentMenuScreenView(equipmentPlaceholderKey);
        this.buffScreenView = new BuffScreenView();
        this.classScreenView = new ClassScreenView(classIdKey);
        this.currencyGuiView = new CurrencyGuiView();
        this.guideScreenView = new GuideScreenView();
        this.trashScreenView = new TrashScreenView(trashPlaceholderKey);
        this.trashConfirmScreenView = new TrashConfirmScreenView(trashPlaceholderKey);
        this.sellScreenView = new SellScreenView(sellPlaceholderKey, itemService);
        this.sellConfirmScreenView = new SellConfirmScreenView(sellPlaceholderKey, itemService);
        this.storageScreenView = new StorageScreenView(storagePlaceholderKey, storageEntryIdKey);
        this.craftShortcutView = new CraftShortcutView(craftShortcutKey, craftActionKey);
    }

    /**
     * メインメニューを開き、未読状態の取得後も同じページが表示中なら表示を更新します。
     *
     * @param astPlayer 現在ログイン中のプレイヤー
     * @param context 同じアカウントの不変な描画値
     */
    public void open(@NotNull AstPlayer astPlayer, @NotNull PlayerGuiRenderContext context) {
        Inventory inventory = Bukkit.createInventory(new MenuInventoryHolder(MenuScreen.MAIN), SIZE, MAIN_TITLE);
        mainMenuScreenView.render(inventory, astPlayer.getBukkit(), context);
        Player player = astPlayer.getBukkit();
        UUID accountId = astPlayer.getAccount().getUuid();
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory, () -> {
            guideService.recordTutorialMenuOpened(astPlayer);
            var factory = AstralRecord.getInstance().getPlayerGuiRenderContextFactory();
            if (factory == null) return;
            factory.refreshMenuNotifications(accountId, () -> {
                if (!player.isOnline() || AstPlayerCache.get(player) != astPlayer
                    || !accountId.equals(astPlayer.getAccount().getUuid())) return;
                Inventory displayed = BedrockMenuInventory.displayed(player, inventory);
                if (displayed == null) return;
                var updated = factory.refreshNotificationSnapshot(context);
                displayed.setItem(MainMenuScreenView.MAIL_SLOT,
                    MenuIconFactory.create(MenuIconDefinition.MAIL, MenuIconFactory.mailDetails(updated)));
                displayed.setItem(MainMenuScreenView.GUIDE_SLOT,
                    MenuIconFactory.create(MenuIconDefinition.GUIDE, MenuIconFactory.guideDetails(updated)));
            });
        });
    }

    public void openEquipmentGui(@NotNull Player player) {
        openEquipmentGui(player, player, new ItemStack[0], null, false);
    }

    public void openEquipmentGui(@NotNull Player player, @NotNull ItemStack[] accessories) {
        openEquipmentGui(player, player, accessories, null, false);
    }

    /**
     * プレイヤー自身の装備画面をスキルブックを含めて表示します。
     *
     * @param player 表示対象のプレイヤー
     * @param accessories アクセサリ一覧
     * @param skillbook 装備中のスキルブック。未装備なら null
     */
    public void openEquipmentGui(@NotNull Player player, @NotNull ItemStack[] accessories,
                                 @Nullable ItemStack skillbook) {
        openEquipmentGui(player, player, accessories, skillbook, false);
    }

    /**
     * 指定プレイヤーの装備を、閲覧者向けの装備画面へ描画します。
     *
     * @param viewer GUI を表示するプレイヤー
     * @param target 装備を表示する対象プレイヤー
     * @param accessories 対象プレイヤーのアクセサリスナップショット
     * @param skillbook 対象プレイヤーのスキルブック
     * @param readOnly 対象が閲覧者以外の場合など、装備操作を禁止する場合は true
     */
    public void openEquipmentGui(
        @NotNull Player viewer,
        @NotNull Player target,
        @NotNull ItemStack[] accessories,
        @Nullable ItemStack skillbook,
        boolean readOnly
    ) {
        boolean effectiveReadOnly = readOnly
            || !viewer.getUniqueId().equals(target.getUniqueId());
        Inventory inventory = Bukkit.createInventory(
            new MenuInventoryHolder(
                MenuScreen.EQUIPMENT_GUI,
                -1,
                0,
                null,
                target.getUniqueId(),
                effectiveReadOnly
            ),
            SIZE,
            effectiveReadOnly
                ? Component.text("装備: ", NamedTextColor.GOLD)
                    .append(targetAccountDisplay(target, NamedTextColor.GOLD))
                : EQUIPMENT_TITLE
        );
        equipmentMenuScreenView.render(inventory, target, accessories, skillbook);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(viewer, inventory);
    }

    private @NotNull Component targetAccountDisplay(
        @NotNull Player target,
        @NotNull NamedTextColor fallbackColor
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(target);
        return astPlayer == null
            ? Component.text(target.getName(), fallbackColor)
            : AccountDisplayNameFormatter.toComponent(astPlayer.getAccount()).colorIfAbsent(fallbackColor);
    }

    /**
     * 指定プレイヤーのバフ一覧 GUI を開きます。
     *
     * @param viewer 閲覧者
     * @param targetId バフの表示対象プレイヤーID
     * @param activeBuffs 現在有効なバフ一覧
     */
    public void openBuff(
        @NotNull Player viewer,
        @NotNull UUID targetId,
        @NotNull List<ActiveBuff> activeBuffs
    ) {
        openBuff(viewer, targetId, activeBuffs, 0);
    }

    /**
     * 対象プレイヤーのバフ一覧を指定ページで開きます。範囲外のページは現在の件数へ補正します。
     * @param viewer 閲覧者
     * @param targetId 効果の表示対象プレイヤーUUID
     * @param activeBuffs 現在有効な効果の獲得順一覧
     * @param pageIndex 0始まりのページ番号
     */
    public void openBuff(
        @NotNull Player viewer,
        @NotNull UUID targetId,
        @NotNull List<ActiveBuff> activeBuffs,
        int pageIndex
    ) {
        Inventory inventory = Bukkit.createInventory(
            new MenuInventoryHolder(MenuScreen.BUFF, -1,
                BuffScreenView.normalizePage(pageIndex, activeBuffs.size()), targetId.toString()),
            SIZE,
            BUFF_TITLE
        );
        renderBuff(inventory, activeBuffs);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(viewer, inventory);
    }

    /**
     * バフ一覧 GUI の選択ページを維持して内容を再描画します。
     *
     * @param inventory   再描画するインベントリ
     * @param activeBuffs 現在有効なバフ一覧
     */
    public void renderBuff(@NotNull Inventory inventory, @NotNull List<ActiveBuff> activeBuffs) {
        buffScreenView.render(inventory, activeBuffs, getPageIndex(inventory));
    }

    public void openClass(@NotNull Player player, @NotNull AstPlayer astPlayer, @NotNull List<ClassViewEntry> classes) {
        Inventory inventory = Bukkit.createInventory(
            new MenuInventoryHolder(MenuScreen.CLASS),
            SIZE,
            Component.text("クラス", NamedTextColor.YELLOW)
        );
        classScreenView.render(inventory, astPlayer, classes);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory);
    }

    /**
     * 通貨一覧GUIを指定ページで開きます。
     *
     * @param player 表示対象プレイヤー
     * @param currencyItems 表示する所持通貨
     * @param pageIndex 0始まりのページ番号
     * @param exchangeUnlocked カレンシー画面から両替所を開ける場合はtrue
     */
    public void openCurrency(
        @NotNull Player player,
        @NotNull List<ItemStack> currencyItems,
        int pageIndex,
        boolean exchangeUnlocked
    ) {
        int normalizedPage = currencyGuiView.normalizePage(pageIndex, currencyItems.size());
        int totalPages = currencyGuiView.totalPages(currencyItems.size());
        Component title = Component.text(CURRENCY_TITLE + " " + (normalizedPage + 1) + "/" + totalPages, NamedTextColor.GOLD);
        Inventory inventory = Bukkit.createInventory(new MenuInventoryHolder(MenuScreen.CURRENCY, -1, normalizedPage), PagedGuiView.SIZE, title);
        currencyGuiView.render(inventory, currencyItems, normalizedPage, exchangeUnlocked);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory);
    }

    public void openGuide(@NotNull Player player) {
        openChapterList(player);
    }

    public void openTutorialGuide(@NotNull Player player) {
        showChapter(player, false, getTutorialContentId(player));
    }

    public @NotNull String getTutorialContentId(@NotNull Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            return GuideScreenView.TUTORIAL_LOADING;
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        if (!guideService.isProgressLoaded(accountId)) {
            return GuideScreenView.TUTORIAL_LOADING;
        }
        String step = guideService.tutorialStep(accountId);
        if (step != null) {
            return GuideScreenView.TUTORIAL_PREFIX + step;
        }

        GuideEntry tutorial = guideService.getById(GuideService.INITIAL_GUIDE_ID);
        return guideService.hasTutorialDefinition() && tutorial != null && guideService.isGuideCompleted(accountId, tutorial)
            ? GuideScreenView.TUTORIAL_COMPLETE : GuideScreenView.TUTORIAL_UNAVAILABLE;
    }

    public void openChapterList(@NotNull Player player) {
        showChapter(player, true, getTutorialContentId(player));
    }

    /**
     * 現在のアカウント進行を使って指定した章の詳細を開きます。閲覧できない場合は一覧を開きます。
     * @param player ガイドを閲覧するプレイヤー
     * @param detail 開く章の詳細
     */
    public void openChapterDetail(@NotNull Player player, @NotNull DetailChapter detail) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        UUID accountId = astPlayer == null ? null : astPlayer.getAccount().getUuid();
        GuideEntry chapter = viewableChapter(accountId, detail);
        if (chapter == null) {
            openChapterList(player);
            return;
        }
        if (detail == DetailChapter.FOURTH && astPlayer != null) {
            guideService.reconcileFourthChapterSkillProgress(astPlayer, false);
        }
        if (detail == DetailChapter.FIFTH && astPlayer != null) {
            guideService.reconcileFifthChapterProgress(astPlayer);
        }
        if (detail == DetailChapter.SEVENTH && astPlayer != null) {
            guideService.reconcileSeventhChapterProgress(astPlayer);
        }
        GuideStep next = guideService.nextIncompleteStep(accountId, chapter);
        String name = ColorCodeUtil.toPlainText(guideService.resolveText(chapter.title()), "チャプター");
        Inventory inventory = Bukkit.createInventory(
            new MenuInventoryHolder(MenuScreen.GUIDE, -1, 0, detail.contentId(next)), SIZE,
            Component.text("第" + detail.number() + "章 " + name, NamedTextColor.GOLD)
        );
        guideScreenView.renderChapterDetail(inventory, detail.number(), chapter, guideService, accountId, next);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory);
    }

    /**
     * 章の詳細を開いている時、選択位置で実行できるアクションを返します。
     * @param player 操作するアカウントのプレイヤー
     * @param detail 表示中の章の詳細
     * @param slot 選択位置
     * @param contentId 画面を開いた時の手順
     * @return 現在の手順に一致するアクション。表示不可、手順が変更済み、またはアクションがなければ null
     */
    public @Nullable GuideAction chapterDetailAction(@NotNull Player player, @NotNull DetailChapter detail,
                                                     int slot, @NotNull String contentId) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        UUID accountId = astPlayer == null ? null : astPlayer.getAccount().getUuid();
        GuideEntry chapter = viewableChapter(accountId, detail);
        if (chapter == null) return null;
        GuideStep next = guideService.nextIncompleteStep(accountId, chapter);
        if (next == null || !contentId.equals(detail.contentId(next))) return null;
        return slot == GuideScreenView.TUTORIAL_ACTION_SLOT || GuideScreenView.isDetailStepSlot(slot, chapter, next)
            ? next.action() : null;
    }

    /**
     * 表示中の章が現在の進行を示しているか確認します。
     * @param player 進行を確認するプレイヤー
     * @param detail 表示中の章の詳細
     * @param contentId 表示中の手順または完了を表す画面 ID
     * @return 閲覧可能で、画面と現在の進行が一致すれば true
     */
    public boolean isChapterDetailCurrent(@NotNull Player player, @NotNull DetailChapter detail,
                                           @NotNull String contentId) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        UUID accountId = astPlayer == null ? null : astPlayer.getAccount().getUuid();
        GuideEntry chapter = viewableChapter(accountId, detail);
        return chapter != null && contentId.equals(detail.contentId(guideService.nextIncompleteStep(accountId, chapter)));
    }

    /**
     * アカウントの進行状態から一覧に表示し、操作できる章の定義を返します。
     * @param accountId アカウント ID。取得前は null
     * @param detail 照会する章の詳細
     * @return 閲覧可能な章。未解放・未読込・マスターなしの場合は null
     */
    private @Nullable GuideEntry viewableChapter(@Nullable UUID accountId, @NotNull DetailChapter detail) {
        if (accountId == null || !guideService.isProgressLoaded(accountId)
            || (detail == DetailChapter.SECOND && !guideService.isFirstChapterCompleted(accountId))
            || (detail == DetailChapter.THIRD && !guideService.isThirdChapterUnlocked(accountId))
            || (detail == DetailChapter.FOURTH && !guideService.isFourthChapterUnlocked(accountId))
            || (detail == DetailChapter.FIFTH && !guideService.isFifthChapterUnlocked(accountId))
            || (detail == DetailChapter.SIXTH && !guideService.isSixthChapterUnlocked(accountId))
            || (detail == DetailChapter.SEVENTH && !guideService.isSeventhChapterUnlocked(accountId))) return null;
        return guideService.getById(detail.guideId());
    }

    /**
     * 第1章詳細またはガイド一覧を開き、同じページの表示成功を確認してガイド閲覧を記録します。
     * @param player ガイドを閲覧するプレイヤー
     * @param overview ガイド一覧を表示する場合は true
     * @param contentId 第1章の手順または進行の読込状態を示す画面 ID
     */
    private void showChapter(@NotNull Player player, boolean overview, @NotNull String contentId) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        UUID accountId = astPlayer == null ? null : astPlayer.getAccount().getUuid();
        int completed = guideService.tutorialCompletedStepCount(accountId);
        // 読込・失敗画面は専用のcontentIdを保持し、再試行を通常の章選択と区別します。
        boolean chapterList = overview && completed >= 0;
        if (chapterList && astPlayer != null && guideService.isFirstChapterCompleted(accountId)) {
            guideService.reconcileSecondChapterSkillProgress(astPlayer, false);
            guideService.reconcileFourthChapterSkillProgress(astPlayer, false);
            guideService.reconcileFifthChapterProgress(astPlayer);
            guideService.reconcileSixthChapterProgress(astPlayer);
            guideService.reconcileSeventhChapterProgress(astPlayer);
        }
        String holderId = chapterList ? GuideScreenView.CHAPTER_LIST : contentId;
        String title = chapterList ? "チャプター一覧"
            : GuideScreenView.title(overview, contentId, completed, guideService.getById(GuideService.INITIAL_GUIDE_ID));
        Inventory inventory = Bukkit.createInventory(
            new MenuInventoryHolder(MenuScreen.GUIDE, -1, 0, holderId), SIZE,
            Component.text(title, NamedTextColor.GOLD)
        );
        drawChapter(inventory, overview, chapterList, accountId, contentId, completed);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory, () -> {
            if (completed >= 0 && !GuideScreenView.TUTORIAL_LOADING.equals(contentId)
                && !GuideScreenView.TUTORIAL_LOAD_FAILED.equals(contentId) && !GuideScreenView.TUTORIAL_UNAVAILABLE.equals(contentId)
                && astPlayer != null && accountId.equals(astPlayer.getAccount().getUuid())
                && AstPlayerCache.get(player) == astPlayer && player.isOnline()
                && BedrockMenuInventory.displayed(player, inventory) != null
                && !guideService.isInitialGuideOpened(accountId)) {
                guideService.recordCondition(astPlayer, GuideConditionType.GUIDE_OPENED, null);
                plugin.refreshQuestHud(astPlayer);
            }
            if (GuideScreenView.TUTORIAL_LOADING.equals(contentId)) {
                refreshChapterAfterLoad(player, inventory, overview);
            }
        });
    }

    /**
     * ガイド進行が変わったとき、表示中のチャプター一覧だけをその場で再描画します。
     * @param player 現在のプレイヤーセッション
     * @param displayed 実際に表示中の上段インベントリ
     */
    public void refreshChapterList(@NotNull AstPlayer player, @NotNull Inventory displayed) {
        UUID accountId = player.getAccount().getUuid();
        int completed = guideService.tutorialCompletedStepCount(accountId);
        if (completed >= 0) {
            drawChapter(displayed, true, true, accountId, GuideScreenView.CHAPTER_LIST, completed);
        }
    }

    /** 第1章の詳細または閲覧可能な章の一覧を描画します。 */
    private void drawChapter(Inventory inventory, boolean overview, boolean chapterList,
                             UUID accountId, String contentId, int completed) {
        GuideEntry first = guideService.getById(GuideService.INITIAL_GUIDE_ID);
        if (chapterList) {
            if (first != null && accountId != null) {
                GuideEntry second = viewableChapter(accountId, DetailChapter.SECOND);
                GuideEntry third = viewableChapter(accountId, DetailChapter.THIRD);
                GuideEntry fourth = viewableChapter(accountId, DetailChapter.FOURTH);
                GuideEntry fifth = viewableChapter(accountId, DetailChapter.FIFTH);
                GuideEntry sixth = viewableChapter(accountId, DetailChapter.SIXTH);
                GuideEntry seventh = viewableChapter(accountId, DetailChapter.SEVENTH);
                guideScreenView.renderChapterList(inventory, first, second, third, fourth, fifth, sixth, seventh,
                    guideService, accountId);
                return;
            }
        }
        guideScreenView.renderChapter(inventory, overview, contentId, first, guideService, accountId, completed);
    }

    /**
     * 進行の読み込み結果が届いた時点で同じ論理ページが表示中なら、ガイド画面を更新します。
     * @param player ガイドを閲覧するプレイヤー
     * @param inventory 読み込み中の論理ページ
     * @param overview 読み込み後にガイド一覧を表示する場合は true
     */
    private void refreshChapterAfterLoad(@NotNull Player player, @NotNull Inventory inventory, boolean overview) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) return;
        UUID accountId = astPlayer.getAccount().getUuid();
        guideService.loadProgressAsync(accountId).whenComplete((loaded, failure) ->
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!player.isOnline() || AstPlayerCache.get(player) != astPlayer
                    || !accountId.equals(astPlayer.getAccount().getUuid())
                    || BedrockMenuInventory.displayed(player, inventory) == null) return;
                String current = getTutorialContentId(player);
                if (!GuideScreenView.TUTORIAL_LOADING.equals(current)) {
                    showChapter(player, overview, current);
                } else if (failure != null || !Boolean.TRUE.equals(loaded)) {
                    showChapter(player, overview, GuideScreenView.TUTORIAL_LOAD_FAILED);
                }
            })
        );
    }

    public boolean isCurrentChapterStepSlot(int slot, @NotNull String contentId) {
        return GuideScreenView.isCurrentStepSlot(slot, guideService.getById(GuideService.INITIAL_GUIDE_ID), contentId);
    }

    public void openTrash(@NotNull Player player, @NotNull List<ItemStack> trashItems, int pageIndex) {
        int normalizedPage = trashScreenView.normalizePage(pageIndex, trashItems.size());
        int totalPages = trashScreenView.totalPages(trashItems.size());
        Component title = Component.text("ゴミ箱 " + (normalizedPage + 1) + "/" + totalPages, NamedTextColor.RED);
        Inventory inventory = Bukkit.createInventory(new MenuInventoryHolder(MenuScreen.TRASH, -1, normalizedPage), SIZE, title);
        trashScreenView.render(inventory, trashItems, normalizedPage);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory);
    }

    public void renderTrash(@NotNull Inventory inventory, @NotNull List<ItemStack> trashItems, int pageIndex) {
        trashScreenView.render(inventory, trashItems, pageIndex);
    }

    public void openTrashConfirm(@NotNull Player player, @NotNull List<ItemStack> trashItems, int pageIndex) {
        Component title = TrashConfirmScreenView.CONFIRM_MESSAGE;
        Inventory inventory = Bukkit.createInventory(
            new MenuInventoryHolder(MenuScreen.TRASH_CONFIRM, -1, 0),
            io.github.maaasu.astralRecord.shared.gui.confirm.ConfirmDialogView.SIZE,
            title
        );
        trashConfirmScreenView.render(inventory, trashItems, 0);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory);
    }

    public void openSell(@NotNull Player player, @NotNull List<ItemStack> sellItems, int pageIndex) {
        int normalizedPage = sellScreenView.normalizePage(pageIndex, sellItems.size());
        int totalPages = sellScreenView.totalPages(sellItems.size());
        Component title = Component.text("売却 " + (normalizedPage + 1) + "/" + totalPages, NamedTextColor.GOLD);
        Inventory inventory = Bukkit.createInventory(new MenuInventoryHolder(MenuScreen.SELL, -1, normalizedPage), SIZE, title);
        sellScreenView.render(inventory, sellItems, normalizedPage);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory);
    }

    /**
     * 売却 GUI の内容を既存 inventory に再描画します。
     *
     * @param inventory 再描画対象の売却 GUI inventory
     * @param sellItems 表示する売却候補アイテム
     * @param pageIndex 表示ページ番号
     */
    public void renderSell(@NotNull Inventory inventory, @NotNull List<ItemStack> sellItems, int pageIndex) {
        sellScreenView.render(inventory, sellItems, pageIndex);
    }

    public void openSellConfirm(@NotNull Player player, @NotNull List<ItemStack> sellItems, int pageIndex) {
        Inventory inventory = Bukkit.createInventory(
            new MenuInventoryHolder(MenuScreen.SELL_CONFIRM, -1, 0),
            io.github.maaasu.astralRecord.shared.gui.confirm.ConfirmDialogView.SIZE,
            SellConfirmScreenView.CONFIRM_MESSAGE
        );
        sellConfirmScreenView.render(inventory, sellItems, 0);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory);
    }

    public void openStorage(
        @NotNull Player player,
        @NotNull List<StorageViewEntry> storageItems,
        @NotNull StorageViewOptions options,
        int pageIndex,
        int maxPageCount
    ) {
        int normalizedPage = storageScreenView.normalizePage(pageIndex, storageItems.size(), maxPageCount);
        int totalPages = storageScreenView.totalPages(storageItems.size(), maxPageCount);
        Component title = Component.text("ストレージ " + (normalizedPage + 1) + "/" + totalPages, NamedTextColor.GOLD);
        Inventory inventory = Bukkit.createInventory(new MenuInventoryHolder(MenuScreen.STORAGE, -1, normalizedPage), SIZE, title);
        storageScreenView.render(inventory, storageItems, options, normalizedPage, maxPageCount);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory);
    }

    public void renderStorage(
        @NotNull Inventory inventory,
        @NotNull List<StorageViewEntry> storageItems,
        @NotNull StorageViewOptions options,
        int pageIndex,
        int maxPageCount
    ) {
        storageScreenView.render(inventory, storageItems, options, pageIndex, maxPageCount);
    }

    /**
     * ストレージのフィルター候補一覧GUIを開きます。
     *
     * @param player 表示対象プレイヤー
     * @param filterType 候補種別
     * @param page 表示する候補とページ
     */
    public void openStorageFilter(
        @NotNull Player player,
        @NotNull StorageScreenView.FilterType filterType,
        @NotNull ItemFilterPage page
    ) {
        Inventory inventory = Bukkit.createInventory(
            new MenuInventoryHolder("filter:" + filterType.name(), page),
            PagedGuiView.SIZE,
            Component.text(filterType.title(), filterType.color())
        );
        page.render(inventory, filterType.color(), new GuiNavigationDestination(Material.CHEST, "ストレージ"));
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory);
    }

    /** 統合版では共通チェストの論理ページから、表示中の候補を参照します。 */
    public @Nullable ItemFilterPage getStorageFilterPage(@NotNull Inventory inventory) {
        return BedrockMenuInventory.holder(inventory) instanceof MenuInventoryHolder holder ? holder.storageFilterPage() : null;
    }

    public @NotNull ItemStack createCraftResultIcon() {
        return craftShortcutView.createCraftResultIcon();
    }

    public void renderCraftShortcuts(
        @NotNull AstPlayer astPlayer,
        @NotNull MenuShortcutSettings settings,
        @NotNull PlayerGuiRenderContext context
    ) {
        if (astPlayer.isBedrock()) {
            Player player = astPlayer.getBukkit();
            boolean shortcutRemoved = craftShortcutView.clearCraftShortcuts(player);
            shortcutRemoved |= craftShortcutView.removeCraftShortcutItems(player);
            if (shortcutRemoved) {
                player.updateInventory();
            }
            return;
        }
        craftShortcutView.renderCraftShortcuts(
            astPlayer.getBukkit(),
            settings,
            context
        );
    }

    /**
     * プレイヤーのクラフト欄に残った shortcut item を除去します。
     * インベントリ同期は行わず、変更有無だけを返します。
     *
     * @param player 対象プレイヤー
     * @return shortcut item を除去した場合は {@code true}
     */
    public boolean clearCraftShortcuts(@NotNull Player player) {
        return craftShortcutView.clearCraftShortcuts(player);
    }

    /**
     * 指定したクラフト欄から shortcut item だけを除去します。
     * 通常のクラフト入力・結果は保持し、インベントリ同期は行いません。
     *
     * @param inventory 対象クラフト欄
     * @return shortcut item を除去した場合は {@code true}
     */
    public boolean clearCraftShortcuts(@NotNull CraftingInventory inventory) {
        return craftShortcutView.clearCraftShortcuts(inventory);
    }

    /**
     * プレイヤーの所持品とカーソルから shortcut item を除去します。
     * インベントリ同期は行わず、変更有無だけを返します。
     *
     * @param player 対象プレイヤー
     * @return shortcut item を除去した場合は {@code true}
     */
    public boolean removeCraftShortcutItems(@NotNull Player player) {
        return craftShortcutView.removeCraftShortcutItems(player);
    }

    /**
     * プレイヤークラフト欄に表示するメニューショートカット用ダミーアイテムかを判定します。
     *
     * @param itemStack 判定対象の ItemStack。null または AIR の場合は false
     * @return メニューショートカット用ダミーアイテムであれば true
     */
    public boolean isCraftShortcutItem(@Nullable ItemStack itemStack) {
        return craftShortcutView.isCraftShortcutIcon(itemStack);
    }

    /**
     * 論理ページまたは表示中の上段がメニュー画面かを判定します。
     * @param inventory 判定対象。未指定の場合は null
     * @return メニュー画面の場合は true
     */
    public boolean isMenuInventory(@Nullable Inventory inventory) {
        return inventory != null && BedrockMenuInventory.holder(inventory) instanceof MenuInventoryHolder;
    }

    /**
     * 論理ページまたは表示中の上段からメニュー画面種別を返します。
     * @param inventory 照会対象。未指定の場合は null
     * @return メニュー画面種別。メニュー画面でなければ null
     */
    public @Nullable MenuScreen getMenuScreen(@Nullable Inventory inventory) {
        if (inventory != null && BedrockMenuInventory.holder(inventory) instanceof MenuInventoryHolder holder) {
            return holder.screen();
        }
        return null;
    }

    /**
     * 論理ページまたは表示中の上段からメニューのページ番号を返します。
     * @param inventory 照会対象。未指定の場合は null
     * @return 0 始まりのページ番号。メニュー画面でなければ 0
     */
    public int getPageIndex(@Nullable Inventory inventory) {
        if (inventory != null && BedrockMenuInventory.holder(inventory) instanceof MenuInventoryHolder holder) {
            return holder.pageIndex();
        }
        return 0;
    }

    /**
     * 論理ページまたは表示中の上段からメニュー固有の画面 ID を返します。
     * @param inventory 照会対象。未指定の場合は null
     * @return 画面 ID。メニュー画面以外または未設定の場合は null
     */
    public @Nullable String getContentId(@Nullable Inventory inventory) {
        if (inventory != null && BedrockMenuInventory.holder(inventory) instanceof MenuInventoryHolder holder) {
            return holder.contentId();
        }
        return null;
    }

    /**
     * 論理ページまたは表示中の上段から装備の表示対象プレイヤー ID を返します。
     *
     * @param inventory 判定対象の inventory
     * @return 装備対象プレイヤー ID。装備画面以外または未設定の場合は null
     */
    public @Nullable UUID getEquipmentTargetId(@Nullable Inventory inventory) {
        if (inventory != null && BedrockMenuInventory.holder(inventory) instanceof MenuInventoryHolder holder
            && holder.screen() == MenuScreen.EQUIPMENT_GUI) {
            return holder.equipmentTargetId();
        }
        return null;
    }

    /**
     * 論理ページまたは表示中の上段が装備の参照専用画面か判定します。
     *
     * @param inventory 判定対象の inventory
     * @return 他プレイヤー装備の参照専用画面なら true
     */
    public boolean isEquipmentReadOnly(@Nullable Inventory inventory) {
        return inventory != null
            && BedrockMenuInventory.holder(inventory) instanceof MenuInventoryHolder holder
            && holder.screen() == MenuScreen.EQUIPMENT_GUI
            && holder.equipmentReadOnly();
    }

    /**
     * 本人が開いている装備画面のペット枠だけを、非同期装備確定後に更新します。
     * @param player 操作した本人。他者の参照画面は更新しません
     */
    public void refreshPetEquipmentSlot(@NotNull Player player) {
        Inventory inventory = player.getOpenInventory().getTopInventory();
        if (BedrockMenuInventory.holder(inventory) instanceof MenuInventoryHolder holder
            && holder.screen() == MenuScreen.EQUIPMENT_GUI && !holder.equipmentReadOnly()) {
            equipmentMenuScreenView.renderPetSlot(inventory, player);
        }
    }

    public @Nullable EquipmentType getEquipmentTypeAtSlot(int rawSlot) {
        return equipmentMenuScreenView.getEquipmentTypeAtSlot(rawSlot);
    }

    public boolean isExtendedAccessorySlot(int rawSlot) {
        return equipmentMenuScreenView.isExtendedAccessorySlot(rawSlot);
    }

    /**
     * 装備 GUI の物理スロットから種類別アクセサリ種別を解決します。
     *
     * @param rawSlot GUI の物理スロット
     * @return 対応する種別。対象外の場合は null
     */
    public @Nullable AccessorySlotType getAccessorySlotTypeAtSlot(int rawSlot) {
        return equipmentMenuScreenView.getAccessorySlotTypeAtSlot(rawSlot);
    }

    public boolean isEquipmentItemSlot(int rawSlot) {
        return equipmentMenuScreenView.isEquipmentItemSlot(rawSlot);
    }

    public @Nullable ItemStack getEquipmentGuiItem(@NotNull Inventory inventory, int slot) {
        return equipmentMenuScreenView.getEquipmentGuiItem(inventory, slot);
    }

    public @Nullable ItemStack getEquipmentSlotPlaceholder(int slot) {
        return equipmentMenuScreenView.createPlaceholderForSlot(slot);
    }

    public int getSlotForEquipmentType(@NotNull EquipmentType equipmentType) {
        return equipmentMenuScreenView.getSlotForEquipmentType(equipmentType);
    }

    /**
     * 指定した種類のアクセサリを配置できる最初の空き枠を返します。
     *
     * @param inventory 装備 GUI
     * @param accessoryType 配置するアクセサリ種別
     * @return 空き GUI スロット。空きがない場合は -1
     */
    public int firstEmptyAccessorySlot(
        @NotNull Inventory inventory,
        @NotNull AccessorySlotType accessoryType
    ) {
        return equipmentMenuScreenView.firstEmptyAccessorySlot(inventory, accessoryType);
    }

    public @NotNull ItemStack[] getAccessoryItems(@NotNull Inventory inventory) {
        return equipmentMenuScreenView.getAccessoryItems(inventory);
    }

    /**
     * 開いている装備 GUI のメインスロット表示を更新します。
     *
     * @param inventory 装備 GUI
     * @param itemStack 選択中ホットバーのアイテム
     */
    public void updateEquipmentMainHandItem(@NotNull Inventory inventory, @Nullable ItemStack itemStack) {
        equipmentMenuScreenView.updateMainHandItem(inventory, itemStack);
    }

    public int getCraftShortcutIndex(int rawSlot) {
        return craftShortcutView.getCraftShortcutIndex(rawSlot);
    }

    public boolean hasPreviousCurrencyPage(int pageIndex) {
        return currencyGuiView.hasPreviousPage(pageIndex);
    }

    public boolean hasNextCurrencyPage(@NotNull List<ItemStack> currencyItems, int pageIndex) {
        return currencyGuiView.hasNextPage(pageIndex, currencyItems.size());
    }

    public boolean hasPreviousTrashPage(int pageIndex) {
        return trashScreenView.hasPreviousPage(pageIndex);
    }

    public boolean hasNextTrashPage(@NotNull List<ItemStack> trashItems, int pageIndex) {
        return trashScreenView.hasNextPage(pageIndex, trashItems.size());
    }

    public boolean hasPreviousTrashConfirmPage(int pageIndex) {
        return trashConfirmScreenView.hasPreviousPage(pageIndex);
    }

    public boolean hasNextTrashConfirmPage(@NotNull List<ItemStack> trashItems, int pageIndex) {
        return trashConfirmScreenView.hasNextPage(pageIndex, trashItems.size());
    }

    public boolean hasPreviousSellPage(int pageIndex) {
        return sellScreenView.hasPreviousPage(pageIndex);
    }

    public boolean hasNextSellPage(@NotNull List<ItemStack> sellItems, int pageIndex) {
        return sellScreenView.hasNextPage(pageIndex, sellItems.size());
    }

    public boolean hasPreviousStoragePage(int pageIndex) {
        return storageScreenView.hasPreviousPage(pageIndex);
    }

    public boolean hasNextStoragePage(
        @NotNull List<StorageViewEntry> storageItems,
        int pageIndex,
        int maxPageCount
    ) {
        return storageScreenView.hasNextPage(pageIndex, storageItems.size(), maxPageCount);
    }

    public boolean isTrashContentPlaceholder(@Nullable ItemStack itemStack) {
        return trashScreenView.isContentPlaceholder(itemStack);
    }

    public boolean isTrashConfirmContentPlaceholder(@Nullable ItemStack itemStack) {
        return trashConfirmScreenView.isContentPlaceholder(itemStack);
    }

    public boolean isSellContentPlaceholder(@Nullable ItemStack itemStack) {
        return sellScreenView.isContentPlaceholder(itemStack);
    }

    public boolean isSellConfirmContentPlaceholder(@Nullable ItemStack itemStack) {
        return sellConfirmScreenView.isContentPlaceholder(itemStack);
    }

    public boolean isStorageContentPlaceholder(@Nullable ItemStack itemStack) {
        return storageScreenView.isContentPlaceholder(itemStack);
    }

    public @Nullable UUID getStorageEntryId(@Nullable ItemStack itemStack) {
        return storageScreenView.getEntryId(itemStack);
    }

    public @Nullable String getClassId(@Nullable ItemStack itemStack) {
        return classScreenView.getClassId(itemStack);
    }

}
