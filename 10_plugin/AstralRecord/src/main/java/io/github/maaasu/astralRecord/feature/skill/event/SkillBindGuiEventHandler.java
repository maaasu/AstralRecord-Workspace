package io.github.maaasu.astralRecord.feature.skill.event;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.core.event.AbstractEventHandler;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryEntryModel;
import io.github.maaasu.astralRecord.feature.guide.model.GuideConditionType;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.event.PlayerRuntimeDiscardEvent;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillBindGui;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillSigilOrbGuiHolder;
import io.github.maaasu.astralRecord.feature.skill.model.LearnedSkillInstance;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindInventoryHolder;
import io.github.maaasu.astralRecord.feature.skill.model.SkillForgetInventoryHolder;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindPreset;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindScreen;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindSession;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindType;
import io.github.maaasu.astralRecord.feature.skill.model.SkillDefinition;
import io.github.maaasu.astralRecord.feature.skill.model.SkillKind;
import io.github.maaasu.astralRecord.feature.skill.model.SkillManagerEntry;
import io.github.maaasu.astralRecord.feature.skill.model.ResolvedLearnedSkill;
import io.github.maaasu.astralRecord.feature.skill.service.LearnedSkillService;
import io.github.maaasu.astralRecord.feature.skill.service.PassiveSkillService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillBindPresetService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillOwnershipService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillPermissionService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillPresentationUtil;
import io.github.maaasu.astralRecord.feature.skill.service.SkillService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillSynthesisMaterialEligibility;
import io.github.maaasu.astralRecord.feature.skill.service.SkillSynthesisMaterialEligibility.MaterialKind;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport;
import io.github.maaasu.astralRecord.shared.gui.confirm.ConfirmDialogView;
import io.github.maaasu.astralRecord.shared.gui.hotbar.HotbarShortcutClickSupport;
import io.github.maaasu.astralRecord.shared.gui.session.GuiSessionContinuationRequestEvent;
import io.github.maaasu.astralRecord.shared.gui.session.GuiSessionEndEvent;
import io.github.maaasu.astralRecord.shared.gui.sound.GuiSound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/** スキルマネージャーの一覧・詳細・バインド・合成操作を処理します。 */
public final class SkillBindGuiEventHandler extends AbstractEventHandler {
    private static final String ACTION_BACK = "back";
    private static final String ACTION_CLOSE = "close";
    private static final String ACTION_SWITCH_PRESET = "switch_preset";

    private final AstralRecord plugin;
    private final SkillBindGui gui;
    private final SkillService skillService;
    private final SkillBindPresetService presetService;
    private final SkillOwnershipService ownershipService;
    private final SkillPermissionService permissionService;
    private final LearnedSkillService learnedSkillService;
    private final PassiveSkillService passiveSkillService;
    private final InventoryService inventoryService;
    private final Map<UUID, SkillBindSession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, SynthesisSelection> synthesisSelections = new ConcurrentHashMap<>();
    /** 選択不可素材の理由を、消費せず合成画面のバリア表示へ渡す一時プレビューです。 */
    private final Map<UUID, SynthesisPreview> synthesisPreviews = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> savingSessions = new ConcurrentHashMap<>();
    private BiConsumer<AstPlayer, String> skillBoundListener = (player, skillId) -> { };

    public SkillBindGuiEventHandler(
        @NotNull AstralRecord plugin,
        @NotNull SkillBindGui gui,
        @NotNull SkillService skillService,
        @NotNull SkillBindPresetService presetService,
        @NotNull SkillOwnershipService ownershipService,
        @NotNull SkillPermissionService permissionService,
        @NotNull LearnedSkillService learnedSkillService,
        @NotNull PassiveSkillService passiveSkillService,
        @NotNull InventoryService inventoryService
    ) {
        this.plugin = plugin;
        this.gui = gui;
        this.skillService = skillService;
        this.presetService = presetService;
        this.ownershipService = ownershipService;
        this.permissionService = permissionService;
        this.learnedSkillService = learnedSkillService;
        this.passiveSkillService = passiveSkillService;
        this.inventoryService = inventoryService;
        gui.setRequiredItemOwnedAmountProvider((accountId, itemId) ->
            inventoryService.getOwnedSkillMaterialAmount(accountId, itemId));
    }

    /**
     * アクションリングへのスキル設定保存成功時の通知先を設定します。
     *
     * @param listener 設定保存に成功したプレイヤーとスキル ID を受け取る通知先
     */
    public void setSkillBoundListener(@NotNull BiConsumer<AstPlayer, String> listener) {
        this.skillBoundListener = listener;
    }

    /**
     * 通常プレイモードの場合だけ、スキルマネージャーを開きます。
     *
     * @param player 表示対象プレイヤー
     * @return 習得スキルとプリセットのロードが完了して画面を開いた場合は {@code true}、モード対象外や未完了で拒否した場合は {@code false}
     */
    public boolean open(@NotNull Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer != null && !AccountModeGuard.isGameplayPlayer(astPlayer)) {
            GuiSound.DENY.play(player);
            return false;
        }
        if (astPlayer == null
            || !presetService.hasLoadedPresets(astPlayer.getAccount().getUuid())
            || !learnedSkillService.hasLoadedSkills(astPlayer.getAccount().getUuid())) {
            GuiSound.DENY.play(player);
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5848);
            return false;
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        int presetIndex = presetService.selectedPresetIndex(accountId);
        SkillBindSession session = new SkillBindSession(
            presetService.getPresets(accountId), presetIndex, presetService.activeSkillSlotCount(accountId)
        );
        if (!session.selectedPreset().isUnlocked()) session.loadPreset(1);
        presetService.selectPreset(astPlayer.getAccount().getUuid(), session.selectedPresetIndex());
        if (session.selectedPresetIndex() != presetIndex) {
            plugin.getGuideService().reconcileSkillManagerProgress(astPlayer);
        }
        // 合成画面からコマンド等で開き直す場合も、表示予約していた素材を先に GUI へ復元する。
        removeSynthesisSelectionAndRestore(player);
        sessions.put(player.getUniqueId(), session);
        openMain(player, session, 0);
        return true;
    }

    /**
     * 遅延遷移を含むスキル設定・シジル・忘却GUIの表示直前にモードを検証します。
     * @param event インベントリ表示イベント。PLAYER以外での対象GUI表示はキャンセルします
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryOpen(@NotNull InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player
            && (gui.holder(event.getInventory()) != null
                || event.getInventory().getHolder() instanceof SkillSigilOrbGuiHolder
                || event.getInventory().getHolder() instanceof SkillForgetInventoryHolder)
            && !AccountModeGuard.isGameplayPlayer(player)) {
            event.setCancelled(true);
        }
    }

    /**
     * 通常プレイモードでのみ設定を操作し、モード対象外になったGUIは閉じます。
     * @param event インベントリクリックイベント。対象GUIの標準移動はキャンセルします
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        runSafely(() -> {
            if (!(event.getWhoClicked() instanceof Player player)) return;
            SkillBindInventoryHolder holder = gui.holder(event.getView().getTopInventory());
            if (holder == null) return;
            event.setCancelled(true);
            if (!AccountModeGuard.isGameplayPlayer(player)) {
                player.closeInventory();
                return;
            }

            SkillBindSession session = sessions.get(player.getUniqueId());
            if (holder.screen() == SkillBindScreen.CONFIRM) {
                handleConfirmClick(player, holder, event.getRawSlot());
                return;
            }
            if (session == null || savingSessions.containsKey(player.getUniqueId())) {
                GuiSound.DENY.play(player);
                return;
            }
            if (holder.screen() == SkillBindScreen.SYNTHESIS) {
                handleSynthesisClick(player, session, holder, event);
                return;
            }
            if (holder.screen() == SkillBindScreen.DETAIL) {
                handleDetailClick(player, session, holder, event);
                return;
            }
            if (holder.screen() == SkillBindScreen.PERFORMANCE_LIST
                || holder.screen() == SkillBindScreen.PERFORMANCE_DETAIL) {
                handlePerformanceClick(player, session, holder, event);
                return;
            }
            if (event.getClickedInventory() instanceof PlayerInventory) {
                handlePlayerInventorySettingsClick(player, session, holder.pageIndex(), event);
                return;
            }
            handleMainClick(player, session, holder, event);
        }, LogId.E_5601, event.getWhoClicked().getName(), "skill_manager_click");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (gui.isInventory(event.getView().getTopInventory())) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player player) GuiSound.DENY.play(player);
        }
    }

    /**
     * 保存中または未保存変更のある close を共有 GUI セッション継続として予約します。
     *
     * <p>shared lifecycle の close 判定より前に再表示要求だけを登録し、実際の Inventory open は
     * 次 tick に shared handler が行います。これにより終了音・履歴消去・feature cleanup を
     * 発生させず、古い予約 task も session token で無効化します。</p>
     * 通常プレイモード以外では再表示を要求せず、そのままセッションを終了します。
     *
     * @param event Bukkit のインベントリ close イベント
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryClose(@NotNull InventoryCloseEvent event) {
        runSafely(() -> {
            if (!(event.getPlayer() instanceof Player player)) {
                return;
            }
            SkillBindInventoryHolder holder = gui.holder(event.getInventory());
            if (holder == null) {
                return;
            }
            if (!AccountModeGuard.isGameplayPlayer(player)) {
                return;
            }
            UUID playerId = player.getUniqueId();
            SkillBindSession session = sessions.get(playerId);
            if (session == null) {
                return;
            }
            if (savingSessions.containsKey(playerId)) {
                plugin.getServer().getPluginManager().callEvent(new GuiSessionContinuationRequestEvent(
                    player,
                    event.getInventory(),
                    () -> createSavingReopenInventory(player, session, holder)
                ));
                return;
            }
            if ((holder.screen() == SkillBindScreen.MAIN || holder.screen() == SkillBindScreen.PERFORMANCE_LIST
                || holder.screen() == SkillBindScreen.PERFORMANCE_DETAIL) && session.isDirty()) {
                plugin.getServer().getPluginManager().callEvent(new GuiSessionContinuationRequestEvent(
                    player,
                    event.getInventory(),
                    () -> createDiscardCloseConfirmInventory(player, session, holder),
                    () -> GuiSound.CONFIRM.play(player)
                ));
            }
        }, LogId.E_5601, event.getPlayer().getName(), "skill_manager_close_continuation");
    }

    /**
     * スキルマネージャーのセッション終了が確定した場合だけ編集状態を後片付けします。
     *
     * @param event 共有基盤が発行した GUI セッション終了イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onGuiSessionEnd(@NotNull GuiSessionEndEvent event) {
        runSafely(() -> {
            Player player = event.getPlayer();
            SkillBindInventoryHolder holder = gui.holder(event.getInventory());
            if (holder == null) return;
            UUID playerId = player.getUniqueId();
            sessions.remove(playerId);
            savingSessions.remove(playerId);
            synthesisPreviews.remove(playerId);
            removeSynthesisSelection(player);
            restorePlayerInventory(player);
        }, LogId.E_5601, event.getPlayer().getName(), "skill_manager_close");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        clearPlayerRuntime(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRuntimeDiscard(PlayerRuntimeDiscardEvent event) {
        clearPlayerRuntime(event.getPlayer());
    }

    private void clearPlayerRuntime(Player player) {
        UUID playerId = player.getUniqueId();
        SynthesisSelection selection = synthesisSelections.remove(playerId);
        if (selection != null) {
            // PlayerJoinEventHandler が先に AstPlayerCache を破棄するため、選択時に保持した
            // accountId で予約を解除する。キャッシュへ依存すると再接続後も素材が隠れ続ける。
            inventoryService.clearHiddenEntriesFromGui(selection.accountId());
        }
        synthesisPreviews.remove(playerId);
        sessions.remove(playerId);
        savingSessions.remove(playerId);
    }

    /**
     * アカウント切替前に、旧アカウントへ紐付く GUI 編集状態を破棄します。
     * <p>
     * 先にセッションを除去しておくことで、続く {@code closeInventory()} が dirty 状態の再表示を
     * 予約しないようにします。メインスレッドから呼び出してください。
     *
     * @param player 切替対象プレイヤー
     */
    public void releaseForAccountSwitch(@NotNull Player player) {
        UUID playerId = player.getUniqueId();
        sessions.remove(playerId);
        savingSessions.remove(playerId);
        removeSynthesisSelectionAndRestore(player);
        restorePlayerInventory(player);
    }

    private void handleMainClick(
        Player player,
        SkillBindSession session,
        SkillBindInventoryHolder holder,
        InventoryClickEvent event
    ) {
        int slot = event.getRawSlot();
        int page = holder.pageIndex();
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) return;
        if (session.processingSkillId() != null) {
            GuiSound.DENY.play(player);
            return;
        }

        if (slot == SkillBindGui.PERFORMANCE_BOOK_SLOT && isMouseClick(event)) {
            session.setPerformanceReturnPage(page);
            int previewPage = session.selectedBindType() == null ? page : 0;
            openPerformanceList(player, astPlayer, session, previewPage);
            GuiSound.SELECT.play(player);
            return;
        }
        if (slot == SkillBindGui.PREVIOUS_PAGE_SLOT) {
            if (page <= 0) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.PAGE.play(player);
            openMain(player, session, page - 1);
            return;
        }
        if (slot == SkillBindGui.NEXT_PAGE_SLOT) {
            int pages = gui.totalPages(visibleEntries(astPlayer, session).size() + visibleUnlearnedDefinitions(astPlayer, session).size());
            if (page + 1 >= pages) {
                GuiSound.DENY.play(player);
                return;
            }
            GuiSound.PAGE.play(player);
            openMain(player, session, page + 1);
            return;
        }
        if (slot == SkillBindGui.BACK_SLOT) {
            String action = ACTION_BACK;
            if (session.isDirty()) {
                openConfirm(
                    player, session, action, -1, page,
                    Component.text("変更を破棄しますか", NamedTextColor.YELLOW)
                );
            } else {
                returnToPrevious(player);
            }
            return;
        }
        String unlearnedSkillId = gui.unlearnedSkillId(event.getCurrentItem());
        if (unlearnedSkillId != null) {
            if (!event.isLeftClick() || session.selectedBindType() != null) {
                GuiSound.DENY.play(player);
                return;
            }
            learnFromManager(player, session, page, unlearnedSkillId);
            return;
        }
        String learnedSkillId = gui.learnedSkillId(event.getCurrentItem());
        SkillManagerEntry entry = entry(astPlayer, learnedSkillId);
        if (entry == null) {
            GuiSound.DENY.play(player);
            return;
        }
        if (!isMouseClick(event)) {
            GuiSound.DENY.play(player);
            return;
        }
        if (entry.learnedSkill().getLevel() < entry.definition().getMaxLevel()
            && hasLevelUpMaterials(astPlayer, entry)) {
            session.advanceDetailViewRevision();
            openDetail(player, session, entry, page);
            return;
        }
        bindSkillFromManager(player, session, page, entry);
    }

    /**
     * 性能の閲覧画面だけの操作を処理します。下段、編集、消費処理には委譲しません。
     * @param player 操作したプレイヤー
     * @param session 開いている編集セッション
     * @param holder 閲覧中の画面とページ
     * @param event インベントリ操作
     */
    private void handlePerformanceClick(
        Player player, SkillBindSession session, SkillBindInventoryHolder holder, InventoryClickEvent event
    ) {
        if (event.getClickedInventory() == null || event.getClickedInventory() instanceof PlayerInventory
            || !isMouseClick(event)) return;
        AstPlayer owner = AstPlayerCache.get(player);
        if (!AccountModeGuard.isGameplayPlayer(owner)) return;
        int slot = event.getRawSlot();
        int page = holder.pageIndex();
        if (holder.screen() == SkillBindScreen.PERFORMANCE_DETAIL) {
            if (slot == SkillBindGui.DETAIL_BACK_SLOT) {
                openPerformanceList(player, owner, session, page);
                GuiSound.SELECT.play(player);
            }
            return;
        }
        if (slot == SkillBindGui.BACK_SLOT) {
            openMain(player, session, session.performanceReturnPage());
            GuiSound.SELECT.play(player);
            return;
        }
        if (slot == SkillBindGui.PREVIOUS_PAGE_SLOT || slot == SkillBindGui.NEXT_PAGE_SLOT) {
            int next = page + (slot == SkillBindGui.PREVIOUS_PAGE_SLOT ? -1 : 1);
            int count = allEntries(owner).size() + visibleUnlearnedDefinitions(owner, null).size();
            if (gui.normalizePage(next, count) != next) {
                GuiSound.DENY.play(player);
                return;
            }
            openPerformanceList(player, owner, session, next);
            GuiSound.PAGE.play(player);
            return;
        }
        Set<String> permitted = permissionService.permittedSkillIds(owner);
        if (slot == SkillBindGui.PERFORMANCE_NORMAL_ATTACK_SLOT) {
            GuiOpenSupport.open(player, gui.createPerformanceDetail(session, owner, null, null, permitted, page));
            GuiSound.SELECT.play(player);
            return;
        }
        if (slot < 0 || slot >= SkillBindGui.CONTENT_SLOT_COUNT) return;
        SkillManagerEntry learned = entry(owner, gui.learnedSkillId(event.getCurrentItem()));
        String unlearnedId = gui.unlearnedSkillId(event.getCurrentItem());
        SkillDefinition definition = learned == null
            ? (unlearnedId != null && permissionService.isPermitted(owner, unlearnedId)
                ? skillService.registry().getDefinition(unlearnedId) : null)
            : learned.definition();
        if (definition == null) return;
        GuiOpenSupport.open(player, gui.createPerformanceDetail(session, owner, definition, learned, permitted, page));
        GuiSound.SELECT.play(player);
    }

    /**
     * 選択済みのバインド枠で絞り込まず、閲覧可能なスキルを全件対象にします。
     * @param player GUIの閲覧者
     * @param owner 性能の試算対象
     * @param session 編集状態を保持するセッション
     * @param page 表示する対象一覧ページ
     */
    private void openPerformanceList(Player player, AstPlayer owner, SkillBindSession session, int page) {
        GuiOpenSupport.open(player, gui.createPerformanceList(session, allEntries(owner),
            visibleUnlearnedDefinitions(owner, null), permissionService.permittedSkillIds(owner), page));
    }

    private void handleDetailClick(
        @NotNull Player player,
        @NotNull SkillBindSession session,
        @NotNull SkillBindInventoryHolder holder,
        @NotNull InventoryClickEvent event
    ) {
        if (event.getClickedInventory() instanceof PlayerInventory || !isMouseClick(event)) {
            GuiSound.DENY.play(player);
            return;
        }
        int slot = event.getRawSlot();
        if (slot == SkillBindGui.DETAIL_BACK_SLOT) {
            session.advanceDetailViewRevision();
            GuiSound.SELECT.play(player);
            openMain(player, session, holder.pageIndex());
            return;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            GuiSound.DENY.play(player);
            return;
        }
        SkillManagerEntry entry = entry(astPlayer, holder.learnedSkillId());
        if (entry == null) {
            GuiSound.DENY.play(player);
            openMain(player, session, holder.pageIndex());
            return;
        }
        boolean mutationInProgress = learnedSkillService.hasMutationInProgress(astPlayer.getAccount().getUuid());
        if (mutationInProgress) {
            GuiSound.DENY.play(player);
            return;
        }
        if (slot == SkillBindGui.DETAIL_BIND_SLOT) {
            bindSkillFromManager(player, session, holder.pageIndex(), entry);
            return;
        }
        if (slot == SkillBindGui.DETAIL_LEVEL_UP_SLOT) {
            if (entry.learnedSkill().getLevel() >= entry.definition().getMaxLevel()) {
                GuiSound.DENY.play(player);
                openMain(player, session, holder.pageIndex());
                return;
            }
            if (levelUpFromManager(player, session, holder.pageIndex(), entry)) {
                AstPlayer current = AstPlayerCache.get(player);
                if (current != null
                    && learnedSkillService.hasMutationInProgress(current.getAccount().getUuid())
                    && sessions.get(player.getUniqueId()) == session) {
                    openDetail(player, session, entry, holder.pageIndex(), true);
                }
            }
            return;
        }
        GuiSound.DENY.play(player);
    }

    private boolean isMouseClick(@NotNull InventoryClickEvent event) {
        return event.isLeftClick() || event.isRightClick();
    }

    private void bindSkillFromManager(
        Player player,
        SkillBindSession session,
        int page,
        SkillManagerEntry entry
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            GuiSound.DENY.play(player);
            return;
        }
        if (session.selectedBindType() != null) {
            if (!isSelectedSlotCurrentlyEnabled(astPlayer, session)
                || !canBindToSelected(session, entry)) {
                session.clearSelectedBindSlot();
                GuiSound.DENY.play(player);
                openMain(player, session, page);
                return;
            }
            session.setSlot(session.selectedBindType(), session.selectedBindSlotIndex(), entry.bindingId());
            String skillBoundId = session.selectedBindType() == SkillBindType.ACTIVE
                ? entry.definition().getId()
                : null;
            session.clearSelectedBindSlot();
            GuiSound.SELECT.play(player);
            saveCurrentPreset(player, session, page, skillBoundId);
            return;
        }
        List<String> activeBefore = new ArrayList<>(session.activeDraft());
        if (!session.assignSelectedOrNextSlot(
            entry.bindingId(),
            entry.definition().getKind(),
            passiveSkillService.activePassiveSlotCount(astPlayer),
            entry.definition().getPassiveBindRequired()
        )) {
            GuiSound.DENY.play(player);
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5865);
            return;
        }
        GuiSound.SELECT.play(player);
        saveCurrentPreset(player, session, page, newlyBoundActiveSkillId(activeBefore, session.activeDraft(), entry));
    }

    private @Nullable String newlyBoundActiveSkillId(
        @NotNull List<String> activeBefore,
        @NotNull List<String> activeAfter,
        @NotNull SkillManagerEntry entry
    ) {
        for (int index = 0; index < activeAfter.size(); index++) {
            String after = activeAfter.get(index);
            String before = index < activeBefore.size() ? activeBefore.get(index) : null;
            if (entry.bindingId().equals(after) && !Objects.equals(before, after)) {
                return entry.definition().getId();
            }
        }
        return null;
    }

    /**
     * スキルの次レベルに必要な素材を、現在の BAG/HOTBAR に必要数所持しているか判定します。
     *
     * @param player 対象プレイヤー
     * @param entry 判定対象の習得済みスキル
     * @return 必要素材が未指定、または必要数を所持している場合は {@code true}
     */
    private boolean hasLevelUpMaterials(
        @NotNull AstPlayer player,
        @NotNull SkillManagerEntry entry
    ) {
        return requiredItemPayments(player, entry.definition().getLevelUpRequiredItems()) != null;
    }

    private void handleBindSlotClick(
        Player player,
        SkillBindSession session,
        SkillBindType type,
        int index,
        int page,
        int enabledSlotCount
    ) {
        String current = session.skillIdAt(type, index);
        if (current != null && !current.isBlank()) {
            session.setSlot(type, index, null);
            session.clearSelectedBindSlot();
            GuiSound.SELECT.play(player);
            saveCurrentPreset(player, session, page);
            return;
        }
        if ((type == SkillBindType.PASSIVE || type == SkillBindType.ACTIVE) && index >= enabledSlotCount) {
            GuiSound.DENY.play(player);
            return;
        }
        if (session.isSelectedBindSlot(type, index)) session.clearSelectedBindSlot();
        else session.selectBindSlot(type, index);
        GuiSound.SELECT.play(player);
        openMain(player, session, page);
    }

    private void handleSynthesisClick(
        Player player,
        SkillBindSession session,
        SkillBindInventoryHolder holder,
        InventoryClickEvent event
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) return;
        SkillManagerEntry entry = entry(astPlayer, holder.learnedSkillId());
        if (entry == null) {
            openMain(player, session, holder.pageIndex());
            return;
        }
        if (event.getClickedInventory() instanceof PlayerInventory) {
            InventoryEntryModel inventoryEntry = inventoryService.getOwnedEntryAtBukkitSlot(astPlayer, event.getSlot());
            ItemModel item = inventoryService.getOwnedItemModelAtBukkitSlot(astPlayer, event.getSlot());
            MaterialKind kind = item == null ? MaterialKind.NONE : SkillSynthesisMaterialEligibility.resolve(entry, item);
            if (inventoryEntry == null || item == null || !kind.usable()) {
                removeSynthesisSelectionAndRestore(player);
                if (item != null) {
                    synthesisPreviews.put(player.getUniqueId(), new SynthesisPreview(item, kind));
                    openSynthesis(player, session, entry.bindingId(), holder.pageIndex());
                }
                GuiSound.DENY.play(player);
                sendMaterialFailure(player, kind);
                return;
            }
            removeSynthesisSelectionAndRestore(player);
            synthesisPreviews.remove(player.getUniqueId());
            synthesisSelections.put(
                player.getUniqueId(),
                new SynthesisSelection(
                    astPlayer.getAccount().getUuid(), inventoryEntry.getInventoryEntryId(), item
                )
            );
            inventoryService.hideOwnedEntryFromGui(astPlayer, inventoryEntry.getInventoryEntryId());
            GuiSound.SELECT.play(player);
            openSynthesis(player, session, entry.bindingId(), holder.pageIndex());
            return;
        }
        if (event.getRawSlot() == SkillBindGui.SYNTHESIS_BACK_SLOT) {
            removeSynthesisSelectionAndRestore(player);
            synthesisPreviews.remove(player.getUniqueId());
            GuiSound.SELECT.play(player);
            openMain(player, session, holder.pageIndex());
            return;
        }
        if (event.getRawSlot() == SkillBindGui.SYNTHESIS_MATERIAL_SLOT) {
            boolean restored = removeSynthesisSelection(player);
            boolean clearedPreview = synthesisPreviews.remove(player.getUniqueId()) != null;
            if (!restored && !clearedPreview) {
                GuiSound.DENY.play(player);
                return;
            }
            restorePlayerInventory(player);
            GuiSound.SELECT.play(player);
            openSynthesis(player, session, entry.bindingId(), holder.pageIndex());
            return;
        }
        if (event.getRawSlot() != SkillBindGui.SYNTHESIS_RESULT_SLOT) return;

        SynthesisSelection selection = synthesisSelections.get(player.getUniqueId());
        if (selection == null) {
            GuiSound.DENY.play(player);
            return;
        }
        MaterialKind kind = SkillSynthesisMaterialEligibility.resolve(entry, selection.item());
        if (!kind.usable()) {
            removeSynthesisSelectionAndRestore(player);
            synthesisPreviews.put(player.getUniqueId(), new SynthesisPreview(selection.item(), kind));
            GuiSound.DENY.play(player);
            sendMaterialFailure(player, kind);
            openSynthesis(player, session, entry.bindingId(), holder.pageIndex());
            return;
        }
        UUID playerId = player.getUniqueId();
        UUID operationToken = UUID.randomUUID();
        if (savingSessions.putIfAbsent(playerId, operationToken) != null) {
            GuiSound.DENY.play(player);
            return;
        }
        failSynthesis(
            player,
            session,
            entry.bindingId(),
            holder.pageIndex(),
            operationToken,
            new IllegalStateException("Sigil attachment requires a SIGIL_ATTACH orb")
        );
    }

    private void completeSynthesis(
        Player player,
        SkillBindSession session,
        int returnPage,
        LearnedSkillInstance updated,
        UUID operationToken
    ) {
        UUID playerId = player.getUniqueId();
        if (!savingSessions.remove(playerId, operationToken)) return;
        removeSynthesisSelection(player);
        synthesisPreviews.remove(playerId);
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null || sessions.get(playerId) != session) return;
        inventoryService.applyInventoriesToGui(astPlayer);
        passiveSkillService.markDirty(astPlayer);
        SkillManagerEntry updatedEntry = entry(astPlayer, updated.getLearnedSkillId().toString());
        GuiSound.UPGRADE.play(player);
        if (updatedEntry != null && canOpenSynthesis(updatedEntry)) {
            openSynthesis(player, session, updatedEntry.bindingId(), returnPage);
        } else {
            openMain(player, session, returnPage);
        }
    }

    private void failSynthesis(
        Player player,
        SkillBindSession session,
        String learnedSkillId,
        int returnPage,
        UUID operationToken,
        @Nullable Throwable error
    ) {
        UUID playerId = player.getUniqueId();
        if (!savingSessions.remove(playerId, operationToken) || sessions.get(playerId) != session) return;
        removeSynthesisSelectionAndRestore(player);
        synthesisPreviews.remove(playerId);
        GuiSound.DENY.play(player);
        PlayerMessageService.getInstance().send(player, mutationFailureMessage(error));
        openSynthesis(player, session, learnedSkillId, returnPage);
    }

    private boolean canOpenSynthesis(SkillManagerEntry entry) {
        return SkillSynthesisMaterialEligibility.canOpenSynthesis(entry);
    }

    private boolean canBindToSelected(SkillBindSession session, SkillManagerEntry entry) {
        SkillBindType selected = session.selectedBindType();
        if (selected == null) return false;
        if (selected == SkillBindType.PASSIVE) {
            return entry.definition().getKind() == SkillKind.PASSIVE
                && entry.definition().getPassiveBindRequired()
                && !session.isBound(SkillBindType.PASSIVE, entry.bindingId());
        }
        return entry.definition().getKind() != SkillKind.PASSIVE;
    }

    private boolean isSelectedSlotCurrentlyEnabled(AstPlayer player, SkillBindSession session) {
        SkillBindType selected = session.selectedBindType();
        if (selected == null || selected == SkillBindType.LEFT_CLICK) {
            return selected != null;
        }
        return selected == SkillBindType.PASSIVE
            ? session.selectedBindSlotIndex() < passiveSkillService.activePassiveSlotCount(player)
            : session.selectedBindSlotIndex() < session.activeSlotCount();
    }

    /** 既存の超過バインド維持と解除だけを許可し、新規設定・置換を元へ戻します。 */
    private boolean restoreInvalidPassiveOverflowChanges(AstPlayer player, SkillBindSession session) {
        int enabledSlots = passiveSkillService.activePassiveSlotCount(player);
        List<String> persisted = session.selectedPreset().getPassiveSkillSlots();
        boolean restored = false;
        for (int index = enabledSlots; index < SkillBindPreset.PASSIVE_SLOT_COUNT; index++) {
            String before = persisted.get(index);
            String draft = session.passiveDraft().get(index);
            if (draft != null && !Objects.equals(before, draft)) {
                session.setSlot(SkillBindType.PASSIVE, index, before);
                restored = true;
            }
        }
        return restored;
    }

    private void handlePresetClick(Player player, SkillBindSession session, int presetIndex, int page) {
        if (!session.presets().get(presetIndex - 1).isUnlocked()) {
            GuiSound.DENY.play(player);
            return;
        }
        if (presetIndex == session.selectedPresetIndex()) return;
        if (session.isDirty()) {
            openConfirm(
                player, session, ACTION_SWITCH_PRESET, presetIndex, page,
                Component.text("変更を破棄してプリセットを切り替えますか", NamedTextColor.YELLOW)
            );
            return;
        }
        switchPreset(player, session, presetIndex, page);
    }

    private void switchPreset(Player player, SkillBindSession session, int presetIndex, int page) {
        session.loadPreset(presetIndex);
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer != null) {
            presetService.selectPreset(astPlayer.getAccount().getUuid(), presetIndex);
            plugin.getGuideService().reconcileSkillManagerProgress(astPlayer);
            passiveSkillService.reconcileNow(astPlayer);
            inventoryService.refreshManagedInventoryUi(astPlayer);
            PlayerMessageService.getInstance().send(astPlayer, PlayerMsgId.P_5808, presetIndex);
        }
        GuiSound.TOGGLE.play(player);
        openMain(player, session, page);
    }

    private void handleConfirmClick(Player player, SkillBindInventoryHolder holder, int slot) {
        SkillBindSession session = sessions.get(player.getUniqueId());
        if (session == null) {
            restoreAndClose(player);
            return;
        }
        if (slot == ConfirmDialogView.CANCEL_SLOT) {
            GuiSound.SELECT.play(player);
            openMain(player, session, holder.pageIndex());
            return;
        }
        if (slot != ConfirmDialogView.CONFIRM_SLOT) return;
        GuiSound.CONFIRM.play(player);
        switch (holder.action()) {
            case ACTION_SWITCH_PRESET -> switchPreset(player, session, holder.pendingPresetIndex(), holder.pageIndex());
            case ACTION_BACK -> returnToPrevious(player);
            case ACTION_CLOSE -> restoreAndClose(player);
            default -> openMain(player, session, holder.pageIndex());
        }
    }

    private void saveCurrentPreset(Player player, SkillBindSession session, int page) {
        saveCurrentPreset(player, session, page, null);
    }

    private void saveCurrentPreset(
        Player player,
        SkillBindSession session,
        int page,
        @Nullable String skillBoundId
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null || !session.selectedPreset().isUnlocked()) return;
        if (restoreInvalidPassiveOverflowChanges(astPlayer, session)) {
            session.clearSelectedBindSlot();
            GuiSound.DENY.play(player);
            openMain(player, session, page);
            return;
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        int presetIndex = session.selectedPresetIndex();
        List<String> active = new ArrayList<>(session.activeDraft());
        String left = session.leftClickDraft();
        List<String> passive = new ArrayList<>(session.passiveDraft());
        UUID playerId = player.getUniqueId();
        UUID operationToken = UUID.randomUUID();
        if (savingSessions.putIfAbsent(playerId, operationToken) != null) {
            GuiSound.DENY.play(player);
            return;
        }
        boolean scheduled = presetService.saveAsync(
            accountId, presetIndex, active, left, passive, accountId,
            saved -> {
                if (!savingSessions.remove(playerId, operationToken) || sessions.get(playerId) != session) return;
                if (session.selectedPresetIndex() != presetIndex
                    || !session.activeDraft().equals(active)
                    || !Objects.equals(session.leftClickDraft(), left)
                    || !session.passiveDraft().equals(passive)) return;
                session.replaceSelectedPreset(saved);
                AstPlayer current = AstPlayerCache.get(player);
                if (current != null) {
                    passiveSkillService.reconcileNow(current);
                    inventoryService.refreshManagedInventoryUi(current);
                    if (skillBoundId != null) {
                        skillBoundListener.accept(current, skillBoundId);
                    }
                    plugin.getGuideService().reconcileFourthChapterSkillProgress(current, true);
                }
                if (!isSkillManagerVisible(player)) return;
                openMain(player, session, page);
            },
            () -> {
                if (!savingSessions.remove(playerId, operationToken) || sessions.get(playerId) != session) return;
                if (!isSkillManagerVisible(player)) return;
                GuiSound.DENY.play(player);
                PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5849);
            }
        );
        if (!scheduled) {
            if (savingSessions.remove(playerId, operationToken)) GuiSound.DENY.play(player);
        }
    }

    private List<SkillManagerEntry> visibleEntries(AstPlayer player, SkillBindSession session) {
        return allEntries(player).stream()
            .filter(entry -> {
                SkillBindType selected = session.selectedBindType();
                if (selected == null) {
                    return true;
                }
                if (selected == SkillBindType.PASSIVE) {
                    return entry.definition().getKind() == SkillKind.PASSIVE
                        && entry.definition().getPassiveBindRequired()
                        && !session.isBound(SkillBindType.PASSIVE, entry.bindingId());
                }
                return entry.definition().getKind() != SkillKind.PASSIVE;
            })
            .toList();
    }

    private List<SkillManagerEntry> allEntries(AstPlayer player) {
        List<SkillManagerEntry> result = new ArrayList<>();
        for (LearnedSkillInstance learned : ownershipService.learnedSkills(player)) {
            SkillDefinition base = skillService.registry().getDefinition(learned.getSkillId());
            if (base == null) continue;
            ResolvedLearnedSkill resolved = skillService.resolveLearnedSkill(learned);
            boolean permitted = permissionService.isPermitted(player, learned.getSkillId());
            result.add(resolved == null
                ? new SkillManagerEntry(learned, base, permitted)
                : new SkillManagerEntry(learned, resolved.definition(), permitted, resolved));
        }
        result.sort(Comparator
            .comparing((SkillManagerEntry entry) -> !entry.permitted())
            .thenComparing(entry -> entry.definition().getId())
            .thenComparing(entry -> entry.learnedSkill().getCreatedAt(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(entry -> entry.learnedSkill().getLearnedSkillId()));
        return result;
    }

    private @Nullable SkillManagerEntry entry(AstPlayer player, String learnedSkillId) {
        if (learnedSkillId == null || learnedSkillId.isBlank()) return null;
        LearnedSkillInstance learned = ownershipService.findInstance(player, learnedSkillId);
        if (learned == null) return null;
        SkillDefinition base = skillService.registry().getDefinition(learned.getSkillId());
        if (base == null) return null;
        ResolvedLearnedSkill resolved = skillService.resolveLearnedSkill(learned);
        boolean permitted = permissionService.isPermitted(player, learned.getSkillId());
        return resolved == null
            ? new SkillManagerEntry(learned, base, permitted)
            : new SkillManagerEntry(learned, resolved.definition(), permitted, resolved);
    }

    /** 一覧を開き、表示予約中に強化結果が届いた場合は同じ一覧を再描画します。 */
    private void openMain(Player player, SkillBindSession session, int page) {
        long levelUpRevision = session.levelUpResultRevision();
        Inventory inventory = createMainInventory(player, session, page);
        if (inventory != null) {
            GuiOpenSupport.open(player, inventory, () -> {
                if (session.levelUpResultRevision() != levelUpRevision) refreshOpenMain(player, session);
            });
        }
    }

    /**
     * 開いている編集一覧の中身を変え、そのページと編集状態を維持します。
     * @param player 強化したプレイヤー
     * @param session 強化を開始した編集セッション
     */
    private void refreshOpenMain(Player player, SkillBindSession session) {
        if (!player.isOnline() || sessions.get(player.getUniqueId()) != session) return;
        Inventory active = player.getOpenInventory().getTopInventory();
        SkillBindInventoryHolder holder = gui.holder(active);
        if (holder == null || holder.screen() != SkillBindScreen.MAIN
            || holder.selectedPresetIndex() != session.selectedPresetIndex()) return;
        Inventory latest = createMainInventory(player, session, holder.pageIndex());
        SkillBindInventoryHolder latestHolder = gui.holder(latest);
        if (latestHolder == null || latestHolder.pageIndex() != holder.pageIndex()) return;
        active.setContents(latest.getContents());
        holder.renderPlayerInventory(player);
    }

    /** 通常プレイモードの場合だけ、下段 PlayerInventory のスキル設定を再描画します。 */
    private void renderPlayerInventorySettings(@NotNull Player player, @NotNull SkillBindSession session) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) {
            return;
        }
        Map<String, SkillManagerEntry> entries = new LinkedHashMap<>();
        for (SkillManagerEntry entry : allEntries(astPlayer)) {
            entries.put(entry.bindingId(), entry);
        }
        gui.renderPlayerInventorySettings(player.getInventory(), session, entries,
            permittedSkillDefinitions(astPlayer), passiveSkillService.activePassiveSlotCount(astPlayer));
        player.updateInventory();
    }


    private void handlePlayerInventorySettingsClick(
        @NotNull Player player,
        @NotNull SkillBindSession session,
        int page,
        @NotNull InventoryClickEvent event
    ) {
        if (!event.isLeftClick()) {
            GuiSound.DENY.play(player);
            return;
        }
        int slot = event.getSlot();
        if (slot >= 0 && slot < SkillBindPreset.PRESET_COUNT) {
            handlePresetClick(player, session, slot + 1, page);
            return;
        }
        if (slot == SkillBindGui.PLAYER_INVENTORY_LEFT_CLICK_SLOT) {
            handleBindSlotClick(player, session, SkillBindType.LEFT_CLICK, 0, page, 1);
            return;
        }
        if (slot == SkillBindGui.PLAYER_INVENTORY_NORMAL_ATTACK_SLOT) {
            SkillBindType selected = session.selectedBindType();
            if (selected != SkillBindType.ACTIVE && selected != SkillBindType.LEFT_CLICK) {
                GuiSound.DENY.play(player);
                return;
            }
            session.setSlot(selected, session.selectedBindSlotIndex(), SkillBindPreset.WEAPON_NORMAL_ATTACK_BINDING_ID);
            session.clearSelectedBindSlot();
            GuiSound.SELECT.play(player);
            saveCurrentPreset(player, session, page);
            return;
        }
        if (slot == SkillBindGui.PLAYER_INVENTORY_PASSIVE_PREVIOUS_SLOT) {
            session.movePassiveSlotOffset(-1, SkillBindGui.PLAYER_INVENTORY_VISIBLE_BIND_SLOT_COUNT);
            renderPlayerInventorySettings(player, session);
            GuiSound.PAGE.play(player);
            return;
        }
        if (slot == SkillBindGui.PLAYER_INVENTORY_PASSIVE_NEXT_SLOT) {
            session.movePassiveSlotOffset(1, SkillBindGui.PLAYER_INVENTORY_VISIBLE_BIND_SLOT_COUNT);
            renderPlayerInventorySettings(player, session);
            GuiSound.PAGE.play(player);
            return;
        }
        if (slot >= SkillBindGui.PLAYER_INVENTORY_PASSIVE_SLOT_START
            && slot < SkillBindGui.PLAYER_INVENTORY_PASSIVE_SLOT_START + SkillBindGui.PLAYER_INVENTORY_VISIBLE_BIND_SLOT_COUNT) {
            handleBindSlotClick(player, session, SkillBindType.PASSIVE,
                session.passiveSlotOffset() + slot - SkillBindGui.PLAYER_INVENTORY_PASSIVE_SLOT_START,
                page, passiveSkillService.activePassiveSlotCount(AstPlayerCache.get(player)));
            return;
        }
        if (slot == SkillBindGui.PLAYER_INVENTORY_ACTIVE_PREVIOUS_SLOT) {
            session.moveActiveSlotOffset(-1, SkillBindGui.PLAYER_INVENTORY_VISIBLE_BIND_SLOT_COUNT);
            renderPlayerInventorySettings(player, session);
            GuiSound.PAGE.play(player);
            return;
        }
        if (slot == SkillBindGui.PLAYER_INVENTORY_ACTIVE_NEXT_SLOT) {
            session.moveActiveSlotOffset(1, SkillBindGui.PLAYER_INVENTORY_VISIBLE_BIND_SLOT_COUNT);
            renderPlayerInventorySettings(player, session);
            GuiSound.PAGE.play(player);
            return;
        }
        if (slot >= SkillBindGui.PLAYER_INVENTORY_ACTIVE_SLOT_START
            && slot < SkillBindGui.PLAYER_INVENTORY_ACTIVE_SLOT_START + SkillBindGui.PLAYER_INVENTORY_VISIBLE_BIND_SLOT_COUNT) {
            handleBindSlotClick(player, session, SkillBindType.ACTIVE,
                session.activeSlotOffset() + slot - SkillBindGui.PLAYER_INVENTORY_ACTIVE_SLOT_START,
                page, session.activeSlotCount());
            return;
        }
        GuiSound.DENY.play(player);
    }

    /** 現在のPLAYERモードを検証する詳細画面表示へ委譲します。 */
    private void openDetail(
        @NotNull Player player,
        @NotNull SkillBindSession session,
        @NotNull SkillManagerEntry entry,
        int returnPage
    ) {
        openDetail(player, session, entry, returnPage, false);
    }

    /** 通常プレイモードの場合だけ、非同期操作後を含むスキル詳細画面を表示します。 */
    private void openDetail(
        @NotNull Player player,
        @NotNull SkillBindSession session,
        @NotNull SkillManagerEntry entry,
        int returnPage,
        boolean mutationInProgress
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) return;
        Inventory inventory = gui.createDetailInventory(
            session,
            entry,
            returnPage,
            mutationInProgress,
            permissionService.permittedSkillIds(astPlayer),
            passiveSkillService.activePassiveSlotCount(astPlayer)
        );
        if (inventory != null) {
            GuiOpenSupport.open(player, inventory);
        }
    }

    /** 通常プレイモードのプレイヤーだけへ、下段設定を持つメイン画面を生成します。 */
    private @Nullable Inventory createMainInventory(Player player, SkillBindSession session, int page) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) return null;
        List<SkillManagerEntry> visible = visibleEntries(astPlayer, session);
        return gui.createMainInventory(
            session,
            visible,
            visibleUnlearnedDefinitions(astPlayer, session),
            permittedSkillDefinitions(astPlayer),
            passiveSkillService.activePassiveSlotCount(astPlayer),
            page,
            viewer -> renderPlayerInventorySettings(viewer, session)
        );
    }

    /** 未習得の許可済みスキルを取得し、編集セッションがある場合だけ選択枠で絞ります。 */
    private List<SkillDefinition> visibleUnlearnedDefinitions(@NotNull AstPlayer player, @Nullable SkillBindSession session) {
        Set<String> learnedIds = ownershipService.learnedSkills(player).stream()
            .map(learned -> learned.getSkillId().toLowerCase(java.util.Locale.ROOT))
            .collect(java.util.stream.Collectors.toSet());
        return permittedSkillDefinitions(player).stream()
            .filter(definition -> !learnedIds.contains(definition.getId().toLowerCase(java.util.Locale.ROOT)))
            .filter(definition -> {
                SkillBindType selected = session == null ? null : session.selectedBindType();
                if (selected == null) return true;
                return selected == SkillBindType.PASSIVE
                    ? definition.getKind() == SkillKind.PASSIVE && definition.getPassiveBindRequired()
                    : definition.getKind() != SkillKind.PASSIVE;
            })
            .toList();
    }

    /** 初回習得のクリックを処理し、所持済みなら一覧を最新状態で描画します。 */
    private void learnFromManager(Player player, SkillBindSession session, int page, String skillId) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer != null && ownershipService.owns(astPlayer, skillId)) {
            GuiSound.DENY.play(player);
            openMain(player, session, page);
            return;
        }
        if (astPlayer == null || !permissionService.isPermitted(astPlayer, skillId)) { GuiSound.DENY.play(player); return; }
        SkillDefinition definition = skillService.registry().getDefinition(skillId);
        if (definition == null) { GuiSound.DENY.play(player); return; }
        UUID playerId = player.getUniqueId();
        session.setProcessingSkillId(skillId);
        Map<UUID, Long> requiredPayments = requiredItemPayments(astPlayer, definition.getLearnRequiredItems());
        if (requiredPayments == null) {
            session.clearProcessingSkill();
            GuiSound.DENY.play(player);
            return;
        }
        boolean scheduled = learnedSkillService.learnFromManagerWithPaymentsAsync(astPlayer.getAccount().getUuid(), skillId,
            astPlayer.getAccount().getUuid(), requiredPayments, learned -> {
                session.clearProcessingSkill();
                AstPlayer current = currentPlayer(astPlayer);
                if (current == null) return;
                plugin.getGuideService().recordConditionSilently(current, GuideConditionType.SKILL_LEARNED, skillId);
                plugin.getGuideService().reconcileSkillManagerProgress(current);
                passiveSkillService.markDirty(current);
                inventoryService.refreshManagedInventoryUi(current);
                if (sessions.get(playerId) != session) return;
                GuiSound.SUCCESS.play(current.getBukkit()); openMain(current.getBukkit(), session, page);
            },
            error -> {
                session.clearProcessingSkill();
                AstPlayer current = currentPlayer(astPlayer);
                if (current == null || !player.isOnline()) return;
                GuiSound.DENY.play(player);
                PlayerMessageService.getInstance().send(player, mutationFailureMessage(error));
                if (sessions.get(playerId) != session) return;
                openMain(player, session, page);
            },
            () -> markSkillMutationPending(player, session)
        );
        if (!scheduled) {
            session.clearProcessingSkill();
            GuiSound.DENY.play(player);
            return;
        }
        if (sessions.get(playerId) == session && session.processingSkillId() != null) {
            openMain(player, session, page);
        }
    }

    /** 詳細画面から強化を受け付け、同じ画面を見ている間だけ完了結果を描画します。 */
    private boolean levelUpFromManager(
        Player player,
        SkillBindSession session,
        int page,
        SkillManagerEntry entry
    ) {
        if (entry.learnedSkill().getLevel() >= entry.definition().getMaxLevel()) {
            GuiSound.DENY.play(player);
            return false;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            GuiSound.DENY.play(player);
            return false;
        }
        long detailViewRevision = session.detailViewRevision();
        String bindingId = entry.bindingId();
        Map<UUID, Long> requiredPayments = requiredItemPayments(
            astPlayer,
            entry.definition().getLevelUpRequiredItems()
        );
        if (requiredPayments == null) {
            GuiSound.DENY.play(player);
            return false;
        }
        boolean scheduled = learnedSkillService.levelUpFromManagerWithPaymentsAsync(astPlayer.getAccount().getUuid(),
             entry.learnedSkill().getLearnedSkillId(), astPlayer.getAccount().getUuid(),
             requiredPayments,
             updated -> {
                 AstPlayer current = currentPlayer(astPlayer);
                 if (current == null) return;
                 plugin.getGuideService().recordConditionSilently(current, GuideConditionType.SKILL_ENHANCED, entry.definition().getId());
                 passiveSkillService.markDirty(current);
                 inventoryService.refreshManagedInventoryUi(current);
                 if (sessions.get(player.getUniqueId()) != session) return;
                 session.markLevelUpResult();
                 refreshOpenMain(current.getBukkit(), session);
                 GuiSound.SUCCESS.play(current.getBukkit());
                if (!isCurrentLevelUpView(current.getBukkit(), session, detailViewRevision, page, bindingId)) return;
                SkillManagerEntry updatedEntry = entry(current, updated.getLearnedSkillId().toString());
                if (updatedEntry != null
                    && updatedEntry.learnedSkill().getLevel() < updatedEntry.definition().getMaxLevel()) {
                    openDetail(current.getBukkit(), session, updatedEntry, page);
                } else {
                    openMain(current.getBukkit(), session, page);
                }
             },
            error -> {
                AstPlayer current = currentPlayer(astPlayer);
                if (current == null || !player.isOnline()) return;
                GuiSound.DENY.play(player);
                PlayerMessageService.getInstance().send(player, mutationFailureMessage(error));
                if (sessions.get(player.getUniqueId()) != session) return;
                session.markLevelUpResult();
                refreshOpenMain(player, session);
                if (!isCurrentLevelUpView(player, session, detailViewRevision, page, bindingId)) return;
                SkillManagerEntry currentEntry = entry(current, bindingId);
                if (currentEntry != null) {
                    openDetail(player, session, currentEntry, page);
                } else {
                    openMain(player, session, page);
                }
            },
            () -> {
                if (isCurrentLevelUpView(player, session, detailViewRevision, page, bindingId)) {
                    markSkillMutationPending(player, session);
                }
            }
        );
        if (!scheduled) {
            GuiSound.DENY.play(player);
        }
        return scheduled;
    }

    /**
     * 強化を開始した訪問・習得個体を現在も表示しているか確認します。
     *
     * <p>「戻る」の遅延処理がまだ表示へ反映されていない間も、訪問番号で完了通知による上書きを防ぎます。</p>
     * @param player 強化を始めたプレイヤー
     * @param session 強化開始時の編集セッション
     * @param detailViewRevision 強化開始時の詳細画面の訪問番号
     * @param page 詳細画面が保持する一覧ページ
     * @param bindingId 強化対象の習得個体ID
     * @return 強化を始めた詳細画面を再描画してよい場合は true
     */
    private boolean isCurrentLevelUpView(
        Player player, SkillBindSession session, long detailViewRevision, int page, String bindingId
    ) {
        if (!player.isOnline() || sessions.get(player.getUniqueId()) != session
            || session.detailViewRevision() != detailViewRevision) return false;
        SkillBindInventoryHolder active = gui.holder(player.getOpenInventory().getTopInventory());
        return active != null && active.screen() == SkillBindScreen.DETAIL && active.pageIndex() == page
            && active.selectedPresetIndex() == session.selectedPresetIndex() && active.learnedSkillId().equals(bindingId);
    }

    private void markSkillMutationPending(
        @NotNull Player player,
        @NotNull SkillBindSession session
    ) {
        UUID playerId = player.getUniqueId();
        if (!sessions.remove(playerId, session)) return;
        if (player.isOnline()) {
            player.closeInventory();
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5874);
            GuiSound.DENY.play(player);
        }
    }

    /** 非同期操作の完了時に、同じアカウントで通常プレイ中のプレイヤーだけを返します。 */
    private @Nullable AstPlayer currentPlayer(@NotNull AstPlayer original) {
        AstPlayer current = AstPlayerCache.get(original.getBukkit());
        if (!AccountModeGuard.isGameplayPlayer(current)
            || !current.getAccount().getUuid().equals(original.getAccount().getUuid())) {
            return null;
        }
        return current;
    }

    /** 習得・レベルアップに必要な数量を、token所持時はSTORAGEも含めたentryごとの支払額へ割り当てます。 */
    private @Nullable Map<UUID, Long> requiredItemPayments(
        @NotNull AstPlayer player,
        @NotNull List<io.github.maaasu.astralRecord.feature.skill.model.SkillRequiredItemDefinition> requiredItems
    ) {
        Map<String, Long> requiredByItem = new LinkedHashMap<>();
        Map<String, ItemModel> itemById = new LinkedHashMap<>();
        try {
            for (io.github.maaasu.astralRecord.feature.skill.model.SkillRequiredItemDefinition cost : requiredItems) {
                if (cost.getAmount() <= 0 || cost.getItemId() == null || cost.getItemId().isBlank()) {
                    return null;
                }
                ItemModel item = plugin.getItemService().findLoadedById(cost.getItemId());
                if (item == null) {
                    return null;
                }
                String itemId = item.getId().trim().toLowerCase(java.util.Locale.ROOT);
                requiredByItem.merge(itemId, (long) cost.getAmount(), Math::addExact);
                itemById.putIfAbsent(itemId, item);
            }

            Map<UUID, Long> payments = new LinkedHashMap<>();
            for (Map.Entry<String, Long> requirement : requiredByItem.entrySet()) {
                ItemModel item = itemById.get(requirement.getKey());
                long remaining = requirement.getValue();
                List<InventoryEntryModel> candidates = inventoryService.hasStorageRemoteAccessToken(player.getAccount().getUuid())
                    ? inventoryService.getOwnedGameStackEntries(player, item.getCategory(), item.getId())
                    : inventoryService.getOwnedStackEntries(player, item.getCategory(), item.getId());
                for (InventoryEntryModel candidate : candidates) {
                    InventoryEntryModel owned = inventoryService.findOwnedGameEntryForSkillPayment(
                        player.getAccount().getUuid(), candidate.getInventoryEntryId());
                    if (owned == null) {
                        continue;
                    }
                    long alreadyAllocated = payments.getOrDefault(owned.getInventoryEntryId(), 0L);
                    long available = owned.getQuantity() - alreadyAllocated;
                    if (available <= 0L) {
                        continue;
                    }
                    long amount = Math.min(remaining, available);
                    payments.merge(owned.getInventoryEntryId(), amount, Math::addExact);
                    remaining -= amount;
                    if (remaining == 0L) {
                        break;
                    }
                }
                if (remaining > 0L) {
                    return null;
                }
            }
            return payments;
        } catch (ArithmeticException overflow) {
            return null;
        }
    }

    /**
     * 現在のクラスとスキルツリーで使用を許可された定義を GUI 表示順へ整えます。
     *
     * @param player 対象プレイヤー
     * @return 表示可能な使用許可スキル定義
     */
    private @NotNull List<SkillDefinition> permittedSkillDefinitions(@NotNull AstPlayer player) {
        return permissionService.permittedSkillIds(player).stream()
            .map(skillService.registry()::getDefinition)
            .filter(Objects::nonNull)
            .sorted(Comparator
                .comparing((SkillDefinition definition) ->
                    SkillPresentationUtil.plainName(definition, "未登録のスキル"))
                .thenComparing(SkillDefinition::getId))
            .toList();
    }

    private void openSynthesis(
        Player player,
        SkillBindSession session,
        String learnedSkillId,
        int returnPage
    ) {
        Inventory inventory = createSynthesisInventory(player, session, learnedSkillId, returnPage);
        if (inventory != null) {
            GuiOpenSupport.open(player, inventory);
        }
    }

    /** 通常プレイモードの場合だけ、スキル合成画面を生成します。 */
    private @Nullable Inventory createSynthesisInventory(
        Player player,
        SkillBindSession session,
        String learnedSkillId,
        int returnPage
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) return null;
        SkillManagerEntry entry = entry(astPlayer, learnedSkillId);
        if (entry == null) {
            removeSynthesisSelectionAndRestore(player);
            synthesisPreviews.remove(player.getUniqueId());
            return createMainInventory(player, session, returnPage);
        }
        SynthesisSelection selection = synthesisSelections.get(player.getUniqueId());
        SynthesisPreview preview = selection == null ? synthesisPreviews.get(player.getUniqueId()) : null;
        ItemModel material = selection != null ? selection.item() : preview == null ? null : preview.item();
        MaterialKind materialKind = selection != null
            ? SkillSynthesisMaterialEligibility.resolve(entry, selection.item())
            : preview == null ? MaterialKind.NONE : preview.kind();
        return gui.createSynthesisInventory(
            session.selectedPresetIndex(),
            returnPage,
            entry,
            material,
            materialKind,
            selection != null,
            permissionService.permittedSkillIds(astPlayer)
        );
    }

    /** 通常プレイモードと同じ編集セッションが有効な間だけ、保存待ち画面を再生成します。 */
    private @Nullable Inventory createSavingReopenInventory(
        @NotNull Player player,
        @NotNull SkillBindSession session,
        @NotNull SkillBindInventoryHolder closedHolder
    ) {
        if (!AccountModeGuard.isGameplayPlayer(player) || sessions.get(player.getUniqueId()) != session) {
            return null;
        }
        if (closedHolder.screen() == SkillBindScreen.SYNTHESIS) {
            return createSynthesisInventory(player, session, closedHolder.learnedSkillId(), closedHolder.pageIndex());
        }
        return createMainInventory(player, session, closedHolder.pageIndex());
    }

    /** 通常プレイモードと同じ編集セッションが有効な間だけ、未保存変更の破棄確認を生成します。 */
    private @Nullable Inventory createDiscardCloseConfirmInventory(
        @NotNull Player player,
        @NotNull SkillBindSession session,
        @NotNull SkillBindInventoryHolder closedHolder
    ) {
        if (!AccountModeGuard.isGameplayPlayer(player)
            || sessions.get(player.getUniqueId()) != session || !session.isDirty()) {
            return null;
        }
        return gui.createConfirmInventory(
            session.selectedPresetIndex(),
            closedHolder.screen() == SkillBindScreen.MAIN ? closedHolder.pageIndex() : session.performanceReturnPage(),
            ACTION_CLOSE,
            -1,
            Component.text("変更を破棄して閉じますか", NamedTextColor.YELLOW)
        );
    }

    private boolean isSkillManagerVisible(@NotNull Player player) {
        return gui.isInventory(player.getOpenInventory().getTopInventory());
    }

    private void openConfirm(
        Player player,
        SkillBindSession session,
        String action,
        int pending,
        int page,
        Component message
    ) {
        gui.openConfirm(player, session.selectedPresetIndex(), page, action, pending, message);
        GuiSound.CONFIRM.play(player);
    }

    private void returnToPrevious(Player player) {
        if (plugin.getGuiNavigationService().openPrevious(player, () -> {
            sessions.remove(player.getUniqueId());
            removeSynthesisSelectionAndRestore(player);
            restorePlayerInventory(player);
        })) {
            GuiSound.SELECT.play(player);
            return;
        }
        player.closeInventory();
    }

    private void restoreAndClose(Player player) {
        player.closeInventory();
    }

    private void restorePlayerInventory(Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer != null) inventoryService.applyInventoriesToGui(astPlayer);
        player.updateInventory();
    }

    private void removeSynthesisSelectionAndRestore(@NotNull Player player) {
        synthesisPreviews.remove(player.getUniqueId());
        if (removeSynthesisSelection(player)) {
            restorePlayerInventory(player);
        }
    }

    private boolean removeSynthesisSelection(@NotNull Player player) {
        SynthesisSelection selection = synthesisSelections.remove(player.getUniqueId());
        if (selection == null) {
            return false;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer != null) {
            inventoryService.restoreHiddenEntryToGui(astPlayer, selection.inventoryEntryId());
        }
        return true;
    }

    private void sendMaterialFailure(@NotNull Player player, @NotNull MaterialKind kind) {
        PlayerMsgId messageId = switch (kind) {
            case SIGIL_NOT_ALLOWED -> PlayerMsgId.P_5859;
            case NO_SIGIL_SLOT -> PlayerMsgId.P_5860;
            case DUPLICATE_SIGIL_GROUP -> PlayerMsgId.P_5861;
            case NONE -> PlayerMsgId.P_5862;
            case SIGIL -> null;
        };
        if (messageId != null) {
            PlayerMessageService.getInstance().send(player, messageId);
        }
    }

    private PlayerMsgId mutationFailureMessage(@Nullable Throwable error) {
        return PlayerMsgId.P_5864;
    }

    private record SynthesisSelection(
        @NotNull UUID accountId,
        @NotNull UUID inventoryEntryId,
        @NotNull ItemModel item
    ) {
    }

    private record SynthesisPreview(@NotNull ItemModel item, @NotNull MaterialKind kind) {
    }
}
