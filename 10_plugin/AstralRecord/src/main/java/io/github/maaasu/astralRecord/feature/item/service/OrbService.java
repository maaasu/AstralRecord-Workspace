package io.github.maaasu.astralRecord.feature.item.service;

import io.github.maaasu.astralRecord.shared.gui.GuiResourcePackTitle;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryEntryModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryProfile;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryType;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryStateRegistry;
import io.github.maaasu.astralRecord.feature.item.gui.OrbGuiHolder;
import io.github.maaasu.astralRecord.feature.item.model.EnchantMaster;
import io.github.maaasu.astralRecord.feature.item.model.EquipmentInstance;
import io.github.maaasu.astralRecord.feature.item.model.EquipmentRune;
import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentEnhanceFailAction;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentTranscendence;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.model.ItemOrbEffect;
import io.github.maaasu.astralRecord.feature.item.model.ItemOrbEffectType;
import io.github.maaasu.astralRecord.feature.item.model.ItemReference;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.item.model.ItemOrbEnchantOperation;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillSigilOrbService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.AsyncTaskUtil;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.shared.gui.GuiItems;
import io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport;
import io.github.maaasu.astralRecord.shared.gui.hotbar.HotbarShortcutClickSupport;
import io.github.maaasu.astralRecord.shared.gui.navigation.GuiNavigationDestination;
import io.github.maaasu.astralRecord.shared.gui.sound.GuiSound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import io.github.maaasu.astralRecord.feature.item.gui.NexusScriptureGui;
import io.github.maaasu.astralRecord.feature.item.model.NexusScripture;

/**
 * 通常インベントリ上のオーブクリックから装備選択・実行・結果反映までを管理します。
 */
public final class OrbService {
    private NexusScriptureGui nexusScriptureGui;

    public void setNexusScriptureGui(@NotNull NexusScriptureGui gui) {
        this.nexusScriptureGui = gui;
    }

    private static final int CONTENT_SLOT_COUNT = 45;
    private static final int PREVIOUS_PAGE_SLOT = 45;
    private static final int INFO_SLOT = 49;
    private static final int NEXT_PAGE_SLOT = 53;
    private static final int ORB_USE_COUNT_MINUS_SLOT = 48;
    private static final int ORB_USE_COUNT_PLUS_SLOT = 50;
    private static final int BOOST_SELECTOR_SLOT = NEXT_PAGE_SLOT - 1;
    private static final String BLACKSTONE_ORB_ITEM_ID = "40a00043";
    private static final int MAX_ENHANCEMENT_BOOST_AMOUNT = 20;
    private static final int INVENTORY_ORB_CONTENT_SLOT_COUNT = 28;
    private static final int INVENTORY_ORB_PREVIOUS_PAGE_SLOT = 45;
    private static final int INVENTORY_ORB_INFO_SLOT = 49;
    private static final int INVENTORY_ORB_NEXT_PAGE_SLOT = 53;
    private static final int INVENTORY_ORB_STORAGE_TOGGLE_SLOT = 51;
    private static final int CONFIRM_TARGET_SLOT = 11;
    private static final int CONFIRM_MATERIAL_LIST_SLOT = 13;
    private static final int CONFIRM_GOLD_SLOT = 4;
    private static final int CONFIRM_EXECUTE_SLOT = 15;
    private static final int CONFIRM_BACK_SLOT = 22;
    private static final int RUNE_TARGET_SLOT = 10;
    private static final int RUNE_SELECTION_SLOT = 13;
    private static final int RUNE_RESULT_SLOT = 16;
    private static final int RUNE_RETURN_SLOT = 25;
    private static final int RUNE_DETACH_SELECT_BACK_SLOT = 22;
    private static final int MATERIAL_LIST_PREVIOUS_PAGE_SLOT = 45;
    private static final int MATERIAL_LIST_PAGE_INFO_SLOT = 46;
    private static final int MATERIAL_LIST_GOLD_SLOT = 47;
    private static final int MATERIAL_LIST_BACK_SLOT = 49;
    private static final int MATERIAL_LIST_NEXT_PAGE_SLOT = 53;
    private static final int MAX_BATCH_USE_AMOUNT = 10;
    private static final long BATCH_CONTINUATION_DELAY_TICKS = 1L;
    private static final Material PROCESSING_ICON = Material.CLOCK;
    private final Plugin plugin;
    private final InventoryService inventoryService;
    private final PlayerInventoryStateRegistry inventoryStateRegistry;
    private final ItemService itemService;
    private final ItemStackFactory itemStackFactory;
    private final OrbInventoryOpener inventoryOpener;
    private final Map<UUID, OrbSession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, OrbInventoryListSession> inventoryOrbListSessions = new ConcurrentHashMap<>();
    private @Nullable StatusService statusService;
    private @NotNull BiConsumer<AstPlayer, EquipmentOrbUse> useSuccessListener = (player, use) -> { };
    private @Nullable SkillSigilOrbService skillSigilOrbService;

    /**
     * オーブ GUI サービスを初期化します。
     *
     * @param plugin Bukkit task の所有プラグイン
     * @param inventoryService 所持品の正本参照・差分消費サービス
     * @param inventoryStateRegistry ログイン世代 state の検証レジストリ
     * @param itemService 装備・共通マスタ参照と更新サービス
     * @param itemStackFactory 装備表示生成サービス
     */
    public OrbService(
        @NotNull Plugin plugin,
        @NotNull InventoryService inventoryService,
        @NotNull PlayerInventoryStateRegistry inventoryStateRegistry,
        @NotNull ItemService itemService,
        @NotNull ItemStackFactory itemStackFactory
    ) {
        this(
            plugin,
            inventoryService,
            inventoryStateRegistry,
            itemService,
            itemStackFactory,
            GuiOpenSupport::open
        );
    }

    OrbService(
        @NotNull Plugin plugin,
        @NotNull InventoryService inventoryService,
        @NotNull PlayerInventoryStateRegistry inventoryStateRegistry,
        @NotNull ItemService itemService,
        @NotNull ItemStackFactory itemStackFactory,
        @NotNull OrbInventoryOpener inventoryOpener
    ) {
        this.plugin = plugin;
        this.inventoryService = inventoryService;
        this.inventoryStateRegistry = inventoryStateRegistry;
        this.itemService = itemService;
        this.itemStackFactory = itemStackFactory;
        this.inventoryOpener = inventoryOpener;
    }

    /**
     * 装備更新後に装備中ステータスを再計算するサービスを接続します。
     *
     * @param statusService ステータス再計算サービス。未接続を許可する場合は {@code null}
     */
    public void setStatusService(@Nullable StatusService statusService) {
        this.statusService = statusService;
    }

    /**
     * オーブによる装備更新が確定した後の通知先を設定します。
     *
     * @param listener 使用プレイヤーと確定した操作結果を受け取る通知先
     */
    public void setUseSuccessListener(@NotNull BiConsumer<AstPlayer, EquipmentOrbUse> listener) {
        this.useSuccessListener = listener;
    }

    /**
     * オーブ操作が所有装備へ反映されたときの結果です。
     * @param orbId 使用したオーブのアイテム ID
     * @param equipmentId 加工した装備のアイテム ID
     * @param slot 加工した装備の種別
     * @param newEnhanceLevel 強化成功後のレベル。失敗または強化以外の場合は null
     * @param repairedAmount 回復した耐久値。修理以外は 0
     */
    public record EquipmentOrbUse(String orbId, String equipmentId, ItemEquipmentSlot slot,
                                  @Nullable Integer newEnhanceLevel, int repairedAmount) {
    }

    /**
     * シジル用オーブの習得済みスキル GUI を接続します。
     *
     * @param skillSigilOrbService シジル装着・脱着サービス
     */
    public void setSkillSigilOrbService(@Nullable SkillSigilOrbService skillSigilOrbService) {
        this.skillSigilOrbService = skillSigilOrbService;
    }

    /**
     * 対象インベントリがオーブ専用 GUI か判定します。
     *
     * @param inventory 判定対象
     * @return オーブ GUI の場合 {@code true}
     */
    public boolean isOrbInventory(@Nullable Inventory inventory) {
        return inventory != null && (inventory.getHolder() instanceof OrbGuiHolder
            || skillSigilOrbService != null && skillSigilOrbService.isSkillSigilInventory(inventory));
    }

    private boolean isInventoryOrbList(@Nullable Inventory inventory) {
        return inventory != null
            && inventory.getHolder() instanceof OrbGuiHolder holder
            && holder.screen() == OrbGuiHolder.Screen.INVENTORY_ORB_LIST;
    }

    /**
     * プレイヤーがオーブ装備更新中か判定します。
     *
     * @param player 判定対象プレイヤー
     * @return 同一プレイヤーのセッションがAPI操作・正本照合中なら {@code true}
     */
    public boolean isLocked(@NotNull Player player) {
        OrbSession session = sessions.get(player.getUniqueId());
        return (session != null && session.interactionLock.isLocked() && !session.detached)
            || (skillSigilOrbService != null && skillSigilOrbService.isLocked(player));
    }

    /**
     * 通常プレイヤーインベントリの情報アイコンから、所持オーブ一覧 GUI を開きます。
     *
     * @param event 通常プレイヤーインベントリのクリックイベント
     * @return 情報アイコンのクリックとして処理した場合 {@code true}
     */
    public boolean handleInventoryInfoClick(@NotNull InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
            || event.getView().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING
            || !(event.getClickedInventory() instanceof PlayerInventory)
            || !inventoryService.isInventoryInfoSlot(event.getSlot())) {
            return false;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) {
            return false;
        }
        event.setCancelled(true);
        openInventoryOrbList(player, astPlayer, null);
        return true;
    }

    /**
     * 通常プレイヤーインベントリのクリックをオーブ起動として処理します。
     * 表示 ItemStack ではなく BAG/HOTBAR の正本entryからオーブ種別を解決します。
     *
     * @param event 通常インベントリのクリックイベント
     * @return オーブ起動としてイベントを消費した場合 {@code true}
     */
    public boolean handleInventoryOrbClick(@NotNull InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
            || event.getView().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING
            || !(event.getClickedInventory() instanceof PlayerInventory)) {
            return false;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) {
            return false;
        }
        InventoryEntryModel entry = inventoryService.getOwnedEntryAtBukkitSlot(astPlayer, event.getSlot());
        if (nexusScriptureGui != null && entry != null && entry.getInstanceId() != null
            && NexusScripture.ITEM_ID.equals(entry.getItemId())
            && event.getClick() == org.bukkit.event.inventory.ClickType.RIGHT
            && (event.getCursor() == null || event.getCursor().getType().isAir())) {
            event.setCancelled(true);
            nexusScriptureGui.openScripture(player, astPlayer, entry.getInstanceId());
            return true;
        }
        ItemModel orbModel = resolveOrbModel(entry);
        if (entry == null || orbModel == null) {
            return false;
        }

        event.setCancelled(true);
        startOrbOperation(player, astPlayer, orbModel, false);
        return true;
    }

    /**
     * 指定されたオーブ item IDを起点に、消費元entryを共通消費順で解決して既存の装備候補GUIを開くセッションを開始します。
     *
     * @param player 操作プレイヤー
     * @param astPlayer ログイン中のプレイヤー状態
     * @param orbModel 起点オーブのマスタ
     * @param returnToInventoryOrbListOnFailure 対象装備がない場合に所持オーブ一覧へ戻すか
     */
    private void startOrbOperation(
        @NotNull Player player,
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel orbModel,
        boolean returnToInventoryOrbListOnFailure
    ) {
        OrbSession previous = sessions.get(player.getUniqueId());
        if (previous != null
            && (previous.operationFuture != null || previous.preloadFuture != null)) {
            GuiSound.DENY.play(player);
            return;
        }
        ItemOrbEffectType type = orbModel.getOrb().getEffect().getType();
        if (type == ItemOrbEffectType.NEXUS_FUSION) {
            if (nexusScriptureGui != null) nexusScriptureGui.openFusion(player, astPlayer);
            return;
        }
        if (type == ItemOrbEffectType.ENHANCE_BOOST) {
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5997);
            return;
        }
        if(type==ItemOrbEffectType.PET_REVIVE){
            InventoryEntryModel source=inventoryService.findOwnedNormalItemEntryForConsumption(astPlayer.getAccount().getUuid(),orbModel.getId());
            var gui=io.github.maaasu.astralRecord.AstralRecord.getInstance().getPetGui();
            if(source!=null&&gui!=null)gui.openReviveOrb(player,source.getInventoryEntryId());
            return;
        }
        if (type == ItemOrbEffectType.SIGIL_ATTACH || type == ItemOrbEffectType.SIGIL_DETACH) {
            if (skillSigilOrbService == null) {
                PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5873);
                GuiSound.DENY.play(player);
                return;
            }
            removeSession(player.getUniqueId());
            inventoryOrbListSessions.remove(player.getUniqueId());
            skillSigilOrbService.start(
                player,
                astPlayer,
                orbModel,
                returnToInventoryOrbListOnFailure,
                () -> openInventoryOrbList(player, astPlayer, null)
            );
            return;
        }
        InventoryEntryModel consumable = inventoryService.findOwnedNormalItemEntryForConsumption(
            astPlayer.getAccount().getUuid(),
            orbModel.getId()
        );
        ItemModel consumableModel = resolveOrbModel(consumable);
        if (consumableModel == null || !consumableModel.getId().equalsIgnoreCase(orbModel.getId())) {
            return;
        }
        removeSession(player.getUniqueId());
        inventoryOrbListSessions.remove(player.getUniqueId());
        OrbSession session = new OrbSession(
            player,
            astPlayer,
            astPlayer.getAccount().getUuid(),
            UUID.randomUUID(),
            consumable.getInventoryEntryId(),
            orbModel.getId(),
            returnToInventoryOrbListOnFailure
        );
        sessions.put(player.getUniqueId(), session);
        preloadAndOpenList(session, orbModel);
    }

    /**
     * Bukkit state から候補 ID だけを同期取得し、装備個体の API 取得は非同期で完了させてから一覧を開きます。
     * reload 時に温め済みの個体も同じ経路を通るため、候補描画・クリック再検証は常に cache-only です。
     */
    private void preloadAndOpenList(@NotNull OrbSession session, @NotNull ItemModel orbModel) {
        Set<String> instanceIds = candidateInstanceIds(session);
        session.interactionLock.beginMutation();
        CompletableFuture<ItemService.EquipmentPreloadResult> future = AsyncTaskUtil.supplyAsync(
            plugin,
            () -> itemService.preloadEquipmentInstances(instanceIds)
        );
        session.preloadFuture = future;
        future.whenComplete((result, throwable) -> AsyncTaskUtil.runSync(plugin, () -> {
            if (sessions.get(session.player.getUniqueId()) != session
                || session.detached
                || inventoryStateRegistry.get(session.accountId) == null
                || AstPlayerCache.get(session.player) != session.astPlayer) {
                return;
            }
            session.preloadFuture = null;
            session.interactionLock.release();
            if (throwable != null || result == ItemService.EquipmentPreloadResult.UNAVAILABLE) {
                restoreInventoryOrbListOrRemoveSession(session);
                PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5295);
                GuiSound.DENY.play(session.player);
                return;
            }
            ItemModel currentOrb = resolveCurrentOrb(session);
            if (currentOrb == null || !currentOrb.getId().equalsIgnoreCase(orbModel.getId())) {
                restoreInventoryOrbListOrRemoveSession(session);
                PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5289);
                GuiSound.DENY.play(session.player);
                return;
            }
            openList(session, currentOrb);
        }));
    }

    /** 候補となり得る装備個体 ID をメモリ上のロードアウトと通常 inventory から固定します。 */
    private @NotNull Set<String> candidateInstanceIds(@NotNull OrbSession session) {
        Set<String> instanceIds = new LinkedHashSet<>();
        for (ItemReference reference : inventoryService.getEquippedItemReferences(session.astPlayer)) {
            if (reference.hasEquipmentInstanceId()) {
                instanceIds.add(reference.equipmentInstanceId());
            }
        }
        for (InventoryEntryModel entry : ownedEntries(session.accountId)) {
            if (entry.getInstanceId() != null
                && ItemCategory.fromApiValue(entry.getItemCategory()) == ItemCategory.EQUIPMENT) {
                instanceIds.add(entry.getInstanceId().toString());
            }
        }
        return Set.copyOf(instanceIds);
    }

    /**
     * オーブ GUI の上段操作を処理し、下段のプレイヤーインベントリ操作は共通処理へ委譲します。
     *
     * @param event オーブ GUI 上のクリックイベント
     */
    public void handleGuiClick(@NotNull InventoryClickEvent event) {
        if (skillSigilOrbService != null
            && skillSigilOrbService.isSkillSigilInventory(event.getView().getTopInventory())) {
            skillSigilOrbService.handleGuiClick(event);
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }
        if (event.getClickedInventory() instanceof PlayerInventory) {
            OrbSession session = currentSession(player, event.getView().getTopInventory());
            if (session != null) {
                if (session.interactionLock.isLocked() || session.transitioning) {
                    event.setCancelled(true);
                    GuiSound.DENY.play(player);
                    return;
                }
                if (HotbarShortcutClickSupport.handleInventoryControlClick(event, player, inventoryService)) {
                    return;
                }
                if (session.screen == OrbGuiHolder.Screen.RUNE_ATTACH) {
                    if (event.getSlot() >= 0 && event.getSlot() <= 8
                        && HotbarShortcutClickSupport.handle(event, player, inventoryService)) {
                        return;
                    }
                    event.setCancelled(true);
                    handleRuneGuiClick(event, session);
                    return;
                }
            }
            if (HotbarShortcutClickSupport.handle(event, player, inventoryService)) {
                return;
            }
            event.setCancelled(true);
            GuiSound.DENY.play(player);
            return;
        }
        event.setCancelled(true);
        if (isInventoryOrbList(event.getView().getTopInventory())) {
            handleInventoryOrbListClick(event);
            return;
        }
        OrbSession session = currentSession(player, event.getView().getTopInventory());
        if (session == null || session.interactionLock.isLocked() || session.transitioning) {
            GuiSound.DENY.play(player);
            return;
        }
        handleUnlockedGuiClick(event, session);
    }

    /**
     * オーブ GUI へのドラッグを常に拒否し、更新中を含む複数スロット変更を防ぎます。
     *
     * @param event ドラッグイベント
     */
    public void handleGuiDrag(@NotNull InventoryDragEvent event) {
        if (skillSigilOrbService != null
            && skillSigilOrbService.isSkillSigilInventory(event.getView().getTopInventory())) {
            skillSigilOrbService.handleGuiDrag(event);
            return;
        }
        if (isOrbInventory(event.getView().getTopInventory())) {
            event.setCancelled(true);
        }
    }

    /**
     * 装備更新中のホットバー選択変更を拒否します。
     *
     * @param event ホットバー選択変更イベント
     * @return ロック中として拒否した場合 {@code true}
     */
    public boolean handleHeldChange(@NotNull PlayerItemHeldEvent event) {
        if (skillSigilOrbService != null && skillSigilOrbService.handleHeldChange(event)) {
            return true;
        }
        if (!isLocked(event.getPlayer())) {
            return false;
        }
        event.setCancelled(true);
        return true;
    }

    /**
     * GUI を閉じたプレイヤーを処理します。装備更新中は同じ GUI を次 tick に再表示して
     * クリックロックを更新完了まで維持します。
     *
     * @param player GUI を閉じたプレイヤー
     */
    public void handleClose(@NotNull Player player) {
        handleClose(player, null);
    }

    /**
     * 指定された GUI のクローズを、画面切替中の古いクローズイベントと区別して処理します。
     *
     * @param player GUI を閉じたプレイヤー
     * @param closedInventory 閉じられたトップインベントリ。旧 API 互換の呼び出しでは {@code null}
     */
    public void handleClose(@NotNull Player player, @Nullable Inventory closedInventory) {
        if (skillSigilOrbService != null && skillSigilOrbService.isSkillSigilInventory(closedInventory)) {
            skillSigilOrbService.handleClose(player, closedInventory);
            return;
        }
        if (closedInventory != null && isInventoryOrbList(closedInventory)) {
            OrbInventoryListSession currentList = currentInventoryOrbListSession(player, closedInventory);
            if (currentList != null) {
                inventoryOrbListSessions.remove(player.getUniqueId(), currentList);
            }
            return;
        }
        if (closedInventory != null && inventoryOrbListSessions.containsKey(player.getUniqueId())) {
            return;
        }
        if (inventoryOrbListSessions.remove(player.getUniqueId()) != null) {
            return;
        }
        OrbSession session = sessions.get(player.getUniqueId());
        if (session == null || session.player != player || session.transitioning) {
            return;
        }
        if (session.interactionLock.isLocked() && !session.detached && player.isOnline()) {
            scheduleLockedReopen(session);
            return;
        }
        session.uiClosed = true;
        session.interactionLock.close();
        if (session.operationFuture == null) {
            sessions.remove(player.getUniqueId(), session);
        }
    }

    /** 操作中の Escape close 後に同じ token・inventory を再表示します。 */
    private void scheduleLockedReopen(@NotNull OrbSession session) {
        if (session.reopenTask != null) {
            return;
        }
        session.reopening = true;
        session.reopenTask = plugin.getServer().getScheduler().runTask(plugin, () -> {
            session.reopenTask = null;
            if (session.detached
                || sessions.get(session.player.getUniqueId()) != session
                || !session.player.isOnline()) {
                session.reopening = false;
                return;
            }
            if (!session.interactionLock.isLocked()) {
                session.reopening = false;
                sessions.remove(session.player.getUniqueId(), session);
                return;
            }
            GuiResourcePackTitle.open(session.player, session.inventory);
            session.reopening = false;
            if (!isCurrentInventory(session.player, session)) {
                sessions.remove(session.player.getUniqueId(), session);
                session.interactionLock.close();
            }
        });
    }

    /**
     * ログアウト保存前に対象セッションを切り離し、通信中なら保存キュー上で結果を確定します。
     *
     * @param player ログアウトするプレイヤー
     */
    public void prepareForPlayerSave(@NotNull Player player) {
        if (skillSigilOrbService != null) skillSigilOrbService.prepareForPlayerSave(player);
        inventoryOrbListSessions.remove(player.getUniqueId());
        OrbSession session = sessions.get(player.getUniqueId());
        if (session == null || session.player != player || !sessions.remove(player.getUniqueId(), session)) {
            return;
        }
        detachForSave(session);
    }

    /**
     * プラグイン停止前に全オーブセッションを停止し、未確定通信を保存キューへ登録します。
     */
    public void prepareAllForShutdown() {
        if (skillSigilOrbService != null) skillSigilOrbService.prepareAllForShutdown();
        inventoryOrbListSessions.clear();
        for (OrbSession session : List.copyOf(sessions.values())) {
            if (sessions.remove(session.player.getUniqueId(), session)) {
                detachForSave(session);
            }
        }
    }

    /**
     * 適格装備を収集してオーブ対象一覧を開きます。
     *
     * @param session 操作セッション
     * @param orbModel 使用オーブのマスタ
     */
    private void openList(@NotNull OrbSession session, @NotNull ItemModel orbModel) {
        List<OrbCandidate> candidates = collectCandidates(session, orbModel);
        if (candidates.isEmpty()) {
            restoreInventoryOrbListOrRemoveSession(session);
            PlayerMessageService.getInstance().send(
                session.player,
                orbModel.getOrb().getEffect().getType() == ItemOrbEffectType.ENCHANT
                    ? PlayerMsgId.P_5294
                    : PlayerMsgId.P_5288
            );
            GuiSound.DENY.play(session.player);
            return;
        }
        Inventory inventory = Bukkit.createInventory(
            new OrbGuiHolder(session.player.getUniqueId(), session.token, OrbGuiHolder.Screen.LIST),
            OrbGuiHolder.sizeFor(OrbGuiHolder.Screen.LIST),
            Component.text("オーブ対象装備", NamedTextColor.DARK_PURPLE)
        );
        session.screen = OrbGuiHolder.Screen.LIST;
        session.inventory = inventory;
        renderList(session, orbModel, inventory, candidates);
        inventoryOpener.open(session.player, inventory, () -> GuiSound.OPEN.play(session.player), () ->
            sessions.remove(session.player.getUniqueId(), session));
    }

    private void restoreInventoryOrbListOrRemoveSession(@NotNull OrbSession session) {
        if (session.returnToInventoryOrbListOnFailure) {
            openInventoryOrbList(session.player, session.astPlayer, session);
            return;
        }
        sessions.remove(session.player.getUniqueId(), session);
    }

    /**
     * インベントリ情報アイコンから所持オーブの一覧 GUI を開きます。
     *
     * @param player 操作プレイヤー
     * @param astPlayer ログイン中のプレイヤー状態
     * @param previousOperation 切替元のオーブ操作セッション。通常インベントリ起点では {@code null}
     *                          であり、通常起点は {@link GuiSound#OPEN}、操作中の画面遷移は
     *                          {@link GuiSound#SELECT} を再生します。
     */
    private void openInventoryOrbList(
        @NotNull Player player,
        @NotNull AstPlayer astPlayer,
        @Nullable OrbSession previousOperation
    ) {
        OrbSession currentOperation = sessions.get(player.getUniqueId());
        if (previousOperation != null && currentOperation != previousOperation) {
            GuiSound.DENY.play(player);
            return;
        }
        if (currentOperation != null
            && (currentOperation.interactionLock.isLocked()
                || currentOperation.operationFuture != null
                || currentOperation.preloadFuture != null)) {
            GuiSound.DENY.play(player);
            return;
        }

        if (currentOperation != null) {
            removeSession(player.getUniqueId());
        }
        inventoryOrbListSessions.remove(player.getUniqueId());

        UUID token = UUID.randomUUID();
        Inventory inventory = Bukkit.createInventory(
            new OrbGuiHolder(player.getUniqueId(), token, OrbGuiHolder.Screen.INVENTORY_ORB_LIST),
            OrbGuiHolder.sizeFor(OrbGuiHolder.Screen.INVENTORY_ORB_LIST),
            Component.text("インベントリ内のオーブ", NamedTextColor.DARK_PURPLE)
        );
        OrbInventoryListSession listSession = new OrbInventoryListSession(
            astPlayer,
            astPlayer.getAccount().getUuid(),
            token,
            inventory
        );
        inventoryOrbListSessions.put(player.getUniqueId(), listSession);
        renderInventoryOrbList(listSession, collectInventoryOrbs(listSession.accountId));
        GuiSound openSound = previousOperation == null ? GuiSound.OPEN : GuiSound.SELECT;
        inventoryOpener.open(player, inventory, () -> openSound.play(player), () ->
            inventoryOrbListSessions.remove(player.getUniqueId(), listSession));
    }

    /**
     * 所持オーブ一覧 GUI のクリックをページ移動・表示切替・通常オーブの使用・ストレージからの取り出しへ振り分けます。
     *
     * @param event オーブ一覧 GUI のクリックイベント
     */
    private void handleInventoryOrbListClick(@NotNull InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        OrbInventoryListSession session = currentInventoryOrbListSession(
            player, event.getView().getTopInventory());
        boolean storageTransferClick = session != null && session.storageMode
            && session.displayedStorageEntryIds.containsKey(event.getRawSlot())
            && (event.getClick() == ClickType.RIGHT || event.getClick() == ClickType.SHIFT_LEFT
                || event.getClick() == ClickType.SHIFT_RIGHT);
        if (session == null
            || event.getRawSlot() < 0
            || event.getRawSlot() >= event.getView().getTopInventory().getSize()
            || event.getClick() != ClickType.LEFT && !storageTransferClick) {
            GuiSound.DENY.play(player);
            return;
        }

        if (session.storageMode && !inventoryService.hasOrbRemoteAccessToken(session.accountId)) {
            session.storageMode = false;
            session.page = 0;
            renderInventoryOrbList(session, collectInventoryOrbs(session.accountId));
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5993);
            GuiSound.DENY.play(player);
            return;
        }
        if (event.getRawSlot() == INVENTORY_ORB_STORAGE_TOGGLE_SLOT) {
            if (!session.storageMode && !inventoryService.hasOrbRemoteAccessToken(session.accountId)) {
                PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5993);
                GuiSound.DENY.play(player);
                return;
            }
            session.storageMode = !session.storageMode;
            session.page = 0;
            renderInventoryOrbList(session, collectInventoryOrbsForSession(session));
            GuiSound.SELECT.play(player);
            return;
        }

        List<OrbInventoryEntry> entries = collectInventoryOrbsForSession(session);
        int pageCount = inventoryOrbPageCount(entries.size());
        if (event.getRawSlot() == INVENTORY_ORB_PREVIOUS_PAGE_SLOT) {
            if (session.page > 0) {
                session.page--;
                renderInventoryOrbList(session, entries);
                GuiSound.PAGE.play(player);
            } else {
                GuiSound.DENY.play(player);
            }
            return;
        }
        if (event.getRawSlot() == INVENTORY_ORB_NEXT_PAGE_SLOT) {
            if (session.page + 1 < pageCount) {
                session.page++;
                renderInventoryOrbList(session, entries);
                GuiSound.PAGE.play(player);
            } else {
                GuiSound.DENY.play(player);
            }
            return;
        }
        if (event.getRawSlot() == INVENTORY_ORB_INFO_SLOT) {
            GuiSound.DENY.play(player);
            return;
        }

        if (session.storageMode) {
            withdrawDisplayedStorageOrb(player, session, event.getRawSlot(), event.getClick());
            return;
        }

        String itemId = session.displayedOrbItemIds.get(event.getRawSlot());
        if (itemId == null) {
            GuiSound.DENY.play(player);
            return;
        }
        InventoryEntryModel entry = findOwnedOrbEntry(session.accountId, itemId);
        ItemModel orbModel = resolveOrbModel(entry);
        if (entry == null || orbModel == null) {
            renderInventoryOrbList(session, collectInventoryOrbs(session.accountId));
            GuiSound.DENY.play(player);
            return;
        }

        if (orbModel.getOrb().getEffect().getType() != ItemOrbEffectType.ENHANCE_BOOST) {
            inventoryOrbListSessions.remove(player.getUniqueId(), session);
        }
        startOrbOperation(player, session.astPlayer, orbModel, true);
    }

    /**
     * 表示したストレージのオーブを正本entryで再確認し、通常インベントリへ取り出した実数だけ通知します。
     * トークン権限と現在のログイン世代は操作直前に再確認し、容量不足時には元のentryを残します。
     *
     * @param player 操作プレイヤー
     * @param session 現在の一覧セッション
     * @param rawSlot クリックした表示スロット
     * @param clickType 共通の取り出し数量規則に使用するクリック種別
     */
    private void withdrawDisplayedStorageOrb(
        @NotNull Player player,
        @NotNull OrbInventoryListSession session,
        int rawSlot,
        @NotNull ClickType clickType
    ) {
        if (!inventoryService.hasOrbRemoteAccessToken(session.accountId)) {
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5993);
            GuiSound.DENY.play(player);
            return;
        }
        UUID entryId = session.displayedStorageEntryIds.get(rawSlot);
        String itemId = session.displayedOrbItemIds.get(rawSlot);
        OrbInventoryEntry source = collectStorageOrbs(session.accountId).stream()
            .filter(entry -> entry.storageEntryId().equals(entryId)
                && entry.itemId().equalsIgnoreCase(itemId))
            .findFirst()
            .orElse(null);
        if (source == null) {
            renderInventoryOrbList(session, collectInventoryOrbsForSession(session));
            GuiSound.DENY.play(player);
            return;
        }
        int requested = ItemTransferSupport.resolveTransferAmount(
            clickType,
            (int) Math.clamp(source.quantity(), 0L, Integer.MAX_VALUE),
            source.model().getMaxStack()
        );
        if (requested <= 0) {
            GuiSound.DENY.play(player);
            return;
        }
        int moved = inventoryService.withdrawStorageEntry(session.astPlayer, entryId, requested);
        renderInventoryOrbList(session, collectInventoryOrbsForSession(session));
        player.updateInventory();
        if (moved <= 0) {
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5992);
            GuiSound.DENY.play(player);
            return;
        }
        inventoryService.saveNow(session.accountId);
        PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5995, moved);
        GuiSound.SELECT.play(player);
    }

    /**
     * 所持またはストレージ内のオーブ一覧の現在ページと、所持権限に応じた表示切替を描画します。
     *
     * @param session 一覧 GUI セッション
     * @param entries 集約済みオーブ一覧
     */
    private void renderInventoryOrbList(
        @NotNull OrbInventoryListSession session,
        @NotNull List<OrbInventoryEntry> entries
    ) {
        if (session.storageMode && !inventoryService.hasOrbRemoteAccessToken(session.accountId)) {
            session.storageMode = false;
            session.page = 0;
            entries = collectInventoryOrbs(session.accountId);
        }
        fillInventoryOrbList(session.inventory);
        int pageCount = inventoryOrbPageCount(entries.size());
        session.page = Math.max(0, Math.min(session.page, pageCount - 1));
        int fromIndex = session.page * INVENTORY_ORB_CONTENT_SLOT_COUNT;
        int toIndex = Math.min(entries.size(), fromIndex + INVENTORY_ORB_CONTENT_SLOT_COUNT);
        Map<Integer, String> displayed = new LinkedHashMap<>();
        Map<Integer, UUID> displayedStorageEntries = new LinkedHashMap<>();
        for (int index = fromIndex; index < toIndex; index++) {
            int logicalSlot = index - fromIndex;
            int slot = (logicalSlot / 7 + 1) * 9 + logicalSlot % 7 + 1;
            OrbInventoryEntry entry = entries.get(index);
            session.inventory.setItem(slot, createInventoryOrbItem(entry, session.storageMode));
            displayed.put(slot, entry.itemId());
            if (entry.storageEntryId() != null) {
                displayedStorageEntries.put(slot, entry.storageEntryId());
            }
        }
        session.displayedOrbItemIds = Map.copyOf(displayed);
        session.displayedStorageEntryIds = Map.copyOf(displayedStorageEntries);
        session.inventory.setItem(
            INVENTORY_ORB_PREVIOUS_PAGE_SLOT,
            pageButton(false, session.page > 0)
        );
        session.inventory.setItem(
            INVENTORY_ORB_INFO_SLOT,
            createInventoryOrbListInfo(session.page, pageCount,
                (int) entries.stream().map(entry -> entry.itemId().toLowerCase(Locale.ROOT)).distinct().count(),
                session.storageMode)
        );
        session.inventory.setItem(
            INVENTORY_ORB_NEXT_PAGE_SLOT,
            pageButton(true, session.page + 1 < pageCount)
        );
        if (session.storageMode || inventoryService.hasOrbRemoteAccessToken(session.accountId)) {
            Component instruction = orbGuiMessage(
                session.storageMode ? PlayerMsgId.P_5990 : PlayerMsgId.P_5989,
                NamedTextColor.GOLD
            );
            session.inventory.setItem(INVENTORY_ORB_STORAGE_TOGGLE_SLOT,
                io.github.maaasu.astralRecord.shared.gui.GuiResourcePackIcons.apply(GuiItems.create(
                    session.storageMode ? Material.CHEST : Material.ENDER_CHEST,
                    instruction,
                    List.of(instruction)
                ), session.storageMode ? "inventory" : "storage"));
        }
    }

    private int inventoryOrbPageCount(int entryCount) {
        return Math.max(1, (entryCount + INVENTORY_ORB_CONTENT_SLOT_COUNT - 1)
            / INVENTORY_ORB_CONTENT_SLOT_COUNT);
    }

    /** オーブの表示数量と、表示元に応じた使用または取り出し操作の説明を生成します。 */
    private @NotNull ItemStack createInventoryOrbItem(@NotNull OrbInventoryEntry entry, boolean storageMode) {
        int maxStack = Math.max(1, entry.model().getMaxStack());
        int displayAmount = (int) Math.min(
            maxStack,
            Math.max(1L, entry.quantity())
        );
        ItemStack item = itemStackFactory.create(entry.model(), displayAmount);
        appendLore(item, List.of(
            Component.empty(),
            Component.text("所持数: " + entry.quantity(), NamedTextColor.AQUA),
            storageMode ? orbGuiMessage(PlayerMsgId.P_5991, NamedTextColor.GOLD)
                : entry.model().getOrb().getEffect().getType() == ItemOrbEffectType.ENHANCE_BOOST
                    ? orbGuiMessage(PlayerMsgId.P_5997, NamedTextColor.GOLD)
                    : Component.text("クリックで使用", NamedTextColor.GOLD)
        ));
        if (storageMode) {
            appendLore(item, List.of(orbGuiMessage(PlayerMsgId.P_5996, NamedTextColor.GRAY)));
        }
        return item;
    }

    /** メッセージ正本のGUI文言を、共通の色コード変換と指定の既定色で取得します。 */
    private @NotNull Component orbGuiMessage(@NotNull PlayerMsgId messageId, @NotNull NamedTextColor color) {
        return ColorCodeUtil.toComponent(PlayerMsgResource.getMessage(messageId.getId()), "", color);
    }

    /** 現在の表示元・ページと、オーブの操作説明を一覧中央へ表示します。 */
    private @NotNull ItemStack createInventoryOrbListInfo(
        int page,
        int pageCount,
        int orbTypeCount,
        boolean storageMode
    ) {
        return GuiItems.create(
            Material.CHEST,
            storageMode ? orbGuiMessage(PlayerMsgId.P_5988, NamedTextColor.GOLD)
                : Component.text("インベントリ内のオーブ", NamedTextColor.GOLD),
            List.of(
                Component.text("種類数: " + orbTypeCount, NamedTextColor.GRAY),
                Component.text("ページ: " + (page + 1) + " / " + pageCount, NamedTextColor.GRAY),
                storageMode ? orbGuiMessage(PlayerMsgId.P_5991, NamedTextColor.YELLOW)
                    : Component.text("オーブをクリックして使用", NamedTextColor.YELLOW)
            )
        );
    }

    private void fillInventoryOrbList(@NotNull Inventory inventory) {
        ItemStack filler = GuiItems.create(
            Material.BLACK_STAINED_GLASS_PANE,
            Component.text(" "),
            List.of()
        );
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            inventory.setItem(slot, filler);
        }
        for (int logicalSlot = 0; logicalSlot < INVENTORY_ORB_CONTENT_SLOT_COUNT; logicalSlot++) {
            int slot = (logicalSlot / 7 + 1) * 9 + logicalSlot % 7 + 1;
            inventory.setItem(slot, new ItemStack(Material.AIR));
        }
    }

    /**
     * 現在ページの候補とナビゲーションを一覧へ再描画します。
     *
     * @param session 操作セッション
     * @param orbModel 使用オーブのマスタ
     * @param inventory 描画先GUI
     * @param candidates 正本から再収集した候補
     */
    private void renderList(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel,
        @NotNull Inventory inventory,
        @NotNull List<OrbCandidate> candidates
    ) {
        fillInventory(inventory);
        ItemOrbEffect effect = orbModel.getOrb().getEffect();
        session.boostSelectorVisible = false;
        session.displayedBoostLimit = effect.getType() == ItemOrbEffectType.ENHANCE
            ? renderEnhancementBoost(session, inventory) : 0;
        int pageCount = Math.max(1, (candidates.size() + CONTENT_SLOT_COUNT - 1) / CONTENT_SLOT_COUNT);
        session.page = Math.max(0, Math.min(session.page, pageCount - 1));
        int fromIndex = session.page * CONTENT_SLOT_COUNT;
        int toIndex = Math.min(candidates.size(), fromIndex + CONTENT_SLOT_COUNT);
        Map<Integer, OrbCandidate> displayed = new LinkedHashMap<>();
        for (int index = fromIndex; index < toIndex; index++) {
            int slot = index - fromIndex;
            OrbCandidate candidate = candidates.get(index);
            inventory.setItem(slot, createCandidateItem(candidate, effect, session.displayedBoostLimit));
            displayed.put(slot, candidate);
        }
        session.displayedTargets = Map.copyOf(displayed);
        inventory.setItem(PREVIOUS_PAGE_SLOT, pageButton(false, session.page > 0));
        inventory.setItem(NEXT_PAGE_SLOT, pageButton(true, session.page + 1 < pageCount));
        long availableOrbAmount = currentOrbQuantity(session, orbModel);
        session.selectedOrbAmount = normalizeSelectedOrbAmount(
            session,
            orbModel,
            availableOrbAmount
        );
        boolean batchable = supportsBatchUse(effect.getType());
        inventory.setItem(
            ORB_USE_COUNT_MINUS_SLOT,
            orbAmountButton(false, batchable && session.selectedOrbAmount > 1)
        );
        inventory.setItem(
            ORB_USE_COUNT_PLUS_SLOT,
            orbAmountButton(
                true,
                batchable && session.selectedOrbAmount < maxSelectableOrbAmount(availableOrbAmount)
            )
        );
        ItemStack info = itemStackFactory.create(orbModel, 1);
        List<Component> infoLore = new ArrayList<>(List.of(
            Component.empty(),
            Component.text("対象装備のみ表示しています。", NamedTextColor.GRAY),
            Component.text("ページ " + (session.page + 1) + " / " + pageCount, NamedTextColor.DARK_GRAY),
            Component.text("所持数: " + availableOrbAmount, NamedTextColor.AQUA),
            Component.text("使用数: " + session.selectedOrbAmount, NamedTextColor.YELLOW)
        ));
        infoLore.add(orbGuiMessage(PlayerMsgId.P_5987, NamedTextColor.GOLD));
        infoLore.add(batchable
            ? Component.text(
                "左右のボタンで使用数を1個ずつ変更。加算ボタンのShiftクリックで最大値（最大10個）に設定",
                NamedTextColor.GOLD
            )
            : Component.text("この操作は1回のみです", NamedTextColor.GRAY));
        long perUseGold = operationGold(orbModel, null);
        if (perUseGold > 0) {
            infoLore.add(Component.text("消費ゴールド: " + perUseGold + " / 1個", NamedTextColor.GOLD));
            infoLore.add(Component.text("選択数の消費ゴールド: " + perUseGold * session.selectedOrbAmount,
                NamedTextColor.GOLD));
            infoLore.add(Component.text("所持ゴールド: " + inventoryService.getGoldAmount(session.accountId),
                NamedTextColor.YELLOW));
        }
        appendLore(info, infoLore);
        inventory.setItem(INFO_SLOT, info);
    }

    /**
     * 強化補助のマスタを読み込み済みキャッシュから解決します。
     *
     * @return ブラックストーンオーブのマスタ。未登録または効果が不一致ならnull
     */
    private @Nullable ItemModel resolveEnhancementBoostModel() {
        ItemModel model = itemService.findLoadedById(BLACKSTONE_ORB_ITEM_ID);
        return model != null && ItemCategory.fromApiValue(model.getCategory()) == ItemCategory.ORB && model.getOrb() != null
            && model.getOrb().getEffect().getType() == ItemOrbEffectType.ENHANCE_BOOST ? model : null;
    }

    /**
     * BAGとHOTBARのうち、他の処理に予約されていない補助オーブの使用可能数を取得します。
     *
     * @param session 操作セッション
     * @return 現在の使用可能数
     */
    private long availableEnhancementBoost(@NotNull OrbSession session) {
        return inventoryService.getSpendableNormalItemAmount(session.accountId, BLACKSTONE_ORB_ITEM_ID);
    }

    /**
     * BAGとHOTBARに補助オーブを所持しているか確認します。予約済みの分も所持数に含めます。
     *
     * @param session 操作セッション
     * @param available 予約分を除いた使用可能数
     * @return インベントリ内に補助オーブがある場合true
     */
    private boolean ownsEnhancementBoost(@NotNull OrbSession session, long available) {
        return available > 0L || inventoryService.getNormalItemAmount(session.accountId, BLACKSTONE_ORB_ITEM_ID) > 0L;
    }

    /**
     * 所持中だけ補助オーブの設定枠を表示し、次の試行で使える上限を返します。
     * 設定数が0個のときは灰色の染料で未使用を示します。
     *
     * @param session 操作セッション
     * @param inventory 強化画面
     * @return 選択上限と使用可能数の小さい方。補助マスタ未登録または未所持なら0
     */
    private int renderEnhancementBoost(@NotNull OrbSession session, @NotNull Inventory inventory) {
        ItemModel boostModel = resolveEnhancementBoostModel();
        if (boostModel == null) {
            return 0;
        }

        long available = availableEnhancementBoost(session);
        if (!ownsEnhancementBoost(session, available)) {
            return 0;
        }
        int boostLimit = (int) Math.min(session.selectedBoostAmount, available);
        List<Component> lore = List.of(
            PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_6000.getId(), boostLimit, available),
            PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_6008.getId(),
                boostLimit * OrbLocalMutationCalculator.BOOST_PERCENTAGE_POINTS_PER_ORB),
            orbGuiMessage(PlayerMsgId.P_5999, NamedTextColor.YELLOW),
            orbGuiMessage(PlayerMsgId.P_6010, NamedTextColor.YELLOW),
            orbGuiMessage(PlayerMsgId.P_6001, NamedTextColor.GRAY),
            orbGuiMessage(PlayerMsgId.P_6009, NamedTextColor.GRAY)
        );
        ItemStack selector;
        if (boostLimit == 0) {
            Component inactiveName = PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_6004.getId(),
                ColorCodeUtil.toPlainText(boostModel.getName(), ""));
            selector = GuiItems.create(Material.GRAY_DYE, inactiveName, lore);
        } else {
            selector = itemStackFactory.createDisplay(boostModel, 1);
            selector.editMeta(meta -> meta.lore(lore));
        }
        inventory.setItem(BOOST_SELECTOR_SLOT, selector);
        session.boostSelectorVisible = true;
        return boostLimit;
    }

    /**
     * 設定枠のクリックで補助オーブの試行ごとの上限を変更します。
     * 未表示の枠や所持品がなくなった枠では、設定を変更せずに表示を更新します。
     *
     * @param event 取消済みの強化画面内クリック
     * @param session 操作セッション
     * @param orbModel 通常の強化オーブのマスタ
     */
    private void handleEnhancementBoostClick(
        @NotNull InventoryClickEvent event,
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel
    ) {
        long available = availableEnhancementBoost(session);
        if (!session.boostSelectorVisible || !ownsEnhancementBoost(session, available)
            || resolveEnhancementBoostModel() == null) {
            renderList(session, orbModel, session.inventory, collectCandidates(session, orbModel));
            GuiSound.DENY.play(session.player);
            return;
        }
        int maxAmount = (int) Math.min(MAX_ENHANCEMENT_BOOST_AMOUNT, available);
        int current = Math.min(session.selectedBoostAmount, maxAmount);
        int next = switch (event.getClick()) {
            case LEFT -> Math.min(current + 1, maxAmount);
            case RIGHT -> Math.max(0, current - 1);
            case SHIFT_LEFT -> maxAmount;
            case SHIFT_RIGHT -> 0;
            default -> current;
        };
        boolean changed = next != session.selectedBoostAmount;
        session.selectedBoostAmount = next;
        renderList(session, orbModel, session.inventory, collectCandidates(session, orbModel));
        (changed ? GuiSound.SELECT : GuiSound.DENY).play(session.player);
    }

    /** オーブ使用数変更ボタンを生成します。 */
    private @NotNull ItemStack orbAmountButton(boolean plus, boolean enabled) {
        Material material = plus ? Material.LIME_DYE : Material.RED_DYE;
        String label = plus ? "使用数を増やす" : "使用数を減らす";
        String instruction = enabled
            ? "1個ずつ変更"
            : "これ以上変更できません";
        List<Component> lore = new ArrayList<>(List.of(Component.text(instruction, NamedTextColor.GRAY)));
        if (plus && enabled) {
            lore.add(Component.text("Shiftクリックで最大値に設定", NamedTextColor.GOLD));
        }
        return GuiItems.create(
            material,
            Component.text(label, enabled ? NamedTextColor.GREEN : NamedTextColor.GRAY),
            lore
        );
    }

    /**
     * ロックされていないGUIのクリックをページ移動・補助選択・装備操作へ振り分けます。
     * Shift左クリックは使用数加算ボタンと補助枠、右クリックとShift右クリックは補助枠で受け付けます。
     *
     * @param event 取消済みクリックイベント
     * @param session 現在セッション
     */
    private void handleUnlockedGuiClick(@NotNull InventoryClickEvent event, @NotNull OrbSession session) {
        boolean shiftMaxClick = event.getClick() == ClickType.SHIFT_LEFT
            && event.getRawSlot() == ORB_USE_COUNT_PLUS_SLOT;
        boolean boostSelectorClick = session.screen == OrbGuiHolder.Screen.LIST
            && event.getRawSlot() == BOOST_SELECTOR_SLOT
            && (event.getClick() == ClickType.RIGHT || event.getClick() == ClickType.SHIFT_LEFT
                || event.getClick() == ClickType.SHIFT_RIGHT);
        if (event.getRawSlot() < 0
            || event.getRawSlot() >= event.getView().getTopInventory().getSize()
            || (event.getClick() != ClickType.LEFT && !shiftMaxClick && !boostSelectorClick)) {
            GuiSound.DENY.play(session.player);
            return;
        }
        if (session.screen == OrbGuiHolder.Screen.TRANSCENDENCE_CONFIRM) {
            handleConfirmationClick(event.getRawSlot(), session);
            return;
        }
        if (session.screen == OrbGuiHolder.Screen.TRANSCENDENCE_MATERIAL_LIST) {
            handleMaterialListClick(event.getRawSlot(), session);
            return;
        }
        if (session.screen == OrbGuiHolder.Screen.RUNE_ATTACH
            || session.screen == OrbGuiHolder.Screen.RUNE_DETACH
            || session.screen == OrbGuiHolder.Screen.RUNE_DETACH_SELECT) {
            handleRuneGuiClick(event, session);
            return;
        }

        if (event.getRawSlot() == INFO_SLOT) {
            openInventoryOrbList(session.player, session.astPlayer, session);
            return;
        }

        ItemModel orbModel = resolveCurrentOrb(session);
        if (orbModel == null) {
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5289);
            closeAndRemove(session);
            return;
        }
        if (orbModel.getOrb().getEffect().getType() == ItemOrbEffectType.ENHANCE
            && event.getRawSlot() == BOOST_SELECTOR_SLOT) {
            handleEnhancementBoostClick(event, session, orbModel);
            return;
        }
        if (event.getRawSlot() == ORB_USE_COUNT_MINUS_SLOT
            || event.getRawSlot() == ORB_USE_COUNT_PLUS_SLOT) {
            if (!supportsBatchUse(orbModel.getOrb().getEffect().getType())) {
                GuiSound.DENY.play(session.player);
                return;
            }
            long available = currentOrbQuantity(session, orbModel);
            if (available <= 0L) {
                PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5289);
                closeAndRemove(session);
                return;
            }
            int current = normalizeSelectedOrbAmount(session, orbModel, available);
            int next = event.getRawSlot() == ORB_USE_COUNT_PLUS_SLOT
                ? event.getClick() == ClickType.SHIFT_LEFT
                    ? maxSelectableOrbAmount(available)
                    : incrementOrbUseAmount(current, available)
                : Math.max(1, current - 1);
            if (next == current && session.selectedOrbAmount == current) {
                GuiSound.DENY.play(session.player);
                return;
            }
            session.selectedOrbAmount = next;
            renderList(session, orbModel, session.inventory, collectCandidates(session, orbModel));
            GuiSound.SELECT.play(session.player);
            return;
        }
        if (event.getRawSlot() == PREVIOUS_PAGE_SLOT && session.page > 0) {
            session.page--;
            renderList(session, orbModel, session.inventory, collectCandidates(session, orbModel));
            GuiSound.PAGE.play(session.player);
            return;
        }
        if (event.getRawSlot() == NEXT_PAGE_SLOT) {
            int pageCount = Math.max(1,
                (collectCandidates(session, orbModel).size() + CONTENT_SLOT_COUNT - 1) / CONTENT_SLOT_COUNT);
            if (session.page + 1 < pageCount) {
                session.page++;
                renderList(session, orbModel, session.inventory, collectCandidates(session, orbModel));
                GuiSound.PAGE.play(session.player);
            } else {
                GuiSound.DENY.play(session.player);
            }
            return;
        }
        OrbCandidate displayedTarget = session.displayedTargets.get(event.getRawSlot());
        if (displayedTarget == null) {
            GuiSound.DENY.play(session.player);
            return;
        }
        String targetId = displayedTarget.instance.getEquipmentInstanceId();
        OrbCandidate target = collectCandidates(session, orbModel).stream()
            .filter(candidate -> candidate.instance.getEquipmentInstanceId().equalsIgnoreCase(targetId))
            .findFirst()
            .orElse(null);
        if (target == null) {
            PlayerMessageService.getInstance().send(
                session.player,
                orbModel.getOrb().getEffect().getType() == ItemOrbEffectType.ENCHANT
                    ? PlayerMsgId.P_5294
                    : PlayerMsgId.P_5290
            );
            renderList(session, orbModel, session.inventory, collectCandidates(session, orbModel));
            GuiSound.DENY.play(session.player);
            return;
        }
        session.processingSlot = event.getRawSlot();
        prepareBatch(session, orbModel, target);
        if (orbModel.getOrb().getEffect().getType() == ItemOrbEffectType.TRANSCENDENCE) {
            openTranscendenceConfirmation(session, orbModel, target);
            return;
        }
        if (orbModel.getOrb().getEffect().getType() == ItemOrbEffectType.RUNE_ATTACH
            || orbModel.getOrb().getEffect().getType() == ItemOrbEffectType.RUNE_DETACH) {
            openRuneScreen(session, target, orbModel.getOrb().getEffect().getType());
            return;
        }
        executeCandidate(session, orbModel, target, displayedTarget);
    }

    /**
     * 選んだ補助の消費数や成功率が表示後に変わった場合は、支払う前に画面を更新します。
     * 確認済みの連続使用は、案内どおり各試行の残数と対象段階で補助を再計算します。
     *
     * @param session 操作セッション
     * @param orbModel 通常の強化オーブのマスタ
     * @param displayedTarget 選択時に画面へ表示されていた装備
     * @param currentRoll 支払いに使う強化計画
     * @return 支払いの条件が表示と一致する場合true
     */
    private boolean confirmEnhancementBoostPreview(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel,
        @NotNull OrbCandidate displayedTarget,
        @NotNull OrbLocalMutationCalculator.EnhancementRoll currentRoll
    ) {
        OrbEligibility.EnhancementPlan displayed = OrbEligibility.resolveEnhancement(
            orbModel.getOrb().getEffect(), displayedTarget.model, displayedTarget.instance);
        if (displayed != null
            && OrbLocalMutationCalculator.planEnhancement(displayed, session.displayedBoostLimit).equals(currentRoll)) {
            return true;
        }
        clearBatch(session);
        renderList(session, orbModel, session.inventory, collectCandidates(session, orbModel));
        PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_6007);
        GuiSound.DENY.play(session.player);
        return false;
    }

    /**
     * 現在の補助オーブのマスタとBAG・HOTBARの使用可能数から、1試行の使用上限を得ます。
     *
     * @param session 操作セッション
     * @return 選択上限と使用可能数の小さい方。未選択・マスタ未登録の場合は0
     */
    private int currentEnhancementBoostLimit(@NotNull OrbSession session) {
        return session.selectedBoostAmount == 0 || resolveEnhancementBoostModel() == null
            ? 0 : (int) Math.min(session.selectedBoostAmount, availableEnhancementBoost(session));
    }

    /** 複数回の連続適用に対応するオーブ効果か判定します。 */
    private boolean supportsBatchUse(@NotNull ItemOrbEffectType type) {
        return type == ItemOrbEffectType.ENHANCE
            || type == ItemOrbEffectType.REPAIR
            || type == ItemOrbEffectType.ENCHANT;
    }

    /** 一覧GUIで選択された使用数を、現在の所持数に合わせてセッションへ確定します。 */
    private void prepareBatch(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel,
        @NotNull OrbCandidate target
    ) {
        if (!supportsBatchUse(orbModel.getOrb().getEffect().getType())) {
            clearBatch(session);
            return;
        }
        int selected = normalizeSelectedOrbAmount(
            session,
            orbModel,
            currentOrbQuantity(session, orbModel)
        );
        session.batchRequestedAmount = selected;
        session.batchTargetId = target.instance.getEquipmentInstanceId();
        session.batchConsumedAmount = 0;
        session.batchConsumedGold = 0L;
        session.batchConsumedBoostAmount = 0;
        session.batchSuccessCount = 0;
        session.batchFailureCount = 0;
        session.batchLastSuccessfulInstance = null;
        session.batchActive = selected > 1;
    }

    /** 複数回適用の状態を初期化します。 */
    private void clearBatch(@NotNull OrbSession session) {
        cancelBatchContinuation(session);
        session.batchActive = false;
        session.batchTargetId = null;
        session.batchRequestedAmount = 1;
        session.batchConsumedAmount = 0;
        session.batchConsumedGold = 0L;
        session.batchConsumedBoostAmount = 0;
        session.batchSuccessCount = 0;
        session.batchFailureCount = 0;
        session.batchLastSuccessfulInstance = null;
    }

    /**
     * 正本entryが数量を持つオーブか検証してロード済みマスタを返します。
     *
     * @param entry 検証する所持品entry
     * @return 有効なオーブマスタ。条件外は {@code null}
     */
    private @Nullable ItemModel resolveOrbModel(@Nullable InventoryEntryModel entry) {
        if (entry == null
            || entry.isDeleted()
            || entry.getQuantity() <= 0L
            || entry.getItemId() == null
            || ItemCategory.fromApiValue(entry.getItemCategory()) != ItemCategory.ORB) {
            return null;
        }
        ItemModel model = itemService.findLoadedById(entry.getItemId());
        return model != null
            && ItemCategory.fromApiValue(model.getCategory()) == ItemCategory.ORB
            && model.getOrb() != null
            && model.getOrb().getEffect() != null
            ? model
            : null;
    }

    /** ルーン装着・脱着用の3行確認画面を開きます。 */
    private void openRuneScreen(@NotNull OrbSession session, @NotNull OrbCandidate target,
        @NotNull ItemOrbEffectType type) {
        session.selectedTargetId = target.instance.getEquipmentInstanceId();
        session.selectedRuneItemId = null;
        session.selectedRuneSlot = -1;
        session.screen = type == ItemOrbEffectType.RUNE_ATTACH
            ? OrbGuiHolder.Screen.RUNE_ATTACH : OrbGuiHolder.Screen.RUNE_DETACH;
        if (type == ItemOrbEffectType.RUNE_DETACH && target.instance.getRunes().size() == 1) {
            EquipmentRune rune = target.instance.getRunes().getFirst();
            session.selectedRuneItemId = rune.getItemId();
            session.selectedRuneSlot = rune.getSlotIndex();
        }
        session.inventory = Bukkit.createInventory(
            new OrbGuiHolder(session.player.getUniqueId(), session.token, session.screen),
            OrbGuiHolder.sizeFor(session.screen),
            Component.text(type == ItemOrbEffectType.RUNE_ATTACH ? "ルーン装着" : "ルーン脱着", NamedTextColor.DARK_PURPLE));
        renderRuneScreen(session, target);
        transitionInventory(session, session.inventory, session.screen);
    }

    /** 現在選択中の対象・ルーンから3行の完成プレビューを描画します。 */
    private void renderRuneScreen(@NotNull OrbSession session, @NotNull OrbCandidate target) {
        fillInventory(session.inventory);
        session.inventory.setItem(RUNE_TARGET_SLOT, itemStackFactory.create(target.model, target.instance, 1));
        ItemStack selector = new ItemStack(Material.CHEST);
        ItemMeta selectorMeta = selector.getItemMeta();
        selectorMeta.displayName(Component.text(session.screen == OrbGuiHolder.Screen.RUNE_ATTACH
            ? "インベントリ内のルーンを選択" : "脱着するルーンを選択", NamedTextColor.YELLOW));
        selectorMeta.lore(List.of(Component.text(session.screen == OrbGuiHolder.Screen.RUNE_ATTACH
            ? "下段の所持ルーンをクリック" : "クリックして装着済みルーンを選択", NamedTextColor.GRAY)));
        selector.setItemMeta(selectorMeta);
        if (session.selectedRuneItemId != null) {
            ItemModel rune = itemService.findLoadedById(session.selectedRuneItemId);
            if (rune != null) selector = itemStackFactory.create(rune, 1);
        }
        session.inventory.setItem(RUNE_SELECTION_SLOT, selector);
        session.inventory.setItem(CONFIRM_BACK_SLOT, GuiItems.backButton(
            new GuiNavigationDestination(Material.CHEST, "オーブ対象一覧")
        ));
        boolean ready = isRuneOperationReady(session, target);
        ItemStack result = ready ? itemStackFactory.create(target.model, previewRuneEquipment(session, target), 1)
            : GuiItems.create(Material.BARRIER, Component.text("ルーンを選択してください", NamedTextColor.RED), List.of());
        appendLore(result, List.of(Component.empty(), Component.text(ready ? "クリックして確定" : "操作できません", ready ? NamedTextColor.GREEN : NamedTextColor.RED)));
        session.inventory.setItem(RUNE_RESULT_SLOT, result);
        if (session.screen == OrbGuiHolder.Screen.RUNE_DETACH && ready) {
            ItemModel rune = itemService.findLoadedById(session.selectedRuneItemId);
            if (rune != null) {
                ItemStack returned = itemStackFactory.create(rune, 1);
                appendLore(returned, List.of(Component.text("取り外し後に返却されます", NamedTextColor.GREEN)));
                session.inventory.setItem(RUNE_RETURN_SLOT, returned);
            }
        }
    }

    private void handleRuneGuiClick(@NotNull InventoryClickEvent event, @NotNull OrbSession session) {
        if (event.getClick() != ClickType.LEFT) { GuiSound.DENY.play(session.player); return; }
        ItemModel orb = resolveCurrentOrb(session);
        if (orb == null || session.selectedTargetId == null) { closeAndRemove(session); return; }
        OrbCandidate target = collectCandidates(session, orb).stream().filter(c ->
            c.instance.getEquipmentInstanceId().equalsIgnoreCase(session.selectedTargetId)).findFirst().orElse(null);
        if (target == null) { closeAndRemove(session); return; }
        int topSize = event.getView().getTopInventory().getSize();
        if ((session.screen == OrbGuiHolder.Screen.RUNE_ATTACH
            || session.screen == OrbGuiHolder.Screen.RUNE_DETACH)
            && event.getRawSlot() == CONFIRM_BACK_SLOT) {
            returnToOrbTargetList(session, orb);
            return;
        }
        if (session.screen == OrbGuiHolder.Screen.RUNE_ATTACH
            && event.getRawSlot() == RUNE_SELECTION_SLOT
            && session.selectedRuneItemId != null) {
            session.selectedRuneItemId = null;
            renderRuneScreen(session, target);
            GuiSound.SELECT.play(session.player);
            return;
        }
        if (session.screen == OrbGuiHolder.Screen.RUNE_ATTACH && event.getRawSlot() >= topSize) {
            InventoryEntryModel entry = inventoryService.getOwnedEntryAtBukkitSlot(session.astPlayer, event.getSlot());
            ItemModel rune = entry == null || entry.getItemId() == null ? null : itemService.findLoadedById(entry.getItemId());
            if (rune == null || ItemCategory.fromApiValue(rune.getCategory()) != ItemCategory.RUNE) { GuiSound.DENY.play(session.player); return; }
            session.selectedRuneItemId = rune.getId(); renderRuneScreen(session, target); GuiSound.SELECT.play(session.player); return;
        }
        if (session.screen == OrbGuiHolder.Screen.RUNE_DETACH && event.getRawSlot() == RUNE_SELECTION_SLOT) {
            session.screen = OrbGuiHolder.Screen.RUNE_DETACH_SELECT;
            session.runePage = 0;
            openRuneDetachSelection(session, target); return;
        }
        if (session.screen == OrbGuiHolder.Screen.RUNE_DETACH_SELECT) {
            int rawSlot = event.getRawSlot();
            if (rawSlot == RUNE_DETACH_SELECT_BACK_SLOT) {
                session.screen = OrbGuiHolder.Screen.RUNE_DETACH;
                session.inventory = Bukkit.createInventory(
                    new OrbGuiHolder(session.player.getUniqueId(), session.token, session.screen),
                    OrbGuiHolder.sizeFor(session.screen),
                    Component.text("ルーン脱着", NamedTextColor.DARK_PURPLE));
                renderRuneScreen(session, target);
                transitionInventory(session, session.inventory, session.screen);
                GuiSound.SELECT.play(session.player);
                return;
            }
            if (rawSlot == 18) {
                if (session.runePage > 0) { session.runePage--; openRuneDetachSelection(session, target); }
                else { GuiSound.DENY.play(session.player); }
                return;
            }
            if (rawSlot == 26) {
                if ((session.runePage + 1) * 18 < target.instance.getRunes().size()) {
                    session.runePage++;
                    openRuneDetachSelection(session, target);
                } else {
                    GuiSound.DENY.play(session.player);
                }
                return;
            }
            if (rawSlot < 0 || rawSlot >= 18) { GuiSound.DENY.play(session.player); return; }
            int index = session.runePage * 18 + rawSlot;
            if (index >= target.instance.getRunes().size()) { GuiSound.DENY.play(session.player); return; }
            EquipmentRune rune = target.instance.getRunes().get(index);
            session.selectedRuneItemId = rune.getItemId(); session.selectedRuneSlot = rune.getSlotIndex();
            session.screen = OrbGuiHolder.Screen.RUNE_DETACH; session.inventory = Bukkit.createInventory(
                new OrbGuiHolder(session.player.getUniqueId(), session.token, session.screen),
                OrbGuiHolder.sizeFor(session.screen), Component.text("ルーン脱着", NamedTextColor.DARK_PURPLE));
            renderRuneScreen(session, target); transitionInventory(session, session.inventory, session.screen); GuiSound.SELECT.play(session.player); return;
        }
        if (event.getRawSlot() != RUNE_RESULT_SLOT || session.selectedRuneItemId == null) { GuiSound.DENY.play(session.player); return; }
        session.processingSlot = RUNE_RESULT_SLOT;
        executeCandidate(session, orb, target, null);
    }

    /** 選択済みルーンが対象装備へ装着・脱着できるかをGUI表示用に再検証します。 */
    private boolean isRuneOperationReady(@NotNull OrbSession session, @NotNull OrbCandidate target) {
        if (session.selectedRuneItemId == null) return false;
        if (session.screen == OrbGuiHolder.Screen.RUNE_DETACH) {
            return target.instance.getRunes().stream().anyMatch(rune -> rune.getSlotIndex() == session.selectedRuneSlot
                && rune.getItemId().equalsIgnoreCase(session.selectedRuneItemId));
        }
        ItemModel rune = itemService.findLoadedById(session.selectedRuneItemId);
        if (rune == null || rune.getRune() == null || target.model.getEquipment() == null
            || target.model.getEquipment().getRune() == null
            || target.instance.getRuneMaxSlots() <= target.instance.getRunes().size()
            || target.instance.getEnhanceLevel() < rune.getRune().getRequiredEnhanceLevel()) return false;
        return RuneTargetMatcher.matches(rune.getRune(), target.model.getEquipment());
    }

    /** 右側の完成形表示だけに使う、選択内容を反映した一時装備個体を作成します。 */
    private @NotNull EquipmentInstance previewRuneEquipment(@NotNull OrbSession session, @NotNull OrbCandidate target) {
        List<EquipmentRune> runes = new ArrayList<>(target.instance.getRunes());
        if (session.screen == OrbGuiHolder.Screen.RUNE_ATTACH) {
            int slot = 0;
            while (true) {
                int candidate = slot;
                if (runes.stream().noneMatch(rune -> rune.getSlotIndex() == candidate)) {
                    break;
                }
                slot++;
            }
            runes.add(new EquipmentRune("preview", target.instance.getEquipmentInstanceId(), slot, session.selectedRuneItemId));
        } else {
            runes.removeIf(rune -> rune.getSlotIndex() == session.selectedRuneSlot);
        }
        return new EquipmentInstance(
            target.instance.getEquipmentInstanceId(), target.instance.getAccountId(), target.instance.getItemId(),
            target.instance.getEnhanceLevel(), target.instance.getRuneMaxSlots(), target.instance.getTranscendenceRank(),
            target.instance.getDurabilityMax(), target.instance.getDurabilityValue(), target.instance.getCreatedAt(),
            target.instance.getUpdatedAt(), target.instance.getStatRolls(), target.instance.getEnchants(), runes,
            target.instance.isProtected()
        );
    }

    /** 装備済みルーンを3行・18件単位で選択するページを描画します。 */
    private void openRuneDetachSelection(@NotNull OrbSession session, @NotNull OrbCandidate target) {
        session.inventory = Bukkit.createInventory(new OrbGuiHolder(session.player.getUniqueId(), session.token,
            OrbGuiHolder.Screen.RUNE_DETACH_SELECT), OrbGuiHolder.sizeFor(OrbGuiHolder.Screen.RUNE_DETACH_SELECT),
            Component.text("脱着ルーン選択", NamedTextColor.DARK_PURPLE));
        fillInventory(session.inventory);
        int from = session.runePage * 18;
        for (int index = from; index < Math.min(from + 18, target.instance.getRunes().size()); index++) {
            ItemModel rune = itemService.findLoadedById(target.instance.getRunes().get(index).getItemId());
            if (rune != null) session.inventory.setItem(index - from, itemStackFactory.create(rune, 1));
        }
        session.inventory.setItem(18, pageButton(false, session.runePage > 0));
        session.inventory.setItem(RUNE_DETACH_SELECT_BACK_SLOT, GuiItems.backButton(
            new GuiNavigationDestination(Material.AMETHYST_SHARD, "ルーン脱着")
        ));
        session.inventory.setItem(26, pageButton(true, from + 18 < target.instance.getRunes().size()));
        transitionInventory(session, session.inventory, OrbGuiHolder.Screen.RUNE_DETACH_SELECT);
    }

    private @Nullable OrbInventoryListSession currentInventoryOrbListSession(
        @NotNull Player player,
        @NotNull Inventory inventory
    ) {
        if (!(inventory.getHolder() instanceof OrbGuiHolder holder)
            || holder.screen() != OrbGuiHolder.Screen.INVENTORY_ORB_LIST
            || !holder.ownerId().equals(player.getUniqueId())) {
            return null;
        }
        OrbInventoryListSession session = inventoryOrbListSessions.get(player.getUniqueId());
        return session != null
            && session.token.equals(holder.sessionToken())
            && session.inventory == inventory
            && AstPlayerCache.get(player) == session.astPlayer
            && AccountModeGuard.isGameplayPlayer(session.astPlayer)
            && inventoryStateRegistry.get(session.accountId) != null
            ? session
            : null;
    }

    /** 起点オーブ item ID の現在の通常インベントリ合計数を返します。 */
    private long currentOrbQuantity(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel
    ) {
        if (orbModel.getOrb() == null || orbModel.getOrb().getEffect() == null) {
            return 0L;
        }
        return Math.max(0L, inventoryService.getNormalItemAmount(
            session.accountId,
            orbModel.getId()
        ));
    }

    /** GUIで選択できる使用数を1個以上、現在の所持数以下かつ最大10個へ丸めます。 */
    private int normalizeSelectedOrbAmount(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel,
        long availableOrbAmount
    ) {
        if (!supportsBatchUse(orbModel.getOrb().getEffect().getType())) {
            return 1;
        }
        int max = maxSelectableOrbAmount(availableOrbAmount);
        return Math.max(1, Math.min(session.selectedOrbAmount, max));
    }

    /** 使用数を所持数と最大10個の上限を越えない範囲で1個増やします。 */
    private int incrementOrbUseAmount(int current, long availableOrbAmount) {
        if (current >= maxSelectableOrbAmount(availableOrbAmount)) {
            return current;
        }
        return current + 1;
    }

    /** バッチ使用で選択できる最大個数を、所持数と最大10個の小さい方へ丸めます。 */
    private int maxSelectableOrbAmount(long availableOrbAmount) {
        return (int) Math.min(MAX_BATCH_USE_AMOUNT, Math.max(1L, availableOrbAmount));
    }

    /**
     * item ID を正本stateの通常アイテム消費順で解決し、現在の消費対象entryを更新します。
     *
     * @param session 操作セッション
     * @return 現在消費できるオーブマスタ。全消費済みなら {@code null}
     */
    private @Nullable ItemModel resolveCurrentOrb(@NotNull OrbSession session) {
        if (inventoryStateRegistry.get(session.accountId) == null
            || AstPlayerCache.get(session.player) != session.astPlayer) {
            return null;
        }
        InventoryEntryModel consumable = inventoryService.findOwnedNormalItemEntryForConsumption(
            session.accountId,
            session.orbItemId
        );
        ItemModel consumableModel = resolveOrbModel(consumable);
        if (consumableModel != null && consumableModel.getId().equalsIgnoreCase(session.orbItemId)) {
            session.orbEntryId = consumable.getInventoryEntryId();
            return consumableModel;
        }
        return null;
    }

    /**
     * BAG、HOTBAR順かつ各スロット順で有効entryを取得します。
     *
     * @param accountId 対象アカウントID
     * @return 安定順の所持品entry
     */
    private @NotNull List<InventoryEntryModel> ownedEntries(@NotNull UUID accountId) {
        List<InventoryEntryModel> entries = new ArrayList<>();
        inventoryService.getInventories(accountId).stream()
            .filter(inventory -> inventory.isEnabled() && !inventory.isDeleted())
            .filter(inventory -> inventory.getInventoryType() == InventoryType.BAG
                || inventory.getInventoryType() == InventoryType.HOTBAR)
            .sorted(Comparator.comparingInt(inventory ->
                inventory.getInventoryType() == InventoryType.BAG ? 0 : 1))
            .forEach(inventory -> inventoryService.getEntries(inventory.getInventoryId()).stream()
                .filter(entry -> !entry.isDeleted())
                .sorted(Comparator
                    .comparing((InventoryEntryModel entry) -> entry.getSlotIndex() == null
                        ? Integer.MAX_VALUE
                        : entry.getSlotIndex())
                    .thenComparing(InventoryEntryModel::getCreatedAt))
                .forEach(entries::add));
        return List.copyOf(entries);
    }

    /**
     * BAG と HOTBAR の有効なオーブ entry を item ID 単位へ集約します。
     *
     * @param accountId 対象アカウント ID
     * @return 表示順を維持したオーブ種類一覧
     */
    private @NotNull List<OrbInventoryEntry> collectInventoryOrbs(@NotNull UUID accountId) {
        Map<String, OrbInventoryEntry> byItemId = new LinkedHashMap<>();
        for (InventoryEntryModel entry : ownedEntries(accountId)) {
            ItemModel model = resolveOrbModel(entry);
            if (model == null) {
                continue;
            }
            String key = model.getId().toLowerCase(Locale.ROOT);
            OrbInventoryEntry current = byItemId.get(key);
            if (current == null) {
                byItemId.put(key, new OrbInventoryEntry(model.getId(), model, entry.getQuantity(), null));
            } else {
                byItemId.put(key, new OrbInventoryEntry(
                    current.itemId(),
                    current.model(),
                    saturatingAdd(current.quantity(), entry.getQuantity()),
                    null
                ));
            }
        }
        return List.copyOf(byItemId.values());
    }

    /** 現在の表示モードに対応するオーブ一覧を、ストレージ権限付きで正本から取得します。 */
    private @NotNull List<OrbInventoryEntry> collectInventoryOrbsForSession(@NotNull OrbInventoryListSession session) {
        return session.storageMode ? collectStorageOrbs(session.accountId) : collectInventoryOrbs(session.accountId);
    }

    /**
     * トークン所持時に限り、GAMEストレージに現在ある通常オーブをentry単位で収集します。
     *
     * @param accountId 所有アカウントID
     * @return 取り出し元entry IDを保持したオーブ一覧。権限がない場合は空
     */
    private @NotNull List<OrbInventoryEntry> collectStorageOrbs(@NotNull UUID accountId) {
        if (!inventoryService.hasOrbRemoteAccessToken(accountId)) {
            return List.of();
        }
        List<OrbInventoryEntry> entries = new ArrayList<>();
        inventoryService.getInventories(accountId).stream()
            .filter(inventory -> inventory.isEnabled() && !inventory.isDeleted()
                && inventory.getInventoryType() == InventoryType.STORAGE
                && InventoryProfile.GAME.getCode().equalsIgnoreCase(inventory.getInventoryProfile()))
            .forEach(inventory -> inventoryService.getEntries(inventory.getInventoryId()).stream()
                .filter(entry -> entry.getInstanceId() == null
                    && (entry.getInstanceType() == null || entry.getInstanceType().isBlank()))
                .sorted(Comparator.comparing(InventoryEntryModel::getCreatedAt)
                    .thenComparing(InventoryEntryModel::getInventoryEntryId))
                .forEach(entry -> {
                    ItemModel model = resolveOrbModel(entry);
                    if (model != null) {
                        entries.add(new OrbInventoryEntry(model.getId(), model, entry.getQuantity(),
                            entry.getInventoryEntryId()));
                    }
                }));
        return List.copyOf(entries);
    }

    private @Nullable InventoryEntryModel findOwnedOrbEntry(
        @NotNull UUID accountId,
        @NotNull String itemId
    ) {
        InventoryEntryModel entry = inventoryService.findOwnedNormalItemEntryForConsumption(accountId, itemId);
        return resolveOrbModel(entry) == null ? null : entry;
    }

    private long saturatingAdd(long left, long right) {
        if (right <= 0L) {
            return left;
        }
        if (Long.MAX_VALUE - left < right) {
            return Long.MAX_VALUE;
        }
        return left + right;
    }

    /**
     * 装備中を先頭にし、instance IDを重複排除して適格装備だけを収集します。
     *
     * @param session 操作セッション
     * @param orbModel 使用オーブのマスタ
     * @return 表示・再検証に共用する候補
     */
    private @NotNull List<OrbCandidate> collectCandidates(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel
    ) {
        ItemOrbEffect effect = orbModel.getOrb().getEffect();
        EnchantMaster enchantMaster = effect.getType() == ItemOrbEffectType.ENCHANT
            && effect.getEnchantMasterId() != null
            ? itemService.findEnchantMasterById(effect.getEnchantMasterId())
            : null;
        Map<String, OrbCandidate> candidates = new LinkedHashMap<>();

        for (ItemReference reference : inventoryService.getEquippedItemReferences(session.astPlayer)) {
            if (reference.hasEquipmentInstanceId()) {
                addCandidate(candidates, session, effect, enchantMaster, reference.equipmentInstanceId(), true);
            }
        }
        for (InventoryEntryModel entry : ownedEntries(session.accountId)) {
            if (entry.getInstanceId() == null
                || ItemCategory.fromApiValue(entry.getItemCategory()) != ItemCategory.EQUIPMENT) {
                continue;
            }
            addCandidate(candidates, session, effect, enchantMaster, entry.getInstanceId().toString(), false);
        }
        return List.copyOf(candidates.values());
    }

    /**
     * 所有・マスタ・効果条件を満たす装備個体を候補へ追加します。
     *
     * @param candidates instance ID正規化キーの候補map
     * @param session 操作セッション
     * @param effect オーブ効果
     * @param enchantMaster エンチャント時の共通マスタ
     * @param equipmentInstanceId 検証対象instance ID
     * @param equipped 装備中として見つかった場合 {@code true}
     */
    private void addCandidate(
        @NotNull Map<String, OrbCandidate> candidates,
        @NotNull OrbSession session,
        @NotNull ItemOrbEffect effect,
        @Nullable EnchantMaster enchantMaster,
        @NotNull String equipmentInstanceId,
        boolean equipped
    ) {
        String normalizedId = equipmentInstanceId.trim().toLowerCase(Locale.ROOT);
        OrbCandidate existing = candidates.get(normalizedId);
        if (existing != null) {
            if (equipped && !existing.equipped) {
                candidates.put(normalizedId, new OrbCandidate(existing.model, existing.instance, true));
            }
            return;
        }
        EquipmentInstance instance = itemService.findLoadedEquipmentInstanceById(equipmentInstanceId);
        if (instance == null || !instance.getAccountId().equalsIgnoreCase(session.accountId.toString())) {
            return;
        }
        ItemModel model = itemService.findLoadedById(instance.getItemId());
        if (model == null
            || ItemCategory.fromApiValue(model.getCategory()) != ItemCategory.EQUIPMENT
            || model.getEquipment() == null
            || !isEligible(effect, model, instance, enchantMaster)) {
            return;
        }
        candidates.put(normalizedId, new OrbCandidate(model, instance, equipped));
    }

    /**
     * 効果種別ごとの候補条件を純粋判定へ委譲します。
     *
     * @param effect オーブ効果
     * @param model 装備マスタ
     * @param instance 装備個体
     * @param enchantMaster エンチャント共通マスタ
     * @return 一覧へ表示できる場合 {@code true}
     */
    private boolean isEligible(
        @NotNull ItemOrbEffect effect,
        @NotNull ItemModel model,
        @NotNull EquipmentInstance instance,
        @Nullable EnchantMaster enchantMaster
    ) {
        return switch (effect.getType()) {
            case ENHANCE -> OrbEligibility.resolveEnhancement(effect, model, instance) != null;
            case REPAIR -> OrbEligibility.canRepair(effect, model, instance);
            case TRANSCENDENCE -> OrbEligibility.resolveTranscendence(effect, model, instance) != null;
            case ENCHANT -> OrbEligibility.canEnchant(effect, model, instance, enchantMaster);
            case RUNE_ATTACH -> instance.getRuneMaxSlots() > instance.getRunes().size();
            case RUNE_DETACH -> !instance.getRunes().isEmpty();
            case ENHANCE_BOOST, SIGIL_ATTACH, SIGIL_DETACH, PET_REVIVE, NEXUS_FUSION -> false;
        };
    }

    /**
     * 装備表示へ各操作の実行結果説明を追記します。
     *
     * @param candidate 表示候補
     * @param effect オーブ効果
     * @param boostLimit 次の強化試行で使える補助オーブの上限
     * @return GUI表示用ItemStack
     */
    private @NotNull ItemStack createCandidateItem(
        @NotNull OrbCandidate candidate,
        @NotNull ItemOrbEffect effect,
        int boostLimit
    ) {
        ItemStack item = itemStackFactory.create(candidate.model, candidate.instance, 1);
        List<Component> lore = new ArrayList<>();
        lore.add(Component.empty());
        if (candidate.equipped) {
            lore.add(Component.text("装備中", NamedTextColor.GREEN));
        }
        switch (effect.getType()) {
            case ENHANCE -> {
                OrbEligibility.EnhancementPlan plan = Objects.requireNonNull(
                    OrbEligibility.resolveEnhancement(effect, candidate.model, candidate.instance));
                lore.add(Component.text("次の強化値: +" + plan.targetLevel(), NamedTextColor.YELLOW));
                OrbLocalMutationCalculator.EnhancementRoll roll =
                    OrbLocalMutationCalculator.planEnhancement(plan, boostLimit);
                lore.add(PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_6005.getId(),
                    formatPercent(plan.levelDefinition().getSuccessRate()),
                    formatPercent(roll.successRate()), roll.boostAmount()));
                lore.add(Component.text(
                    "失敗時: " + failureDescription(plan.levelDefinition().getFailAction(),
                        plan.levelDefinition().getFailTargetLevel()),
                    NamedTextColor.RED
                ));
            }
            case REPAIR -> {
                int recovered = effect.getRepairFull()
                    ? candidate.instance.getDurabilityMax() - candidate.instance.getDurabilityValue()
                    : Math.min(
                        Objects.requireNonNullElse(effect.getRepairAmount(), 0),
                        candidate.instance.getDurabilityMax() - candidate.instance.getDurabilityValue()
                    );
                lore.add(Component.text(
                    effect.getRepairFull() ? "耐久値を全回復" : "耐久値を " + recovered + " 回復",
                    NamedTextColor.GREEN
                ));
            }
            case TRANSCENDENCE -> {
                OrbEligibility.TranscendencePlan plan = Objects.requireNonNull(
                    OrbEligibility.resolveTranscendence(effect, candidate.model, candidate.instance));
                lore.add(Component.text(
                    transitionListDescription(plan.definition()),
                    NamedTextColor.LIGHT_PURPLE
                ));
                lore.add(Component.text("クリックして必要素材を確認", NamedTextColor.YELLOW));
            }
            case RUNE_ATTACH -> lore.add(Component.text("クリックしてルーンを装着", NamedTextColor.GREEN));
            case RUNE_DETACH -> lore.add(Component.text("クリックしてルーンを取り外し", NamedTextColor.AQUA));
            case ENHANCE_BOOST, SIGIL_ATTACH, SIGIL_DETACH, PET_REVIVE, NEXUS_FUSION -> {
                // 装備選択画面を開かない操作は候補に表示されない。
            }
            case ENCHANT -> {
                int maxSlots = OrbEligibility.effectiveEnchantMaxSlots(
                    candidate.model.getEquipment(), candidate.instance.getTranscendenceRank());
                lore.add(Component.text(
                    "エンチャント枠: " + candidate.instance.getEnchants().size() + " / " + maxSlots,
                    NamedTextColor.AQUA
                ));
                lore.add(Component.text(enchantOperationDescription(effect), NamedTextColor.YELLOW));
            }
        }
        lore.add(Component.text("クリックして実行", NamedTextColor.GOLD));
        appendLore(item, lore);
        return item;
    }

    /**
     * ページ移動ボタンを作成します。
     *
     * @param next 次ページボタンなら {@code true}
     * @param enabled 移動可能なら {@code true}
     * @return 表示用ボタン
     */
    private @NotNull ItemStack pageButton(boolean next, boolean enabled) {
        String name = next ? "次のページ" : "前のページ";
        NamedTextColor color = enabled ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY;
        return next
            ? GuiItems.nextPageButton(Component.text(name, color), List.of(), enabled)
            : GuiItems.previousPageButton(Component.text(name, color), List.of(), enabled);
    }

    /**
     * GUI全枠を操作不能な背景itemで初期化します。
     *
     * @param inventory 描画先GUI
     */
    private void fillInventory(@NotNull Inventory inventory) {
        ItemStack filler = GuiItems.create(
            Material.GRAY_STAINED_GLASS_PANE,
            Component.text(" "),
            List.of()
        );
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            inventory.setItem(slot, filler);
        }
    }

    /**
     * 既存loreを保持して説明行を末尾へ追加します。
     *
     * @param item 更新対象item
     * @param additions 追加する説明行
     */
    private void appendLore(@NotNull ItemStack item, @NotNull List<Component> additions) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        List<Component> lore = meta.lore() == null
            ? new ArrayList<>()
            : new ArrayList<>(meta.lore());
        lore.addAll(additions);
        meta.lore(lore);
        item.setItemMeta(meta);
    }

    /**
     * 強化失敗時のマスタ動作をプレイヤー向け文言へ変換します。
     *
     * @param action 失敗時動作
     * @param targetLevel SET_LEVEL時の指定値
     * @return 説明文
     */
    private @NotNull String failureDescription(
        @NotNull ItemEquipmentEnhanceFailAction action,
        @Nullable Integer targetLevel
    ) {
        return switch (action) {
            case NONE -> "強化値は変化しない";
            case SET_LEVEL -> "強化値が +" + Math.max(0, Objects.requireNonNullElse(targetLevel, 0)) + " になる";
            case DECREASE_ONE -> "現在の強化値から1下がる";
        };
    }

    /**
     * エンチャント枠操作と固定保護をプレイヤー向け文言へ変換します。
     *
     * @param effect オーブ効果
     * @return 説明文
     */
    private @NotNull String enchantOperationDescription(@NotNull ItemOrbEffect effect) {
        if (effect.getEnchantOperation() == null) {
            return "エンチャント情報を取得できません";
        }
        return switch (effect.getEnchantOperation()) {
            case OVERWRITE_RANDOM -> PlayerMsgResource.getMessage(PlayerMsgId.P_5934.getId());
            case FILL_ONE_EMPTY -> "空いている1枠へ付与";
            case FILL_ALL_EMPTY -> "空いている全枠へ1個で付与";
            case REROLL_VALUE_RANDOM -> PlayerMsgResource.getMessage(PlayerMsgId.P_5314.getId());
            case REMOVE_RANDOM -> PlayerMsgResource.getMessage(PlayerMsgId.P_5315.getId());
            case LOCK_FIRST -> PlayerMsgResource.getMessage(PlayerMsgId.P_5316.getId());
        };
    }

    /**
     * 状態変化名を空値フォールバック付きで返します。
     *
     * @param definition 状態変化定義
     * @return プレイヤー表示名
     */
    private @NotNull String transitionName(@NotNull ItemEquipmentTranscendence definition) {
        return definition.getName() == null || definition.getName().isBlank()
            ? "次の状態"
            : definition.getName();
    }

    /**
     * 一覧用に数値ランクを含まない状態変化説明を返します。
     *
     * @param definition 状態変化定義
     * @return 「状態変化名へ変化」形式の説明
     */
    static @NotNull String transitionListDescription(@NotNull ItemEquipmentTranscendence definition) {
        String name = definition.getName() == null || definition.getName().isBlank()
            ? "次の状態"
            : definition.getName();
        return name + "へ変化";
    }

    /**
     * 強化成功率の端数を保持し、確定成功かどうかを見分けられる百分率へ変換します。
     *
     * @param rate 強化成功率
     * @return パーセント記号を含まない表示値
     */
    static @NotNull String formatPercent(double rate) {
        return OrbLocalMutationCalculator.decimalEnhancementRate(Math.clamp(rate, 0.0D, 1.0D))
            .movePointRight(2).stripTrailingZeros().toPlainString();
    }

    /**
     * 選択装備を保持して状態変化専用の確認画面へ遷移します。
     *
     * @param session 操作セッション
     * @param orbModel 使用オーブのマスタ
     * @param target 再検証済み対象装備
     */
    private void openTranscendenceConfirmation(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel,
        @NotNull OrbCandidate target
    ) {
        session.selectedTargetId = target.instance.getEquipmentInstanceId();
        Inventory confirmation = Bukkit.createInventory(
            new OrbGuiHolder(
                session.player.getUniqueId(),
                session.token,
                OrbGuiHolder.Screen.TRANSCENDENCE_CONFIRM
            ),
            OrbGuiHolder.sizeFor(OrbGuiHolder.Screen.TRANSCENDENCE_CONFIRM),
            Component.text("状態変化の確認", NamedTextColor.DARK_PURPLE)
        );
        renderTranscendenceConfirmation(session, orbModel, target, confirmation);
        transitionInventory(session, confirmation, OrbGuiHolder.Screen.TRANSCENDENCE_CONFIRM);
    }

    /**
     * 即時次ランク名と素材・ゴールドの所持状況を確認画面へ描画します。
     *
     * @param session 操作セッション
     * @param orbModel 使用オーブのマスタ
     * @param target 再検証済み対象装備
     * @param inventory 描画先GUI
     */
    private void renderTranscendenceConfirmation(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel,
        @NotNull OrbCandidate target,
        @NotNull Inventory inventory
    ) {
        fillInventory(inventory);
        ItemOrbEffect effect = orbModel.getOrb().getEffect();
        OrbEligibility.TranscendencePlan plan = OrbEligibility.resolveTranscendence(
            effect, target.model, target.instance);
        ItemStack targetItem = itemStackFactory.create(target.model, target.instance, 1);
        appendLore(targetItem, List.of(
            Component.empty(),
            Component.text(
                plan == null
                    ? "状態変化先を確認できません"
                    : "状態変化先: " + transitionName(plan.definition()),
                plan == null ? NamedTextColor.RED : NamedTextColor.LIGHT_PURPLE
            )
        ));
        inventory.setItem(CONFIRM_TARGET_SLOT, targetItem);
        inventory.setItem(CONFIRM_BACK_SLOT, GuiItems.backButton(
            new GuiNavigationDestination(Material.CHEST, "オーブ対象一覧")
        ));
        if (plan == null) {
            inventory.setItem(CONFIRM_EXECUTE_SLOT, GuiItems.create(
                Material.BARRIER,
                Component.text("状態変化できません", NamedTextColor.RED),
                List.of(Component.text("対象条件が変化しました。", NamedTextColor.GRAY))
            ));
            return;
        }

        List<InventoryService.InventoryItemRequirement> requirements = materialRequirements(
            plan.definition(), orbModel.getId());
        inventory.setItem(CONFIRM_MATERIAL_LIST_SLOT, GuiItems.create(
            Material.CHEST,
            Component.text("消費アイテム一覧", NamedTextColor.YELLOW),
            List.of(
                Component.text("必要素材: " + requirements.size() + " 種類", NamedTextColor.GRAY),
                Component.text("クリックして一覧を開く", NamedTextColor.WHITE)
            )
        ));
        inventory.setItem(CONFIRM_GOLD_SLOT, createGoldRequirementItem(
            session,
            operationGold(orbModel, plan)
        ));
        boolean enough = hasTransitionRequirements(session, plan.definition(), orbModel);
        inventory.setItem(CONFIRM_EXECUTE_SLOT, GuiItems.create(
            enough ? Material.LIME_CONCRETE : Material.BARRIER,
            Component.text(
                enough ? "状態変化を実行" : "素材またはゴールドが不足",
                enough ? NamedTextColor.GREEN : NamedTextColor.RED
            ),
            List.of(Component.text(
                enough ? "クリックして実行します。" : "不足を解消すると実行できます。",
                NamedTextColor.GRAY
            ))
        ));
    }

    /**
     * 状態変化に必要な消費アイテム一覧をページ付きGUIへ描画します。
     *
     * @param session 操作セッション
     * @param orbModel 使用オーブのマスタ
     * @param target 状態変化対象装備
     * @param inventory 描画先GUI
     */
    private void renderTranscendenceMaterialList(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel,
        @NotNull OrbCandidate target,
        @NotNull Inventory inventory
    ) {
        fillInventory(inventory);
        OrbEligibility.TranscendencePlan plan = OrbEligibility.resolveTranscendence(
            orbModel.getOrb().getEffect(), target.model, target.instance);
        inventory.setItem(MATERIAL_LIST_BACK_SLOT, GuiItems.backButton(
            new GuiNavigationDestination(Material.ANVIL, "オーブ使用確認")
        ));
        if (plan == null) {
            inventory.setItem(MATERIAL_LIST_GOLD_SLOT, GuiItems.create(
                Material.BARRIER,
                Component.text("状態変化できません", NamedTextColor.RED),
                List.of(Component.text("対象条件が変化しました。", NamedTextColor.GRAY))
            ));
            return;
        }

        List<InventoryService.InventoryItemRequirement> requirements = materialRequirements(
            plan.definition(), orbModel.getId());
        int pageCount = Math.max(1, (requirements.size() + CONTENT_SLOT_COUNT - 1) / CONTENT_SLOT_COUNT);
        session.materialPage = Math.max(0, Math.min(session.materialPage, pageCount - 1));
        int fromIndex = session.materialPage * CONTENT_SLOT_COUNT;
        int toIndex = Math.min(requirements.size(), fromIndex + CONTENT_SLOT_COUNT);
        for (int index = fromIndex; index < toIndex; index++) {
            InventoryService.InventoryItemRequirement requirement = requirements.get(index);
            inventory.setItem(index - fromIndex, createMaterialRequirementItem(session, requirement));
        }

        inventory.setItem(MATERIAL_LIST_PREVIOUS_PAGE_SLOT,
            pageButton(false, session.materialPage > 0));
        inventory.setItem(MATERIAL_LIST_PAGE_INFO_SLOT, GuiItems.create(
            Material.PAPER,
            Component.text("ページ " + (session.materialPage + 1) + " / " + pageCount,
                NamedTextColor.WHITE),
            List.of(Component.text("消費アイテム一覧", NamedTextColor.GRAY))
        ));
        inventory.setItem(MATERIAL_LIST_NEXT_PAGE_SLOT,
            pageButton(true, session.materialPage + 1 < pageCount));
        inventory.setItem(MATERIAL_LIST_GOLD_SLOT, createGoldRequirementItem(
            session,
            operationGold(orbModel, plan)
        ));
        inventory.setItem(MATERIAL_LIST_BACK_SLOT, GuiItems.backButton(
            new GuiNavigationDestination(Material.ANVIL, "オーブ使用確認")
        ));
    }

    /**
     * 消費アイテム要件の表示アイコンを作成します。
     *
     * @param session 操作セッション
     * @param requirement アイテム要件
     * @return 要件表示アイコン
     */
    private @NotNull ItemStack createMaterialRequirementItem(
        @NotNull OrbSession session,
        @NotNull InventoryService.InventoryItemRequirement requirement
    ) {
        ItemModel materialModel = itemService.findLoadedById(requirement.itemId());
        ItemStack materialItem = materialModel == null
            ? GuiItems.create(
                Material.CHEST,
                Component.text("未登録の素材", NamedTextColor.RED),
                List.of(Component.text("この素材情報を取得できません。", NamedTextColor.RED))
            )
            : itemStackFactory.create(materialModel, 1);
        long owned = inventoryService.getNormalItemAmount(session.accountId, requirement.itemId());
        appendLore(materialItem, List.of(
            Component.empty(),
            Component.text(
                "必要: " + requirement.amount() + " / 所持: " + owned,
                owned >= requirement.amount() ? NamedTextColor.GREEN : NamedTextColor.RED
            )
        ));
        return materialItem;
    }

    /**
     * 必要ゴールドと現在の所持ゴールドを表示するアイコンを作成します。
     *
     * @param session 操作セッション
     * @param requiredGold 必要ゴールド
     * @return ゴールド要件表示アイコン
     */
    private @NotNull ItemStack createGoldRequirementItem(
        @NotNull OrbSession session,
        long requiredGold
    ) {
        long ownedGold = inventoryService.getGoldAmount(session.accountId);
        return GuiItems.create(
            Material.GOLD_INGOT,
            Component.text("必要ゴールド", NamedTextColor.GOLD),
            List.of(Component.text(
                "必要: " + requiredGold + " / 所持: " + ownedGold,
                ownedGold >= requiredGold ? NamedTextColor.GREEN : NamedTextColor.RED
            ))
        );
    }

    /**
     * 消費アイテム一覧GUIのページ操作と確認画面への復帰を処理します。
     *
     * @param rawSlot クリックされた上段raw slot
     * @param session 操作セッション
     */
    private void handleMaterialListClick(int rawSlot, @NotNull OrbSession session) {
        ItemModel orbModel = resolveCurrentOrb(session);
        if (orbModel == null || session.selectedTargetId == null) {
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5289);
            closeAndRemove(session);
            return;
        }
        OrbCandidate target = collectCandidates(session, orbModel).stream()
            .filter(candidate -> candidate.instance.getEquipmentInstanceId()
                .equalsIgnoreCase(session.selectedTargetId))
            .findFirst()
            .orElse(null);
        if (target == null) {
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5290);
            GuiSound.DENY.play(session.player);
            closeAndRemove(session);
            return;
        }
        OrbEligibility.TranscendencePlan plan = OrbEligibility.resolveTranscendence(
            orbModel.getOrb().getEffect(), target.model, target.instance);
        if (plan == null) {
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5290);
            GuiSound.DENY.play(session.player);
            closeAndRemove(session);
            return;
        }

        List<InventoryService.InventoryItemRequirement> requirements = materialRequirements(
            plan.definition(), orbModel.getId());
        int pageCount = Math.max(1, (requirements.size() + CONTENT_SLOT_COUNT - 1) / CONTENT_SLOT_COUNT);
        if (rawSlot == MATERIAL_LIST_BACK_SLOT) {
            openTranscendenceConfirmation(session, orbModel, target);
            return;
        }
        if (rawSlot == MATERIAL_LIST_PREVIOUS_PAGE_SLOT) {
            if (session.materialPage <= 0) {
                GuiSound.DENY.play(session.player);
                return;
            }
            session.materialPage--;
            renderTranscendenceMaterialList(session, orbModel, target, session.inventory);
            GuiSound.PAGE.play(session.player);
            return;
        }
        if (rawSlot == MATERIAL_LIST_NEXT_PAGE_SLOT) {
            if (session.materialPage + 1 >= pageCount) {
                GuiSound.DENY.play(session.player);
                return;
            }
            session.materialPage++;
            renderTranscendenceMaterialList(session, orbModel, target, session.inventory);
            GuiSound.PAGE.play(session.player);
            return;
        }
        GuiSound.DENY.play(session.player);
    }

    /**
     * 確認画面の戻る操作または不足再検証付き実行を処理します。
     *
     * @param rawSlot クリックされた上段raw slot
     * @param session 操作セッション
     */
    private void handleConfirmationClick(int rawSlot, @NotNull OrbSession session) {
        ItemModel orbModel = resolveCurrentOrb(session);
        if (orbModel == null) {
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5289);
            closeAndRemove(session);
            return;
        }
        if (rawSlot == CONFIRM_BACK_SLOT) {
            returnToOrbTargetList(session, orbModel);
            return;
        }
        if (rawSlot == CONFIRM_MATERIAL_LIST_SLOT) {
            if (session.selectedTargetId == null) {
                GuiSound.DENY.play(session.player);
                return;
            }
            OrbCandidate target = collectCandidates(session, orbModel).stream()
                .filter(candidate -> candidate.instance.getEquipmentInstanceId()
                    .equalsIgnoreCase(session.selectedTargetId))
                .findFirst()
                .orElse(null);
            if (target == null
                || OrbEligibility.resolveTranscendence(
                    orbModel.getOrb().getEffect(), target.model, target.instance) == null) {
                PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5290);
                GuiSound.DENY.play(session.player);
                closeAndRemove(session);
                return;
            }
            session.materialPage = 0;
            Inventory materialList = Bukkit.createInventory(
                new OrbGuiHolder(
                    session.player.getUniqueId(),
                    session.token,
                    OrbGuiHolder.Screen.TRANSCENDENCE_MATERIAL_LIST
                ),
                OrbGuiHolder.sizeFor(OrbGuiHolder.Screen.TRANSCENDENCE_MATERIAL_LIST),
                Component.text("消費アイテム一覧", NamedTextColor.DARK_PURPLE)
            );
            renderTranscendenceMaterialList(session, orbModel, target, materialList);
            transitionInventory(
                session,
                materialList,
                OrbGuiHolder.Screen.TRANSCENDENCE_MATERIAL_LIST
            );
            return;
        }
        if (rawSlot != CONFIRM_EXECUTE_SLOT || session.selectedTargetId == null) {
            GuiSound.DENY.play(session.player);
            return;
        }
        OrbCandidate target = collectCandidates(session, orbModel).stream()
            .filter(candidate -> candidate.instance.getEquipmentInstanceId()
                .equalsIgnoreCase(session.selectedTargetId))
            .findFirst()
            .orElse(null);
        if (target == null) {
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5290);
            GuiSound.DENY.play(session.player);
            closeAndRemove(session);
            return;
        }
        OrbEligibility.TranscendencePlan plan = OrbEligibility.resolveTranscendence(
            orbModel.getOrb().getEffect(), target.model, target.instance);
        if (plan == null) {
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5290);
            GuiSound.DENY.play(session.player);
            closeAndRemove(session);
            return;
        }
        if (!hasTransitionRequirements(session, plan.definition(), orbModel)) {
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5291);
            renderTranscendenceConfirmation(session, orbModel, target, session.inventory);
            GuiSound.DENY.play(session.player);
            return;
        }
        session.processingSlot = CONFIRM_TARGET_SLOT;
        executeCandidate(session, orbModel, target, null);
    }

    /** 装備操作の確認画面から、同じオーブの対象装備一覧へ戻します。 */
    private void returnToOrbTargetList(@NotNull OrbSession session, @NotNull ItemModel orbModel) {
        session.selectedTargetId = null;
        session.selectedRuneItemId = null;
        session.selectedRuneSlot = -1;
        Inventory list = Bukkit.createInventory(
            new OrbGuiHolder(session.player.getUniqueId(), session.token, OrbGuiHolder.Screen.LIST),
            OrbGuiHolder.sizeFor(OrbGuiHolder.Screen.LIST),
            Component.text("オーブ対象装備", NamedTextColor.DARK_PURPLE)
        );
        renderList(session, orbModel, list, collectCandidates(session, orbModel));
        transitionInventory(session, list, OrbGuiHolder.Screen.LIST);
    }

    /**
     * closeイベントからセッションを保護しつつオーブ内部画面を切り替えます。
     *
     * @param session 操作セッション
     * @param target 遷移先GUI
     * @param screen 遷移先画面種別
     */
    private void transitionInventory(
        @NotNull OrbSession session,
        @NotNull Inventory target,
        @NotNull OrbGuiHolder.Screen screen
    ) {
        session.transitioning = true;
        inventoryOpener.open(session.player, target, () -> {
            if (sessions.get(session.player.getUniqueId()) != session) {
                return;
            }
            session.inventory = target;
            session.screen = screen;
            session.transitioning = false;
            GuiSound.SELECT.play(session.player);
        }, () -> {
            session.transitioning = false;
            sessions.remove(session.player.getUniqueId(), session);
        });
    }

    /**
     * 状態変化マスタの有効な必要素材を消費サービス用へ変換します。
     *
     * @param definition 状態変化定義
     * @return 正の数量を持つ素材要件
     */
    private @NotNull List<InventoryService.InventoryItemRequirement> materialRequirements(
        @NotNull ItemEquipmentTranscendence definition,
        @NotNull String orbItemId
    ) {
        Map<String, InventoryService.InventoryItemRequirement> aggregated = new LinkedHashMap<>();
        definition.getRequiredMaterials().stream()
            .filter(material -> material.getAmount() > 0 && !material.getItemId().isBlank())
            .forEach(material -> {
                String key = material.getItemId().trim().toLowerCase(Locale.ROOT);
                InventoryService.InventoryItemRequirement previous = aggregated.get(key);
                long amount = material.getAmount() + (previous == null ? 0L : previous.amount());
                aggregated.put(key, new InventoryService.InventoryItemRequirement(material.getItemId(), amount));
            });
        String normalizedOrbItemId = orbItemId.trim().toLowerCase(Locale.ROOT);
        InventoryService.InventoryItemRequirement orbMaterial = aggregated.get(normalizedOrbItemId);
        if (orbMaterial != null) {
            aggregated.put(normalizedOrbItemId, new InventoryService.InventoryItemRequirement(
                orbMaterial.itemId(), Math.addExact(orbMaterial.amount(), 1L)));
        }
        return List.copyOf(aggregated.values());
    }

    /**
     * 確認画面表示時点で全素材とゴールドを所持しているか判定します。
     *
     * @param session 操作セッション
     * @param definition 状態変化定義
     * @param orbModel 使用するオーブの正本
     * @return 全要件を満たす場合 {@code true}
     */
    private boolean hasTransitionRequirements(
        @NotNull OrbSession session,
        @NotNull ItemEquipmentTranscendence definition,
        @NotNull ItemModel orbModel
    ) {
        if (inventoryService.getGoldAmount(session.accountId) < operationGold(
            orbModel,
            new OrbEligibility.TranscendencePlan(definition))) {
            return false;
        }
        return materialRequirements(definition, orbModel.getId()).stream().allMatch(requirement ->
            itemService.findLoadedById(requirement.itemId()) != null
                && inventoryService.getNormalItemAmount(session.accountId, requirement.itemId()) >= requirement.amount());
    }

    /**
     * オーブと対象を再検証し、現在の段階と所持数で強化補助の実消費数を求めます。
     * 支払いと装備更新をローカルで一体確定し、完成状態は非同期で保存します。
     *
     * @param session 操作セッション
     * @param orbModel 選択中のオーブマスタ
     * @param target 対象装備とそのマスタ
     * @param displayedTarget クリック時に表示されていた装備。確認画面や連続実行の2回目以降はnull
     */
    private void executeCandidate(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel,
        @NotNull OrbCandidate target,
        @Nullable OrbCandidate displayedTarget
    ) {
        ItemModel currentOrb = resolveCurrentOrb(session);
        if (currentOrb == null || !currentOrb.getId().equalsIgnoreCase(orbModel.getId())) {
            if (session.batchActive && session.batchConsumedAmount > 0) {
                finishBatchMutation(session, MutationResult.failed(MutationStatus.PAYMENT_UNAVAILABLE));
                return;
            }
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5289);
            closeAndRemove(session);
            return;
        }
        ItemOrbEffect effect = currentOrb.getOrb().getEffect();
        if ((effect.getType() == ItemOrbEffectType.RUNE_ATTACH || effect.getType() == ItemOrbEffectType.RUNE_DETACH)
            && session.selectedRuneItemId == null) {
            GuiSound.DENY.play(session.player);
            return;
        }
        OrbEligibility.TranscendencePlan transitionPlan = null;
        if (effect.getType() == ItemOrbEffectType.TRANSCENDENCE) {
            transitionPlan = OrbEligibility.resolveTranscendence(
                effect, target.model, target.instance);
            if (transitionPlan == null) {
                PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5290);
                GuiSound.DENY.play(session.player);
                return;
            }
        }

        OrbLocalMutationCalculator.EnhancementRoll enhancementRoll = null;
        if (effect.getType() == ItemOrbEffectType.ENHANCE) {
            OrbEligibility.EnhancementPlan plan = OrbEligibility.resolveEnhancement(effect, target.model, target.instance);
            if (plan == null) {
                if (session.batchActive) {
                    finishBatchMutation(session, MutationResult.failed(MutationStatus.TARGET_CHANGED));
                    return;
                }
                PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5290);
                refreshCurrentScreen(session);
                GuiSound.DENY.play(session.player);
                return;
            }
            enhancementRoll = OrbLocalMutationCalculator.planEnhancement(plan, currentEnhancementBoostLimit(session));
            if (session.selectedBoostAmount > 0 && displayedTarget != null
                && !confirmEnhancementBoostPreview(session, currentOrb, displayedTarget, enhancementRoll)) {
                return;
            }
        }
        int boostAmount = enhancementRoll == null ? 0 : enhancementRoll.boostAmount();
        long requiredGold = operationGold(currentOrb, transitionPlan);
        if (inventoryService.getGoldAmount(session.accountId) < requiredGold) {
            if (session.batchActive) {
                finishBatchMutation(session, MutationResult.failed(MutationStatus.PAYMENT_UNAVAILABLE));
            }
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5299, requiredGold);
            GuiSound.DENY.play(session.player);
            return;
        }
        UUID operationId = UUID.randomUUID();
        if (!reserveOperationPayment(session, currentOrb, transitionPlan, boostAmount, operationId)) {
            if (session.batchActive) {
                finishBatchMutation(session, MutationResult.failed(MutationStatus.PAYMENT_UNAVAILABLE));
                return;
            }
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5289);
            GuiSound.DENY.play(session.player);
            return;
        }
        session.interactionLock.beginMutation();
        showProcessingIcon(session);
        session.operationId = operationId;
        session.operationGold = requiredGold;
        session.operationBoostAmount = boostAmount;
        completeLocalMutation(session, target, currentOrb, enhancementRoll, operationId);
    }

    /**
     * 使用するオーブの売り値と状態変化の必要通貨を合算します。
     * @param orbModel 使用するオーブの正本
     * @param transitionPlan 状態変化計画。その他の操作はnull
     * @return 1回の操作で消費する非負のゴールド
     */
    private static long operationGold(
        @NotNull ItemModel orbModel,
        @Nullable OrbEligibility.TranscendencePlan transitionPlan
    ) {
        ItemOrbEffect effect = orbModel.getOrb().getEffect();
        boolean chargeable = effect.getType() == ItemOrbEffectType.ENHANCE
            || effect.getType() == ItemOrbEffectType.REPAIR
            || effect.getType() == ItemOrbEffectType.TRANSCENDENCE;
        long orbGold = chargeable && effect.getChargeSaleValue()
            ? Math.max(0L, orbModel.getSaleValue()) : 0L;
        return orbGold + (transitionPlan == null
            ? 0L : Math.max(0L, transitionPlan.definition().getRequiredCurrency()));
    }

    /**
     * オーブ、強化補助、必要素材とGoldの支払いを予約します。
     *
     * @param session 操作セッション
     * @param orbModel 操作に使うオーブマスタ
     * @param transitionPlan 状態変化の支払い計画。状態変化以外はnull
     * @param boostAmount その試行で使う補助オーブの実数
     * @param operationId 支払い予約ID
     * @return 全額を予約できた場合true
     */
    private boolean reserveOperationPayment(
        @NotNull OrbSession session,
        @NotNull ItemModel orbModel,
        @Nullable OrbEligibility.TranscendencePlan transitionPlan,
        int boostAmount,
        @NotNull UUID operationId
    ) {
        Map<String, Long> normalItems = new LinkedHashMap<>();
        try {
            normalItems.put(orbModel.getId().trim().toLowerCase(Locale.ROOT), 1L);
            if (boostAmount > 0) {
                normalItems.merge(BLACKSTONE_ORB_ITEM_ID, (long) boostAmount, Math::addExact);
            }
            if (orbModel.getOrb().getEffect().getType() == ItemOrbEffectType.RUNE_ATTACH
                && session.selectedRuneItemId != null) {
                normalItems.merge(session.selectedRuneItemId.trim().toLowerCase(Locale.ROOT), 1L, Math::addExact);
            }
            if (transitionPlan != null) {
                transitionPlan.definition().getRequiredMaterials().stream()
                    .filter(material -> material.getAmount() > 0 && !material.getItemId().isBlank())
                    .forEach(material -> normalItems.merge(
                        material.getItemId().trim().toLowerCase(Locale.ROOT),
                        (long) material.getAmount(),
                        Math::addExact
                    ));
            }
        } catch (ArithmeticException overflow) {
            return false;
        }
        long gold = operationGold(orbModel, transitionPlan);
        return inventoryService.reserveOrbOperationPayment(
            session.accountId,
            operationId,
            normalItems,
            gold
        );
    }

    /**
     * 予約済み支払いとオーブ結果を同一player state lockで確定します。
     * 強化補助のマスタと対象の強化段階を抽選前に照合し、照合できない場合は支払いも戻します。
     * ローカル確定直後に結果を通知し、完成スナップショットの保存は非同期で継続します。
     *
     * @param session 操作セッション
     * @param target 対象装備
     * @param orbModel 操作に使うオーブマスタ
     * @param enhancementRoll 予約済みの強化計画。強化以外はnull
     * @param operationId 支払い予約ID
     */
    private void completeLocalMutation(
        @NotNull OrbSession session,
        @NotNull OrbCandidate target,
        @NotNull ItemModel orbModel,
        @Nullable OrbLocalMutationCalculator.EnhancementRoll enhancementRoll,
        @NotNull UUID operationId
    ) {
        java.util.concurrent.atomic.AtomicReference<MutationResult> resultReference =
            new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean rejected = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            var persistence = inventoryService.executeResponsivePlayerMutation(session.accountId, () -> {
                InventoryService.InventoryStateSnapshot inventoryBefore =
                    inventoryService.snapshotState(session.accountId);
                Runnable equipmentRollback = itemService.captureEquipmentStateRollback(session.accountId);
                try {
                    boolean committed = inventoryService.commitLocalOrbOperationPayment(
                        session.accountId,
                        operationId,
                        () -> {
                            EquipmentInstance current = itemService.findLoadedEquipmentInstanceById(
                                target.instance.getEquipmentInstanceId());
                            ItemModel currentModel = current == null ? null : itemService.findLoadedById(current.getItemId());
                            if (current == null || currentModel == null
                                || !current.getAccountId().equalsIgnoreCase(session.accountId.toString())) {
                                rejected.set(true);
                                throw new LocalMutationRejectedException();
                            }
                            ItemOrbEffect effect = orbModel.getOrb().getEffect();
                            EnchantMaster enchantMaster = effect.getType() == ItemOrbEffectType.ENCHANT
                                && effect.getEnchantMasterId() != null
                                ? itemService.findEnchantMasterById(effect.getEnchantMasterId())
                                : null;
                            ItemModel runeItem = session.selectedRuneItemId == null ? null
                                : itemService.findLoadedById(session.selectedRuneItemId);
                            if (effect.getType() == ItemOrbEffectType.RUNE_DETACH
                                && (session.selectedRuneItemId == null || current.getRunes().stream().noneMatch(rune ->
                                    rune.getSlotIndex() == session.selectedRuneSlot
                                        && rune.getItemId().equalsIgnoreCase(session.selectedRuneItemId)))) {
                                rejected.set(true);
                                throw new LocalMutationRejectedException();
                            }
                            if (enhancementRoll != null && enhancementRoll.boostAmount() > 0
                                && resolveEnhancementBoostModel() == null) {
                                rejected.set(true);
                                throw new LocalMutationRejectedException();
                            }
                            OrbLocalMutationCalculator.LocalResult local = enhancementRoll != null
                                ? OrbLocalMutationCalculator.enhance(effect, currentModel, current, enhancementRoll)
                                : OrbLocalMutationCalculator.apply(
                                    effect, currentModel, current, enchantMaster, runeItem,
                                    effect.getType() == ItemOrbEffectType.RUNE_DETACH ? session.selectedRuneSlot : null);
                            if (local == null) {
                                rejected.set(true);
                                throw new LocalMutationRejectedException();
                            }
                            MutationResult result = toLocalMutationResult(effect, currentModel, local);
                            if (local.returnedRuneItemId() != null) {
                                ItemModel returnedRune = itemService.findLoadedById(local.returnedRuneItemId());
                                if (returnedRune == null || inventoryService.addItemToNormalInventoryStateOnly(
                                    session.astPlayer, returnedRune, 1, "orb_rune_detach") != 1) {
                                    rejected.set(true);
                                    throw new LocalMutationRejectedException();
                                }
                            }
                            if (itemService.applyLocalEquipmentInstance(local.instance()) == null) {
                                rejected.set(true);
                                throw new LocalMutationRejectedException();
                            }
                            resultReference.set(result);
                        }
                    );
                    if (!committed || resultReference.get() == null) {
                        throw new LocalMutationRejectedException();
                    }
                } catch (RuntimeException | Error failure) {
                    inventoryService.restoreState(inventoryBefore);
                    equipmentRollback.run();
                    throw failure;
                }
                return new InventorySaveCoordinator.CriticalMutation<>(
                    resultReference.get(),
                    () -> {
                        inventoryService.restoreState(inventoryBefore);
                        equipmentRollback.run();
                    }
                );
            });
            session.operationFuture = persistence;
            persistence.whenComplete((result, failure) -> AsyncTaskUtil.runSyncEventually(plugin, () -> {
                inventoryService.releaseOrbOperationPayment(session.accountId, operationId);
                if (failure != null) {
                    Logger.warn(LogId.W_5252, session.accountId, failureReason(failure));
                    completeMutation(session, MutationResult.failed(
                        rejected.get() ? MutationStatus.TARGET_CHANGED : MutationStatus.FAILED));
                    return;
                }
                completeMutation(session, result);
            }));
        } catch (RuntimeException failure) {
            inventoryService.releaseOrbOperationPayment(session.accountId, operationId);
            Logger.warn(LogId.W_5252, session.accountId, failureReason(failure));
            completeMutation(session, MutationResult.failed(MutationStatus.FAILED));
        }
    }

    /**
     * ローカル計算結果を操作の種類を保持したGUI通知用の結果型へ変換します。
     * @param effect 実行したオーブ効果
     * @param model 対象装備マスタ
     * @param local 確定結果
     * @return 成功通知用結果
     */
    private @NotNull MutationResult toLocalMutationResult(
        @NotNull ItemOrbEffect effect,
        @NotNull ItemModel model,
        @NotNull OrbLocalMutationCalculator.LocalResult local
    ) {
        return switch (effect.getType()) {
            case ENHANCE -> MutationResult.enhancement(
                model, local.instance(), local.enhancementSucceeded(),
                Objects.requireNonNull(local.failAction()), local.successRate());
            case REPAIR -> MutationResult.repair(model, local.instance(), local.repairedAmount());
            case ENCHANT -> MutationResult.enchant(model, local.instance(), Objects.requireNonNull(effect.getEnchantOperation()));
            case RUNE_ATTACH, RUNE_DETACH -> MutationResult.rune(model, local.instance());
            case TRANSCENDENCE -> MutationResult.transcendence(
                model, local.instance(), Objects.requireNonNull(local.transitionName()));
            case ENHANCE_BOOST, SIGIL_ATTACH, SIGIL_DETACH, PET_REVIVE, NEXUS_FUSION -> throw new LocalMutationRejectedException();
        };
    }

    private static @NotNull String failureReason(@NotNull Throwable throwable) {
        Throwable cause = throwable;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        return message == null || message.isBlank()
            ? cause.getClass().getSimpleName()
            : message;
    }

    /** 装備処理結果を業務失敗表示または即時の結果反映へ収束させます。 */
    private void completeMutation(@NotNull OrbSession session, @NotNull MutationResult result) {
        session.operationFuture = null;
        session.operationId = null;
        if (result.status != MutationStatus.SUCCESS) {
            if (!session.batchActive) {
                session.interactionLock.release();
            }
            if (session.detached) {
                return;
            }
            if (session.batchActive) {
                finishBatchMutation(session, result);
                return;
            }
            // ローカル検証失敗で部分変更を復元済みなので、Bukkit表示も同じ状態へ戻す。
            inventoryService.refreshManagedInventoryUi(session.astPlayer);
            if (result.status == MutationStatus.TARGET_UNAVAILABLE
                || result.status == MutationStatus.TARGET_CHANGED) {
                inventoryService.refreshEquipmentDisplaysForSave(session.astPlayer);
                if (statusService != null) {
                    statusService.refreshStatus(session.astPlayer);
                }
            }
            if (session.player.isOnline()) {
                PlayerMessageService.getInstance().send(
                    session.player,
                    mutationFailureMessage(session, result)
                );
                GuiSound.DENY.play(session.player);
            }
            if (session.uiClosed) {
                sessions.remove(session.player.getUniqueId(), session);
                return;
            }
            refreshCurrentScreen(session);
            return;
        }

        session.lastConsumedGold = session.operationGold;
        ItemModel updatedModel = Objects.requireNonNull(result.model);
        EquipmentInstance updatedInstance = Objects.requireNonNull(result.instance);
        useSuccessListener.accept(session.astPlayer, new EquipmentOrbUse(
            session.orbItemId, updatedModel.getId(), Objects.requireNonNull(updatedModel.getEquipment()).getSlot(),
            result.enhancementSucceeded ? updatedInstance.getEnhanceLevel() : null, result.repairedAmount
        ));

        if (session.batchActive) {
            continueBatchMutation(session, result);
            return;
        }
        notifyEnhancementBoostConsumed(session.player, session.operationBoostAmount);
        if (result.instance != null && session.player.isOnline()) {
            inventoryService.refreshManagedInventoryUi(session.astPlayer);
            inventoryService.refreshEquipmentInstanceDisplay(session.astPlayer, result.instance);
            if (statusService != null) {
                statusService.refreshStatus(session.astPlayer);
            }
        }
        if (session.uiClosed
            || !session.player.isOnline()
            || !session.reopening && !isCurrentInventory(session.player, session)) {
            if (session.player.isOnline()) {
                sendMutationResult(session.player, result, session.lastConsumedGold);
            }
            sessions.remove(session.player.getUniqueId(), session);
            return;
        }
        finishSuccessfulMutation(session, result);
    }

    /** 複数回適用の成功結果を集計し、次の1個を負荷分散用の遅延後に同じ対象へ開始します。 */
    private void continueBatchMutation(
        @NotNull OrbSession session,
        @NotNull MutationResult result
    ) {
        recordBatchResult(session, result);
        if (session.batchConsumedAmount >= session.batchRequestedAmount
            || session.detached
            || session.uiClosed
            || !session.player.isOnline()
            || !session.reopening && !isCurrentInventory(session.player, session)) {
            finishBatchMutation(session, result);
            return;
        }
        scheduleBatchContinuation(session, result);
    }

    /** 次のバッチ操作を1tick遅延させ、同一tickへの処理集中を避けます。 */
    private void scheduleBatchContinuation(
        @NotNull OrbSession session,
        @NotNull MutationResult lastResult
    ) {
        session.batchContinuationTask = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            session.batchContinuationTask = null;
            if (!session.batchActive) {
                return;
            }
            if (session.detached
                || session.uiClosed
                || !session.player.isOnline()
                || !session.reopening && !isCurrentInventory(session.player, session)) {
                finishBatchMutation(session, lastResult);
                return;
            }
            ItemModel orbModel = resolveCurrentOrb(session);
            if (orbModel == null || session.batchTargetId == null) {
                finishBatchMutation(session, MutationResult.failed(MutationStatus.PAYMENT_UNAVAILABLE));
                return;
            }
            OrbCandidate target = collectCandidates(session, orbModel).stream()
                .filter(candidate -> candidate.instance.getEquipmentInstanceId()
                    .equalsIgnoreCase(session.batchTargetId))
                .findFirst()
                .orElse(null);
            if (target == null) {
                finishBatchMutation(session, MutationResult.failed(MutationStatus.TARGET_CHANGED));
                return;
            }
            executeCandidate(session, orbModel, target, null);
        }, BATCH_CONTINUATION_DELAY_TICKS);
    }

    /**
     * 強化補助の実消費があった場合だけ、確定した個数を通知します。
     *
     * @param player 通知先プレイヤー
     * @param consumedAmount 成立した試行で消費した補助オーブの合計
     */
    private void notifyEnhancementBoostConsumed(@NotNull Player player, int consumedAmount) {
        if (consumedAmount > 0 && player.isOnline()) {
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_6006, consumedAmount);
        }
    }

    /** 1回分の確定結果を複数回適用の成功・失敗件数と消費合計へ加算します。 */
    private void recordBatchResult(
        @NotNull OrbSession session,
        @NotNull MutationResult result
    ) {
        session.batchConsumedAmount++;
        session.batchConsumedGold += session.lastConsumedGold;
        session.batchConsumedBoostAmount += session.operationBoostAmount;
        if (result.instance != null) {
            session.batchLastSuccessfulInstance = result.instance;
        }
        if (result.kind == MutationKind.ENHANCEMENT && !result.enhancementSucceeded) {
            session.batchFailureCount++;
        } else {
            session.batchSuccessCount++;
        }
    }

    /** 複数回適用の終了時に、遅延中の表示更新を一度だけ反映します。 */
    private void refreshBatchDisplay(
        @NotNull OrbSession session,
        @NotNull MutationResult lastResult
    ) {
        if (session.detached || !session.player.isOnline()) {
            return;
        }
        inventoryService.refreshManagedInventoryUi(session.astPlayer);
        if (lastResult.status == MutationStatus.TARGET_UNAVAILABLE
            || lastResult.status == MutationStatus.TARGET_CHANGED) {
            inventoryService.refreshEquipmentDisplaysForSave(session.astPlayer);
            if (statusService != null) {
                statusService.refreshStatus(session.astPlayer);
            }
            return;
        }
        if (session.batchLastSuccessfulInstance != null) {
            inventoryService.refreshEquipmentInstanceDisplay(
                session.astPlayer,
                session.batchLastSuccessfulInstance
            );
            if (statusService != null) {
                statusService.refreshStatus(session.astPlayer);
            }
        }
    }

    /** 複数回適用を終了し、集計結果を一度だけ通知して一覧を更新します。 */
    private void finishBatchMutation(
        @NotNull OrbSession session,
        @NotNull MutationResult lastResult
    ) {
        cancelBatchContinuation(session);
        refreshBatchDisplay(session, lastResult);
        int consumed = session.batchConsumedAmount;
        int successes = session.batchSuccessCount;
        int failures = session.batchFailureCount;
        long remaining = Math.max(0L, inventoryService.getNormalItemAmount(
            session.accountId,
            session.orbItemId
        ));
        session.batchActive = false;
        session.batchTargetId = null;
        session.batchRequestedAmount = 1;
        session.batchLastSuccessfulInstance = null;
        session.interactionLock.release();

        if (session.player.isOnline()) {
            if (consumed > 0) {
                PlayerMessageService.getInstance().send(
                    session.player,
                    PlayerMsgId.P_5297,
                    batchOrbDisplayName(session),
                    consumed,
                    successes,
                    failures,
                    remaining,
                    session.batchConsumedGold
                );
                notifyEnhancementBoostConsumed(session.player, session.batchConsumedBoostAmount);
                if (successes > 0) {
                    GuiSound.SUCCESS.play(session.player);
                } else {
                    GuiSound.DENY.play(session.player);
                }
            } else {
                PlayerMessageService.getInstance().send(
                    session.player,
                    mutationFailureMessage(session, lastResult)
                );
                GuiSound.DENY.play(session.player);
            }
        }

        if (session.detached
            || session.uiClosed
            || !session.player.isOnline()
            || !isCurrentInventory(session.player, session)) {
            sessions.remove(session.player.getUniqueId(), session);
            return;
        }
        ItemModel remainingOrb = resolveCurrentOrb(session);
        if (remainingOrb == null) {
            closeAndRemove(session);
            return;
        }
        List<OrbCandidate> candidates = collectCandidates(session, remainingOrb);
        if (candidates.isEmpty()) {
            if (session.returnToInventoryOrbListOnFailure) {
                restoreInventoryOrbListOrRemoveSession(session);
            } else {
                closeAndRemove(session);
            }
            return;
        }
        session.page = 0;
        renderList(session, remainingOrb, session.inventory, candidates);
    }

    /** 複数回適用の集計通知に表示するオーブ名を解決します。 */
    private @NotNull String batchOrbDisplayName(@NotNull OrbSession session) {
        ItemModel orbModel = itemService.findLoadedById(session.orbItemId);
        if (orbModel == null || orbModel.getName() == null || orbModel.getName().isBlank()) {
            return "オーブ";
        }
        return orbModel.getName();
    }

    /**
     * ローカルで確定した成功結果を同じ tick で表示へ反映します。
     *
     * @param session 操作セッション
     * @param result 成功した装備処理結果
     */
    private void finishSuccessfulMutation(@NotNull OrbSession session, @NotNull MutationResult result) {
        if (session.detached
            || sessions.get(session.player.getUniqueId()) != session
            || !session.player.isOnline()) {
            sessions.remove(session.player.getUniqueId(), session);
            return;
        }
        if (!isCurrentInventory(session.player, session)) {
            if (session.reopening) {
                plugin.getServer().getScheduler().runTask(
                    plugin,
                    () -> finishSuccessfulMutation(session, result)
                );
                return;
            }
            sessions.remove(session.player.getUniqueId(), session);
            return;
        }
        sendMutationResult(session.player, result, session.lastConsumedGold);
        if (result.kind == MutationKind.ENHANCEMENT && !result.enhancementSucceeded) {
            GuiSound.DENY.play(session.player);
        } else {
            GuiSound.SUCCESS.play(session.player);
        }

        ItemModel orbModel = result.kind == MutationKind.TRANSCENDENCE ? null : resolveCurrentOrb(session);
        if (shouldCloseAfterRefresh(result.kind, orbModel != null)) {
            closeAndRemove(session);
            return;
        }
        session.interactionLock.release();
        session.page = 0;
        ItemModel remainingOrb = Objects.requireNonNull(orbModel);
        renderList(session, remainingOrb, session.inventory, collectCandidates(session, remainingOrb));
    }

    /**
     * API 操作中であることを選択スロットの時計アイコンで一度だけ表示します。
     *
     * @param session 操作セッション
     */
    private void showProcessingIcon(@NotNull OrbSession session) {
        if (session.inventory == null
            || session.processingSlot < 0
            || session.processingSlot >= session.inventory.getSize()) {
            return;
        }
        session.inventory.setItem(session.processingSlot, GuiItems.create(
            PROCESSING_ICON,
            Component.text("装備を更新しています", NamedTextColor.LIGHT_PURPLE),
            List.of(Component.text("操作が完了するまでお待ちください。", NamedTextColor.GRAY))
        ));
    }

    /**
     * 失敗後に正本を再収集し、現在の一覧または状態変化確認画面を更新します。
     *
     * @param session 操作セッション
     */
    private void refreshCurrentScreen(@NotNull OrbSession session) {
        ItemModel orbModel = resolveCurrentOrb(session);
        if (orbModel == null) {
            closeAndRemove(session);
            return;
        }
        if (session.screen == OrbGuiHolder.Screen.TRANSCENDENCE_CONFIRM
            && session.selectedTargetId != null) {
            OrbCandidate target = collectCandidates(session, orbModel).stream()
                .filter(candidate -> candidate.instance.getEquipmentInstanceId()
                    .equalsIgnoreCase(session.selectedTargetId))
                .findFirst()
                .orElse(null);
            if (target == null) {
                closeAndRemove(session);
                return;
            }
            renderTranscendenceConfirmation(session, orbModel, target, session.inventory);
            return;
        }
        renderList(session, orbModel, session.inventory, collectCandidates(session, orbModel));
    }

    /** 装備操作結果の失敗状態を既存のプレイヤーメッセージへ変換します。 */
    private @NotNull PlayerMsgId mutationFailureMessage(
        @NotNull OrbSession session,
        @NotNull MutationResult result
    ) {
        return switch (result.status) {
            case NO_CANDIDATE -> PlayerMsgId.P_5294;
            case PAYMENT_UNAVAILABLE -> session.screen == OrbGuiHolder.Screen.TRANSCENDENCE_CONFIRM
                ? PlayerMsgId.P_5291
                : PlayerMsgId.P_5289;
            case TARGET_UNAVAILABLE, TARGET_CHANGED -> PlayerMsgId.P_5290;
            default -> PlayerMsgId.P_5295;
        };
    }

    /**
     * 効果種別と結果に対応するresourceメッセージを送信します。
     *
     * @param player 送信先プレイヤー
     * @param result 成功した装備処理結果
     * @param consumedGold 成立した操作で確定した消費ゴールド
     */
    private void sendMutationResult(@NotNull Player player, @NotNull MutationResult result, long consumedGold) {
        if (result.model == null || result.instance == null || result.kind == null) {
            return;
        }
        if (consumedGold > 0) {
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5298, consumedGold);
        }
        String displayName = result.model.getName() == null || result.model.getName().isBlank()
            ? "装備"
            : result.model.getName();
        switch (result.kind) {
            case ENHANCEMENT -> {
                if (result.enhancementSucceeded) {
                    PlayerMessageService.getInstance().send(
                        player,
                        PlayerMsgId.P_5257,
                        displayName,
                        result.instance.getEnhanceLevel(),
                        formatPercent(result.successRate)
                    );
                } else if (result.failAction == ItemEquipmentEnhanceFailAction.NONE) {
                    PlayerMessageService.getInstance().send(
                        player,
                        PlayerMsgId.P_5258,
                        displayName,
                        formatPercent(result.successRate)
                    );
                } else {
                    PlayerMessageService.getInstance().send(
                        player,
                        PlayerMsgId.P_5259,
                        displayName,
                        result.instance.getEnhanceLevel(),
                        formatPercent(result.successRate)
                    );
                }
            }
            case REPAIR -> PlayerMessageService.getInstance().send(
                player,
                PlayerMsgId.P_5292,
                displayName,
                result.instance.getDurabilityValue(),
                result.instance.getDurabilityMax()
            );
            case ENCHANT -> PlayerMessageService.getInstance().send(
                player, PlayerMsgId.P_5293, displayName);
            case ENCHANT_REROLL -> PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5317, displayName);
            case ENCHANT_REMOVE -> PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5318, displayName);
            case ENCHANT_LOCK -> PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5319, displayName);
            case RUNE -> { }
            case TRANSCENDENCE -> PlayerMessageService.getInstance().send(
                player, PlayerMsgId.P_5287, displayName, result.transitionName);
        }
    }

    /**
     * 現在画面であることを先に判定してtask・session・GUIを終了します。
     *
     * @param session 終了する操作セッション
     */
    private void closeAndRemove(@NotNull OrbSession session) {
        boolean shouldClose = isCurrentInventory(session.player, session);
        sessions.remove(session.player.getUniqueId(), session);
        cancelReopenTask(session);
        cancelBatchContinuation(session);
        session.interactionLock.close();
        if (shouldClose) {
            session.player.closeInventory();
        }
    }

    /**
     * holderの所有者・世代tokenとmemory上の現在セッションを照合します。
     *
     * @param player 操作プレイヤー
     * @param inventory 操作対象GUI
     * @return 同じ世代のセッション。不一致なら {@code null}
     */
    private @Nullable OrbSession currentSession(@NotNull Player player, @NotNull Inventory inventory) {
        if (!(inventory.getHolder() instanceof OrbGuiHolder holder)
            || !holder.ownerId().equals(player.getUniqueId())) {
            return null;
        }
        OrbSession session = sessions.get(player.getUniqueId());
        return session != null && session.token.equals(holder.sessionToken()) ? session : null;
    }

    /**
     * プレイヤーが同じ世代のオーブGUIを現在開いているか判定します。
     *
     * @param player 操作プレイヤー
     * @param session 比較セッション
     * @return 現在画面なら {@code true}
     */
    private boolean isCurrentInventory(@NotNull Player player, @NotNull OrbSession session) {
        return currentSession(player, player.getOpenInventory().getTopInventory()) == session;
    }

    /**
     * Bukkit task と表示だけを切り離します。operation 自体が account save lane 内にあるため、
     * logout save はその後ろで待機し、同じ lane へ待機 job を再登録しません。
     */
    private void detachForSave(@NotNull OrbSession session) {
        session.detached = true;
        session.uiClosed = true;
        cancelReopenTask(session);
        cancelBatchContinuation(session);
        session.interactionLock.close();
    }

    /**
     * 既存の非通信セッションを無効化して表示taskを止めます。
     *
     * @param playerId 対象プレイヤーUUID
     */
    private void removeSession(@NotNull UUID playerId) {
        OrbSession previous = sessions.remove(playerId);
        if (previous != null) {
            previous.detached = true;
            cancelReopenTask(previous);
            cancelBatchContinuation(previous);
            previous.interactionLock.close();
        }
    }

    /** Escape close 後の再表示 task を取消します。 */
    private void cancelReopenTask(@NotNull OrbSession session) {
        BukkitTask task = session.reopenTask;
        session.reopenTask = null;
        session.reopening = false;
        if (task != null) {
            task.cancel();
        }
    }

    /** 遅延中の次回バッチ操作を取消します。 */
    private void cancelBatchContinuation(@NotNull OrbSession session) {
        BukkitTask task = session.batchContinuationTask;
        session.batchContinuationTask = null;
        if (task != null) {
            task.cancel();
        }
    }

    /**
     * 結果反映時にGUIを閉じるべきか判定します。
     *
     * @param kind 実行したオーブ効果
     * @param hasRemainingOrb 同じオーブをまだ所持している場合 {@code true}
     * @return 状態変化・ルーン操作、または残オーブなしなら {@code true}
     */
    static boolean shouldCloseAfterRefresh(@NotNull MutationKind kind, boolean hasRemainingOrb) {
        return kind == MutationKind.TRANSCENDENCE || kind == MutationKind.RUNE || !hasRemainingOrb;
    }

    enum MutationStatus {
        SUCCESS,
        NO_CANDIDATE,
        PAYMENT_UNAVAILABLE,
        TARGET_UNAVAILABLE,
        TARGET_CHANGED,
        FAILED,
    }

    enum MutationKind {
        ENHANCEMENT,
        REPAIR,
        ENCHANT,
        ENCHANT_REROLL,
        ENCHANT_REMOVE,
        ENCHANT_LOCK,
        RUNE,
        TRANSCENDENCE,
    }

    @FunctionalInterface
    interface OrbInventoryOpener {
        void open(
            @NotNull Player player,
            @NotNull Inventory inventory,
            @NotNull Runnable onOpened,
            @NotNull Runnable onCancelled
        );
    }

    private record MutationResult(
        @NotNull MutationStatus status,
        @Nullable MutationKind kind,
        @Nullable ItemModel model,
        @Nullable EquipmentInstance instance,
        boolean enhancementSucceeded,
        @Nullable ItemEquipmentEnhanceFailAction failAction,
        double successRate,
        int repairedAmount,
        @Nullable String transitionName
    ) {

        /**
         * 装備内容を持たない失敗結果を作成します。
         *
         * @param status 失敗区分
         * @return 失敗結果
         */
        private static @NotNull MutationResult failed(@NotNull MutationStatus status) {
            return new MutationResult(status, null, null, null, false, null, 0.0D, 0, null);
        }

        /**
         * 強化抽選の確定結果を作成します。
         *
         * @param model 装備マスタ
         * @param instance 更新後装備個体
         * @param succeeded 抽選成功時 {@code true}
         * @param failAction 失敗時動作
         * @param successRate 使用した成功率
         * @return 強化結果
         */
        private static @NotNull MutationResult enhancement(
            @NotNull ItemModel model,
            @NotNull EquipmentInstance instance,
            boolean succeeded,
            @NotNull ItemEquipmentEnhanceFailAction failAction,
            double successRate
        ) {
            return new MutationResult(
                MutationStatus.SUCCESS,
                MutationKind.ENHANCEMENT,
                model,
                instance,
                succeeded,
                failAction,
                successRate,
                0,
                null
            );
        }

        /**
         * 耐久回復の確定結果を作成します。
         *
         * @param model 装備マスタ
         * @param instance 更新後装備個体
         * @param repairedAmount 回復量
         * @return 修理結果
         */
        private static @NotNull MutationResult repair(
            @NotNull ItemModel model,
            @NotNull EquipmentInstance instance,
            int repairedAmount
        ) {
            return new MutationResult(
                MutationStatus.SUCCESS,
                MutationKind.REPAIR,
                model,
                instance,
                false,
                null,
                0.0D,
                repairedAmount,
                null
            );
        }

        /**
         * エンチャント適用の確定結果を作成します。
         *
         * @param model 装備マスタ
         * @param instance 更新後装備個体
         * @param operation 実行したエンチャント操作
         * @return エンチャント結果
         */
        private static @NotNull MutationResult enchant(
            @NotNull ItemModel model,
            @NotNull EquipmentInstance instance,
            @NotNull ItemOrbEnchantOperation operation
        ) {
            return new MutationResult(
                MutationStatus.SUCCESS,
                switch (operation) {
                    case REROLL_VALUE_RANDOM -> MutationKind.ENCHANT_REROLL;
                    case REMOVE_RANDOM -> MutationKind.ENCHANT_REMOVE;
                    case LOCK_FIRST -> MutationKind.ENCHANT_LOCK;
                    default -> MutationKind.ENCHANT;
                },
                model,
                instance,
                false,
                null,
                0.0D,
                0,
                null
            );
        }

        private static @NotNull MutationResult rune(
            @NotNull ItemModel model,
            @NotNull EquipmentInstance instance
        ) {
            return new MutationResult(
                MutationStatus.SUCCESS, MutationKind.RUNE, model, instance,
                false, null, 0.0D, 0, null
            );
        }

        /**
         * 状態変化の確定結果を作成します。
         *
         * @param model 装備マスタ
         * @param instance 更新後装備個体
         * @param transitionName 状態変化名
         * @return 状態変化結果
         */
        private static @NotNull MutationResult transcendence(
            @NotNull ItemModel model,
            @NotNull EquipmentInstance instance,
            @NotNull String transitionName
        ) {
            return new MutationResult(
                MutationStatus.SUCCESS,
                MutationKind.TRANSCENDENCE,
                model,
                instance,
                false,
                null,
                0.0D,
                0,
                transitionName
            );
        }
    }

    private record OrbCandidate(
        @NotNull ItemModel model,
        @NotNull EquipmentInstance instance,
        boolean equipped
    ) {
    }

    private record OrbInventoryEntry(
        @NotNull String itemId,
        @NotNull ItemModel model,
        long quantity,
        @Nullable UUID storageEntryId
    ) {
    }

    private static final class OrbInventoryListSession {
        private final AstPlayer astPlayer;
        private final UUID accountId;
        private final UUID token;
        private final Inventory inventory;
        private Map<Integer, String> displayedOrbItemIds = Map.of();
        private Map<Integer, UUID> displayedStorageEntryIds = Map.of();
        private int page;
        private boolean storageMode;

        private OrbInventoryListSession(
            @NotNull AstPlayer astPlayer,
            @NotNull UUID accountId,
            @NotNull UUID token,
            @NotNull Inventory inventory
        ) {
            this.astPlayer = astPlayer;
            this.accountId = accountId;
            this.token = token;
            this.inventory = inventory;
        }
    }

    private static final class OrbSession {
        private final Player player;
        private final AstPlayer astPlayer;
        private final UUID accountId;
        private final UUID token;
        private UUID orbEntryId;
        private final String orbItemId;
        private final boolean returnToInventoryOrbListOnFailure;
        private OrbGuiHolder.Screen screen = OrbGuiHolder.Screen.LIST;
        private Inventory inventory;
        private Map<Integer, OrbCandidate> displayedTargets = Map.of();
        private int displayedBoostLimit;
        private int page;
        private int materialPage;
        private String selectedTargetId;
        private String selectedRuneItemId;
        private int selectedRuneSlot = -1;
        private int runePage;
        private int selectedOrbAmount = 1;
        private int selectedBoostAmount;
        private boolean boostSelectorVisible;
        private boolean batchActive;
        private String batchTargetId;
        private int batchRequestedAmount = 1;
        private int batchConsumedAmount;
        private long batchConsumedGold;
        private int batchConsumedBoostAmount;
        private long operationGold;
        private int operationBoostAmount;
        private long lastConsumedGold;
        private int batchSuccessCount;
        private int batchFailureCount;
        private EquipmentInstance batchLastSuccessfulInstance;
        private final OrbInteractionLock interactionLock = new OrbInteractionLock();
        private boolean transitioning;
        private boolean uiClosed;
        private boolean reopening;
        private volatile boolean detached;
        private volatile UUID operationId;
        private int processingSlot = -1;
        private BukkitTask batchContinuationTask;
        private CompletableFuture<ItemService.EquipmentPreloadResult> preloadFuture;
        private volatile CompletableFuture<MutationResult> operationFuture;
        private BukkitTask reopenTask;

        /**
         * 通常インベントリで検証したオーブentryを新しい世代へ固定します。
         *
         * @param player 操作プレイヤー
         * @param astPlayer 操作中ログイン世代
         * @param accountId アカウントID
         * @param token GUI世代token
         * @param orbEntryId 共通消費順で直近に解決したオーブentry ID
         * @param orbItemId 起点オーブitem ID
         * @param returnToInventoryOrbListOnFailure 対象装備がない場合に所持オーブ一覧へ戻すか
         */
        private OrbSession(
            @NotNull Player player,
            @NotNull AstPlayer astPlayer,
            @NotNull UUID accountId,
            @NotNull UUID token,
            @NotNull UUID orbEntryId,
            @NotNull String orbItemId,
            boolean returnToInventoryOrbListOnFailure
        ) {
            this.player = player;
            this.astPlayer = astPlayer;
            this.accountId = accountId;
            this.token = token;
            this.orbEntryId = orbEntryId;
            this.orbItemId = orbItemId;
            this.returnToInventoryOrbListOnFailure = returnToInventoryOrbListOnFailure;
        }
    }

    /** state lock内の最終再検証が失敗し、予約済み支払いを復元すべきことを示します。 */
    private static final class LocalMutationRejectedException extends IllegalStateException {
        private static final long serialVersionUID = 1L;
    }
}
