package io.github.maaasu.astralRecord.feature.menu.event;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.core.event.AbstractEventHandler;
import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.currency.service.CurrencyService;
import io.github.maaasu.astralRecord.feature.currency.event.CurrencyExchangeGuiEventHandler;
import io.github.maaasu.astralRecord.feature.currency.view.CurrencyGuiView;
import io.github.maaasu.astralRecord.feature.guide.model.GuideActionType;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.menu.view.screen.BuffScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.GuideScreenView;
import io.github.maaasu.astralRecord.feature.menu.view.screen.GuideScreenView.DetailChapter;
import io.github.maaasu.astralRecord.feature.menu.view.screen.ItemProtectionScreenView;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryClickGuard;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.item.service.ItemTransferSupport;
import io.github.maaasu.astralRecord.feature.menu.model.MenuScreen;
import io.github.maaasu.astralRecord.feature.menu.model.MenuShortcutAction;
import io.github.maaasu.astralRecord.feature.menu.model.MenuShortcutSettings;
import io.github.maaasu.astralRecord.feature.menu.player.PlayerBrowserGuiEventHandler;
import io.github.maaasu.astralRecord.feature.menu.service.MenuGuiTransitionService;
import io.github.maaasu.astralRecord.feature.menu.service.PlayerGuiRenderContextFactory;
import io.github.maaasu.astralRecord.feature.menu.service.TrashService;
import io.github.maaasu.astralRecord.feature.menu.view.MenuInventoryHolder;
import io.github.maaasu.astralRecord.feature.menu.view.MenuView;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.event.PlayerRuntimeDiscardEvent;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.playersetting.gui.PlayerSettingGui;
import io.github.maaasu.astralRecord.feature.sell.service.SellService;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.feature.storage.service.StorageService;
import io.github.maaasu.astralRecord.feature.trade.gui.TradeGui;
import io.github.maaasu.astralRecord.feature.world.service.ReturnToBaseService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.shared.gui.BedrockMenuInventory;
import io.github.maaasu.astralRecord.shared.gui.BedrockMenuPageChangeEvent;
import io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport;
import io.github.maaasu.astralRecord.shared.gui.GuiPagination;
import io.github.maaasu.astralRecord.shared.gui.confirm.ConfirmDialogView;
import io.github.maaasu.astralRecord.shared.gui.hotbar.HotbarShortcutClickSupport;
import io.github.maaasu.astralRecord.shared.gui.hotbar.HotbarShortcutGuiSupport;
import io.github.maaasu.astralRecord.shared.gui.paging.PagedGuiView;
import io.github.maaasu.astralRecord.shared.gui.session.GuiSessionEndEvent;
import io.github.maaasu.astralRecord.shared.gui.sound.GuiSound;
import io.github.maaasu.astralRecord.shared.interaction.InputClaimPolicy;
import io.github.maaasu.astralRecord.shared.interaction.InputFamily;
import io.github.maaasu.astralRecord.shared.interaction.InteractionCandidateOrder;
import io.github.maaasu.astralRecord.shared.interaction.InteractionTier;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInputCandidate;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInputContext;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInputResolver;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInteractionSnapshot;
import io.github.maaasu.astralRecord.shared.masterdata.tag.MasterTagIds;
import io.github.maaasu.astralRecord.shared.gui.GuiResourcePackTitle;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class MenuOpenEventHandler extends AbstractEventHandler
    implements PlayerInputResolver<PlayerInteractionSnapshot> {
    private static final long BUFF_GUI_REFRESH_INTERVAL_TICKS = 20L;
    private static final long CRAFT_SHORTCUT_DROP_CLEANUP_INTERVAL_TICKS = 20L * 60L;

    private final AstralRecord plugin;
    private final MenuView menuView;
    private final ItemProtectionScreenView itemProtectionScreenView = new ItemProtectionScreenView();
    private final InventoryService inventoryService;
    private final CurrencyService currencyService;
    private final CurrencyExchangeGuiEventHandler currencyExchangeGuiEventHandler;
    private final StatusService statusService;
    private final PlayerGuiRenderContextFactory playerGuiRenderContextFactory;
    private final MenuGuiTransitionService menuGuiTransitionService;
    private final TrashService trashService;
    private final SellService sellService;
    private final StorageService storageService;
    private final ReturnToBaseService returnToBaseService;
    private final Set<UUID> craftRenderSuppressed = ConcurrentHashMap.newKeySet();
    private final BukkitTask buffGuiRefreshTask;
    private final BukkitTask craftShortcutDropCleanupTask;

    /**
     * メニュー GUI 全体のイベント振り分けを行うハンドラを初期化します。
     *
     * @param plugin プラグイン本体
     * @param menuView メニュー GUI 表示
     * @param inventoryService インベントリサービス
     * @param currencyService 通貨サービス
     * @param currencyExchangeGuiEventHandler 両替GUIハンドラ
     * @param statusService ステータスサービス
     * @param playerGuiRenderContextFactory GUI 描画コンテキスト生成ファクトリ
     * @param menuGuiTransitionService GUI 切替サービス
     * @param trashService ゴミ箱 GUI サービス
     * @param sellService 売却 GUI サービス
     * @param storageService ストレージ GUI サービス
     * @param returnToBaseService 拠点帰還サービス
     */
    public MenuOpenEventHandler(
        @NotNull AstralRecord plugin,
        @NotNull MenuView menuView,
        @NotNull InventoryService inventoryService,
        @NotNull CurrencyService currencyService,
        @NotNull CurrencyExchangeGuiEventHandler currencyExchangeGuiEventHandler,
        @NotNull StatusService statusService,
        @NotNull PlayerGuiRenderContextFactory playerGuiRenderContextFactory,
        @NotNull MenuGuiTransitionService menuGuiTransitionService,
        @NotNull TrashService trashService,
        @NotNull SellService sellService,
        @NotNull StorageService storageService,
        @NotNull ReturnToBaseService returnToBaseService
    ) {
        this.plugin = plugin;
        this.menuView = menuView;
        this.inventoryService = inventoryService;
        this.currencyService = currencyService;
        this.currencyExchangeGuiEventHandler = currencyExchangeGuiEventHandler;
        this.statusService = statusService;
        this.playerGuiRenderContextFactory = playerGuiRenderContextFactory;
        this.menuGuiTransitionService = menuGuiTransitionService;
        this.trashService = trashService;
        this.sellService = sellService;
        this.storageService = storageService;
        this.returnToBaseService = returnToBaseService;
        this.buffGuiRefreshTask = plugin.getServer().getScheduler().runTaskTimer(
            plugin,
            (Runnable) this::refreshOpenBuffMenus,
            BUFF_GUI_REFRESH_INTERVAL_TICKS,
            BUFF_GUI_REFRESH_INTERVAL_TICKS
        );
        this.craftShortcutDropCleanupTask = plugin.getServer().getScheduler().runTaskTimer(
            plugin,
            (Runnable) this::removeDroppedCraftShortcutItems,
            CRAFT_SHORTCUT_DROP_CLEANUP_INTERVAL_TICKS,
            CRAFT_SHORTCUT_DROP_CLEANUP_INTERVAL_TICKS
        );
    }

    @Override
    public void cleanup() {
        super.cleanup();
        buffGuiRefreshTask.cancel();
        craftShortcutDropCleanupTask.cancel();
    }

    @Override
    public @NotNull List<PlayerInputCandidate> resolve(
        @NotNull PlayerInputContext<PlayerInteractionSnapshot> context
    ) {
        if (context.family() == InputFamily.RIGHT_CLICK) {
            PlayerInteractionSnapshot snapshot = context.inputSnapshot();
            AstPlayer astPlayer = AstPlayerCache.get(snapshot.player());
            if (isPlayerMode(snapshot.player()) && snapshot.hand() != null && astPlayer != null) {
                ItemModel itemModel = inventoryService.getItemModelInHand(astPlayer, snapshot.hand());
                if (isMainMenuTool(itemModel)) {
                    return List.of(new PlayerInputCandidate(
                        "menu-tool-open",
                        InteractionTier.ITEM_USE,
                        0.0D,
                        InteractionCandidateOrder.MENU_SHORTCUT,
                        itemModel.getId() + ":" + snapshot.hand().name(),
                        InputClaimPolicy.CLAIM_AND_CANCEL,
                        () -> isMainMenuToolInHand(snapshot.player(), snapshot.hand()),
                        () -> {
                            GuiSound.OPEN.play(snapshot.player());
                            openMainMenu(snapshot.player());
                        }
                    ));
                }
            }
        }
        if (context.family() != InputFamily.DROP_ITEM
            || !(context.inputSnapshot().event() instanceof PlayerDropItemEvent event)
            || !menuView.isCraftShortcutItem(event.getItemDrop().getItemStack())) {
            return List.of();
        }
        return List.of(new PlayerInputCandidate(
            "menu-craft-shortcut-drop",
            InteractionTier.ITEM_USE,
            0.0D,
            InteractionCandidateOrder.MENU_SHORTCUT,
            event.getItemDrop().getUniqueId().toString(),
            InputClaimPolicy.CLAIM_AND_CANCEL,
            () -> runSafely(() -> {
                event.getItemDrop().remove();
                cleanupCraftShortcuts(event.getPlayer(), true);
            }, LogId.E_5600, event.getPlayer().getName())
        ));
    }

    private boolean isMainMenuTool(@Nullable ItemModel model) {
        return model != null
            && ItemCategory.fromApiValue(model.getCategory()) == ItemCategory.EQUIPMENT
            && model.getEquipment() != null
            && model.getEquipment().getSlot() == ItemEquipmentSlot.TOOL
            && MasterTagIds.Equipment.MAIN_MENU.equalsIgnoreCase(model.getEquipment().getTag());
    }

    private boolean isMainMenuToolInHand(@Nullable Player player, @Nullable EquipmentSlot hand) {
        if (!isPlayerMode(player) || player == null || hand == null) {
            return false;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        return astPlayer != null && isMainMenuTool(inventoryService.getItemModelInHand(astPlayer, hand));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrepareItemCraft(PrepareItemCraftEvent event) {
        String playerName = event.getView().getPlayer() instanceof Player p ? p.getName() : "unknown";
        runSafely(() -> {
            if (!isPlayerCraftingInventory(event.getInventory())) {
                return;
            }
            if (!(event.getView().getPlayer() instanceof Player player)) {
                return;
            }
            if (craftRenderSuppressed.contains(player.getUniqueId())) {
                return;
            }
            scheduleCraftShortcutRender(player);
        }, LogId.E_5600, playerName);
    }

    /**
     * GUI の表示に必要な所持品描画と、ガイド履歴から戻った場合の再描画を予約します。
     * @param event インベントリ表示イベント
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        runSafely(() -> {
            if (event.getPlayer() instanceof Player player) {
                scheduleCraftShortcutRender(player);
                applyHotbarShortcutMode(player, event.getInventory());
                menuGuiTransitionService.applyPlayerInventoryDummy(player, event.getInventory(), event.getView().getType());
                refreshChapterDetailAfterOpen(player, BedrockMenuInventory.page(event.getInventory()));
            }
        }, LogId.E_5600, event.getPlayer().getName());
    }

    /**
     * 統合版の同じチェストでページを切り替えたときに、切替先のホットバーとガイド履歴を更新します。
     * @param event 物理チェストの内容を差し替えた後のイベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBedrockMenuPageChange(@NotNull BedrockMenuPageChangeEvent event) {
        Player player = event.getPlayer();
        runSafely(() -> {
            Inventory inventory = event.getInventory();
            applyHotbarShortcutMode(player, inventory);
            refreshChapterDetailAfterOpen(player, BedrockMenuInventory.page(inventory));
        }, LogId.E_5600, player.getName());
    }

    /**
     * ガイド進行が変わったとき、現在開いているガイド画面に反映します。
     * @param session 対象プレイヤーの現在のセッション
     */
    public void refreshGuideProgress(@NotNull AstPlayer session) {
        Player player = session.getBukkit();
        if (GuiOpenSupport.hasPendingTransition(player.getUniqueId())) return;
        Inventory displayed = player.getOpenInventory().getTopInventory();
        if (menuView.getMenuScreen(displayed) != MenuScreen.GUIDE) return;
        if (GuideScreenView.CHAPTER_LIST.equals(menuView.getContentId(displayed))) {
            menuView.refreshChapterList(session, displayed);
        } else {
            refreshChapterDetailAfterOpen(player, BedrockMenuInventory.page(displayed));
        }
    }

    /**
     * 戻る履歴から古い第2章以降の詳細を開いた場合、同じ論理ページの表示中に現在の手順へ更新します。
     * @param player 表示対象プレイヤー
     * @param page 表示先の論理ページ
     */
    private void refreshChapterDetailAfterOpen(@NotNull Player player, @NotNull Inventory page) {
        if (menuView.getMenuScreen(page) != MenuScreen.GUIDE) return;
        String contentId = menuView.getContentId(page);
        DetailChapter chapter = DetailChapter.fromContentId(contentId);
        if (chapter == null || menuView.isChapterDetailCurrent(player, chapter, contentId)) return;
        AstPlayer session = AstPlayerCache.get(player);
        if (session == null) return;
        UUID accountId = session.getAccount().getUuid();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || AstPlayerCache.get(player) != session
                || !accountId.equals(session.getAccount().getUuid())
                || BedrockMenuInventory.displayed(player, page) == null
                || GuiOpenSupport.hasPendingTransition(player.getUniqueId())
                || menuView.isChapterDetailCurrent(player, chapter, contentId)) return;
            switchGuiWithoutInventoryReload(player, () -> menuView.openChapterDetail(player, chapter));
        });
    }

    /**
     * ホットバーショートカット対応の GUI を表示するプレイヤーのショートカットモードを有効にします。
     * @param player 表示対象プレイヤー
     * @param openedInventory 開かれた上段インベントリ
     */
    private void applyHotbarShortcutMode(@NotNull Player player, @NotNull Inventory openedInventory) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null || !astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        if (isHotbarShortcutGui(openedInventory)) {
            inventoryService.setHotbarShortcutMode(astPlayer, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        runSafely(() -> {
            if (event.getInventory() instanceof CraftingInventory inventory) {
                boolean shortcutRemoved = menuView.clearCraftShortcuts(inventory);
                if (event.getPlayer() instanceof Player player) {
                    shortcutRemoved |= menuView.removeCraftShortcutItems(player);
                    if (shortcutRemoved) {
                        player.updateInventory();
                    }
                }
            }
            if (event.getPlayer() instanceof Player player) {
                scheduleCraftShortcutRender(player);
            }
        }, LogId.E_5600, event.getPlayer().getName());
    }

    /**
     * GUI セッション終了時だけ共通 GUI の後片付けを実行します。
     *
     * @param event 共有基盤が終了を確定した GUI セッションイベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onGuiSessionEnd(@NotNull GuiSessionEndEvent event) {
        runSafely(() -> {
            Player player = event.getPlayer();
            Inventory inventory = event.getInventory();
            trashService.handleClose(inventory, player);
            sellService.handleClose(inventory, player);
            storageService.handleClose(player, inventory);
            if (menuGuiTransitionService.consumePlayerInventoryDummyApplied(player)
                && !menuGuiTransitionService.consumeSuppressedPlayerInventoryRestore(player)) {
                menuGuiTransitionService.restorePlayerInventory(player);
            }
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null) {
                inventoryService.setHotbarShortcutMode(astPlayer, false);
            }
            scheduleCraftShortcutRender(player);
        }, LogId.E_5600, event.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        runSafely(() -> {
            cleanupCraftShortcuts(event.getPlayer(), true);
            plugin.getServer().getScheduler().runTaskLater(
                plugin,
                () -> {
                    cleanupCraftShortcuts(event.getPlayer(), true);
                    scheduleCraftShortcutRender(event.getPlayer());
                },
                2L
            );
        }, LogId.E_5600, event.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        clearPlayerRuntime(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerRuntimeDiscard(PlayerRuntimeDiscardEvent event) {
        clearPlayerRuntime(event.getPlayer());
    }

    private void clearPlayerRuntime(Player player) {
        runSafely(() -> cleanupCraftShortcuts(player, false), LogId.E_5600, player.getName());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        runSafely(() -> cleanupCraftShortcuts(event.getPlayer(), true), LogId.E_5600, event.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemSpawn(ItemSpawnEvent event) {
        runSafely(() -> {
            if (!menuView.isCraftShortcutItem(event.getEntity().getItemStack())) {
                return;
            }
            event.setCancelled(true);
        }, LogId.E_5600, event.getEntity().getWorld().getName());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntityPickupItem(EntityPickupItemEvent event) {
        runSafely(() -> {
            if (!menuView.isCraftShortcutItem(event.getItem().getItemStack())) {
                return;
            }
            event.setCancelled(true);
            event.getItem().remove();
        }, LogId.E_5600, event.getItem().getWorld().getName());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        runSafely(() -> {
            if (!(event.getWhoClicked() instanceof Player player)) {
                return;
            }

            MenuScreen menuScreen = menuView.getMenuScreen(event.getView().getTopInventory());
            if (menuScreen == MenuScreen.CURRENCY) {
                event.setCancelled(true);
                handleCurrencyClick(event, player);
                return;
            }
            boolean itemProtection = menuScreen != null && menuScreen.isItemProtection();
            if (!itemProtection && handleCurrencyItemClick(event, player)) {
                return;
            }

            if (menuView.isMenuInventory(event.getView().getTopInventory())) {
                if (!AccountModeGuard.isGameplayPlayer(player)) {
                    event.setCancelled(true);
                    player.closeInventory();
                    return;
                }
                if (menuScreen == MenuScreen.TRASH || menuScreen == MenuScreen.TRASH_CONFIRM) {
                    trashService.handleClick(event);
                    return;
                }
                if (menuScreen == MenuScreen.SELL || menuScreen == MenuScreen.SELL_CONFIRM) {
                    sellService.handleClick(event);
                    return;
                }
                if (menuScreen == MenuScreen.STORAGE) {
                    storageService.handleClick(event);
                    return;
                }
                if (menuScreen == MenuScreen.EQUIPMENT_GUI) {
                    return;
                }
                if (!itemProtection && handleMenuHotbarShortcutClick(event, player)) {
                    return;
                }
                handleMenuClick(event);
                return;
            }

            if (isBedrockCraftingClick(event, player)) {
                event.setCancelled(true);
                return;
            }

            if (!isPlayerMode(player)) {
                return;
            }

            if (isCraftSlotSwapAttempt(event)) {
                GuiSound.DENY.play(player);
                return;
            }

            if (event.getView().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING) {
                return;
            }

            if (!isCraftMenuClick(event)) {
                scheduleCraftShortcutRender(player);
                return;
            }

            event.setCancelled(true);
            if (event.getRawSlot() == MenuView.CRAFT_RESULT_RAW_SLOT) {
                GuiSound.OPEN.play(player);
                openMainMenu(player);
                return;
            }

            int shortcutIndex = menuView.getCraftShortcutIndex(event.getRawSlot());
            if (shortcutIndex >= 0) {
                MenuShortcutAction action = MenuShortcutAction.defaultForSlot(shortcutIndex);
                executeShortcutAction(player, action, shortcutIndex);
            }
        }, LogId.E_5600, event.getWhoClicked().getName());
    }

    private boolean isCraftSlotSwapAttempt(@NotNull InventoryClickEvent event) {
        if (event.getView().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING) {
            return false;
        }

        int rawSlot = event.getRawSlot();
        if (rawSlot < MenuView.CRAFT_RESULT_RAW_SLOT
            || rawSlot >= MenuView.CRAFT_RESULT_RAW_SLOT + craftMenuSlotCount()) {
            return false;
        }

        return switch (event.getClick()) {
            case NUMBER_KEY, SWAP_OFFHAND -> true;
            default -> false;
        };
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        runSafely(() -> {
            if (menuView.isMenuInventory(event.getView().getTopInventory())) {
                MenuScreen menuScreen = menuView.getMenuScreen(event.getView().getTopInventory());
                if (event.getWhoClicked() instanceof Player player
                    && !AccountModeGuard.isGameplayPlayer(player)) {
                    event.setCancelled(true);
                    player.closeInventory();
                    return;
                }
                if (menuScreen == MenuScreen.TRASH || menuScreen == MenuScreen.TRASH_CONFIRM) {
                    trashService.handleDrag(event);
                    return;
                }
                if (menuScreen == MenuScreen.SELL || menuScreen == MenuScreen.SELL_CONFIRM) {
                    sellService.handleDrag(event);
                    return;
                }
                if (menuScreen == MenuScreen.STORAGE) {
                    storageService.handleDrag(event);
                    return;
                }
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player) {
                    GuiSound.DENY.play(player);
                }
                return;
            }

            if (!(event.getWhoClicked() instanceof Player player)) {
                return;
            }
            if (isBedrockCraftingDrag(event, player)) {
                event.setCancelled(true);
                return;
            }
            if (!isPlayerMode(player)) {
                return;
            }
            for (int rawSlot : event.getRawSlots()) {
                if (rawSlot >= MenuView.CRAFT_RESULT_RAW_SLOT
                    && rawSlot < MenuView.CRAFT_RESULT_RAW_SLOT + craftMenuSlotCount()) {
                    scheduleCraftShortcutRender(player);
                    return;
                }
            }
        }, LogId.E_5600, event.getWhoClicked().getName());
    }

    private void handleMenuClick(@NotNull InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        event.setCancelled(true);

        MenuScreen screen = menuView.getMenuScreen(event.getView().getTopInventory());
        if (screen == null) {
            return;
        }

        switch (screen) {
            case MAIN -> handleMainMenuClick(event, player);
            case BUFF -> handleBuffClick(player, event.getRawSlot());
            case CLASS -> handleClassClick(player, event.getCurrentItem(), event.getRawSlot());
            case EQUIPMENT_GUI -> {
            }
            case CURRENCY -> handleCurrencyClick(event, player);
            case GUIDE -> handleGuideClick(event, player);
            case ITEM_PROTECTION, ITEM_PROTECTION_ENABLE, ITEM_PROTECTION_DISABLE ->
                handleItemProtectionClick(event, player, screen);
            case TRASH, TRASH_CONFIRM -> GuiSound.DENY.play(player);
            default -> GuiSound.DENY.play(player);
        }
    }

    private boolean handleMenuHotbarShortcutClick(@NotNull InventoryClickEvent event, @NotNull Player player) {
        return HotbarShortcutClickSupport.handle(event, player, inventoryService);
    }

    /** メインメニューの各機能へ委譲します。 */
    private void handleMainMenuClick(@NotNull InventoryClickEvent event, @NotNull Player player) {
        int rawSlot = event.getRawSlot();
        if (rawSlot == MenuView.STATUS_SLOT) {
            PlayerBrowserGuiEventHandler playerBrowserGuiEventHandler = plugin.getPlayerBrowserGuiEventHandler();
            if (playerBrowserGuiEventHandler == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(
                player,
                () -> playerBrowserGuiEventHandler.openSelfDetail(player)
            );
            return;
        }
        if (rawSlot == MenuView.QUEST_SLOT) {
            var questGuiEventHandler = plugin.getQuestGuiEventHandler();
            if (questGuiEventHandler == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> questGuiEventHandler.openList(player));
            return;
        }
        if (rawSlot == MenuView.PLAYER_SETTING_SLOT) {
            PlayerSettingGui playerSettingGui = plugin.getPlayerSettingGui();
            if (playerSettingGui == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> playerSettingGui.open(player));
            return;
        }
        if (rawSlot == MenuView.EQUIPMENT_GUI_SLOT) {
            GuiSound.SELECT.play(player);
            openEquipmentGui(player);
            return;
        }
        if (rawSlot == MenuView.ITEM_PROTECTION_SLOT) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null && isOrdinaryClick(event)) {
                GuiSound.SELECT.play(player);
                openItemProtectionList(astPlayer, 0);
            }
            return;
        }
        if (rawSlot == MenuView.TRASH_SLOT) {
            GuiSound.SELECT.play(player);
            trashService.open(player, 0, true);
            return;
        }
        if (rawSlot == MenuView.GUIDE_SLOT) {
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> menuView.openGuide(player));
            return;
        }
        if (rawSlot == MenuView.RETURN_TO_BASE_SLOT) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer == null) {
                GuiSound.DENY.play(player);
                return;
            }
            if (!returnToBaseService.beginReturn(astPlayer)) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            player.closeInventory();
            return;
        }
        if (rawSlot == MenuView.SKILL_BIND_SLOT) {
            var skillBindHandler = plugin.getSkillBindGuiEventHandler();
            if (skillBindHandler == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> skillBindHandler.open(player));
            return;
        }
        if (rawSlot == MenuView.MAIL_SLOT) {
            var mailGuiEventHandler = plugin.getMailGuiEventHandler();
            if (mailGuiEventHandler == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> mailGuiEventHandler.open(player));
            return;
        }
        if (rawSlot == MenuView.ADVENTURE_RECORD_SLOT) {
            var adventureRecordGuiEventHandler = plugin.getAdventureRecordGuiEventHandler();
            if (adventureRecordGuiEventHandler == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> adventureRecordGuiEventHandler.open(player));
            return;
        }
        if (rawSlot == MenuView.CURRENCY_SLOT) {
            GuiSound.SELECT.play(player);
            openCurrency(player, 0);
            return;
        }
        if (rawSlot == MenuView.PARTY_SLOT) {
            var partyGui = plugin.getPartyGui();
            if (partyGui == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> partyGui.open(player));
            return;
        }
        if (rawSlot == MenuView.PLAYER_INFO_SLOT) {
            PlayerBrowserGuiEventHandler playerBrowserGuiEventHandler = plugin.getPlayerBrowserGuiEventHandler();
            if (playerBrowserGuiEventHandler == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> playerBrowserGuiEventHandler.openInfoList(player, 0));
            return;
        }
        GuiSound.DENY.play(player);
    }

    /** 一覧の表示用コピーを取得し、指定ページへ遷移します。 */
    private void openItemProtectionList(@NotNull AstPlayer astPlayer, int pageIndex) {
        Player player = astPlayer.getBukkit();
        List<ItemStack> items = inventoryService.snapshotEquipmentProtectionItems(astPlayer);
        switchGuiWithoutInventoryReload(player, () -> itemProtectionScreenView.openList(player, items, pageIndex));
    }

    /** 両版の通常クリックだけで一覧の選択・ページ移動・保護確認を行います。 */
    private void handleItemProtectionClick(
        @NotNull InventoryClickEvent event, @NotNull Player player, @NotNull MenuScreen screen
    ) {
        Inventory inventory = event.getView().getTopInventory();
        int rawSlot = event.getRawSlot();
        if (rawSlot < 0 || rawSlot >= inventory.getSize() || !isOrdinaryClick(event)) {
            return;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            return;
        }
        if (screen != MenuScreen.ITEM_PROTECTION) {
            handleItemProtectionConfirmation(astPlayer, inventory, rawSlot, screen == MenuScreen.ITEM_PROTECTION_ENABLE);
            return;
        }

        if (rawSlot == PagedGuiView.PREVIOUS_SLOT || rawSlot == PagedGuiView.NEXT_SLOT) {
            List<ItemStack> items = inventoryService.snapshotEquipmentProtectionItems(astPlayer);
            int page = GuiPagination.normalizePage(menuView.getPageIndex(inventory), items.size(),
                PagedGuiView.CONTENT_SLOT_COUNT);
            int next = page + (rawSlot == PagedGuiView.PREVIOUS_SLOT ? -1 : 1);
            if (next == GuiPagination.normalizePage(next, items.size(), PagedGuiView.CONTENT_SLOT_COUNT)) {
                GuiSound.PAGE.play(player);
                switchGuiWithoutInventoryReload(player, () -> itemProtectionScreenView.openList(player, items, next));
            } else {
                GuiSound.DENY.play(player);
            }
            return;
        }

        ItemStack clicked = event.getCurrentItem();
        if (rawSlot >= PagedGuiView.CONTENT_SLOT_COUNT || clicked == null) {
            return;
        }
        String instanceId = ItemStackFactory.getEquipmentInstanceId(clicked);
        if (instanceId == null) {
            return;
        }
        Boolean protectedItem = inventoryService.getEquipmentProtection(astPlayer, instanceId);
        List<ItemStack> items = inventoryService.snapshotEquipmentProtectionItems(astPlayer);
        ItemStack preview = items.stream()
            .filter(item -> instanceId.equals(ItemStackFactory.getEquipmentInstanceId(item)))
            .findFirst()
            .orElse(null);
        if (protectedItem == null || preview == null) {
            notifyItemProtectionUnavailable(player);
            switchGuiWithoutInventoryReload(
                player, () -> itemProtectionScreenView.openList(player, items, menuView.getPageIndex(inventory))
            );
            return;
        }
        GuiSound.CONFIRM.play(player);
        switchGuiWithoutInventoryReload(
            player, () -> itemProtectionScreenView.openConfirm(player, preview, instanceId, !protectedItem)
        );
    }

    /** 確定時に対象の所有状態を照合してから変更し、選択元のページへ戻ります。 */
    private void handleItemProtectionConfirmation(
        @NotNull AstPlayer astPlayer, @NotNull Inventory inventory, int rawSlot, boolean protect
    ) {
        Player player = astPlayer.getBukkit();
        if (rawSlot == ConfirmDialogView.CONFIRM_SLOT) {
            String instanceId = menuView.getContentId(inventory);
            if (instanceId != null && inventoryService.setEquipmentProtected(astPlayer, instanceId, protect)) {
                GuiSound.TOGGLE.play(player);
            } else {
                notifyItemProtectionUnavailable(player);
            }
        } else if (rawSlot == ConfirmDialogView.CANCEL_SLOT) {
            GuiSound.SELECT.play(player);
        } else {
            return;
        }

        Inventory previous = astPlayer.getGuiNavigationState().getPreviousGui();
        if (previous != null && menuView.getMenuScreen(previous) == MenuScreen.ITEM_PROTECTION) {
            itemProtectionScreenView.renderList(
                previous, inventoryService.snapshotEquipmentProtectionItems(astPlayer), menuView.getPageIndex(previous)
            );
        }
        switchGuiWithoutInventoryReload(player, () -> plugin.getGuiNavigationService().openPrevious(player));
    }

    /** 一覧や確認画面で対象装備を変更できなかったことを通知します。 */
    private void notifyItemProtectionUnavailable(@NotNull Player player) {
        GuiSound.DENY.play(player);
        PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5691);
    }

    /** クリックとタップに対応する通常の左右入力だけを受け付けます。 */
    private boolean isOrdinaryClick(@NotNull InventoryClickEvent event) {
        return event.getClick() == ClickType.LEFT || event.getClick() == ClickType.RIGHT;
    }

    /**
     * 第1章のクリックを処理し、手順に応じて画面遷移や案内を開始します。
     * @param player 操作したプレイヤー
     * @param page クリック時の論理ページ
     * @param rawSlot 選択された物理スロット
     * @param contentId 表示中の第1章の手順 ID
     */
    private void handleTutorialGuideClick(
        @NotNull Player player,
        @NotNull Inventory page,
        int rawSlot,
        @NotNull String contentId
    ) {
        if (rawSlot == GuideScreenView.ALL_GUIDES_SLOT) {
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> menuView.openChapterList(player));
            return;
        }
        if (rawSlot != GuideScreenView.TUTORIAL_ACTION_SLOT && !menuView.isCurrentChapterStepSlot(rawSlot, contentId)) {
            GuiSound.DENY.play(player);
            return;
        }
        if (!contentId.equals(menuView.getTutorialContentId(player))) {
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> menuView.openTutorialGuide(player));
            return;
        }

        switch (contentId) {
            case GuideScreenView.TUTORIAL_PREFIX + "open_menu" -> {
                GuiSound.SELECT.play(player);
                switchGuiWithoutInventoryReload(player, () -> player.performCommand("menu"));
            }
            case GuideScreenView.TUTORIAL_PREFIX + "receive_welcome_mail" -> {
                var mailGuiEventHandler = plugin.getMailGuiEventHandler();
                if (mailGuiEventHandler == null) {
                    GuiSound.DENY.play(player);
                    return;
                }
                GuiSound.SELECT.play(player);
                switchGuiWithoutInventoryReload(player, () -> mailGuiEventHandler.open(player));
            }
            case GuideScreenView.TUTORIAL_PREFIX + "open_initial_bundle",
                GuideScreenView.TUTORIAL_PREFIX + "buy_starter_weapon",
                GuideScreenView.TUTORIAL_PREFIX + "defeat_grassboar" ->
                leaveTutorialGuide(player, page, contentId);
            case GuideScreenView.TUTORIAL_PREFIX + "equip_starter_weapon" -> {
                GuiSound.SELECT.play(player);
                openEquipmentGui(player);
            }
            case GuideScreenView.TUTORIAL_COMPLETE -> GuiSound.SELECT.play(player);
            default -> GuiSound.DENY.play(player);
        }
    }

    /**
     * クリックした論理ページがまだ表示中なら、ガイドを閉じて現在の手順を案内します。
     * @param player 操作したプレイヤー
     * @param page クリック時の論理ページ
     * @param contentId 第1章の手順 ID
     */
    private void leaveTutorialGuide(
        @NotNull Player player,
        @NotNull Inventory page,
        @NotNull String contentId
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            GuiSound.DENY.play(player);
            return;
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        String step = contentId.substring(GuideScreenView.TUTORIAL_PREFIX.length());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || AstPlayerCache.get(player) != astPlayer
                || !accountId.equals(astPlayer.getAccount().getUuid())
                || BedrockMenuInventory.displayed(player, page) == null) {
                return;
            }
            if (!contentId.equals(menuView.getTutorialContentId(player))) {
                menuView.openTutorialGuide(player);
                return;
            }
            var guideActionService = plugin.getGuideActionService();
            boolean opensBundle = step.equals("open_initial_bundle");
            if (!opensBundle && guideActionService == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            player.closeInventory();
            if (!opensBundle) {
                guideActionService.showTutorialDestination(player, step);
            }
        });
    }

    /**
     * 章詳細の現在の手順に設定されたアクションを実行します。
     * @param player 操作したプレイヤー
     * @param page クリック時の論理ページ
     * @param detail 表示中の章の詳細
     * @param slot 選択された物理スロット
     * @param contentId 画面を開いた時の手順を含む画面 ID
     */
    private void handleChapterDetailClick(Player player, Inventory page, DetailChapter detail,
                                          int slot, String contentId) {
        if (slot == GuideScreenView.ALL_GUIDES_SLOT) {
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> menuView.openChapterList(player));
            return;
        }
        if (!menuView.isChapterDetailCurrent(player, detail, contentId)) {
            switchGuiWithoutInventoryReload(player, () -> menuView.openChapterDetail(player, detail));
            return;
        }
        var actionService = plugin.getGuideActionService();
        if (actionService == null || menuView.chapterDetailAction(player, detail, slot, contentId) == null) {
            GuiSound.DENY.play(player);
            return;
        }
        AstPlayer session = AstPlayerCache.get(player);
        UUID accountId = session == null ? null : session.getAccount().getUuid();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || AstPlayerCache.get(player) != session || accountId == null
                || !accountId.equals(session.getAccount().getUuid())
                || BedrockMenuInventory.displayed(player, page) == null) return;
            var action = menuView.chapterDetailAction(player, detail, slot, contentId);
            if (action == null) {
                menuView.openChapterDetail(player, detail);
                return;
            }
            GuiSound.SELECT.play(player);
            if (action.type() == GuideActionType.NAVIGATE_NPC) {
                player.closeInventory();
            }
            // メニューを開くアクションは共通 GUI 遷移に任せ、戻る履歴を保持します。
            actionService.execute(player, action);
        });
    }

    /**
     * クリック時の論理ページを特定し、表示中のガイド一覧または詳細のクリックを処理します。
     * @param event インベントリクリック
     * @param player 操作したプレイヤー
     */
    private void handleGuideClick(@NotNull InventoryClickEvent event, @NotNull Player player) {
        int rawSlot = event.getRawSlot();
        Inventory page = BedrockMenuInventory.page(event.getView().getTopInventory());
        String contentId = menuView.getContentId(page);

        if (GuiResourcePackTitle.supportsChapterPanel(player)) {
            rawSlot = GuideScreenView.panelControlSlot(rawSlot, contentId);
        }

        DetailChapter detail = DetailChapter.fromContentId(contentId);
        if (rawSlot == MenuView.BACK_SLOT) {
            navigateBack(player);
        } else if (detail != null) {
            handleChapterDetailClick(player, page, detail, rawSlot, contentId);
        } else if (GuideScreenView.CHAPTER_LIST.equals(contentId)) {
            String guideId = BedrockMenuInventory.holder(page) instanceof MenuInventoryHolder holder
                ? holder.chapterGuideId(rawSlot) : null;
            if (GuideEntry.FIRST_CHAPTER_ID.equals(guideId)) {
                GuiSound.SELECT.play(player);
                switchGuiWithoutInventoryReload(player, () -> menuView.openTutorialGuide(player));
            } else {
                DetailChapter selected = DetailChapter.fromGuideId(guideId);
                if (selected == null || event.getCurrentItem() == null) {
                    GuiSound.DENY.play(player);
                    return;
                }
                GuiSound.SELECT.play(player);
                switchGuiWithoutInventoryReload(player, () -> menuView.openChapterDetail(player, selected));
            }
        } else if (contentId == null && rawSlot == GuideScreenView.TUTORIAL_ACTION_SLOT) {
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> menuView.openTutorialGuide(player));
        } else if (GuideScreenView.TUTORIAL_LOAD_FAILED.equals(contentId)
            && rawSlot == GuideScreenView.TUTORIAL_ACTION_SLOT) {
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> menuView.openChapterList(player));
        } else if (contentId != null) {
            handleTutorialGuideClick(player, page, rawSlot, contentId);
        } else {
            GuiSound.DENY.play(player);
        }
    }

    private void handleCurrencyClick(@NotNull InventoryClickEvent event, @NotNull Player player) {
        int rawSlot = event.getRawSlot();
        Inventory topInventory = event.getView().getTopInventory();
        if (rawSlot >= topInventory.getSize()) {
            handleCurrencyPlayerInventoryClick(event, player, topInventory);
            return;
        }
        if (rawSlot == MenuView.PAGING_BACK_SLOT) {
            navigateBack(player);
            return;
        }

        if (rawSlot == CurrencyGuiView.EXCHANGE_SLOT) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer == null || !currencyService.hasHighestGoldDenomination(astPlayer.getAccount().getUuid())) {
                GuiSound.DENY.play(player);
                PlayerMessageService.getInstance().send(player, PlayerMsgId.P_6800);
                return;
            }
            currencyExchangeGuiEventHandler.open(player);
            return;
        }

        int pageIndex = menuView.getPageIndex(event.getView().getTopInventory());
        List<ItemStack> currencyItems = currencyItems(player);
        if (rawSlot == MenuView.PAGING_PREVIOUS_SLOT && menuView.hasPreviousCurrencyPage(pageIndex)) {
            GuiSound.PAGE.play(player);
            switchGuiWithoutInventoryReload(
                player,
                () -> menuView.openCurrency(player, currencyItems, pageIndex - 1, exchangeUnlocked(player))
            );
            return;
        }
        if (rawSlot == MenuView.PAGING_NEXT_SLOT && menuView.hasNextCurrencyPage(currencyItems, pageIndex)) {
            GuiSound.PAGE.play(player);
            switchGuiWithoutInventoryReload(
                player,
                () -> menuView.openCurrency(player, currencyItems, pageIndex + 1, exchangeUnlocked(player))
            );
            return;
        }

        GuiSound.DENY.play(player);
    }

    private void handleCurrencyPlayerInventoryClick(
        @NotNull InventoryClickEvent event,
        @NotNull Player player,
        @NotNull Inventory topInventory
    ) {
        if (!(event.getClickedInventory() instanceof PlayerInventory)) {
            GuiSound.DENY.play(player);
            return;
        }
        ItemStack current = event.getCurrentItem();
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null || !currencyService.isCurrencyItem(current)) {
            GuiSound.DENY.play(player);
            return;
        }
        int moved;
        if (ItemTransferSupport.isAllStacksTransfer(event.getClick())) {
            moved = inventoryService.moveAllOwnedMatchingCurrencyToCurrency(astPlayer, event.getSlot());
        } else {
            int requested = ItemTransferSupport.resolveTransferAmount(
                event.getClick(),
                current.getAmount(),
                current.getMaxStackSize()
            );
            moved = inventoryService.moveOwnedCurrencyToCurrency(astPlayer, event.getSlot(), requested);
        }
        if (moved <= 0) {
            GuiSound.DENY.play(player);
            player.updateInventory();
            return;
        }
        GuiSound.SELECT.play(player);
        switchGuiWithoutInventoryReload(
            player,
            () -> menuView.openCurrency(
                player,
                currencyItems(player),
                menuView.getPageIndex(topInventory),
                exchangeUnlocked(player)
            )
        );
    }

    private boolean handleCurrencyItemClick(@NotNull InventoryClickEvent event, @NotNull Player player) {
        if (!(event.getClickedInventory() instanceof PlayerInventory)
            || !currencyService.isCurrencyItem(event.getCurrentItem())
            || event.getView().getTopInventory().getHolder() instanceof TradeGui.TradeHolder) {
            return false;
        }
        event.setCancelled(true);
        if (!AccountModeGuard.isGameplayPlayer(player)) {
            player.closeInventory();
            return true;
        }
        GuiSound.OPEN.play(player);
        openCurrency(player, 0);
        return true;
    }

    /** 表示対象の効果一覧を28件単位で前後に移動し、戻る操作では元の詳細画面へ戻します。 */
    private void handleBuffClick(@NotNull Player player, int rawSlot) {
        if (rawSlot == MenuView.BACK_SLOT) {
            navigateBack(player);
            return;
        }
        Inventory inventory = player.getOpenInventory().getTopInventory();
        AstPlayer target = findBuffMenuTarget(inventory);
        if (target != null && (rawSlot == MenuView.PAGING_PREVIOUS_SLOT || rawSlot == MenuView.PAGING_NEXT_SLOT)) {
            var buffs = statusService.getActiveBuffs(target);
            int page = BuffScreenView.normalizePage(menuView.getPageIndex(inventory), buffs.size());
            int next = page + (rawSlot == MenuView.PAGING_PREVIOUS_SLOT ? -1 : 1);
            if (next >= 0 && next == BuffScreenView.normalizePage(next, buffs.size())) {
                GuiSound.SELECT.play(player);
                switchGuiWithoutInventoryReload(player,
                    () -> menuView.openBuff(player, target.getBukkit().getUniqueId(), buffs, next));
                return;
            }
        }
        GuiSound.DENY.play(player);
    }

    private void navigateBack(@NotNull Player player) {
        GuiSound.SELECT.play(player);
        switchGuiWithoutInventoryReload(
            player,
            () -> plugin.getGuiNavigationService().openPrevious(player)
        );
    }

    /** 選択ページの残り時間・補正値を更新し、期限切れで消滅したページは最終ページへ補正します。 */
    private void refreshOpenBuffMenus() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            Inventory inventory = player.getOpenInventory().getTopInventory();
            if (!menuView.isMenuInventory(inventory) || menuView.getMenuScreen(inventory) != MenuScreen.BUFF) {
                continue;
            }

            AstPlayer target = findBuffMenuTarget(inventory);
            if (target == null || !AccountModeGuard.isGameplayPlayer(player)) {
                continue;
            }
            var buffs = statusService.getActiveBuffs(target);
            int page = BuffScreenView.normalizePage(menuView.getPageIndex(inventory), buffs.size());
            if (page != menuView.getPageIndex(inventory)) {
                switchGuiWithoutInventoryReload(player,
                    () -> menuView.openBuff(player, target.getBukkit().getUniqueId(), buffs, page));
            } else {
                menuView.renderBuff(inventory, buffs);
            }
        }
    }

    /** バフ画面の表示対象を取得します。不正・退出済みの対象ではnullを返します。 */
    private @Nullable AstPlayer findBuffMenuTarget(@NotNull Inventory inventory) {
        String contentId = menuView.getContentId(inventory);
        try {
            Player target = contentId == null ? null : plugin.getServer().getPlayer(UUID.fromString(contentId));
            return target == null ? null : AstPlayerCache.get(target);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private void handleClassClick(@NotNull Player player, @Nullable ItemStack clickedItem, int rawSlot) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            GuiSound.DENY.play(player);
            return;
        }
        var classService = plugin.getPlayerClassService();
        if (classService == null) {
            GuiSound.DENY.play(player);
            return;
        }
        String classId = menuView.getClassId(clickedItem);
        if (classId == null || classId.isBlank() || classId.equalsIgnoreCase(astPlayer.getClassId())) {
            GuiSound.DENY.play(player);
            return;
        }
        if (!classService.canChangeClass(astPlayer, classId)) {
            return;
        }

        String oldDisplayName = classService.getDisplayName(astPlayer.getClassId());
        classService.changeClass(astPlayer, classId);
        String newDisplayName = classService.getDisplayName(classId);
        PlayerMessageService.getInstance().send(astPlayer, PlayerMsgId.P_5812, oldDisplayName, newDisplayName);
        GuiSound.SELECT.play(player);
        player.closeInventory();
    }

    private void executeShortcutAction(@NotNull Player player, @NotNull MenuShortcutAction action, int shortcutIndex) {
        if (action == MenuShortcutAction.MAIN_MENU) {
            GuiSound.OPEN.play(player);
            openMainMenu(player);
            return;
        }
        if (action == MenuShortcutAction.STATUS) {
            PlayerBrowserGuiEventHandler playerBrowserGuiEventHandler = plugin.getPlayerBrowserGuiEventHandler();
            if (playerBrowserGuiEventHandler == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(
                player,
                () -> playerBrowserGuiEventHandler.openSelfDetail(player)
            );
            return;
        }
        if (action == MenuShortcutAction.SKILL_BIND) {
            var skillBindHandler = plugin.getSkillBindGuiEventHandler();
            if (skillBindHandler == null) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            switchGuiWithoutInventoryReload(player, () -> skillBindHandler.open(player));
            return;
        }
        if (action == MenuShortcutAction.RETURN_TO_BASE) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer == null || !returnToBaseService.beginReturn(astPlayer)) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.SELECT.play(player);
            player.closeInventory();
            return;
        }
        if (action == MenuShortcutAction.EQUIPMENT_GUI) {
            GuiSound.OPEN.play(player);
            openEquipmentGui(player);
            return;
        }
        if (action.isCurrencyAction()) {
            GuiSound.OPEN.play(player);
            openCurrency(player, 0);
            return;
        }
        GuiSound.DENY.play(player);
    }

    private void openMainMenu(@NotNull Player player) {
        suppressCraftRendering(player);
        if (menuView.clearCraftShortcuts(player)) {
            player.updateInventory();
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                AstPlayer astPlayer = AstPlayerCache.get(player);
                if (astPlayer == null) {
                    GuiSound.DENY.play(player);
                    return;
                }
                var context = playerGuiRenderContextFactory.create(astPlayer);
                switchGuiWithoutInventoryReload(player, () -> menuView.open(astPlayer, context));
            } finally {
                resumeCraftRendering(player);
            }
        });
    }

    private void openCurrency(@NotNull Player player, int pageIndex) {
        suppressCraftRendering(player);
        if (menuView.clearCraftShortcuts(player)) {
            player.updateInventory();
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            switchGuiWithoutInventoryReload(
                player,
                () -> menuView.openCurrency(player, currencyItems(player), pageIndex, exchangeUnlocked(player))
            );
            resumeCraftRendering(player);
        });
    }

    /**
     * コマンドから通貨一覧GUIを開きます。
     *
     * @param player GUIを表示するプレイヤー
     */
    public void openCurrencyFromCommand(@NotNull Player player) {
        openCurrency(player, 0);
    }

    public void openEquipmentGui(@NotNull Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            GuiSound.DENY.play(player);
            return;
        }
        switchGuiWithInventoryRestore(
            player,
            () -> menuView.openEquipmentGui(
                player,
                inventoryService.getAccessorySnapshotItems(astPlayer),
                inventoryService.getSkillbookSnapshotItem(astPlayer)
            )
        );
    }

    private @NotNull List<ItemStack> currencyItems(@NotNull Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            return List.of();
        }
        return currencyService.getCurrencyItemStacks(astPlayer.getAccount().getUuid());
    }

    private boolean exchangeUnlocked(@NotNull Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        return astPlayer != null
            && currencyService.hasHighestGoldDenomination(astPlayer.getAccount().getUuid());
    }

    private void scheduleCraftShortcutRender(@NotNull Player player) {
        plugin.getServer().getScheduler().runTask(plugin, () -> renderCraftShortcuts(player));
    }

    /**
     * 装備変更後にクラフトスロットのショートカット表示を再描画します。
     *
     * @param player 再描画対象のプレイヤー
     */
    public void refreshCraftShortcuts(@NotNull Player player) {
        scheduleCraftShortcutRender(player);
    }

    private void renderCraftShortcuts(@NotNull Player player) {
        UUID playerId = player.getUniqueId();
        if (craftRenderSuppressed.contains(playerId)) {
            return;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null || astPlayer.getAccount().getMode() != AccountMode.PLAYER) {
            return;
        }
        if (astPlayer.isBedrock()) {
            boolean shortcutRemoved = menuView.clearCraftShortcuts(player);
            shortcutRemoved |= menuView.removeCraftShortcutItems(player);
            if (shortcutRemoved) {
                player.updateInventory();
            }
            return;
        }
        craftRenderSuppressed.add(playerId);
        try {
            var context = playerGuiRenderContextFactory.create(astPlayer);
            menuView.renderCraftShortcuts(
                astPlayer,
                MenuShortcutSettings.defaults(),
                context
            );
        } finally {
            craftRenderSuppressed.remove(playerId);
        }
    }

    private void suppressCraftRendering(@NotNull Player player) {
        craftRenderSuppressed.add(player.getUniqueId());
    }

    private void resumeCraftRendering(@NotNull Player player) {
        craftRenderSuppressed.remove(player.getUniqueId());
        scheduleCraftShortcutRender(player);
    }

    private void cleanupCraftShortcuts(@NotNull Player player, boolean updateInventory) {
        craftRenderSuppressed.add(player.getUniqueId());
        try {
            boolean shortcutRemoved = menuView.clearCraftShortcuts(player);
            shortcutRemoved |= menuView.removeCraftShortcutItems(player);
            removeDroppedCraftShortcutItems(player.getWorld());
            if (updateInventory && shortcutRemoved) {
                player.updateInventory();
            }
        } finally {
            craftRenderSuppressed.remove(player.getUniqueId());
        }
    }

    private void removeDroppedCraftShortcutItems() {
        for (World world : plugin.getServer().getWorlds()) {
            removeDroppedCraftShortcutItems(world);
        }
    }

    private void removeDroppedCraftShortcutItems(@NotNull World world) {
        for (org.bukkit.entity.Item item : world.getEntitiesByClass(org.bukkit.entity.Item.class)) {
            if (menuView.isCraftShortcutItem(item.getItemStack())) {
                item.remove();
            }
        }
    }

    private boolean isCraftMenuClick(@NotNull InventoryClickEvent event) {
        return event.getView().getType() == org.bukkit.event.inventory.InventoryType.CRAFTING
            && event.getRawSlot() >= MenuView.CRAFT_RESULT_RAW_SLOT
            && event.getRawSlot() < MenuView.CRAFT_RESULT_RAW_SLOT + craftMenuSlotCount();
    }

    private boolean isBedrockCraftingClick(@NotNull InventoryClickEvent event, @NotNull Player player) {
        return isBedrockCraftingClick(
            isBedrockPlayer(player),
            event.getView().getType(),
            event.getRawSlot(),
            event.getClick().isShiftClick(),
            event.getClickedInventory() == event.getView().getBottomInventory(),
            event.getAction()
        );
    }

    private boolean isBedrockCraftingDrag(@NotNull InventoryDragEvent event, @NotNull Player player) {
        return isBedrockCraftingDrag(
            isBedrockPlayer(player),
            event.getView().getType(),
            event.getRawSlots()
        );
    }

    /**
     * BE プレイヤーのクラフト枠・リザルト枠への操作を判定します。
     * 通常インベントリからクラフト枠へ移る実際の Shift 移動だけは併せて停止します。
     *
     * @param bedrock BE プレイヤーの場合 true
     * @param viewType 表示中のインベントリ種別
     * @param rawSlot クリックされた上段インベントリの raw slot
     * @param shiftClick Shift クリックの場合 true
     * @param clickedBottom 下段（プレイヤー）インベントリをクリックした場合 true
     * @param action Bukkit が解決したクリック操作
     * @return 操作をキャンセルすべき場合 true
     */
    static boolean isBedrockCraftingClick(
        boolean bedrock,
        @NotNull InventoryType viewType,
        int rawSlot,
        boolean shiftClick,
        boolean clickedBottom,
        @NotNull InventoryAction action
    ) {
        if (!bedrock || viewType != InventoryType.CRAFTING) {
            return false;
        }
        if (rawSlot >= MenuView.CRAFT_RESULT_RAW_SLOT
            && rawSlot < MenuView.CRAFT_RESULT_RAW_SLOT + MenuShortcutSettings.SLOT_COUNT + 1) {
            return true;
        }
        return shiftClick && clickedBottom && action == InventoryAction.MOVE_TO_OTHER_INVENTORY;
    }

    /**
     * BE プレイヤーのクラフト枠・リザルト枠へのドラッグ設置を判定します。
     *
     * @param bedrock BE プレイヤーの場合 true
     * @param viewType 表示中のインベントリ種別
     * @param rawSlots ドラッグ対象 raw slot 集合
     * @return 操作をキャンセルすべき場合 true
     */
    static boolean isBedrockCraftingDrag(
        boolean bedrock,
        @NotNull InventoryType viewType,
        @NotNull Set<Integer> rawSlots
    ) {
        if (!bedrock || viewType != InventoryType.CRAFTING) {
            return false;
        }
        for (int rawSlot : rawSlots) {
            if (rawSlot >= MenuView.CRAFT_RESULT_RAW_SLOT
                && rawSlot < MenuView.CRAFT_RESULT_RAW_SLOT + MenuShortcutSettings.SLOT_COUNT + 1) {
                return true;
            }
        }
        return false;
    }

    private boolean isBedrockPlayer(@NotNull Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        return astPlayer != null && astPlayer.isBedrock();
    }

    private int craftMenuSlotCount() {
        return MenuShortcutSettings.SLOT_COUNT + 1;
    }

    private boolean isPlayerCraftingInventory(@NotNull CraftingInventory inventory) {
        return inventory.getType() == org.bukkit.event.inventory.InventoryType.CRAFTING;
    }

    private boolean isPlayerMode(@Nullable Player player) {
        if (player == null) {
            return false;
        }
        var astPlayer = AstPlayerCache.get(player);
        return astPlayer != null && astPlayer.getAccount().getMode() == AccountMode.PLAYER;
    }

    private boolean isHotbarShortcutGui(@NotNull Inventory openedInventory) {
        return HotbarShortcutGuiSupport.isManagedGui(openedInventory);
    }

    private void switchGuiWithoutInventoryReload(@NotNull Player player, @NotNull Runnable opener) {
        menuGuiTransitionService.switchGuiWithoutInventoryReload(player, opener);
    }

    private void switchGuiWithInventoryRestore(@NotNull Player player, @NotNull Runnable opener) {
        menuGuiTransitionService.switchGuiWithInventoryRestore(player, opener);
    }

}
