package io.github.maaasu.astralRecord.feature.inventory.event;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.core.event.AbstractEventHandler;
import io.github.maaasu.astralRecord.feature.currency.service.CurrencyService;
import io.github.maaasu.astralRecord.feature.inventory.model.AccessorySlotType;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentType;
import io.github.maaasu.astralRecord.feature.inventory.service.HotbarLayout;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryClickGuard;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.service.OrbService;
import io.github.maaasu.astralRecord.feature.menu.event.MenuOpenEventHandler;
import io.github.maaasu.astralRecord.feature.menu.model.MenuScreen;
import io.github.maaasu.astralRecord.feature.menu.service.MenuGuiTransitionService;
import io.github.maaasu.astralRecord.shared.gui.BedrockMenuPageChangeEvent;
import io.github.maaasu.astralRecord.shared.gui.sound.GuiSound;
import io.github.maaasu.astralRecord.shared.gui.hotbar.HotbarShortcutClickSupport;
import io.github.maaasu.astralRecord.feature.menu.view.MenuView;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerSessionTransitionGuard.Transition;
import io.github.maaasu.astralRecord.feature.skill.service.PassiveSkillService;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.BiConsumer;

public class InventoryEquipmentGuiEventHandler extends AbstractEventHandler {

    private final MenuView menuView;
    private final InventoryService inventoryService;
    private final CurrencyService currencyService;
    private final StatusService statusService;
    private final PassiveSkillService passiveSkillService;
    private final OrbService orbService;
    private final MenuGuiTransitionService menuGuiTransitionService;
    private final MenuOpenEventHandler menuOpenEventHandler;
    private final BiConsumer<AstPlayer, Integer> onHeldWeapon;

    /**
     * 装備 GUI とプレイヤーインベントリ上の装備操作を処理するイベントハンドラーを生成します。
     *
     * @param menuView 装備メニューの表示・スロット判定に使用するビュー
     * @param inventoryService 装備状態とインベントリ保存を担当するサービス
     * @param currencyService 通貨表示を担当するサービス
     * @param statusService ステータス再計算サービス
     * @param passiveSkillService 装備由来パッシブの再同期サービス
     * @param menuOpenEventHandler クラフトスロットのショートカット再描画サービス
     * @param onHeldWeapon 実際に選択した Bukkit ホットバースロットを通知する処理
     */
    public InventoryEquipmentGuiEventHandler(
        @NotNull MenuView menuView,
        @NotNull InventoryService inventoryService,
        @NotNull CurrencyService currencyService,
        @NotNull StatusService statusService,
        @NotNull PassiveSkillService passiveSkillService,
        @NotNull OrbService orbService,
        @NotNull MenuGuiTransitionService menuGuiTransitionService,
        @NotNull MenuOpenEventHandler menuOpenEventHandler,
        @NotNull BiConsumer<AstPlayer, Integer> onHeldWeapon
    ) {
        this.menuView = menuView;
        this.inventoryService = inventoryService;
        this.currencyService = currencyService;
        this.statusService = statusService;
        this.passiveSkillService = passiveSkillService;
        this.orbService = orbService;
        this.menuGuiTransitionService = menuGuiTransitionService;
        this.menuOpenEventHandler = menuOpenEventHandler;
        this.onHeldWeapon = onHeldWeapon;
    }

    /**
     * インベントリクリック時に、装備メニュー内の操作または通常インベントリ上の装備操作へ振り分けます。
     *
     * @param event Bukkit のクリックイベント
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        runSafely(() -> {
            if (event.getWhoClicked() instanceof Player player
                && (orbService.isLocked(player) || (inventoryService.isHotbarSlotLocked(player) && isHotbarClick(event)))) {
                event.setCancelled(true);
                return;
            }
            var topInventory = event.getView().getTopInventory();
            if (orbService.isOrbInventory(topInventory)) {
                orbService.handleGuiClick(event);
                return;
            }
            if (isEquipmentMenu(topInventory)) {
                if (event.getWhoClicked() instanceof Player player
                    && !AccountModeGuard.isGameplayPlayer(player)) {
                    event.setCancelled(true);
                    player.closeInventory();
                    return;
                }
                handleEquipmentMenuClick(event, topInventory);
                return;
            }
            handlePlayerInventoryClick(event);
        }, LogId.E_5601, event.getWhoClicked().getName(), "equipment_gui_click");
    }

    /**
     * 選択スロットの変更や、数字キーを使うホットバーの入れ替えにつながる操作を判定します。
     * @param event Bukkit のインベントリクリック
     * @return ホットバーを操作する場合はtrue
     */
    private static boolean isHotbarClick(@NotNull InventoryClickEvent event) {
        int slot = event.getSlot();
        return event.getHotbarButton() >= 0
            || (event.getClickedInventory() instanceof PlayerInventory && slot >= 0 && slot <= 8);
    }

    /**
     * 装備メニューを閉じたとき、GUI 上の装備スナップショットを保存します。
     *
     * @param event Bukkit のインベントリクローズイベント
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryClose(InventoryCloseEvent event) {
        runSafely(() -> {
            if (!(event.getPlayer() instanceof Player player)) {
                return;
            }
            if (orbService.isOrbInventory(event.getInventory())) {
                orbService.handleClose(player, event.getInventory());
                return;
            }
            if (!isEquipmentMenu(event.getInventory())) {
                return;
            }
            if (AstralRecord.getInstance().getPlayerSessionTransitionGuard().current(player.getUniqueId())
                == Transition.PROGRESSION_PRESET) {
                // プリセットの確定後に閉じる画面には、切り替え前の装備が描画されています。
                return;
            }
            saveEquipmentMenuSnapshot(player, event.getInventory());
        }, LogId.E_5601, event.getPlayer().getName(), "equipment_gui_close");
    }

    /**
     * 統合版の同じチェストから装備ページを離れたとき、切替前の装備スナップショットを保存します。
     * @param event 切替前の論理ページに表示内容を保存済みのページ変更イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBedrockMenuPageChange(@NotNull BedrockMenuPageChangeEvent event) {
        Player player = event.getPlayer();
        runSafely(() -> {
            Inventory previousPage = event.getPreviousPage();
            if (isEquipmentMenu(previousPage)) {
                saveEquipmentMenuSnapshot(player, previousPage);
            }
        }, LogId.E_5601, player.getName(), "equipment_gui_close");
    }

    /**
     * プレイヤー保存より先に、オーブ装備操作の同一ID再送と正本照合を保存laneで完了させます。
     *
     * @param event Bukkit のログアウトイベント
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        orbService.prepareForPlayerSave(event.getPlayer());
    }

    /**
     * オーブ GUI がホットバーの持ち替えを扱う場合は、共通入力仲裁の前に処理します。
     *
     * @param event Bukkit のホットバー選択変更イベント
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPlayerItemHeld(PlayerItemHeldEvent event) {
        if (inventoryService.isHotbarSlotLocked(event.getPlayer())) {
            return;
        }
        runSafely(() -> orbService.handleHeldChange(event),
            LogId.E_5601, event.getPlayer().getName(), "equipment_gui_held_item");
    }

    /**
     * 持ち替えが認められた場合に、新しい選択スロットを通知し、装備画面のメインハンド見本を更新します。
     *
     * @param event Bukkit のホットバー選択変更イベント
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEquipmentMenuHeldChange(@NotNull PlayerItemHeldEvent event) {
        runSafely(() -> {
            Player player = event.getPlayer();
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null) {
                onHeldWeapon.accept(astPlayer, event.getNewSlot());
            }
            Inventory topInventory = player.getOpenInventory().getTopInventory();
            if (!isEquipmentMenu(topInventory)) {
                return;
            }
            if (menuView.isEquipmentReadOnly(topInventory)) {
                return;
            }
            menuView.updateEquipmentMainHandItem(
                topInventory,
                player.getInventory().getItem(event.getNewSlot())
            );
        }, LogId.E_5601, event.getPlayer().getName(), "equipment_gui_held_item");
    }

    /** オーブ GUI 上のドラッグを、操作ロックを含めて専用サービスへ委譲します。 */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onInventoryDrag(@NotNull InventoryDragEvent event) {
        Inventory topInventory = event.getView().getTopInventory();
        if (event.getWhoClicked() instanceof Player player && orbService.isLocked(player)) {
            event.setCancelled(true);
            return;
        }
        // 装備 GUI の配置はクリック経路で種類・装備条件・所有状態を検証する。
        // ドラッグでその経路を迂回させない。
        if (isEquipmentMenu(topInventory)
            && event.getRawSlots().stream().anyMatch(slot -> slot < topInventory.getSize())) {
            event.setCancelled(true);
            return;
        }
        if (orbService.isOrbInventory(topInventory)) {
            orbService.handleGuiDrag(event);
        }
    }

    /** 参照専用装備画面またはオーブのAPI操作・正本照合中の Q ドロップによる state 逸脱を防ぎます。 */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPlayerDropItem(@NotNull PlayerDropItemEvent event) {
        if (menuView.isEquipmentReadOnly(event.getPlayer().getOpenInventory().getTopInventory())) {
            event.setCancelled(true);
            return;
        }
        if (orbService.isLocked(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    /**
     * Bukkit 標準のメインハンド・オフハンド入れ替えを拒否し、管理中 inventory との不整合を防ぎます。
     *
     * @param event オフハンド切替イベント
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPlayerSwapHandItems(@NotNull PlayerSwapHandItemsEvent event) {
        event.setCancelled(true);
    }

    private boolean isEquipmentMenu(@NotNull Inventory inventory) {
        return menuView.isMenuInventory(inventory)
            && menuView.getMenuScreen(inventory) == MenuScreen.EQUIPMENT_GUI;
    }

    private void handleEquipmentMenuClick(@NotNull InventoryClickEvent event, @NotNull Inventory topInventory) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        event.setCancelled(true);

        if (menuView.isEquipmentReadOnly(topInventory)) {
            handleReadOnlyEquipmentMenuClick(event, player, topInventory);
            return;
        }

        if (event.getRawSlot() >= topInventory.getSize()) {
            handleEquipmentMenuPlayerInventoryClick(event, topInventory, player);
            return;
        }

        if (handleEquipmentMenuNavigationClick(event, topInventory, player)) {
            return;
        }
        if(event.getRawSlot()==io.github.maaasu.astralRecord.feature.menu.view.screen.EquipmentMenuScreenView.PET_SLOT){
            AstPlayer owner=AstPlayerCache.get(player);
            var pets=AstralRecord.getInstance().getPetService();
            if(owner==null||pets==null||pets.equippedId(owner.getAccount().getUuid())==null
                ||event.getCursor().getType()!=Material.AIR||event.isShiftClick()){
                GuiSound.DENY.play(player);return;
            }
            saveEquipmentMenuSnapshot(player,topInventory);
            inventoryService.requestPetEquipmentChange(owner,null);
            return;
        }
        if (!menuView.isEquipmentItemSlot(event.getRawSlot())) {
            GuiSound.DENY.play(player);
            return;
        }
        if (event.getClick().isShiftClick()) {
            GuiSound.DENY.play(player);
            return;
        }

        handleEquipmentMenuSlotClick(event, topInventory, player);
    }

    private void handleReadOnlyEquipmentMenuClick(
        @NotNull InventoryClickEvent event,
        @NotNull Player player,
        @NotNull Inventory topInventory
    ) {
        int rawSlot = event.getRawSlot();
        if (rawSlot == MenuView.EQUIPMENT_BACK_SLOT) {
            GuiSound.SELECT.play(player);
            AstralRecord.getInstance().getGuiNavigationService().openPrevious(player);
            return;
        }
        if (rawSlot == MenuView.EQUIPMENT_PLAYER_STATUS_SLOT) {
            UUID targetId = menuView.getEquipmentTargetId(topInventory);
            Player target = targetId == null ? player : Bukkit.getPlayer(targetId);
            var handler = AstralRecord.getInstance().getPlayerBrowserGuiEventHandler();
            if (target == null || handler == null) {
                GuiSound.DENY.play(player);
                return;
            }
            handler.openDetailFromCommand(player, target);
            return;
        }
        GuiSound.DENY.play(player);
    }

    private boolean handleEquipmentMenuNavigationClick(
        @NotNull InventoryClickEvent event,
        @NotNull Inventory topInventory,
        @NotNull Player player
    ) {
        int rawSlot = event.getRawSlot();
        if (rawSlot == MenuView.EQUIPMENT_BACK_SLOT) {
            saveEquipmentMenuSnapshot(player, topInventory);
            GuiSound.SELECT.play(player);
            AstralRecord.getInstance().getGuiNavigationService().openPrevious(player);
            return true;
        }
        if (rawSlot == MenuView.EQUIPMENT_PLAYER_STATUS_SLOT) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer == null) {
                GuiSound.DENY.play(player);
                return true;
            }
            saveEquipmentMenuSnapshot(player, topInventory);
            GuiSound.SELECT.play(player);
            var handler = AstralRecord.getInstance().getPlayerBrowserGuiEventHandler();
            if (handler == null) {
                GuiSound.DENY.play(player);
                return true;
            }
            handler.openSelfDetail(player);
            return true;
        }
        return false;
    }

    private void handleEquipmentMenuSlotClick(
        @NotNull InventoryClickEvent event,
        @NotNull Inventory topInventory,
        @NotNull Player player
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer != null
            && !inventoryService.getClickGuard().tryAcquire(
                astPlayer.getAccount().getUuid(), InventoryClickGuard.ClickAction.EQUIPMENT_GUI_SLOT)) {
            return;
        }

        ItemStack cursor = io.github.maaasu.astralRecord.shared.gui.GuiItemState.restoreEquipment(event.getCursor());
        int rawSlot = event.getRawSlot();
        EquipmentType equipmentType = menuView.getEquipmentTypeAtSlot(rawSlot);
        AccessorySlotType accessorySlotType = menuView.getAccessorySlotTypeAtSlot(rawSlot);
        if (astPlayer == null
            || !inventoryService.canPlaceInEquipmentGuiSlot(
                astPlayer,
                cursor,
                equipmentType,
                accessorySlotType
            )) {
            GuiSound.DENY.play(player);
            return;
        }

        ItemStack current = menuView.getEquipmentGuiItem(topInventory, rawSlot);
        boolean hasCursor = cursor.getType() != Material.AIR;
        boolean hasCurrent = current != null;

        if (!hasCursor && !hasCurrent) {
            GuiSound.DENY.play(player);
            return;
        }

        if (!hasCursor) {
            removeEquipmentMenuItem(event, topInventory, player, current);
            return;
        }

        replaceEquipmentMenuItem(event, topInventory, player, current, hasCurrent);
    }

    private void removeEquipmentMenuItem(
        @NotNull InventoryClickEvent event,
        @NotNull Inventory topInventory,
        @NotNull Player player,
        @NotNull ItemStack current
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            GuiSound.DENY.play(player);
            return;
        }
        if (inventoryService.returnItemToOwnedInventory(astPlayer, current.clone()) == null) {
            GuiSound.DENY.play(player);
            return;
        }
        int rawSlot = event.getRawSlot();
        ItemStack placeholder = menuView.getEquipmentSlotPlaceholder(rawSlot);
        topInventory.setItem(rawSlot, placeholder);
        saveEquipmentMenuSnapshot(player, topInventory);
        player.updateInventory();
        GuiSound.UNEQUIP.play(player);
    }

    private void replaceEquipmentMenuItem(
        @NotNull InventoryClickEvent event,
        @NotNull Inventory topInventory,
        @NotNull Player player,
        @Nullable ItemStack current,
        boolean hasCurrent
    ) {
        ItemStack cursor = io.github.maaasu.astralRecord.shared.gui.GuiItemState.restoreEquipment(event.getCursor());
        topInventory.setItem(event.getRawSlot(), cursor.clone());
        player.setItemOnCursor(hasCurrent ? current : new ItemStack(Material.AIR));
        GuiSound.EQUIP.play(player);
    }

    private void handleEquipmentMenuPlayerInventoryClick(
        @NotNull InventoryClickEvent event,
        @NotNull Inventory topInventory,
        @NotNull Player player
    ) {
        if (!(event.getClickedInventory() instanceof PlayerInventory)) {
            GuiSound.DENY.play(player);
            return;
        }

        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            GuiSound.DENY.play(player);
            return;
        }

        ItemStack cursor = event.getCursor();
        if (cursor.getType() != Material.AIR) {
            GuiSound.DENY.play(player);
            return;
        }

        ItemStack clickedItem = io.github.maaasu.astralRecord.shared.gui.GuiItemState.restoreEquipment(event.getCurrentItem());
        if (clickedItem == null || clickedItem.getType() == Material.AIR) {
            GuiSound.DENY.play(player);
            return;
        }

        var sourceEntry = inventoryService.getOwnedEntryAtBukkitSlot(astPlayer, event.getSlot());
        if (sourceEntry == null) {
            if (!HotbarShortcutClickSupport.handle(event, player, inventoryService)) {
                GuiSound.DENY.play(player);
            }
            return;
        }

        EquipmentType equipmentType = inventoryService.getEquipmentTypeForEntry(sourceEntry);
        if(io.github.maaasu.astralRecord.feature.inventory.model.InventoryInstanceType.PET.getCode().equalsIgnoreCase(sourceEntry.getInstanceType())){
            if(!inventoryService.getClickGuard().tryAcquire(astPlayer.getAccount().getUuid(),InventoryClickGuard.ClickAction.DISPLAYED_ITEM))return;
            saveEquipmentMenuSnapshot(player,topInventory);
            if(sourceEntry.getInstanceId()==null){GuiSound.DENY.play(player);return;}
            inventoryService.requestPetEquipmentChange(astPlayer,sourceEntry.getInstanceId());
            return;
        }
        AccessorySlotType accessorySlotType = inventoryService.getAccessorySlotTypeForEntry(sourceEntry);
        if (equipmentType == EquipmentType.UNSUPPORTED && accessorySlotType == null) {
            if (!HotbarShortcutClickSupport.handle(event, player, inventoryService)) {
                GuiSound.DENY.play(player);
            }
            return;
        }
        if (!inventoryService.getClickGuard().tryAcquire(
                astPlayer.getAccount().getUuid(), InventoryClickGuard.ClickAction.DISPLAYED_ITEM)) {
            return;
        }
        if (equipmentType == EquipmentType.MAIN_HAND) {
            int sourceSlot = event.getSlot();
            var instanceId = sourceEntry.getInstanceId();
            if (instanceId == null || sourceSlot < 0 || sourceSlot > 35
                || inventoryService.isHotbarSlotLocked(player)) {
                GuiSound.DENY.play(player);
                return;
            }

            int selected = sourceSlot;
            if (sourceSlot > 8) {
                if (!inventoryService.equipOrAssignClickedItem(astPlayer, sourceSlot)) {
                    GuiSound.DENY.play(player);
                    return;
                }
                selected = -1;
                for (int hotbarSlot = 0; hotbarSlot <= 8; hotbarSlot++) {
                    var hotbarEntry = inventoryService.getOwnedEntryAtBukkitSlot(astPlayer, hotbarSlot);
                    if (hotbarEntry != null && instanceId.equals(hotbarEntry.getInstanceId())) {
                        selected = hotbarSlot;
                        break;
                    }
                }
                if (selected < 0) {
                    GuiSound.DENY.play(player);
                    return;
                }
            }

            PlayerInventory playerInventory = player.getInventory();
            var model = inventoryService.getOwnedItemModelAtBukkitSlot(astPlayer, selected);
            if (model != null && model.getEquipment() != null
                && !io.github.maaasu.astralRecord.feature.item.service.EquipmentRequirementService
                    .checkAndNotify(astPlayer, model.getEquipment())) {
                GuiSound.DENY.play(player);
                return;
            }
            playerInventory.setHeldItemSlot(selected);
            menuView.updateEquipmentMainHandItem(topInventory, playerInventory.getItem(selected));
            refreshStatusAfterEquipmentChange(astPlayer);
            onHeldWeapon.accept(astPlayer, playerInventory.getHeldItemSlot());
            GuiSound.EQUIP.play(player);
            return;
        }

        int targetSlot = accessorySlotType != null
            ? menuView.firstEmptyAccessorySlot(topInventory, accessorySlotType)
            : menuView.getSlotForEquipmentType(equipmentType);
        if (targetSlot < 0) {
            GuiSound.DENY.play(player);
            return;
        }

        AccessorySlotType targetAccessorySlotType = menuView.getAccessorySlotTypeAtSlot(targetSlot);
        EquipmentType targetEquipmentType = menuView.getEquipmentTypeAtSlot(targetSlot);
        if (!inventoryService.canPlaceInEquipmentGuiSlot(
            astPlayer,
            sourceEntry,
            targetEquipmentType,
            targetAccessorySlotType
        )) {
            GuiSound.DENY.play(player);
            return;
        }

        ItemStack previous = menuView.getEquipmentGuiItem(topInventory, targetSlot);
        if (!inventoryService.moveOwnedItemToEquipmentGui(astPlayer, event.getSlot(), previous)) {
            GuiSound.DENY.play(player);
            return;
        }
        topInventory.setItem(targetSlot, clickedItem.clone());
        GuiSound.SELECT.play(player);
    }

    private void saveEquipmentMenuSnapshot(@NotNull Player player, @NotNull Inventory inventory) {
        if (menuView.isEquipmentReadOnly(inventory)) {
            return;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            return;
        }
        ItemStack[] accessories = menuView.getAccessoryItems(inventory);
        boolean changed = inventoryService.saveEquipmentGui(
            astPlayer,
            menuView.getEquipmentGuiItem(inventory, MenuView.EQUIPMENT_HEAD_SLOT),
            menuView.getEquipmentGuiItem(inventory, MenuView.EQUIPMENT_CHEST_SLOT),
            menuView.getEquipmentGuiItem(inventory, MenuView.EQUIPMENT_LEGS_SLOT),
            menuView.getEquipmentGuiItem(inventory, MenuView.EQUIPMENT_FEET_SLOT),
            accessories,
            menuView.getEquipmentGuiItem(inventory, MenuView.EQUIPMENT_SKILLBOOK_SLOT)
        );
        if (changed) {
            refreshStatusAfterEquipmentChange(astPlayer);
        }
    }

    private void handlePlayerInventoryClick(@NotNull InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        if (event.getView().getType() != InventoryType.CRAFTING) {
            return;
        }

        if (!(event.getClickedInventory() instanceof PlayerInventory)) {
            return;
        }

        var astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null || !astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }

        if (orbService.handleInventoryInfoClick(event)) {
            return;
        }

        if (orbService.handleInventoryOrbClick(event)) {
            return;
        }

        int slot = event.getSlot();
        if (inventoryService.handleInventoryControlClick(astPlayer, slot)) {
            event.setCancelled(true);
            GuiSound.SELECT.play(player);
            return;
        }
        if (slot >= 0 && slot <= 8) {
            handleHotbarClick(event, astPlayer, player, slot);
            return;
        }

        if (slot == 40) {
            handleOffhandHotbarClick(event, astPlayer, player);
            return;
        }

        if (isArmorSlot(slot)) {
            handleArmorSlotClick(event, astPlayer, player, slot);
            return;
        }

        handleDisplayedInventoryItemClick(event, astPlayer, player, slot);
    }

    private void handleHotbarClick(
        @NotNull InventoryClickEvent event,
        @NotNull AstPlayer astPlayer,
        @NotNull Player player,
        int slot
    ) {
        if (!inventoryService.getClickGuard().tryAcquire(
                astPlayer.getAccount().getUuid(), InventoryClickGuard.ClickAction.HOTBAR_SLOT)) {
            event.setCancelled(true);
            return;
        }
        boolean equipAction = inventoryService.hasHotbarEntry(astPlayer, slot + 1);
        boolean handled = inventoryService.handleHotbarSlotClick(astPlayer, slot + 1);
        if (handled) {
            refreshStatusAfterEquipmentChange(astPlayer);
        }
        playResultSound(player, handled, equipAction);
    }

    private void handleOffhandHotbarClick(
        @NotNull InventoryClickEvent event,
        @NotNull AstPlayer astPlayer,
        @NotNull Player player
    ) {
        event.setCancelled(true);
        if (!inventoryService.getClickGuard().tryAcquire(
                astPlayer.getAccount().getUuid(), InventoryClickGuard.ClickAction.HOTBAR_SLOT)) {
            return;
        }
        boolean equipAction = inventoryService.hasHotbarEntry(astPlayer, HotbarLayout.DB_SLOT_OFFHAND);
        boolean handled = inventoryService.handleHotbarSlotClick(astPlayer, HotbarLayout.DB_SLOT_OFFHAND);
        if (handled) {
            refreshStatusAfterEquipmentChange(astPlayer);
        }
        playResultSound(player, handled, equipAction);
    }

    private void handleArmorSlotClick(
        @NotNull InventoryClickEvent event,
        @NotNull AstPlayer astPlayer,
        @NotNull Player player,
        int slot
    ) {
        event.setCancelled(true);
        if (!inventoryService.getClickGuard().tryAcquire(
                astPlayer.getAccount().getUuid(), InventoryClickGuard.ClickAction.ARMOR_SLOT)) {
            return;
        }
        boolean handled = swapArmorSlotItem(event, astPlayer, slot);
        if (handled) {
            refreshStatusAfterEquipmentChange(astPlayer);
        }
        playResultSound(player, handled, true);
    }

    private void handleDisplayedInventoryItemClick(
        @NotNull InventoryClickEvent event,
        @NotNull AstPlayer astPlayer,
        @NotNull Player player,
        int slot
    ) {
        if (slot < 9 || slot > 35) {
            return;
        }

        var clickedItem = event.getCurrentItem();
        if (clickedItem == null || clickedItem.getType() == Material.AIR) {
            return;
        }
        var displayedEntry = inventoryService.getDisplayedEntryAtBukkitSlot(astPlayer, slot);
        if (displayedEntry == null) {
            return;
        }
        boolean accessoryClick = inventoryService.getAccessorySlotTypeForEntry(displayedEntry) != null;

        event.setCancelled(true);
        if (!inventoryService.getClickGuard().tryAcquire(
                astPlayer.getAccount().getUuid(), InventoryClickGuard.ClickAction.DISPLAYED_ITEM)) {
            return;
        }
        if(io.github.maaasu.astralRecord.feature.inventory.model.InventoryInstanceType.PET.getCode().equalsIgnoreCase(displayedEntry.getInstanceType())){
            if(displayedEntry.getInstanceId()==null){GuiSound.DENY.play(player);return;}
            inventoryService.requestPetEquipmentChange(astPlayer,displayedEntry.getInstanceId());
            return;
        }
        boolean weaponClick = inventoryService.getEquipmentTypeForEntry(displayedEntry) == EquipmentType.MAIN_HAND;
        if (weaponClick && inventoryService.isHotbarSlotLocked(player)) {
            GuiSound.DENY.play(player);
            return;
        }

        var weaponInstanceId = weaponClick ? displayedEntry.getInstanceId() : null;
        boolean handled = inventoryService.equipOrAssignClickedItem(astPlayer, slot);
        if (handled) {
            refreshStatusAfterEquipmentChange(astPlayer);
            if (weaponClick) {
                reportAssignedWeapon(astPlayer, weaponInstanceId, player.getInventory().getHeldItemSlot());
            }
            if (accessoryClick) {
                menuGuiTransitionService.switchGuiWithInventoryRestore(
                    player,
                    () -> menuView.openEquipmentGui(
                        player,
                        inventoryService.getAccessorySnapshotItems(astPlayer),
                        inventoryService.getSkillbookSnapshotItem(astPlayer)
                    )
                );
            }
        }
        playResultSound(player, handled, true);
    }

    void reportAssignedWeapon(@NotNull AstPlayer astPlayer, @Nullable UUID instanceId, int heldSlot) {
        var selectedEntry = inventoryService.getOwnedEntryAtBukkitSlot(astPlayer, heldSlot);
        if (selectedEntry != null && instanceId != null && instanceId.equals(selectedEntry.getInstanceId())) {
            onHeldWeapon.accept(astPlayer, heldSlot);
        }
    }

    private void refreshStatusAfterEquipmentChange(@NotNull AstPlayer astPlayer) {
        passiveSkillService.markDirty(astPlayer);
        statusService.refreshStatus(astPlayer);
        menuOpenEventHandler.refreshCraftShortcuts(astPlayer.getBukkit());
    }

    private void playResultSound(@NotNull Player player, boolean handled, boolean equipAction) {
        if (handled) {
            if (equipAction) {
                GuiSound.EQUIP.play(player);
            } else {
                GuiSound.SELECT.play(player);
            }
            return;
        }
        GuiSound.DENY.play(player);
    }

    /**
     * Bukkit 防具スロットのクリック操作（装着・解除・入れ替え）を処理します。
     *
     * @param event クリックイベント
     * @param astPlayer 対象プレイヤー
     * @param slot クリックスロット
     * @return 変更が反映された場合 true
     */
    private boolean swapArmorSlotItem(
        @NotNull InventoryClickEvent event,
        @NotNull AstPlayer astPlayer,
        int slot
    ) {
        if (!(event.getClickedInventory() instanceof PlayerInventory inventory)) {
            return false;
        }

        EquipmentType equipmentType = equipmentTypeFromPlayerSlot(slot);
        if (equipmentType == EquipmentType.UNSUPPORTED) {
            return false;
        }

        ItemStack current = io.github.maaasu.astralRecord.shared.gui.GuiItemState.restoreEquipment(event.getCurrentItem());
        ItemStack cursor = io.github.maaasu.astralRecord.shared.gui.GuiItemState.restoreEquipment(event.getCursor());
        boolean hasCurrent = current != null && current.getType() != Material.AIR;
        boolean hasCursor = cursor.getType() != Material.AIR;

        if (!hasCurrent && !hasCursor) {
            return false;
        }

        if (!hasCursor) {
            // カーソル空クリック = 装備解除。
            // 共通メソッドで BAG へ entry を再生成し、スロット詰めと再描画を実施する。
            if (inventoryService.returnItemToOwnedInventory(astPlayer, current.clone()) == null) {
                return false;
            }
            inventory.setItem(slot, new ItemStack(Material.AIR));
            inventoryService.saveEquipSlotSnapshot(astPlayer);
            inventoryService.saveAccessorySlotSnapshot(astPlayer);
            inventoryService.syncCurrentEquipmentState(astPlayer);
            astPlayer.getBukkit().updateInventory();
            GuiSound.UNEQUIP.play(astPlayer.getBukkit());
            return true;
        }

        if (!inventoryService.canPlaceInEquipmentGuiSlot(astPlayer, cursor, equipmentType, null)) {
            return false;
        }

        inventory.setItem(slot, cursor.clone());
        event.getView().setCursor(hasCurrent ? current.clone() : new ItemStack(Material.AIR));
        inventoryService.saveEquipSlotSnapshot(astPlayer);
        inventoryService.saveAccessorySlotSnapshot(astPlayer);
        inventoryService.syncCurrentEquipmentState(astPlayer);
        astPlayer.getBukkit().updateInventory();
        GuiSound.EQUIP.play(astPlayer.getBukkit());
        return true;
    }

    private boolean isArmorSlot(int slot) {
        return slot >= 36 && slot <= 39;
    }

    private @NotNull EquipmentType equipmentTypeFromPlayerSlot(int slot) {
        return switch (slot) {
            case 36 -> EquipmentType.FEET;
            case 37 -> EquipmentType.LEGS;
            case 38 -> EquipmentType.CHEST;
            case 39 -> EquipmentType.HEAD;
            default -> EquipmentType.UNSUPPORTED;
        };
    }
}
