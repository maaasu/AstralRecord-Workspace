package io.github.maaasu.astralRecord.feature.skill.service;

import io.github.maaasu.astralRecord.feature.item.view.ItemLoreReference;
import io.github.maaasu.astralRecord.shared.gui.GuiResourcePackTitle;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryEntryModel;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.model.ItemOrbEffectType;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillLore;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillSigilOrbGuiHolder;
import io.github.maaasu.astralRecord.feature.skill.model.LearnedSkillInstance;
import io.github.maaasu.astralRecord.feature.skill.model.LearnedSkillSigil;
import io.github.maaasu.astralRecord.feature.skill.model.PlayerSkillCaster;
import io.github.maaasu.astralRecord.feature.skill.model.ResolvedLearnedSkill;
import io.github.maaasu.astralRecord.feature.skill.model.SkillResourceType;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.feature.skill.model.SkillDefinition;
import io.github.maaasu.astralRecord.feature.skill.service.SkillSynthesisMaterialEligibility.MaterialKind;
import io.github.maaasu.astralRecord.infrastructure.util.MaterialNameResolver;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * シジル用オーブから、習得済みスキル一覧・装着・脱着 GUI を提供します。
 *
 * <p>装着・脱着の成立時は、起点オーブを1個消費します。装着時は選択した SIGIL item IDから
 * 通常アイテム共通消費順で解決したentryも API が消費し、
 * 脱着時は API が返却した entry を {@link LearnedSkillService} がローカル所持品へ同期します。</p>
 */
public final class SkillSigilOrbService {
    private static final int LIST_CONTENT_SIZE = 45;
    private static final int PREVIOUS_PAGE_SLOT = 45;
    private static final int INFO_SLOT = 49;
    private static final int NEXT_PAGE_SLOT = 53;
    private static final int TARGET_SLOT = 10;
    private static final int SELECTION_SLOT = 13;
    private static final int RESULT_SLOT = 16;
    private static final int BACK_SLOT = 22;
    private static final int RETURN_SLOT = 25;
    private static final int DETACH_SELECTION_SIZE = 18;
    private static final int DETACH_PREVIOUS_SLOT = 18;
    private static final int DETACH_NEXT_SLOT = 26;
    private static final Material DEFAULT_SKILL_ICON = Material.BOOK;

    private final Plugin plugin;
    private final InventoryService inventoryService;
    private final ItemService itemService;
    private final ItemStackFactory itemStackFactory;
    private final SkillService skillService;
    private final LearnedSkillService learnedSkillService;
    private final PassiveSkillService passiveSkillService;
    private @Nullable SkillPermissionService skillPermissionService;
    private final InventoryOpener inventoryOpener;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private @NotNull BiConsumer<AstPlayer, String> useSuccessListener = (player, orbItemId) -> { };

    public SkillSigilOrbService(
        @NotNull Plugin plugin,
        @NotNull InventoryService inventoryService,
        @NotNull ItemService itemService,
        @NotNull ItemStackFactory itemStackFactory,
        @NotNull SkillService skillService,
        @NotNull LearnedSkillService learnedSkillService,
        @NotNull PassiveSkillService passiveSkillService
    ) {
        this(
            plugin,
            inventoryService,
            itemService,
            itemStackFactory,
            skillService,
            learnedSkillService,
            passiveSkillService,
            GuiOpenSupport::open
        );
    }

    SkillSigilOrbService(
        @NotNull Plugin plugin,
        @NotNull InventoryService inventoryService,
        @NotNull ItemService itemService,
        @NotNull ItemStackFactory itemStackFactory,
        @NotNull SkillService skillService,
        @NotNull LearnedSkillService learnedSkillService,
        @NotNull PassiveSkillService passiveSkillService,
        @NotNull InventoryOpener inventoryOpener
    ) {
        this.plugin = plugin;
        this.inventoryService = inventoryService;
        this.itemService = itemService;
        this.itemStackFactory = itemStackFactory;
        this.skillService = skillService;
        this.learnedSkillService = learnedSkillService;
        this.passiveSkillService = passiveSkillService;
        this.inventoryOpener = inventoryOpener;
    }

    /**
     * シジル用オーブ操作が成功した後の通知先を設定します。
     *
     * @param listener 操作プレイヤーと使用したオーブ item ID を受け取る通知先
     */
    public void setUseSuccessListener(@NotNull BiConsumer<AstPlayer, String> listener) {
        this.useSuccessListener = listener;
    }

    /**
     * 条件付きスキル説明の表示に使う使用許可サービスを設定します。
     *
     * @param skillPermissionService 現在のクラスとスキルツリーに基づく使用許可サービス
     */
    public void setSkillPermissionService(@NotNull SkillPermissionService skillPermissionService) {
        this.skillPermissionService = skillPermissionService;
    }

    /**
     * 通常プレイモードの場合だけ、シジル用オーブ操作を開始します。
     *
     * @param player 操作プレイヤー
     * @param astPlayer ロード済みプレイヤー状態
     * @param orbModel 選択したオーブのマスタ。消費元entryはitem IDの共通順で解決する
     * @param returnToOrbListOnFailure 対象がない場合にオーブ一覧へ戻すか
     * @param openOrbList オーブ一覧へ戻る処理
     */
    public void start(
        @NotNull Player player,
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel orbModel,
        boolean returnToOrbListOnFailure,
        @NotNull Runnable openOrbList
    ) {
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) {
            return;
        }
        ItemOrbEffectType type = effectType(orbModel);
        if (type != ItemOrbEffectType.SIGIL_ATTACH && type != ItemOrbEffectType.SIGIL_DETACH) {
            GuiSound.DENY.play(player);
            return;
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        InventoryEntryModel orbEntry = resolveOrbEntryForConsumption(accountId, orbModel.getId(), type);
        if (orbEntry == null) {
            GuiSound.DENY.play(player);
            return;
        }
        Session previous = sessions.get(player.getUniqueId());
        if ((previous != null && previous.locked) || learnedSkillService.hasMutationInProgress(accountId)) {
            GuiSound.DENY.play(player);
            return;
        }
        removeSession(player.getUniqueId());
        Session session = new Session(
            player,
            astPlayer,
            accountId,
            UUID.randomUUID(),
            orbEntry.getInventoryEntryId(),
            orbModel.getId(),
            type,
            openOrbList
        );
        sessions.put(player.getUniqueId(), session);
        List<SkillTarget> candidates = collectCandidates(session);
        if (candidates.isEmpty()) {
            sessions.remove(player.getUniqueId(), session);
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5872);
            GuiSound.DENY.play(player);
            if (returnToOrbListOnFailure) openOrbList.run();
            return;
        }
        openList(session, candidates, false);
    }

    /**
     * 指定インベントリがシジルオーブ専用GUIかを判定します。
     *
     * @param inventory 判定対象。未表示の場合は {@code null}
     * @return 専用holderを持つ場合は {@code true}
     */
    public boolean isSkillSigilInventory(@Nullable Inventory inventory) {
        return inventory != null && inventory.getHolder() instanceof SkillSigilOrbGuiHolder;
    }

    /**
     * 通常プレイモードで、プレイヤーのシジル操作がAPI処理中かを判定します。
     *
     * @param player 判定対象プレイヤー
     * @return 現在のPLAYERモードで操作をロックしている場合は {@code true}
     */
    public boolean isLocked(@NotNull Player player) {
        Session session = sessions.get(player.getUniqueId());
        return session != null && isGameplaySession(session) && session.locked;
    }

    /**
     * シジルオーブGUIのクリックを処理し、対象・素材選択またはAPI操作へ進めます。
     * 通常プレイモード以外では操作せずGUIを閉じます。
     *
     * @param event 対象GUIのクリックイベント
     */
    public void handleGuiClick(@NotNull InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }
        if (!AccountModeGuard.isGameplayPlayer(player)) {
            event.setCancelled(true);
            player.closeInventory();
            return;
        }
        Session session = currentSession(player, event.getView().getTopInventory());
        if (session == null) {
            event.setCancelled(true);
            return;
        }
        if (event.getClickedInventory() instanceof PlayerInventory) {
            if (session.locked || session.transitioning) {
                event.setCancelled(true);
                GuiSound.DENY.play(player);
                return;
            }
            if (HotbarShortcutClickSupport.handleInventoryControlClick(event, player, inventoryService)) return;
            if (event.getSlot() >= 0 && event.getSlot() <= 8
                && HotbarShortcutClickSupport.handle(event, player, inventoryService)) return;
            event.setCancelled(true);
            if (session.screen == SkillSigilOrbGuiHolder.Screen.ATTACH && event.getClick() == ClickType.LEFT) {
                selectAttachMaterial(event, session);
            } else {
                GuiSound.DENY.play(player);
            }
            return;
        }
        event.setCancelled(true);
        if (session.locked || session.transitioning || event.getClick() != ClickType.LEFT) {
            GuiSound.DENY.play(player);
            return;
        }
        switch (session.screen) {
            case LIST -> handleListClick(event.getRawSlot(), session);
            case ATTACH, DETACH -> handleOperationClick(event.getRawSlot(), session);
            case DETACH_SELECT -> handleDetachSelectionClick(event.getRawSlot(), session);
        }
    }

    /**
     * シジルオーブGUI上のドラッグを拒否します。
     *
     * @param event 対象GUIのドラッグイベント
     */
    public void handleGuiDrag(@NotNull InventoryDragEvent event) {
        if (isSkillSigilInventory(event.getView().getTopInventory())) event.setCancelled(true);
    }

    /**
     * API処理中のhotbar持ち替えを拒否します。
     *
     * @param event hotbar持ち替えイベント
     * @return ロック中として拒否した場合は {@code true}
     */
    public boolean handleHeldChange(@NotNull PlayerItemHeldEvent event) {
        if (!isLocked(event.getPlayer())) return false;
        event.setCancelled(true);
        return true;
    }

    /**
     * GUI終了時にセッションを破棄し、API処理中の手動closeだけ再表示します。
     * 通常プレイモード以外では再表示しません。開始済みの保存処理は継続します。
     *
     * @param player 操作プレイヤー
     * @param closedInventory 閉じられたトップインベントリ
     */
    public void handleClose(@NotNull Player player, @Nullable Inventory closedInventory) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || session.player != player || session.transitioning) return;
        if (closedInventory != null && closedInventory != session.inventory) return;
        if (session.locked && player.isOnline() && isGameplaySession(session)) {
            scheduleLockedReopen(session);
            return;
        }
        sessions.remove(player.getUniqueId(), session);
    }

    /**
     * プレイヤー保存・ログアウト前に対象セッションを破棄します。
     *
     * @param player 対象プレイヤー
     */
    public void prepareForPlayerSave(@NotNull Player player) {
        removeSession(player.getUniqueId());
    }

    /** Plugin停止前に全シジルオーブセッションを破棄します。 */
    public void prepareAllForShutdown() {
        for (UUID playerId : List.copyOf(sessions.keySet())) removeSession(playerId);
    }

    private void handleListClick(int slot, @NotNull Session session) {
        List<SkillTarget> candidates = collectCandidates(session);
        if (candidates.isEmpty()) {
            closeAndRemove(session);
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5872);
            GuiSound.DENY.play(session.player);
            return;
        }
        int pages = pageCount(candidates.size(), LIST_CONTENT_SIZE);
        if (slot == PREVIOUS_PAGE_SLOT) {
            if (session.page > 0) {
                session.page--;
                renderList(session, candidates);
                GuiSound.PAGE.play(session.player);
            } else GuiSound.DENY.play(session.player);
            return;
        }
        if (slot == NEXT_PAGE_SLOT) {
            if (session.page + 1 < pages) {
                session.page++;
                renderList(session, candidates);
                GuiSound.PAGE.play(session.player);
            } else GuiSound.DENY.play(session.player);
            return;
        }
        if (slot == INFO_SLOT) {
            sessions.remove(session.player.getUniqueId(), session);
            session.openOrbList.run();
            return;
        }
        UUID learnedSkillId = session.displayedTargets.get(slot);
        SkillTarget target = learnedSkillId == null ? null : findCandidate(session, learnedSkillId);
        if (target == null) {
            renderList(session, candidates);
            GuiSound.DENY.play(session.player);
            return;
        }
        openOperation(session, target);
    }

    private void handleOperationClick(int slot, @NotNull Session session) {
        SkillTarget target = currentTarget(session);
        if (target == null || resolveCurrentOrbEntry(session) == null) {
            closeAndRemove(session);
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5873);
            GuiSound.DENY.play(session.player);
            return;
        }
        if (slot == BACK_SLOT) {
            session.selectedSigilItemId = null;
            session.selectedLearnedSkillSigilId = null;
            openList(session, collectCandidates(session), true);
            return;
        }
        if (session.screen == SkillSigilOrbGuiHolder.Screen.ATTACH
            && slot == SELECTION_SLOT && session.selectedSigilItemId != null) {
            session.selectedSigilItemId = null;
            renderOperation(session, target);
            GuiSound.SELECT.play(session.player);
            return;
        }
        if (session.screen == SkillSigilOrbGuiHolder.Screen.DETACH && slot == SELECTION_SLOT) {
            openDetachSelection(session, target);
            return;
        }
        if (slot != RESULT_SLOT) {
            GuiSound.DENY.play(session.player);
            return;
        }
        if (operationBlockReason(session, target) != null) {
            renderOperation(session, target);
            GuiSound.DENY.play(session.player);
            return;
        }
        execute(session, target);
    }

    private void selectAttachMaterial(@NotNull InventoryClickEvent event, @NotNull Session session) {
        SkillTarget target = currentTarget(session);
        InventoryEntryModel entry = inventoryService.getOwnedEntryAtBukkitSlot(session.astPlayer, event.getSlot());
        ItemModel sigil = entry == null || entry.getItemId() == null ? null : itemService.findLoadedById(entry.getItemId());
        if (target == null || sigil == null || entry.getQuantity() <= 0L
            || ItemCategory.fromApiValue(entry.getItemCategory()) != ItemCategory.SIGIL) {
            GuiSound.DENY.play(session.player);
            return;
        }
        MaterialKind eligibility = SkillSynthesisMaterialEligibility.resolve(target.learnedSkill, target.definition, sigil);
        if (eligibility != MaterialKind.SIGIL) {
            sendEligibilityFailure(session.player, eligibility);
            GuiSound.DENY.play(session.player);
            return;
        }
        session.selectedSigilItemId = sigil.getId();
        renderOperation(session, target);
        GuiSound.SELECT.play(session.player);
    }

    private void handleDetachSelectionClick(int slot, @NotNull Session session) {
        SkillTarget target = currentTarget(session);
        if (target == null) {
            closeAndRemove(session);
            return;
        }
        List<LearnedSkillSigil> sigils = target.learnedSkill.getSigils().stream()
            .sorted(Comparator.comparingInt(LearnedSkillSigil::getSlotIndex))
            .toList();
        if (slot == BACK_SLOT) {
            showDetachOperation(session, target);
            return;
        }
        if (slot == DETACH_PREVIOUS_SLOT) {
            if (session.sigilPage > 0) {
                session.sigilPage--;
                renderDetachSelection(session, target);
                GuiSound.PAGE.play(session.player);
            } else GuiSound.DENY.play(session.player);
            return;
        }
        if (slot == DETACH_NEXT_SLOT) {
            if ((session.sigilPage + 1) * DETACH_SELECTION_SIZE < sigils.size()) {
                session.sigilPage++;
                renderDetachSelection(session, target);
                GuiSound.PAGE.play(session.player);
            } else GuiSound.DENY.play(session.player);
            return;
        }
        int index = session.sigilPage * DETACH_SELECTION_SIZE + slot;
        if (slot < 0 || slot >= DETACH_SELECTION_SIZE || index >= sigils.size()) {
            GuiSound.DENY.play(session.player);
            return;
        }
        LearnedSkillSigil selected = sigils.get(index);
        session.selectedLearnedSkillSigilId = selected.getLearnedSkillSigilId();
        session.selectedSigilItemId = selected.getSigilId();
        showDetachOperation(session, target);
    }

    private void execute(@NotNull Session session, @NotNull SkillTarget target) {
        if (session.locked) return;
        if (resolveCurrentOrbEntry(session) == null) {
            fail(session, null);
            return;
        }
        session.locked = true;
        renderProcessing(session);
        boolean scheduled;
        if (session.type == ItemOrbEffectType.SIGIL_ATTACH) {
            InventoryEntryModel sigilEntry = inventoryService.findOwnedNormalItemEntryForConsumption(
                session.accountId, session.selectedSigilItemId);
            ItemModel sigilModel = itemService.findLoadedById(session.selectedSigilItemId);
            if (sigilEntry == null || sigilModel == null || sigilModel.getSigil() == null) {
                fail(session, new IllegalStateException("Selected sigil is no longer available"));
                return;
            }
            int slotIndex = firstFreeSigilSlot(target);
            scheduled = learnedSkillService.attachSigilLocally(
                session.accountId,
                target.learnedSkill.getLearnedSkillId(),
                session.orbInventoryEntryId,
                new LearnedSkillSigil(
                    UUID.randomUUID(), sigilModel.getId(), sigilModel.getSigil().getEquipGroupId(), slotIndex),
                sigilEntry.getInventoryEntryId(),
                updated -> complete(session),
                error -> fail(session, error)
            );
        } else {
            LearnedSkillSigil attached = target.learnedSkill.getSigils().stream()
                .filter(sigil -> sigil.getLearnedSkillSigilId().equals(session.selectedLearnedSkillSigilId))
                .findFirst()
                .orElse(null);
            ItemModel returnedSigil = attached == null ? null : itemService.findLoadedById(attached.getSigilId());
            if (attached == null || returnedSigil == null) {
                fail(session, new IllegalStateException("Selected sigil is no longer available"));
                return;
            }
            scheduled = learnedSkillService.detachSigilLocally(
                session.accountId,
                target.learnedSkill.getLearnedSkillId(),
                session.orbInventoryEntryId,
                session.selectedLearnedSkillSigilId,
                () -> {
                    if (inventoryService.addItemToNormalInventory(
                        session.astPlayer, returnedSigil, 1, "skill-sigil-detach") != 1) {
                        throw new IllegalStateException("Detached sigil could not be returned to inventory.");
                    }
                },
                updated -> complete(session),
                error -> fail(session, error)
            );
        }
        if (!scheduled) fail(session, null);
    }

    /** 保存済みの操作を後片付けし、現在も通常プレイ中の場合だけ操作GUIを閉じます。 */
    private void complete(@NotNull Session session) {
        boolean current = sessions.get(session.player.getUniqueId()) == session;
        if (!current && !session.pending) return;
        session.locked = false;
        passiveSkillService.markDirty(session.astPlayer);
        inventoryService.refreshManagedInventoryUi(session.astPlayer);
        useSuccessListener.accept(session.astPlayer, session.orbItemId);
        if (current) {
            sessions.remove(session.player.getUniqueId(), session);
            if (isGameplaySession(session)) {
                session.player.closeInventory();
                GuiSound.SUCCESS.play(session.player);
            }
        }
    }

    /** 保存失敗の後片付けを完了し、モード対象外になった場合は操作画面を再表示しません。 */
    private void fail(@NotNull Session session, @Nullable Throwable error) {
        if (!isGameplaySession(session)) {
            session.pending = false;
            session.locked = false;
            sessions.remove(session.player.getUniqueId(), session);
            return;
        }
        if (session.pending) {
            // pending後はGUIを閉じているため通常画面の再描画は行わないが、API失敗時も
            // 正本照合済みの所持品を反映し、利用者へ最終結果を通知する。
            session.pending = false;
            session.locked = false;
            if (session.player.isOnline()) {
                inventoryService.refreshManagedInventoryUi(session.astPlayer);
                PlayerMessageService.getInstance().send(session.player, failureMessage(error));
                GuiSound.DENY.play(session.player);
            }
            return;
        }
        if (sessions.get(session.player.getUniqueId()) != session) return;
        session.locked = false;
        PlayerMsgId message = failureMessage(error);
        PlayerMessageService.getInstance().send(session.player, message);
        SkillTarget target = currentTarget(session);
        if (target == null) {
            closeAndRemove(session);
        } else {
            if (session.type == ItemOrbEffectType.SIGIL_ATTACH) {
                session.selectedSigilItemId = null;
            } else if (target.learnedSkill.getSigils().stream().noneMatch(sigil ->
                sigil.getLearnedSkillSigilId().equals(session.selectedLearnedSkillSigilId))) {
                session.selectedLearnedSkillSigilId = null;
                session.selectedSigilItemId = null;
            }
            renderOperation(session, target);
        }
        GuiSound.DENY.play(session.player);
    }

    private void markPending(@NotNull Session session) {
        if (!sessions.remove(session.player.getUniqueId(), session)) return;
        session.pending = true;
        if (session.reopenTask != null) {
            session.reopenTask.cancel();
            session.reopenTask = null;
        }
        if (session.player.isOnline()) {
            session.player.closeInventory();
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5874);
            GuiSound.DENY.play(session.player);
        }
    }

    private @NotNull PlayerMsgId failureMessage(@Nullable Throwable error) {
        return PlayerMsgId.P_5873;
    }

    private void sendEligibilityFailure(@NotNull Player player, @NotNull MaterialKind kind) {
        PlayerMsgId message = switch (kind) {
            case SIGIL_NOT_ALLOWED -> PlayerMsgId.P_5859;
            case NO_SIGIL_SLOT -> PlayerMsgId.P_5860;
            case DUPLICATE_SIGIL_GROUP -> PlayerMsgId.P_5861;
            default -> PlayerMsgId.P_5873;
        };
        PlayerMessageService.getInstance().send(player, message);
    }

    private void openList(@NotNull Session session, @NotNull List<SkillTarget> candidates, boolean transition) {
        if (candidates.isEmpty()) {
            closeAndRemove(session);
            PlayerMessageService.getInstance().send(session.player, PlayerMsgId.P_5872);
            GuiSound.DENY.play(session.player);
            return;
        }
        Inventory inventory = Bukkit.createInventory(
            new SkillSigilOrbGuiHolder(session.player.getUniqueId(), session.token, SkillSigilOrbGuiHolder.Screen.LIST),
            SkillSigilOrbGuiHolder.LIST_SIZE,
            Component.text("シジル対象スキル", NamedTextColor.DARK_PURPLE)
        );
        session.inventory = inventory;
        session.screen = SkillSigilOrbGuiHolder.Screen.LIST;
        renderList(session, candidates);
        if (transition) transition(session, inventory, SkillSigilOrbGuiHolder.Screen.LIST);
        else inventoryOpener.open(session.player, inventory, () -> GuiSound.OPEN.play(session.player), () ->
            sessions.remove(session.player.getUniqueId(), session));
    }

    private void renderList(@NotNull Session session, @NotNull List<SkillTarget> candidates) {
        fill(session.inventory);
        int pages = pageCount(candidates.size(), LIST_CONTENT_SIZE);
        session.page = Math.max(0, Math.min(session.page, pages - 1));
        int from = session.page * LIST_CONTENT_SIZE;
        int to = Math.min(from + LIST_CONTENT_SIZE, candidates.size());
        Map<Integer, UUID> displayed = new LinkedHashMap<>();
        for (int index = from; index < to; index++) {
            int slot = index - from;
            SkillTarget target = candidates.get(index);
            session.inventory.setItem(slot, createSkillItem(target, true, permittedSkillIds(session)));
            displayed.put(slot, target.learnedSkill.getLearnedSkillId());
        }
        session.displayedTargets = Map.copyOf(displayed);
        session.inventory.setItem(PREVIOUS_PAGE_SLOT, pageButton(false, session.page > 0));
        session.inventory.setItem(INFO_SLOT, GuiItems.backButton(
            new GuiNavigationDestination(Material.AMETHYST_SHARD, "オーブ一覧")
        ));
        session.inventory.setItem(NEXT_PAGE_SLOT, pageButton(true, session.page + 1 < pages));
    }

    private void openOperation(@NotNull Session session, @NotNull SkillTarget target) {
        session.selectedLearnedSkillId = target.learnedSkill.getLearnedSkillId();
        session.selectedSigilItemId = null;
        session.selectedLearnedSkillSigilId = null;
        if (session.type == ItemOrbEffectType.SIGIL_DETACH && target.learnedSkill.getSigils().size() == 1) {
            LearnedSkillSigil sigil = target.learnedSkill.getSigils().getFirst();
            session.selectedLearnedSkillSigilId = sigil.getLearnedSkillSigilId();
            session.selectedSigilItemId = sigil.getSigilId();
        }
        SkillSigilOrbGuiHolder.Screen screen = session.type == ItemOrbEffectType.SIGIL_ATTACH
            ? SkillSigilOrbGuiHolder.Screen.ATTACH : SkillSigilOrbGuiHolder.Screen.DETACH;
        Inventory inventory = createOperationInventory(session, screen);
        session.inventory = inventory;
        session.screen = screen;
        renderOperation(session, target);
        transition(session, inventory, screen);
    }

    private @NotNull Inventory createOperationInventory(
        @NotNull Session session,
        @NotNull SkillSigilOrbGuiHolder.Screen screen
    ) {
        return Bukkit.createInventory(
            new SkillSigilOrbGuiHolder(session.player.getUniqueId(), session.token, screen),
            SkillSigilOrbGuiHolder.OPERATION_SIZE,
            Component.text(screen == SkillSigilOrbGuiHolder.Screen.ATTACH ? "シジル装着" : "シジル脱着",
                NamedTextColor.DARK_PURPLE)
        );
    }

    private void renderOperation(@NotNull Session session, @NotNull SkillTarget target) {
        fill(session.inventory);
        session.inventory.setItem(TARGET_SLOT, createSkillItem(target, false, permittedSkillIds(session)));
        ItemStack selector = GuiItems.create(
            Material.CHEST,
            Component.text(session.screen == SkillSigilOrbGuiHolder.Screen.ATTACH
                ? "インベントリ内のシジルを選択" : "脱着するシジルを選択", NamedTextColor.YELLOW),
            List.of(Component.text(session.screen == SkillSigilOrbGuiHolder.Screen.ATTACH
                ? "下段の所持シジルをクリック" : "クリックして装着済みシジルを選択", NamedTextColor.GRAY))
        );
        ItemModel selected = session.selectedSigilItemId == null
            ? null : itemService.findLoadedById(session.selectedSigilItemId);
        if (selected != null) selector = itemStackFactory.create(selected, 1);
        session.inventory.setItem(SELECTION_SLOT, SkillLore.style(selector, null));
        session.inventory.setItem(BACK_SLOT, GuiItems.backButton(
            new GuiNavigationDestination(Material.BOOK, "シジル対象スキル")
        ));
        String blockReason = operationBlockReason(session, target);
        boolean ready = blockReason == null;
        session.inventory.setItem(RESULT_SLOT, createConfirmationItem(session, target, selected, blockReason));
        if (session.screen == SkillSigilOrbGuiHolder.Screen.DETACH && ready && selected != null) {
            ItemStack returned = itemStackFactory.create(selected, 1);
            appendLore(returned, Component.text("取り外し後に返却されます", NamedTextColor.GREEN));
            session.inventory.setItem(RETURN_SLOT, SkillLore.style(returned, null));
        }
    }

    /** 選択中の素材、費用、結果を確定ボタンにまとめます。 */
    private ItemStack createConfirmationItem(
        Session session, SkillTarget target, @Nullable ItemModel selected, @Nullable String blockReason
    ) {
        boolean ready = blockReason == null;
        boolean attaching = session.type == ItemOrbEffectType.SIGIL_ATTACH;
        var lore = new ArrayList<Component>();
        SkillLore.section(lore, "対象スキル", NamedTextColor.AQUA);
        lore.add(SkillLore.row("スキル", SkillPresentationUtil.skillNameComponent(
            target.definition, "未登録のスキル", NamedTextColor.WHITE)));
        lore.add(SkillLore.row("レベル", SkillLore.value(skillLevel(target))));
        int equipped = target.learnedSkill.getSigils().size();
        String slots = sigilSlots(target, equipped);
        if (ready) slots += " → " + sigilSlots(target, equipped + (attaching ? 1 : -1));
        lore.add(SkillLore.row("シジル枠", SkillLore.value(slots)));

        if (selected != null) {
            SkillLore.section(lore, "選択したシジル", NamedTextColor.LIGHT_PURPLE);
            lore.add(ItemLoreReference.name(selected.getId(), SkillPresentationUtil.itemNameComponent(selected, "未登録のシジル", NamedTextColor.WHITE)));
            for (String effect : selected.getLore()) {
                if (!effect.isBlank()) lore.add(SkillPresentationUtil.masterTextComponent(effect, "", NamedTextColor.GRAY));
            }
        }

        if (ready) appendCastChanges(lore, session, target, selected, attaching);
        SkillLore.section(lore, "消費する素材", NamedTextColor.GOLD);
        appendRequiredMaterial(lore, session, session.orbItemId, "シジル用オーブ");
        if (attaching && selected != null) {
            appendRequiredMaterial(lore, session, selected.getId(), "シジル");
        } else if (!attaching && session.selectedLearnedSkillSigilId != null) {
            SkillLore.section(lore, "返却", NamedTextColor.GREEN);
            lore.add(SkillLore.row("所持品へ1個返却", ItemLoreReference.name(selected.getId(), SkillPresentationUtil.itemNameComponent(
                selected, "装着中のシジル", NamedTextColor.WHITE))));
        }

        SkillLore.section(lore, "確定", ready ? NamedTextColor.GREEN : NamedTextColor.RED);
        lore.add(SkillLore.note(ready ? (attaching ? "クリックして装着" : "クリックして脱着")
            : blockReason));
        if (ready && !attaching) {
            lore.add(SkillLore.note("確定時にオーブと返却容量を再確認します"));
        }
        return SkillLore.style(GuiItems.create(
            ready ? Material.LIME_DYE : Material.BARRIER,
            Component.text(attaching ? "シジル装着の確認" : "シジル脱着の確認",
                ready ? NamedTextColor.GREEN : NamedTextColor.RED),
            SkillLore.finish(lore)
        ), target.definition.getId());
    }

    /** 仮の習得個体を現在と同じ計算に通し、発動時に変わる数値を表示します。 */
    private void appendCastChanges(List<Component> lore, Session session, SkillTarget target,
                                   @Nullable ItemModel selected, boolean attaching) {
        SkillLore.section(lore, attaching ? "装着後の変化" : "脱着後の変化", NamedTextColor.LIGHT_PURPLE);
        ResolvedLearnedSkill projected = resolveProjectedSkill(session, target, selected, attaching);
        if (target.resolved == null || projected == null || session.astPlayer.getStatusSnapshot().getValues().isEmpty()) {
            lore.add(SkillLore.note("現在の実効値を取得できません"));
            return;
        }

        PlayerSkillCaster caster = new PlayerSkillCaster(session.astPlayer);
        var before = skillService.previewCast(caster, target.resolved);
        var after = skillService.previewCast(caster, projected);
        int firstChange = lore.size();
        for (SkillResourceType type : SkillResourceType.values()) {
            String resource = switch (type) {
                case MANA -> "MP";
                case ENERGY -> "ENG";
                case GUARD -> "ガード";
            };
            appendChange(lore, resource + "消費", before.costs().getOrDefault(type, 0.0),
                after.costs().getOrDefault(type, 0.0), "");
        }
        appendChange(lore, "通常時CT", before.cooldownTicks() / 20.0, after.cooldownTicks() / 20.0, "秒");
        appendChange(lore, "詠唱", before.castTicks() / 20.0, after.castTicks() / 20.0, "秒");
        if (selected != null && selected.getSigil() != null) {
            selected.getSigil().getModifiers().stream()
                .map(modifier -> StatusType.fromId(modifier.getStatus().trim().toUpperCase(java.util.Locale.ROOT)))
                .filter(java.util.Objects::nonNull)
                .distinct()
                .forEach(type -> {
                    double previousBonus = target.resolved.statusBonuses().getOrDefault(type, 0.0);
                    double nextBonus = projected.statusBonuses().getOrDefault(type, 0.0);
                    if (Double.compare(previousBonus, nextBonus) != 0) {
                        lore.add(SkillLore.row(type.getDisplayName() + "補正", SkillLore.value(
                            type.formatSignedValue(previousBonus) + " → " + type.formatSignedValue(nextBonus))));
                    }
                });
        }
        if (lore.size() == firstChange) lore.add(SkillLore.note("表示対象の数値に変化なし"));
    }

    /** 選択操作を適用した表示専用のスキル個体を解決します。 */
    private @Nullable ResolvedLearnedSkill resolveProjectedSkill(
        Session session, SkillTarget target, @Nullable ItemModel selected, boolean attaching
    ) {
        LearnedSkillInstance learned = target.learnedSkill;
        var sigils = new ArrayList<>(learned.getSigils());
        if (attaching) {
            if (selected == null || selected.getSigil() == null) return null;
            sigils.add(new LearnedSkillSigil(session.token, selected.getId(), selected.getSigil().getEquipGroupId(),
                firstFreeSigilSlot(target)));
        } else {
            sigils.removeIf(sigil -> sigil.getLearnedSkillSigilId().equals(session.selectedLearnedSkillSigilId));
        }
        return skillService.resolveLearnedSkill(new LearnedSkillInstance(
            learned.getLearnedSkillId(), learned.getAccountId(), learned.getSkillId(), learned.getLevel(), sigils,
            learned.getVersion(), learned.getCreatedAt(), learned.getUpdatedAt()
        ));
    }

    /** 表示精度で変化した前後の数値を単位付きで追加します。 */
    private void appendChange(List<Component> lore, String label, double before, double after, String unit) {
        String previous = SkillDamagePreview.number(before);
        String next = SkillDamagePreview.number(after);
        if (!previous.equals(next)) {
            lore.add(SkillLore.row(label, SkillLore.value(previous + unit + " → " + next + unit)));
        }
    }

    /** 実際の共通消費経路で利用できる所持量を表示します。 */
    private void appendRequiredMaterial(List<Component> lore, Session session, String itemId, String fallback) {
        ItemModel item = itemService.findLoadedById(itemId);
        long amount = inventoryService.getSpendableNormalItemAmount(session.accountId, itemId);
        Component name = SkillPresentationUtil.itemNameComponent(item, fallback, NamedTextColor.WHITE);
        lore.add(SkillLore.materialRow(itemId, "", name));
        lore.add(SkillLore.row("必要 1個 / 所持", Component.text(amount, amount > 0 ? NamedTextColor.WHITE : NamedTextColor.RED)));
    }

    /** 現在のレベルと最大レベルを表示します。 */
    private String skillLevel(SkillTarget target) {
        return "Lv." + target.learnedSkill.getLevel() + " / " + target.definition.getMaxLevel();
    }

    /** 枠の実定義から装着済み数と上限を表示します。 */
    private String sigilSlots(SkillTarget target, int equipped) {
        return equipped + " / " + SkillSynthesisMaterialEligibility.sigilSlotCount(target.learnedSkill, target.definition);
    }

    private void showDetachOperation(@NotNull Session session, @NotNull SkillTarget target) {
        SkillSigilOrbGuiHolder.Screen screen = SkillSigilOrbGuiHolder.Screen.DETACH;
        Inventory inventory = createOperationInventory(session, screen);
        session.inventory = inventory;
        session.screen = screen;
        renderOperation(session, target);
        transition(session, inventory, screen);
    }

    private void openDetachSelection(@NotNull Session session, @NotNull SkillTarget target) {
        SkillSigilOrbGuiHolder.Screen screen = SkillSigilOrbGuiHolder.Screen.DETACH_SELECT;
        Inventory inventory = Bukkit.createInventory(
            new SkillSigilOrbGuiHolder(session.player.getUniqueId(), session.token, screen),
            SkillSigilOrbGuiHolder.OPERATION_SIZE,
            Component.text("脱着シジル選択", NamedTextColor.DARK_PURPLE)
        );
        session.inventory = inventory;
        session.screen = screen;
        session.sigilPage = 0;
        renderDetachSelection(session, target);
        transition(session, inventory, screen);
    }

    private void renderDetachSelection(@NotNull Session session, @NotNull SkillTarget target) {
        fill(session.inventory);
        List<LearnedSkillSigil> sigils = target.learnedSkill.getSigils().stream()
            .sorted(Comparator.comparingInt(LearnedSkillSigil::getSlotIndex))
            .toList();
        int from = session.sigilPage * DETACH_SELECTION_SIZE;
        for (int index = from; index < Math.min(from + DETACH_SELECTION_SIZE, sigils.size()); index++) {
            LearnedSkillSigil attached = sigils.get(index);
            ItemModel sigil = itemService.findLoadedById(attached.getSigilId());
            ItemStack item = sigil == null
                ? GuiItems.create(Material.PAPER, Component.text("未登録のシジル", NamedTextColor.RED), List.of())
                : itemStackFactory.create(sigil, 1);
            appendLore(item, Component.text("クリックして選択", NamedTextColor.YELLOW));
            session.inventory.setItem(index - from, item);
        }
        session.inventory.setItem(DETACH_PREVIOUS_SLOT, pageButton(false, session.sigilPage > 0));
        session.inventory.setItem(BACK_SLOT, GuiItems.backButton(
            new GuiNavigationDestination(Material.ENCHANTING_TABLE, "シジル脱着")
        ));
        session.inventory.setItem(DETACH_NEXT_SLOT,
            pageButton(true, (session.sigilPage + 1) * DETACH_SELECTION_SIZE < sigils.size()));
    }

    private void renderProcessing(@NotNull Session session) {
        session.inventory.setItem(RESULT_SLOT, GuiItems.create(
            Material.CLOCK,
            Component.text("処理中...", NamedTextColor.YELLOW),
            List.of(Component.text("完了までお待ちください", NamedTextColor.GRAY))
        ));
    }

    /** 現在の操作を確定できない理由を返します。実決済の検証は別途行います。 */
    private @Nullable String operationBlockReason(@NotNull Session session, @NotNull SkillTarget target) {
        InventoryEntryModel orb = resolveCurrentOrbEntry(session);
        if (orb == null) return "使用できるオーブがありません";
        if (session.selectedSigilItemId == null) return "シジルを選択してください";
        ItemModel sigil = itemService.findLoadedById(session.selectedSigilItemId);
        if (sigil == null) return "シジルの情報を取得できません";
        if (session.type == ItemOrbEffectType.SIGIL_DETACH) {
            if (session.selectedLearnedSkillSigilId == null || target.learnedSkill.getSigils().stream().noneMatch(
                attached -> attached.getLearnedSkillSigilId().equals(session.selectedLearnedSkillSigilId)
                    && attached.getSigilId().equalsIgnoreCase(session.selectedSigilItemId))) {
                return "装着済みのシジルを選択してください";
            }
            return switch (inventoryService.previewSigilReturnAfterOrbConsumption(
                session.accountId, orb.getInventoryEntryId(), sigil)) {
                case READY -> null;
                case ORB_UNAVAILABLE -> "使用できるオーブがありません";
                case NO_BAG_CAPACITY -> "バッグにシジルを返却できる空きがありません";
            };
        }
        return inventoryService.findOwnedNormalItemEntryForConsumption(session.accountId, sigil.getId()) != null
            && SkillSynthesisMaterialEligibility.resolve(target.learnedSkill, target.definition, sigil) == MaterialKind.SIGIL
            ? null : "素材または対象を確認してください";
    }

    private int firstFreeSigilSlot(@NotNull SkillTarget target) {
        int slotCount = SkillSynthesisMaterialEligibility.sigilSlotCount(target.learnedSkill, target.definition);
        for (int index = 0; index < slotCount; index++) {
            int candidate = index;
            if (target.learnedSkill.getSigils().stream().noneMatch(sigil -> sigil.getSlotIndex() == candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("No sigil slot is available.");
    }

    private @NotNull List<SkillTarget> collectCandidates(@NotNull Session session) {
        return learnedSkillService.getLearnedSkills(session.accountId).stream()
            .map(this::resolveTarget)
            .filter(target -> target != null && isEligible(session.type, target))
            .sorted(Comparator.comparing(target ->
                SkillPresentationUtil.plainName(target.definition, "未登録のスキル")))
            .toList();
    }

    private @Nullable SkillTarget resolveTarget(@NotNull LearnedSkillInstance learnedSkill) {
        SkillDefinition definition = skillService.registry().getDefinition(learnedSkill.getSkillId());
        if (definition == null) return null;
        return new SkillTarget(learnedSkill, definition, skillService.resolveLearnedSkill(learnedSkill));
    }

    private boolean isEligible(@NotNull ItemOrbEffectType type, @NotNull SkillTarget target) {
        if (type == ItemOrbEffectType.SIGIL_DETACH) return !target.learnedSkill.getSigils().isEmpty();
        return !target.definition.getAllowedSigilIds().isEmpty()
            && target.learnedSkill.getSigils().size()
                < SkillSynthesisMaterialEligibility.sigilSlotCount(target.learnedSkill, target.definition);
    }

    private @Nullable SkillTarget findCandidate(@NotNull Session session, @NotNull UUID learnedSkillId) {
        return collectCandidates(session).stream()
            .filter(target -> target.learnedSkill.getLearnedSkillId().equals(learnedSkillId))
            .findFirst()
            .orElse(null);
    }

    private @Nullable SkillTarget currentTarget(@NotNull Session session) {
        if (session.selectedLearnedSkillId == null) return null;
        LearnedSkillInstance learned = learnedSkillService.findInstance(session.accountId, session.selectedLearnedSkillId);
        if (learned == null) return null;
        SkillTarget target = resolveTarget(learned);
        return target != null && isEligible(session.type, target) ? target : null;
    }

    private @NotNull ItemStack createSkillItem(
        @NotNull SkillTarget target,
        boolean listDisplay,
        @NotNull java.util.Set<String> permittedSkillIds
    ) {
        Material icon = MaterialNameResolver.match(target.definition.getIcon());
        List<Component> lore = new ArrayList<>();
        if (target.resolved != null) {
            lore.addAll(SkillPresentationUtil.skillDescriptionAndFlavorLore(
                target.resolved, permittedSkillIds, NamedTextColor.GRAY
            ));
        } else {
            lore.addAll(SkillPresentationUtil.skillDescriptionAndFlavorLore(
                target.definition, permittedSkillIds, NamedTextColor.GRAY
            ));
        }
        SkillLore.section(lore, "習得状況", NamedTextColor.LIGHT_PURPLE);
        lore.add(SkillLore.row("レベル", SkillLore.value(skillLevel(target))));
        lore.add(SkillLore.row("シジル枠", SkillLore.value(sigilSlots(target, target.learnedSkill.getSigils().size()))));
        if (listDisplay) {
            lore.add(Component.text("クリックしてシジルを操作", NamedTextColor.YELLOW));
        }
        var owner = AstPlayerCache.getByAccount(target.learnedSkill.getAccountId());
        return SkillIconCatalog.apply(GuiItems.create(
            icon == null ? DEFAULT_SKILL_ICON : icon,
            SkillPresentationUtil.skillNameComponent(target.definition, "未登録のスキル", NamedTextColor.WHITE),
            SkillLore.finish(lore),
            target.definition.getIconTexture()
        ), target.definition.getId(), SkillIconCatalog.presentation(target.definition, owner, true,
            skillPermissionService == null || permittedSkillIds.contains(target.definition.getId())));
    }

    /** 操作プレイヤーの現在の使用許可を、条件付き説明の表示へ渡します。 */
    private @NotNull java.util.Set<String> permittedSkillIds(@NotNull Session session) {
        return skillPermissionService == null ? java.util.Set.of()
            : skillPermissionService.permittedSkillIds(session.astPlayer);
    }

    private @NotNull ItemStack pageButton(boolean next, boolean enabled) {
        Component name = Component.text(next ? "次のページ" : "前のページ",
            enabled ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY);
        return next
            ? GuiItems.nextPageButton(name, List.of(), enabled)
            : GuiItems.previousPageButton(name, List.of(), enabled);
    }

    private void transition(
        @NotNull Session session,
        @NotNull Inventory inventory,
        @NotNull SkillSigilOrbGuiHolder.Screen screen
    ) {
        session.transitioning = true;
        inventoryOpener.open(session.player, inventory, () -> {
            if (sessions.get(session.player.getUniqueId()) != session) return;
            session.inventory = inventory;
            session.screen = screen;
            session.transitioning = false;
            GuiSound.SELECT.play(session.player);
        }, () -> {
            session.transitioning = false;
            sessions.remove(session.player.getUniqueId(), session);
        });
    }

    /** 保存待ち画面を次 tick に再表示し、実行時も現在の通常プレイモードを検証します。 */
    private void scheduleLockedReopen(@NotNull Session session) {
        if (session.reopenTask != null) return;
        session.reopenTask = plugin.getServer().getScheduler().runTask(plugin, () -> {
            session.reopenTask = null;
            if (!session.locked || sessions.get(session.player.getUniqueId()) != session
                || !session.player.isOnline() || !isGameplaySession(session)) return;
            GuiResourcePackTitle.open(session.player, session.inventory);
            if (session.player.getOpenInventory().getTopInventory() != session.inventory) {
                sessions.remove(session.player.getUniqueId(), session);
            }
        });
    }

    /** 現在も同じアカウントで通常プレイ中のGUIセッションだけを返します。 */
    private @Nullable Session currentSession(@NotNull Player player, @Nullable Inventory inventory) {
        if (inventory == null || !(inventory.getHolder() instanceof SkillSigilOrbGuiHolder holder)
            || !holder.ownerId().equals(player.getUniqueId())) return null;
        Session session = sessions.get(player.getUniqueId());
        return session != null && isGameplaySession(session)
            && session.token.equals(holder.sessionToken()) && session.inventory == inventory
            ? session : null;
    }

    /**
     * セッション所有者が現在も同じアカウントで通常プレイ中か確認します。
     * @param session 操作・表示対象のセッション
     * @return 現在のPLAYERモードとアカウントが一致する場合true
     */
    private boolean isGameplaySession(@NotNull Session session) {
        AstPlayer current = AstPlayerCache.get(session.player);
        return AccountModeGuard.isGameplayPlayer(current)
            && current.getAccount().getUuid().equals(session.accountId);
    }

    private @Nullable InventoryEntryModel resolveOrbEntryForConsumption(
        @NotNull UUID accountId,
        @NotNull String orbItemId,
        @NotNull ItemOrbEffectType expectedType
    ) {
        InventoryEntryModel entry = inventoryService.findOwnedNormalItemEntryForConsumption(accountId, orbItemId);
        if (entry == null || entry.getQuantity() <= 0L || entry.getItemId() == null) return null;
        ItemModel model = itemService.findLoadedById(entry.getItemId());
        return model != null
            && effectType(model) == expectedType
            && model.getId().equalsIgnoreCase(orbItemId)
            ? entry
            : null;
    }

    private @Nullable InventoryEntryModel resolveCurrentOrbEntry(@NotNull Session session) {
        InventoryEntryModel entry = resolveOrbEntryForConsumption(
            session.accountId,
            session.orbItemId,
            session.type
        );
        if (entry != null) {
            session.orbInventoryEntryId = entry.getInventoryEntryId();
        }
        return entry;
    }

    private @Nullable ItemOrbEffectType effectType(@Nullable ItemModel orbModel) {
        return orbModel == null || orbModel.getOrb() == null || orbModel.getOrb().getEffect() == null
            ? null : orbModel.getOrb().getEffect().getType();
    }

    private void fill(@NotNull Inventory inventory) {
        ItemStack filler = GuiItems.create(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int slot = 0; slot < inventory.getSize(); slot++) inventory.setItem(slot, filler);
    }

    private void appendLore(@NotNull ItemStack item, @NotNull Component line) {
        ItemMeta meta = item.getItemMeta();
        List<Component> lore = new ArrayList<>();
        if (meta.lore() != null) lore.addAll(meta.lore());
        lore.add(GuiItems.noItalic(line));
        meta.lore(lore);
        item.setItemMeta(meta);
    }

    private int pageCount(int size, int pageSize) {
        return Math.max(1, (size + pageSize - 1) / pageSize);
    }

    private void closeAndRemove(@NotNull Session session) {
        sessions.remove(session.player.getUniqueId(), session);
        session.player.closeInventory();
    }

    private void removeSession(@NotNull UUID playerId) {
        Session removed = sessions.remove(playerId);
        if (removed != null && removed.reopenTask != null) removed.reopenTask.cancel();
    }

    private record SkillTarget(
        @NotNull LearnedSkillInstance learnedSkill,
        @NotNull SkillDefinition definition,
        @Nullable ResolvedLearnedSkill resolved
    ) {
    }

    private static final class Session {
        private final Player player;
        private final AstPlayer astPlayer;
        private final UUID accountId;
        private final UUID token;
        private UUID orbInventoryEntryId;
        private final String orbItemId;
        private final ItemOrbEffectType type;
        private final Runnable openOrbList;
        private Inventory inventory;
        private SkillSigilOrbGuiHolder.Screen screen = SkillSigilOrbGuiHolder.Screen.LIST;
        private int page;
        private int sigilPage;
        private Map<Integer, UUID> displayedTargets = Map.of();
        private UUID selectedLearnedSkillId;
        private String selectedSigilItemId;
        private UUID selectedLearnedSkillSigilId;
        private boolean locked;
        private boolean pending;
        private boolean transitioning;
        private BukkitTask reopenTask;

        private Session(
            Player player,
            AstPlayer astPlayer,
            UUID accountId,
            UUID token,
            UUID orbInventoryEntryId,
            String orbItemId,
            ItemOrbEffectType type,
            Runnable openOrbList
        ) {
            this.player = player;
            this.astPlayer = astPlayer;
            this.accountId = accountId;
            this.token = token;
            this.orbInventoryEntryId = orbInventoryEntryId;
            this.orbItemId = orbItemId;
            this.type = type;
            this.openOrbList = openOrbList;
        }
    }

    @FunctionalInterface
    interface InventoryOpener {
        void open(
            @NotNull Player player,
            @NotNull Inventory inventory,
            @NotNull Runnable onOpened,
            @NotNull Runnable onCancelled
        );
    }
}
