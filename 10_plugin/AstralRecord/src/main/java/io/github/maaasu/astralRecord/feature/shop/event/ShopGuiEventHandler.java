package io.github.maaasu.astralRecord.feature.shop.event;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.core.event.AbstractEventHandler;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.service.MissingMaterialMessage;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.shop.gui.ShopGui;
import io.github.maaasu.astralRecord.feature.shop.model.ShopDefinition;
import io.github.maaasu.astralRecord.feature.shop.model.ShopEntry;
import io.github.maaasu.astralRecord.feature.shop.model.ShopPurchasePreview;
import io.github.maaasu.astralRecord.feature.shop.model.WeaponShopCategory;
import io.github.maaasu.astralRecord.feature.shop.service.ShopService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.util.AsyncTaskUtil;
import io.github.maaasu.astralRecord.shared.gui.BedrockMenuInventory;
import io.github.maaasu.astralRecord.shared.gui.hotbar.HotbarShortcutClickSupport;
import io.github.maaasu.astralRecord.shared.gui.sound.GuiSound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.jetbrains.annotations.NotNull;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class ShopGuiEventHandler extends AbstractEventHandler {
    private final ShopGui shopGui;
    private final ShopService shopService;
    private final InventoryService inventoryService;
    private final Set<UUID> purchasesInFlight = new HashSet<>();

    public ShopGuiEventHandler(
        @NotNull ShopGui shopGui,
        @NotNull ShopService shopService,
        @NotNull InventoryService inventoryService
    ) {
        this.shopGui = shopGui;
        this.shopService = shopService;
        this.inventoryService = inventoryService;
    }

    /**
     * コマンド導線としてショップを開きます。
     *
     * @param player 表示対象プレイヤー
     * @param shopId ショップ ID
     */
    public void open(@NotNull Player player, @NotNull String shopId) {
        openFromCommand(player, shopId);
    }

    /**
     * コマンド導線としてショップを開きます。NPC 専用ショップは拒否します。
     *
     * @param player 表示対象プレイヤー
     * @param shopId ショップ ID
     */
    public void openFromCommand(@NotNull Player player, @NotNull String shopId) {
        open(player, shopId, false);
    }

    /**
     * NPC interaction 導線としてショップを開きます。
     *
     * @param player 表示対象プレイヤー
     * @param shopId ショップ ID
     */
    public void openFromNpc(@NotNull Player player, @NotNull String shopId) {
        open(player, shopId, true);
    }

    private void open(@NotNull Player player, @NotNull String shopId, boolean npcInteraction) {
        if (!AccountModeGuard.isGameplayPlayer(player)) {
            GuiSound.DENY.play(player);
            return;
        }
        ShopDefinition shop = shopService.findById(shopId);
        if (shop == null || !npcInteraction && !shop.access().isCommandAccessible()) {
            GuiSound.DENY.play(player);
            return;
        }
        GuiSound.OPEN.play(player);
        shopGui.openList(player, shop);
    }

    /** ショップのカテゴリ選択・商品一覧・購入確認で、上段の操作と移動の取消を行います。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryClick(@NotNull InventoryClickEvent event) {
        runSafely(() -> {
            if (!(BedrockMenuInventory.holder(event.getView().getTopInventory()) instanceof ShopGui.ShopHolder holder)) {
                return;
            }
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player player)) {
                return;
            }
            if (!AccountModeGuard.isGameplayPlayer(player)) {
                player.closeInventory();
                return;
            }
            switch (holder) {
                case ShopGui.CategoryHolder categories -> handleCategoryClick(event, player, categories);
                case ShopGui.ListHolder list -> handleListClick(event, player, list);
                case ShopGui.ConfirmHolder confirm -> handleConfirmClick(event, player, confirm);
            }
        }, LogId.E_5601, event.getWhoClicked().getName(), "shop_gui_click");
    }

    /** ショップでドラッグによるアイテム移動を取り消します。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryDrag(@NotNull InventoryDragEvent event) {
        runSafely(() -> {
            if (BedrockMenuInventory.holder(event.getView().getTopInventory()) instanceof ShopGui.ShopHolder) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player
                    && !AccountModeGuard.isGameplayPlayer(player)) {
                    player.closeInventory();
                }
            }
        }, LogId.E_5601, event.getWhoClicked().getName(), "shop_gui_drag");
    }

    /** カテゴリ選択画面の上段にある登録済みアイコンをクリックしたとき、対応する一覧を開きます。 */
    private void handleCategoryClick(
        @NotNull InventoryClickEvent event, @NotNull Player player, @NotNull ShopGui.CategoryHolder holder
    ) {
        if (handleHotbarShortcutClick(event, player)) {
            return;
        }
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            GuiSound.DENY.play(player);
            return;
        }
        WeaponShopCategory category = WeaponShopCategory.fromSelectorSlot(event.getRawSlot());
        if (category == null) {
            GuiSound.DUMMY.play(player);
            return;
        }
        ShopDefinition shop = shopService.findById(holder.shopId());
        if (shop == null || !WeaponShopCategory.appliesTo(shop)) {
            GuiSound.DENY.play(player);
            return;
        }
        shopGui.openList(player, shop, 0, category);
        GuiSound.SELECT.play(player);
    }

    /** 表示中のページまたは商品を処理し、商品 ID と武器の種類は最新のショップ定義で確認します。 */
    private void handleListClick(
        @NotNull InventoryClickEvent event, @NotNull Player player, @NotNull ShopGui.ListHolder holder
    ) {
        if (handleHotbarShortcutClick(event, player)) {
            return;
        }
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            GuiSound.DENY.play(player);
            return;
        }
        ShopDefinition shop = shopService.findById(holder.shopId());
        if (shop == null) {
            GuiSound.DENY.play(player);
            return;
        }
        int pageIndex = holder.pageIndex();
        WeaponShopCategory category = holder.category();
        if (event.getRawSlot() == ShopGui.PREVIOUS_PAGE_SLOT && pageIndex > 0) {
            shopGui.openList(player, shop, pageIndex - 1, category);
            GuiSound.PAGE.play(player);
            return;
        }
        if (event.getRawSlot() == ShopGui.NEXT_PAGE_SLOT && shopGui.hasNextPage(shop, holder)) {
            shopGui.openList(player, shop, pageIndex + 1, category);
            GuiSound.PAGE.play(player);
            return;
        }
        String entryId = shopGui.getEntryId(event.getCurrentItem());
        if (entryId == null) {
            var item = event.getCurrentItem();
            boolean emptyProductSlot = item == null || item.getType().isAir();
            (emptyProductSlot ? GuiSound.DUMMY : GuiSound.DENY).play(player);
            return;
        }
        ShopEntry entry = shop.findEntry(entryId);
        var astPlayer = AstPlayerCache.get(player);
        if (entry == null || astPlayer == null
            || category != null && !category.matches(shopService.resolveItem(entry))) {
            if (category != null && astPlayer != null) {
                shopGui.openList(player, shop, pageIndex, category);
            }
            GuiSound.DENY.play(player);
            return;
        }
        shopGui.openConfirm(player, shop, entry, shopService.preview(astPlayer, entry, 1), pageIndex, category);
        GuiSound.SELECT.play(player);
    }

    /**
     * 購入確認画面の操作を処理し、非同期購入の完了までは同一プレイヤーの再操作を拒否します。
     * 保存成功後にだけ購入確定音を購入者へ再生します。
     * 最新の対価不足と容量不足は個別に通知し、購入完了後にも不足理由を再計算します。
     *
     * @param event 対象のクリックイベント
     * @param player 操作したプレイヤー
     * @param holder 選択中の商品、個数、戻り先を保持する購入確認画面
     */
    private void handleConfirmClick(
        @NotNull InventoryClickEvent event, @NotNull Player player, @NotNull ShopGui.ConfirmHolder holder
    ) {
        UUID playerId = player.getUniqueId();
        if (purchasesInFlight.contains(playerId)) {
            GuiSound.DENY.play(player);
            return;
        }
        if (handleHotbarShortcutClick(event, player)) {
            return;
        }
        var topInventory = event.getView().getTopInventory();
        if (event.getClickedInventory() != topInventory) {
            GuiSound.DENY.play(player);
            return;
        }
        ShopDefinition shop = shopService.findById(holder.shopId());
        ShopEntry entry = shop == null ? null : shop.findEntry(holder.entryId());
        var astPlayer = AstPlayerCache.get(player);
        WeaponShopCategory category = holder.category();
        if (shop == null || entry == null || astPlayer == null
            || category != null && !category.matches(shopService.resolveItem(entry))) {
            GuiSound.DENY.play(player);
            return;
        }
        int quantity = holder.quantity();
        int pageIndex = holder.returnPageIndex();
        var preview = shopService.preview(astPlayer, entry, quantity);
        if (event.getRawSlot() == ShopGui.CONFIRM_BACK_SLOT) {
            AstralRecord.getInstance().getGuiNavigationService().openPrevious(player);
            GuiSound.SELECT.play(player);
            return;
        }
        int nextQuantity = switch (event.getRawSlot()) {
            case ShopGui.QUANTITY_MINUS_10_SLOT -> Math.max(1, quantity - 10);
            case ShopGui.QUANTITY_MINUS_1_SLOT -> Math.max(1, quantity - 1);
            case ShopGui.QUANTITY_PLUS_1_SLOT -> quantity + 1;
            case ShopGui.QUANTITY_PLUS_10_SLOT -> quantity + 10;
            default -> quantity;
        };
        if (nextQuantity != quantity) {
            shopGui.openConfirm(player, shop, entry, shopService.preview(astPlayer, entry, nextQuantity), pageIndex, category);
            GuiSound.SELECT.play(player);
            return;
        }
        if (event.getRawSlot() != ShopGui.BUY_SLOT) {
            GuiSound.DENY.play(player);
            return;
        }
        if (!preview.canPurchase()) {
            if (!preview.missingItems().isEmpty()) {
                sendMissingMaterials(player, preview);
            }
            if (preview.inventoryFull()) {
                PlayerMessageService.getInstance().send(astPlayer, PlayerMsgId.P_5935);
            }
            shopGui.openConfirm(player, shop, entry, preview, pageIndex, category);
            GuiSound.DENY.play(player);
            return;
        }
        if (!purchasesInFlight.add(playerId)) {
            GuiSound.DENY.play(player);
            return;
        }
        var purchasePage = BedrockMenuInventory.page(topInventory);
        shopGui.showPurchaseProcessing(topInventory);
        try {
            shopService.purchase(astPlayer, entry, quantity).whenComplete((purchased, failure) ->
                AsyncTaskUtil.runSyncEventually(AstralRecord.getInstance(), () -> {
                    purchasesInFlight.remove(playerId);
                    AstPlayer current = AstPlayerCache.get(player);
                    if (current == null || !player.isOnline()) return;
                    boolean refreshConfirm = BedrockMenuInventory.displayed(player, purchasePage) != null;
                    if (failure != null || !Boolean.TRUE.equals(purchased)) {
                        inventoryService.applyInventoriesToGui(current);
                        ShopPurchasePreview currentPreview = shopService.preview(current, entry, quantity);
                        if (!currentPreview.missingItems().isEmpty()) {
                            sendMissingMaterials(player, currentPreview);
                        }
                        if (currentPreview.inventoryFull()) {
                            PlayerMessageService.getInstance().send(current, PlayerMsgId.P_5935);
                        }
                        if (failure != null && currentPreview.missingItems().isEmpty() && !currentPreview.inventoryFull()) {
                            PlayerMessageService.getInstance().send(current, PlayerMsgId.P_5252);
                        }
                        if (refreshConfirm) {
                            shopGui.openConfirm(player, shop, entry, currentPreview, pageIndex, category);
                        }
                        GuiSound.DENY.play(player);
                        return;
                    }
                    shopService.applyCommittedPurchase(current, entry);
                    if (refreshConfirm) {
                        shopGui.openConfirm(
                            player, shop, entry, shopService.preview(current, entry, quantity), pageIndex, category);
                    }
                    GuiSound.PURCHASE.play(player);
                })
            );
        } catch (RuntimeException | Error failure) {
            purchasesInFlight.remove(playerId);
            shopGui.openConfirm(player, shop, entry, preview, pageIndex, category);
            throw failure;
        }
    }

    /**
     * 購入時点の不足数を、各素材のホバー情報とともに通知します。
     * @param player オンラインの購入者
     * @param preview 購入時点に計算した不足情報
     * @implNote アイテムマスタの解決とプレイヤーへの送信をメインスレッドで行う
     */
    private void sendMissingMaterials(@NotNull Player player, @NotNull ShopPurchasePreview preview) {
        MissingMaterialMessage.send(player, PlayerMsgId.P_5931, preview.missingItems().stream()
            .map(cost -> new MissingMaterialMessage.MissingItem(shopService.resolveCostItem(cost), cost.amount()))
            .toList(), AstralRecord.getInstance().getItemStackFactory());
    }

    private boolean isQuantitySlot(int rawSlot) {
        return rawSlot == ShopGui.QUANTITY_MINUS_10_SLOT
            || rawSlot == ShopGui.QUANTITY_MINUS_1_SLOT
            || rawSlot == ShopGui.QUANTITY_PLUS_1_SLOT
            || rawSlot == ShopGui.QUANTITY_PLUS_10_SLOT;
    }

    private boolean handleHotbarShortcutClick(@NotNull InventoryClickEvent event, @NotNull Player player) {
        return HotbarShortcutClickSupport.handle(event, player, inventoryService);
    }
}
