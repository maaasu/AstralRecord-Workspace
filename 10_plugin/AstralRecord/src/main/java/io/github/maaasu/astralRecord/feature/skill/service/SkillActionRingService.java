package io.github.maaasu.astralRecord.feature.skill.service;

import com.comphenix.protocol.events.PacketContainer;
import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.hud.service.PlayerHudService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.item.service.ItemWeaponAttackService;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import io.github.maaasu.astralRecord.feature.skill.model.ActionRingCooldownEntry;
import io.github.maaasu.astralRecord.feature.skill.model.PlayerSkillCaster;
import io.github.maaasu.astralRecord.feature.skill.model.LearnedSkillInstance;
import io.github.maaasu.astralRecord.feature.skill.model.ResolvedLearnedSkill;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindPreset;
import io.github.maaasu.astralRecord.feature.skill.model.SkillCastResult;
import io.github.maaasu.astralRecord.feature.skill.model.SkillCastTrigger;
import io.github.maaasu.astralRecord.feature.skill.model.SkillDefinition;
import io.github.maaasu.astralRecord.feature.skill.model.SkillKind;
import io.github.maaasu.astralRecord.feature.status.model.StatusSnapshot;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.infrastructure.util.MaterialNameResolver;
import io.github.maaasu.astralRecord.shared.gui.HeadTextureItemStackSupport;
import io.github.maaasu.astralRecord.shared.gui.sound.GuiSound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;

/**
 * スキル発動前のアクションリング表示と選択状態を管理します。
 */
public final class SkillActionRingService {
    private static final int SLOT_COUNT = SkillBindPreset.ACTION_RING_SLOT_COUNT;
    private static final double VIEW_FOLLOW_BLEND = 0.50D;
    private static final int TIMER_BAR_LENGTH = 24;
    private static final int COOLDOWN_BAR_LENGTH = 10;
    private static final long UPDATE_INTERVAL_TICKS = 1L;
    static final long CONFIRMATION_FALLBACK_TICKS = 2L;
    private static final long RING_DISPLAY_LIMIT_TICKS = 100L;
    private static final int BEDROCK_REFRESH_TICKS = 5;
    private static final double SELECTING_BLOCK_BREAK_SPEED = 1024.0D;
    private static final SlotView EMPTY_SLOT = new SlotView(null, null, "", Material.AIR, false, SlotAvailability.UNAVAILABLE);

    private final AstralRecord plugin;
    private final SkillBindPresetService presetService;
    private final SkillService skillService;
    private final SkillOwnershipService ownershipService;
    private final SkillPermissionService permissionService;
    private final ResourcePackService resourcePackService;
    private final SkillActionRingHud actionRingHud;
    private final PlayerHudService playerHudService;
    private final Function<AstPlayer, Component> bedrockHotbarHint = this::renderBedrockHotbarHint;
    private final @Nullable SkillActionRingPacketQueue packetQueue;
    private final Map<UUID, RingSession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, BedrockSkillHotbarSession> bedrockHotbars = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> lastBedrockClickTicks = new ConcurrentHashMap<>();
    private final Set<UUID> progressionPresetSelections = ConcurrentHashMap.newKeySet();
    private final Set<UUID> suppressedAttackPlayers = ConcurrentHashMap.newKeySet();
    private ItemWeaponAttackService itemWeaponAttackService;
    private @Nullable StatusService statusService;
    private Consumer<AstPlayer> openListener = player -> { };
    private Consumer<Player> closeListener = player -> { };
    private BukkitTask task;

    /**
     * サービスを生成します。
     *
     * @param plugin 更新タスクと HUD に使用するプラグイン
     * @param presetService スキルバインド数の取得に使用するサービス
     * @param skillService 発動可否とクールダウンの参照先
     * @param ownershipService 習得スキルの参照先
     * @param permissionService スキル使用許可の参照先
     * @param resourcePackService Java 版固定 HUD のパック適用状態の参照先
     * @param playerHudService リングを閉じた統合版の通常 HUD の再描画先
     */
    public SkillActionRingService(
        @NotNull AstralRecord plugin,
        @NotNull SkillBindPresetService presetService,
        @NotNull SkillService skillService,
        @NotNull SkillOwnershipService ownershipService,
        @NotNull SkillPermissionService permissionService,
        @NotNull ResourcePackService resourcePackService,
        @NotNull PlayerHudService playerHudService
    ) {
        this.plugin = plugin;
        this.presetService = presetService;
        this.skillService = skillService;
        this.ownershipService = ownershipService;
        this.permissionService = permissionService;
        this.resourcePackService = resourcePackService;
        this.actionRingHud = new SkillActionRingHud(plugin, playerHudService);
        this.playerHudService = playerHudService;
        this.packetQueue = SkillActionRingPacketQueue.create();
    }

    /**
     * 武器通常攻撃の予約バインドを解決するサービスを設定します。
     *
     * @param itemWeaponAttackService 主手武器の通常攻撃サービス
     */
    public void setItemWeaponAttackService(@NotNull ItemWeaponAttackService itemWeaponAttackService) {
        this.itemWeaponAttackService = itemWeaponAttackService;
    }

    /**
     * キャストディスクが一時的に切り替える武器をステータスへ反映するサービスを設定します。
     *
     * @param statusService 主手切替前後のステータス再計算に使用するサービス
     */
    public void setStatusService(@NotNull StatusService statusService) {
        this.statusService = statusService;
    }

    /**
     * アクションリング表示成功を受け取る listener を設定します。
     *
     * @param listener 表示したプレイヤーを受け取る listener
     */
    public void setOpenListener(@NotNull Consumer<AstPlayer> listener) {
        this.openListener = listener;
    }

    /**
     * アクションリングを閉じた後に実行する listener を設定します。
     *
     * @param listener 表示を閉じたプレイヤーを受け取る listener
     */
    public void setCloseListener(@NotNull Consumer<Player> listener) {
        this.closeListener = listener;
    }

    /**
     * プレイヤーのアクションリング表示状態を切り替えます。
     *
     * @param astPlayer 対象プレイヤー
     */
    public void toggle(@NotNull AstPlayer astPlayer) {
        var player = astPlayer.getBukkit();
        UUID playerId = player.getUniqueId();
        if (astPlayer.isBedrock()) {
            bedrockHotbarClick(astPlayer, true).run();
            return;
        }
        if (sessions.containsKey(playerId)) {
            close(player, true);
            GuiSound.CLOSE.play(player);
            return;
        }
        List<String> bindings = ringBindings(astPlayer);
        List<String> configuredBindings = ActionRingLayout.configuredBindings(bindings);
        int configuredCount = configuredBindings.size();
        if (configuredCount == 0) {
            GuiSound.DENY.play(player);
            PlayerMessageService.getInstance().sendClickable(player, PlayerMsgId.P_5856, "/skill gui");
            return;
        }
        if (!hasUsableMainHandWeapon(astPlayer)) {
            GuiSound.DENY.play(player);
            return;
        }

        PlayerSkillCaster caster = new PlayerSkillCaster(astPlayer);
        List<SlotView> slots = resolveSlots(astPlayer, caster, configuredBindings);
        if (progressionPresetSelections.remove(playerId) && bindings.getFirst() != null) {
            castSlot(astPlayer, slots.getFirst().skillId(), 1, configuredCount);
            return;
        }
        if (configuredCount == 1) {
            castSlot(astPlayer, slots.getFirst().skillId(), 1, 1);
            return;
        }
        open(astPlayer, PlayerMsgId.P_5854, slots, caster);
    }

    /**
     * 既定の選択案内でアクションリングを表示します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 表示に成功した場合は {@code true}
     */
    public boolean open(@NotNull AstPlayer astPlayer) {
        return open(astPlayer, PlayerMsgId.P_5854);
    }

    /**
     * 指定した選択案内でアクションリングを表示します。
     * <p>表示開始時に本人の inventory を再送し、長押し選択設定が有効な場合の
     * 選択中武器のクライアント表示を同期します。</p>
     *
     * @param astPlayer 対象プレイヤー
     * @param selectionInstruction 選択中にリング内へ表示する案内メッセージ
     * @return 表示に成功した場合は {@code true}
     */
    public boolean open(@NotNull AstPlayer astPlayer, @NotNull PlayerMsgId selectionInstruction) {
        var player = astPlayer.getBukkit();
        if (astPlayer.isBedrock() || isOpen(player)) {
            return false;
        }
        if (!hasUsableMainHandWeapon(astPlayer)) {
            GuiSound.DENY.play(player);
            return false;
        }

        List<String> bindings = ActionRingLayout.configuredBindings(ringBindings(astPlayer));
        if (bindings.size() < 2) {
            return false;
        }
        PlayerSkillCaster caster = new PlayerSkillCaster(astPlayer);
        List<SlotView> slots = resolveSlots(astPlayer, caster, bindings);
        return open(astPlayer, selectionInstruction, slots, caster);
    }

    private boolean open(
        @NotNull AstPlayer astPlayer,
        @NotNull PlayerMsgId selectionInstruction,
        @NotNull List<SlotView> slots,
        @NotNull PlayerSkillCaster caster
    ) {
        Player player = astPlayer.getBukkit();
        UUID playerId = player.getUniqueId();
        if (sessions.containsKey(playerId) || !hasScreenHud(playerId)) {
            return false;
        }
        actionRingHud.closeImmediately(player);
        SkillActionRingHud.View hud = actionRingHud.open(astPlayer, false);
        RingSession session;
        try {
            session = RingSession.create(player, slots, skillService, caster, hud, selectionInstruction);
        } catch (RuntimeException | Error failure) {
            hud.close(false);
            throw failure;
        }
        if (hud.interrupted()) {
            session.destroy(false);
            return false;
        }
        sessions.put(playerId, session);
        GuiSound.RING_OPEN.play(player);
        openListener.accept(astPlayer);
        if (player.isOnline()) {
            player.updateInventory();
        }
        ensureTask();
        return true;
    }

    /** この接続で固定 HUD に対応するパックを使えるかを返します。 */
    private boolean hasScreenHud(UUID playerId) {
        return resourcePackService.hasActionRingPanel(playerId, SkillIconCatalog.hudRevision());
    }

    /**
     * プレイヤーがアクションリング表示中かを返します。
     *
     * @param player 対象プレイヤー
     * @return 表示中なら true
     */
    public boolean isOpen(@NotNull Player player) {
        return sessions.containsKey(player.getUniqueId());
    }

    /**
     * プレイヤーが選択確定後の発動待ちかを返します。
     *
     * @param player 対象プレイヤー
     * @return 発動待ちのリング session がある場合は {@code true}
     */
    public boolean isWaitingForCast(@NotNull Player player) {
        RingSession session = sessions.get(player.getUniqueId());
        return session != null && session.hasConfirmedSelection();
    }

    /**
     * 表示中のアクションリングを開いた時点で選択していた hotbar slot を返します。
     *
     * <p>アクションリング表示中は hotbar slot の変更入力をガードするため、
     * パケット表示側がメインスレッド外から Bukkit inventory を読む必要がないよう、
     * リングセッションに保存した値を返します。</p>
     *
     * @param player 対象プレイヤー
     * @return hotbar slot（0-8）、リング非表示時は負値
     */
    public int getSelectedHotbarSlot(@NotNull Player player) {
        RingSession session = sessions.get(player.getUniqueId());
        return session == null ? -1 : session.hotbarSlot();
    }

    /**
     * アクションリングで消費した左クリックから通常攻撃が派生しないよう、次 tick まで攻撃入力を抑止します。
     *
     * @param player 対象プレイヤー
     */
    public void suppressAttack(@NotNull Player player) {
        UUID playerId = player.getUniqueId();
        suppressedAttackPlayers.add(playerId);
        plugin.getServer().getScheduler().runTask(plugin, () -> suppressedAttackPlayers.remove(playerId));
    }

    /**
     * 直前のアクションリング操作により通常攻撃を抑止中か判定します。
     *
     * @param player 対象プレイヤー
     * @return 抑止中の場合 true
     */
    public boolean isAttackSuppressed(@NotNull Player player) {
        return suppressedAttackPlayers.contains(player.getUniqueId());
    }

    /**
     * 現在の視線で選択を確定し、次の左クリックで発動できる状態へ遷移します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 選択を確定できた場合は {@code true}
     */
    public boolean confirmSelected(@NotNull AstPlayer astPlayer) {
        return confirmSelected(astPlayer, null);
    }

    /**
     * 入力と同じクライアント tick の枠を確定します。終端を観測できていない場合だけ現在の視線を使います。
     *
     * @param astPlayer 対象プレイヤー
     * @param click 通常クリックの入力。長押し解除の場合は null
     * @return 選択を確定できた場合は true
     */
    private boolean confirmSelected(@NotNull AstPlayer astPlayer, @Nullable SelectionClick click) {
        Player player = astPlayer.getBukkit();
        RingSession session = sessions.get(player.getUniqueId());
        if (session == null || !player.isOnline() || astPlayer.getAccount().getMode() != AccountMode.PLAYER) {
            return false;
        }
        if (!hasUsableMainHandWeapon(astPlayer) || session.hasConfirmedSelection()) {
            GuiSound.DENY.play(player);
            return false;
        }
        if (!session.hud.interrupted()) {
            IntSupplier currentFocus = () -> session.resolveFocusedIndex(player.getEyeLocation().getDirection(), false);
            int target = click == null ? currentFocus.getAsInt() : click.focusOr(currentFocus);
            session.refreshSelection(target, false);
        }
        if (!session.canActivateSelected()) {
            session.renderHud();
            GuiSound.DENY.play(player);
            return false;
        }
        session.confirmSelection();
        GuiSound.RING_SELECT.play(player);
        return true;
    }

    /**
     * 左クリックを受けたリングに確定または発動を結び付けます。
     * 空振りの入力補完などで実行が遅れても、別のリングや後から確定した枠を発動しません。
     *
     * @param astPlayer 対象プレイヤー
     * @return 入力仲裁で選ばれた場合に実行する操作
     */
    public @NotNull Runnable selectionClick(@NotNull AstPlayer astPlayer) {
        Player player = astPlayer.getBukkit();
        RingSession session = sessions.get(player.getUniqueId());
        if (session == null) {
            return () -> { };
        }
        if (session.hasConfirmedSelection()) {
            return () -> activateConfirmed(astPlayer, session);
        }
        if (session.currentClick == null) {
            session.currentClick = new SelectionClick();
        }
        SelectionClick click = session.currentClick;
        return () -> requestConfirmation(astPlayer, session, click);
    }

    /**
     * クライアントの同じ tick でクリックの後に送られる視線を受け取ってから確定します。
     *
     * @param player 終端パケットを送ったプレイヤー
     */
    public void onClientTickEnd(@NotNull Player player) {
        RingSession session = sessions.get(player.getUniqueId());
        if (session == null || session.hasConfirmedSelection() || session.currentClick == null) {
            return;
        }
        SelectionClick click = session.currentClick;
        // 空振り補完が後で採用されても、次のクライアント tick の視線から枠を取り直しません。
        click.captureFocus(session.resolveFocusedIndex(player.getEyeLocation().getDirection(), false));
        finishConfirmation(player, session, click);
    }

    /**
     * 長押しの解除を、視線パケットと同じ受信順で扱います。
     *
     * @param player 解除入力元のプレイヤー
     * @param packet 受信した解除パケット
     * @param observeRelease サーバースレッド上で解除を記録する処理
     * @return 受信パケット列へ移せた場合は true
     */
    boolean queueHoldRelease(@NotNull Player player, @NotNull PacketContainer packet, @NotNull Runnable observeRelease) {
        if (packetQueue == null) {
            return false;
        }
        try {
            packetQueue.enqueue(player, packet.getHandle(), observeRelease);
            return true;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            // 受信パケット列を使えない環境では、呼び出し元がサーバー tick で解除を処理します。
            return false;
        }
    }

    /** 仲裁が選んだ入力を受け付け、終端の枠がすでに記録されていれば確定します。 */
    private void requestConfirmation(@NotNull AstPlayer astPlayer, @NotNull RingSession session, @NotNull SelectionClick click) {
        Player player = astPlayer.getBukkit();
        SelectionClick current = session.currentClick;
        if (sessions.get(player.getUniqueId()) != session || session.hasConfirmedSelection()
            || click.requester != null || (current != null && current.requester != null)) {
            return;
        }
        click.requester = astPlayer;
        if (click.focus != null) {
            confirmSelected(astPlayer, click);
            return;
        }
        plugin.getServer().getScheduler().runTaskLater(plugin,
            () -> finishConfirmation(player, session, click), CONFIRMATION_FALLBACK_TICKS);
    }

    /** 終端受信またはタイムアウトの早い方で、同じリングに残る確定操作を一度だけ実行します。 */
    private void finishConfirmation(@NotNull Player player, @NotNull RingSession session, @NotNull SelectionClick click) {
        if (session.currentClick != click || sessions.get(player.getUniqueId()) != session) {
            return;
        }
        session.currentClick = null;
        if (click.requester != null && !session.hasConfirmedSelection()) {
            confirmSelected(click.requester, click);
        }
    }

    /** 確定時に固定した枠を発動してリングを閉じます。 */
    private void activateConfirmed(@NotNull AstPlayer astPlayer, @NotNull RingSession session) {
        Player player = astPlayer.getBukkit();
        if (sessions.get(player.getUniqueId()) != session || !session.hasConfirmedSelection()) {
            return;
        }
        if (!hasUsableMainHandWeapon(astPlayer) || !session.canActivateSelected()) {
            GuiSound.DENY.play(player);
            return;
        }

        if (!sessions.remove(player.getUniqueId(), session)) {
            return;
        }
        SlotView selectedSlot = session.selectedSlot();
        int selectedPosition = session.confirmedIndex + 1;
        int slotCount = session.slots.size();
        destroySession(player, session, false);
        castSlot(astPlayer, selectedSlot == null ? null : selectedSlot.skillId(), selectedPosition, slotCount);
    }

    /**
     * 統合版でスキル選択表示が有効か確認します。
     *
     * @param player 対象プレイヤー
     * @return 選択中なら true
     */
    public boolean isBedrockHotbarOpen(@NotNull Player player) {
        return bedrockHotbars.containsKey(player.getUniqueId());
    }

    /**
     * 左右共通の入力間隔内か確認します。選択終了直後の通常攻撃への入力漏れにも使います。
     *
     * @param player 対象プレイヤー
     * @return 入力を捨てる期間内なら true
     */
    public boolean isBedrockHotbarClickCoolingDown(@NotNull Player player) {
        return BedrockSkillHotbarSession.isClickCoolingDown(
            lastBedrockClickTicks.get(player.getUniqueId()), plugin.getServer().getCurrentTick());
    }

    /**
     * 持ち替えを攻撃パケットと同じ列へ入れ、サーバーで選択状態と操作案内を更新します。
     *
     * @param player 入力元の統合版プレイヤー
     * @param packet 通常の持ち替えパケット
     * @return キューへ移したため、元パケットの処理を省く場合は true
     */
    public boolean queueBedrockHotbarSlot(@NotNull Player player, @NotNull PacketContainer packet) {
        UUID playerId = player.getUniqueId();
        BedrockSkillHotbarSession session = bedrockHotbars.get(playerId);
        if (session == null || packetQueue == null) {
            return false;
        }
        Integer slot = packet.getIntegers().readSafely(0);
        if (slot == null || slot < 0 || slot > BedrockSkillHotbarSession.WEAPON_SLOT) {
            return false;
        }
        if (!session.beginSlotInput()) {
            return true;
        }
        try {
            packetQueue.enqueue(player, packet.getHandle(), () -> {
                try {
                    // 終了済み画面への選択入力も通常の持ち替えへ流しません。
                    if (bedrockHotbars.get(playerId) == session && !session.hasInvalidSlotInput()
                        && session.select(slot)) {
                        AstPlayer astPlayer = AstPlayerCache.get(playerId);
                        if (astPlayer != null) {
                            playerHudService.refreshActionBar(astPlayer);
                        }
                    }
                } finally {
                    session.endSlotInput();
                }
            });
        } catch (ReflectiveOperationException | RuntimeException failure) {
            session.invalidateSlotInput();
            session.endSlotInput();
            Logger.error(LogId.E_3004, failure, playerId);
        }
        return true;
    }

    /**
     * パケット書き換え用の読み取り専用ホットバーを取得します。要素はコピーして使用します。
     *
     * @param playerId 受信者
     * @return 選択中の9枠。通常時は空リスト
     */
    public @NotNull List<ItemStack> bedrockHotbarProjection(@NotNull UUID playerId) {
        BedrockSkillHotbarSession session = bedrockHotbars.get(playerId);
        return session == null ? List.of() : session.projection();
    }

    /**
     * 統合版の左右クリックを、観測時の選択と時刻で実行する処理を返します。
     * 空振りの遅延処理が別の選択セッションへ作用することを防ぎます。
     *
     * @param astPlayer 入力元プレイヤー
     * @param use 使用操作なら true、攻撃操作なら false
     * @return 調停で選ばれた場合に実行する処理
     */
    public @NotNull Runnable bedrockHotbarClick(@NotNull AstPlayer astPlayer, boolean use) {
        Player player = astPlayer.getBukkit();
        UUID playerId = player.getUniqueId();
        int inputTick = plugin.getServer().getCurrentTick();
        BedrockSkillHotbarSession observed = bedrockHotbars.get(playerId);
        int selectedSlot = observed == null ? BedrockSkillHotbarSession.WEAPON_SLOT : observed.selectedSlot();
        return () -> {
            if (bedrockHotbars.get(playerId) != observed || (!use && observed == null)
                || (observed != null && observed.inventoryDismissalPending())
                || BedrockSkillHotbarSession.isClickCoolingDown(lastBedrockClickTicks.get(playerId), inputTick)) {
                return;
            }
            lastBedrockClickTicks.put(playerId, inputTick);
            ensureTask();
            if (observed == null) {
                openBedrockHotbar(astPlayer);
            } else if (use) {
                closeBedrockHotbar(player);
                GuiSound.CLOSE.play(player);
            } else if (!canUseBedrockHotbar(astPlayer, player, observed)) {
                closeBedrockHotbar(player);
            } else if (selectedSlot < SLOT_COUNT
                && castSlot(astPlayer, observed.bindings().get(selectedSlot), selectedSlot + 1, SLOT_COUNT)) {
                closeBedrockHotbar(player);
            }
        };
    }

    private void openBedrockHotbar(AstPlayer astPlayer) {
        Player player = astPlayer.getBukkit();
        if (!astPlayer.isBedrock() || astPlayer.getAccount().getMode() != AccountMode.PLAYER
            || !player.isOnline() || player.isDead() || !hasUsableMainHandWeapon(astPlayer)) {
            return;
        }
        if (packetQueue == null) {
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5893);
            return;
        }
        List<String> bindings = ringBindings(astPlayer);
        if (configuredCount(bindings) == 0) {
            GuiSound.DENY.play(player);
            PlayerMessageService.getInstance().sendClickable(player, PlayerMsgId.P_5856, "/skill gui");
            return;
        }
        ItemStack weapon = player.getInventory().getItemInMainHand();
        String itemId = ItemStackFactory.getAstralItemId(weapon);
        if (itemId == null) {
            return;
        }

        List<ItemStack> icons = new ArrayList<>(SLOT_COUNT);
        List<String> skillNames = new ArrayList<>(SLOT_COUNT);
        for (SlotView slot : resolveSlots(astPlayer, new PlayerSkillCaster(astPlayer), bindings)) {
            icons.add(bedrockSlotIcon(slot));
            boolean hasDisplayName = slot.owned()
                && (SkillBindPreset.WEAPON_NORMAL_ATTACK_BINDING_ID.equals(slot.skillId())
                    || !SkillPresentationUtil.plainName(slot.definition(), "").isBlank());
            skillNames.add(hasDisplayName ? slot.name() : "");
        }
        BedrockSkillHotbarSession session = new BedrockSkillHotbarSession(
            astPlayer.getAccount().getUuid(), player.getWorld().getUID(), player.getInventory().getHeldItemSlot(),
            itemId, ItemStackFactory.getEquipmentInstanceId(weapon), bindings, icons, skillNames, weapon
        );
        session.refresh(weapon, cooldownHudSnapshot(astPlayer));
        bedrockHotbars.put(player.getUniqueId(), session);
        player.updateInventory();
        BedrockSkillHotbarSession.showHeldSlot(player, BedrockSkillHotbarSession.WEAPON_SLOT);
        playerHudService.setPrimaryActionBarRendererIfAbsent(player.getUniqueId(), bedrockHotbarHint);
        playerHudService.refreshActionBar(astPlayer);
        openListener.accept(astPlayer);
    }

    /**
     * 統合版のホットバーで選択している枠に応じた操作案内を返します。
     *
     * @param astPlayer 表示先のプレイヤー
     * @return 選択中の操作案内。選択表示を閉じている場合は null
     */
    private @Nullable Component renderBedrockHotbarHint(AstPlayer astPlayer) {
        BedrockSkillHotbarSession session = bedrockHotbars.get(astPlayer.getBukkit().getUniqueId());
        if (session == null) {
            return null;
        }
        if (session.selectedSlot() == BedrockSkillHotbarSession.WEAPON_SLOT) {
            return bedrockText(PlayerMsgId.P_5894);
        }
        String skillName = session.selectedSkillName();
        return skillName.isBlank()
            ? bedrockText(PlayerMsgId.P_5899)
            : bedrockText(PlayerMsgId.P_5898, skillName);
    }

    private static @NotNull ItemStack bedrockSlotIcon(SlotView slot) {
        if (!slot.configured()) {
            return ItemStack.empty();
        }
        SkillDefinition definition = slot.definition();
        ItemStack icon = new ItemStack(slot.material());
        if (definition != null) {
            HeadTextureItemStackSupport.apply(icon, definition.getIconTexture());
        }
        icon.editMeta(meta -> meta.displayName(ColorCodeUtil.toComponent(slot.name(), "").decoration(TextDecoration.ITALIC, false)));
        String iconId = SkillBindPreset.WEAPON_NORMAL_ATTACK_BINDING_ID.equals(slot.skillId())
            ? slot.skillId() : definition == null ? null : definition.getId();
        return SkillIconCatalog.apply(icon, iconId);
    }

    static @NotNull Component bedrockText(PlayerMsgId messageId, Object... args) {
        return ColorCodeUtil.toComponent(PlayerMsgResource.format(messageId.getId(), args), "")
            .decoration(TextDecoration.ITALIC, false);
    }

    private boolean canUseBedrockHotbar(@Nullable AstPlayer astPlayer, Player player, BedrockSkillHotbarSession session) {
        return astPlayer != null && astPlayer.isBedrock() && player.isOnline() && !player.isDead()
            && astPlayer.getAccount().getMode() == AccountMode.PLAYER
            && !session.hasInvalidSlotInput()
            && session.matches(astPlayer)
            && hasUsableMainHandWeapon(astPlayer)
            && session.bindings().equals(ringBindings(astPlayer));
    }

    private void refreshBedrockHotbars() {
        for (Map.Entry<UUID, BedrockSkillHotbarSession> entry : bedrockHotbars.entrySet()) {
            UUID playerId = entry.getKey();
            Player player = plugin.getServer().getPlayer(playerId);
            BedrockSkillHotbarSession session = entry.getValue();
            if (player == null) {
                bedrockHotbars.remove(playerId, session);
                playerHudService.clearPrimaryActionBarRendererIfSame(playerId, bedrockHotbarHint);
                continue;
            }
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (!canUseBedrockHotbar(astPlayer, player, session)) {
                closeBedrockHotbar(player);
            } else if (!session.inventoryDismissalPending()
                && session.refresh(player.getInventory().getItemInMainHand(), cooldownHudSnapshot(astPlayer))) {
                player.updateInventory();
            }
        }
    }

    private boolean castSlot(
        @NotNull AstPlayer astPlayer,
        @Nullable String skillId,
        int selectedPosition,
        int slotCount
    ) {
        if (skillId == null || skillId.isBlank()) {
            return false;
        }
        Player player = astPlayer.getBukkit();
        String skillDisplayName = "未設定";
        if (SkillBindPreset.WEAPON_NORMAL_ATTACK_BINDING_ID.equals(skillId)) {
            if (itemWeaponAttackService == null) {
                return false;
            }
            if (astPlayer.isBedrock()) {
                SkillCastResult result = itemWeaponAttackService.handleLeftClick(astPlayer, player.getEyeLocation(), null);
                if (!result.success()) {
                    if (itemWeaponAttackService.getRemainingAttackCooldownTicks(astPlayer) > 0L) {
                        PlayerMessageService.getInstance().send(astPlayer, PlayerMsgId.P_5802);
                    }
                    return false;
                }
            } else {
                itemWeaponAttackService.handleLeftClick(astPlayer, player.getEyeLocation());
            }
            skillDisplayName = "武器通常攻撃";
        } else {
            LearnedSkillInstance learned = ownershipService.findInstance(astPlayer, skillId);
            SkillDefinition definition = learned == null ? null : skillService.registry().getDefinition(learned.getSkillId());
            skillDisplayName = SkillPresentationUtil.plainName(definition, "未定義スキル");
            SkillCastResult castResult = skillService.castLearnedSkill(
                new PlayerSkillCaster(astPlayer),
                skillId,
                SkillCastTrigger.PLAYER_COMMAND,
                player.getEyeLocation(),
                null,
                List.of()
            );
            if (!castResult.success()) {
                return false;
            }
        }
        GuiSound.RING_CAST.play(player);
        if (!astPlayer.isBedrock()) {
            PlayerMessageService.getInstance().send(
                astPlayer, PlayerMsgId.P_5807, slotCount, selectedPosition, skillDisplayName);
        }
        return true;
    }

    /**
     * 指定プレイヤーのリングを閉じます。
     * <p>表示を破棄した後に本人の inventory を再送し、現在の設定と選択中 hotbar slot に
     * 応じたクライアント専用表示へ再同期します。</p>
     *
     * @param player 対象プレイヤー
     */
    public void close(@NotNull Player player) {
        close(player, false);
    }

    /**
     * 開いている Java 版のリングと確定待ちを破棄します。
     *
     * @param player 対象プレイヤー
     */
    public void closeOpenJavaRing(@NotNull Player player) {
        if (isOpen(player)) {
            close(player);
        }
    }

    /**
     * 表示専用アイコンへのインベントリ操作を抑止し、同じ入力に由来する一連の操作が終わってから復元します。
     *
     * @param player 対象プレイヤー
     * @return 表示中のアイコンへの操作をキャンセルする場合は true
     */
    public boolean dismissBedrockHotbarForInventory(@NotNull Player player) {
        UUID playerId = player.getUniqueId();
        BedrockSkillHotbarSession session = bedrockHotbars.get(playerId);
        if (session == null) {
            return false;
        }
        if (!session.inventoryDismissalPending()) {
            session.requestInventoryDismissal();
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (bedrockHotbars.get(playerId) == session) {
                    closeBedrockHotbar(player);
                }
            });
        }
        return true;
    }

    /**
     * 選択表示を破棄し、実際のホットバーと武器の選択位置を本人へ再送します。
     *
     * @param player 対象プレイヤー
     */
    public void closeBedrockHotbar(@NotNull Player player) {
        UUID playerId = player.getUniqueId();
        if (bedrockHotbars.remove(playerId) == null) {
            return;
        }
        playerHudService.clearPrimaryActionBarRendererIfSame(playerId, bedrockHotbarHint);
        if (player.isOnline()) {
            player.updateInventory();
            BedrockSkillHotbarSession.showHeldSlot(player, player.getInventory().getHeldItemSlot());
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null) {
                playerHudService.refreshActionBar(astPlayer);
            }
        }
    }

    /**
     * 退出やアカウント切替に伴い、選択表示と入力履歴を破棄します。
     *
     * @param player 対象プレイヤー
     */
    public void forgetBedrockHotbar(@NotNull Player player) {
        closeBedrockHotbar(player);
        lastBedrockClickTicks.remove(player.getUniqueId());
    }

    private void close(Player player, boolean animate) {
        progressionPresetSelections.remove(player.getUniqueId());
        closeBedrockHotbar(player);
        RingSession session = sessions.remove(player.getUniqueId());
        if (session != null) {
            destroySession(player, session, animate);
        } else {
            actionRingHud.closeImmediately(player);
        }
    }

    /**
     * 戦闘検証プリセットへの切り替え時に、以前の選択を解除します。
     * Java 版で第1枠が設定されている場合は、次の右クリックで発動するよう予約します。
     *
     * @param astPlayer 対象プレイヤー
     * @param hasFirstSlot 第1枠にスキルが設定されている場合は true
     */
    public void prepareProgressionPresetSelection(@NotNull AstPlayer astPlayer, boolean hasFirstSlot) {
        Player player = astPlayer.getBukkit();
        close(player);
        if (astPlayer.isBedrock()) {
            forgetBedrockHotbar(player);
        } else if (hasFirstSlot) {
            progressionPresetSelections.add(player.getUniqueId());
        }
    }

    /**
     * 次の右クリックでプリセットの第1枠を即時選択するかを判定します。
     * @param player 対象プレイヤー
     * @return 即時選択を予約している場合 true
     */
    public boolean isProgressionPresetQuickCastPending(@NotNull Player player) {
        return progressionPresetSelections.contains(player.getUniqueId());
    }

    /**
     * すべてのリング表示を破棄し、更新タスクを停止します。
     */
    public void stop() {
        progressionPresetSelections.clear();
        for (UUID playerId : List.copyOf(bedrockHotbars.keySet())) {
            Player player = plugin.getServer().getPlayer(playerId);
            if (player != null) {
                closeBedrockHotbar(player);
            }
        }
        bedrockHotbars.clear();
        lastBedrockClickTicks.clear();
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (RingSession session : List.copyOf(sessions.values())) {
            if (sessions.remove(session.viewer.getUniqueId(), session)) {
                destroySession(session.viewer, session, false);
            }
        }
        suppressedAttackPlayers.clear();
        actionRingHud.stop();
    }

    private void ensureTask() {
        if (task != null) {
            return;
        }
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 0L, UPDATE_INTERVAL_TICKS);
    }

    private void tick() {
        int now = plugin.getServer().getCurrentTick();
        // 空振りの補完は次の tick に実行されるので、観測時刻で照合できるよう履歴を残します。
        lastBedrockClickTicks.values().removeIf(
            previous -> now - previous > BedrockSkillHotbarSession.CLICK_INTERVAL_TICKS + 1);
        if (now % BEDROCK_REFRESH_TICKS == 0) {
            refreshBedrockHotbars();
        }
        for (Map.Entry<UUID, RingSession> entry : sessions.entrySet()) {
            Player player = plugin.getServer().getPlayer(entry.getKey());
            RingSession session = entry.getValue();
            if (player == null || !player.isOnline()) {
                if (sessions.remove(entry.getKey(), session)) {
                    destroySession(session.viewer, session, false);
                }
                continue;
            }
            boolean packReady = hasScreenHud(entry.getKey());
            if (!packReady || !session.tick(player)) {
                if (sessions.remove(entry.getKey(), session)) {
                    destroySession(player, session, packReady && session.selectionExpired());
                }
            }
        }
        if (sessions.isEmpty() && bedrockHotbars.isEmpty() && lastBedrockClickTicks.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
    }

    private void destroySession(@NotNull Player player, @NotNull RingSession session, boolean animate) {
        session.destroy(animate);
        closeListener.accept(player);
        if (player.isOnline()) {
            player.updateInventory();
        }
    }

    /**
     * Projects the selected ring without invoking cast prechecks or starting cooldowns.
     * Empty positions stay empty; a now-invalid binding keeps its original position.
     */
    public @NotNull List<ActionRingCooldownEntry> cooldownHudSnapshot(@NotNull AstPlayer player) {
        return ActionRingCooldownSnapshot.read(player, ringBindings(player), skillService, ownershipService,
                permissionService, itemWeaponAttackService);
    }

    private @NotNull List<SlotView> resolveSlots(
        @NotNull AstPlayer astPlayer, @NotNull PlayerSkillCaster caster, List<String> bindings
    ) {
        List<SlotView> slots = new ArrayList<>(SLOT_COUNT);
        for (String skillId : bindings) {
            if (skillId == null) {
                slots.add(EMPTY_SLOT);
                continue;
            }
            if (SkillBindPreset.WEAPON_NORMAL_ATTACK_BINDING_ID.equals(skillId)) {
                String weaponSkillId = itemWeaponAttackService == null ? null : itemWeaponAttackService.currentLeftClickSkillId(astPlayer);
                SkillDefinition definition = weaponSkillId == null ? null : skillService.registry().getDefinition(weaponSkillId);
                if (definition == null) {
                    slots.add(new SlotView(skillId, null, "武器通常攻撃", Material.BARRIER, false, SlotAvailability.UNAVAILABLE));
                    continue;
                }
                slots.add(new SlotView(
                    skillId,
                    definition,
                    "武器通常攻撃",
                    parseMaterial(definition.getIcon(), Material.IRON_SWORD),
                    true,
                    availabilityFor(skillService.canCast(caster, definition))
                ));
                continue;
            }
            LearnedSkillInstance learned = ownershipService.findInstance(astPlayer, skillId);
            ResolvedLearnedSkill resolved = learned == null ? null : skillService.resolveLearnedSkill(learned);
            SkillDefinition definition = resolved == null ? null : resolved.definition();
            if (definition != null && definition.getKind() != SkillKind.ACTIVE) {
                slots.add(new SlotView(skillId, definition, "設定不可", Material.BARRIER, false, SlotAvailability.UNAVAILABLE));
                continue;
            }
            String displayName = definition == null
                    ? "未習得スキル"
                    : SkillPresentationUtil.legacyName(definition, "未習得スキル");
            boolean owned = learned != null;
            boolean permitted = learned != null && permissionService.isPermitted(astPlayer, learned.getSkillId());
            Material material = owned ? parseMaterial(definition == null ? null : definition.getIcon(), Material.BARRIER) : Material.BARRIER;
            SlotAvailability availability = definition == null || !owned || !permitted
                ? SlotAvailability.UNAVAILABLE
                : availabilityFor(skillService.canCast(caster, resolved));
            slots.add(new SlotView(skillId, definition, displayName, material, owned, availability, resolved));
        }
        return slots;
    }

    /**
     * 現在選択中のプリセットに設定されているアクションスキル数を返します。
     *
     * <p>スキルの習得状態や発動可否には依存せず、空でないバインド数だけを数えます。</p>
     *
     * @param astPlayer 対象プレイヤー
     * @return 設定済みアクションスキル数
     */
    public int configuredActionCount(@NotNull AstPlayer astPlayer) {
        return configuredCount(ringBindings(astPlayer));
    }

    /**
     * 現在選択中のプリセットにアクションリング選択が必要な数のスキルがあるか返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 2件以上設定されている場合は {@code true}
     */
    public boolean hasMultipleConfiguredActions(@NotNull AstPlayer astPlayer) {
        return configuredActionCount(astPlayer) >= 2;
    }

    private static int configuredCount(List<String> bindings) {
        return (int) bindings.stream().filter(Objects::nonNull).count();
    }

    private @NotNull List<String> ringBindings(@NotNull AstPlayer astPlayer) {
        SkillBindPreset preset = selectedPreset(astPlayer);
        return preset == null ? List.of() : preset.getActiveSkillSlots().subList(0, SLOT_COUNT);
    }

    /**
     * 現在選択プリセットの左クリックバインドを発動します。
     *
     * @param astPlayer 対象プレイヤー
     */
    public void activateLeftClickBind(@NotNull AstPlayer astPlayer) {
        if (!hasUsableMainHandWeapon(astPlayer)) {
            return;
        }
        SkillBindPreset preset = selectedPreset(astPlayer);
        if (preset == null) {
            return;
        }
        String skillId = preset.getLeftClickSkillId();
        if (SkillBindPreset.WEAPON_NORMAL_ATTACK_BINDING_ID.equals(skillId)) {
            if (itemWeaponAttackService != null) {
                itemWeaponAttackService.handleLeftClick(astPlayer, astPlayer.getBukkit().getEyeLocation());
            }
            return;
        }
        if (skillId != null && !skillId.isBlank()) {
            skillService.castLearnedSkill(
                new PlayerSkillCaster(astPlayer), skillId, SkillCastTrigger.PLAYER_COMMAND,
                astPlayer.getBukkit().getEyeLocation(), null, List.of()
            );
        }
    }

    /**
     * 現在選択プリセットに左クリック発動可能なバインドがあるかを返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 発動候補がある場合は true
     */
    public boolean hasLeftClickBind(@NotNull AstPlayer astPlayer) {
        if (!hasUsableMainHandWeapon(astPlayer)) {
            return false;
        }
        SkillBindPreset preset = selectedPreset(astPlayer);
        if (preset == null || preset.getLeftClickSkillId() == null) {
            return false;
        }
        if (SkillBindPreset.WEAPON_NORMAL_ATTACK_BINDING_ID.equals(preset.getLeftClickSkillId())) {
            return itemWeaponAttackService != null && itemWeaponAttackService.hasLeftClickAction(astPlayer);
        }
        LearnedSkillInstance learned = ownershipService.findInstance(astPlayer, preset.getLeftClickSkillId());
        if (learned == null) {
            // 忘却済みでもバインドは保持するため、実行時の所有チェックで P_5809 を通知します。
            return true;
        }
        SkillDefinition definition = skillService.registry().getDefinition(learned.getSkillId());
        // 使用許可の最終判定は SkillService が行い、未許可時は P_5863 を表示します。
        return definition != null && definition.getKind() == SkillKind.ACTIVE;
    }

    /**
     * 指定したアクションスロットを、指定ホットバー枠の武器を主手として発動します。
     *
     * <p>発動中だけ Bukkit の選択枠を切り替え、必ず元の枠へ復帰します。スキルの解決値は
     * 呼び出し時点の選択プリセットから読み取るため、ディスクにはスキル ID を保存しません。</p>
     *
     * @param astPlayer 対象プレイヤー
     * @param actionSlotIndex アクションスロット番号（0始まり）
     * @param weaponHotbarSlot 使用武器を置いたホットバー番号（0始まり）
     * @return スキル発動が成功した場合は {@code true}
     */
    public boolean castActionSlotWithHotbarWeapon(
        @NotNull AstPlayer astPlayer,
        int actionSlotIndex,
        int weaponHotbarSlot
    ) {
        return castActionSlotWithHotbarWeapon(astPlayer, actionSlotIndex, weaponHotbarSlot, null);
    }

    /**
     * 対象アカウントが現在利用できる発動スキル枠数を返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 所持する拡張トークンを反映した発動枠数
     */
    public int activeSkillSlotCount(@NotNull AstPlayer astPlayer) {
        return presetService.activeSkillSlotCount(astPlayer.getAccount().getUuid());
    }

    /**
     * 指定したアクションスロットを武器で発動し、実際のスキル実行完了時に結果を通知します。
     * 詠唱時間がある場合、戻り値は詠唱開始の結果であり、完了通知は後から呼び出されます。
     *
     * @param astPlayer 対象プレイヤー
     * @param actionSlotIndex アクションスロット番号（0始まり）
     * @param weaponHotbarSlot 使用武器を置いたホットバー番号（0始まり）
     * @param completionListener 実行結果の通知先。不要なら null
     * @return スキル発動が開始または即時成功した場合は {@code true}
     */
    public boolean castActionSlotWithHotbarWeapon(
        @NotNull AstPlayer astPlayer,
        int actionSlotIndex,
        int weaponHotbarSlot,
        @Nullable Consumer<SkillCastResult> completionListener
    ) {
        if (actionSlotIndex < 0 || actionSlotIndex >= activeSkillSlotCount(astPlayer)
            || weaponHotbarSlot < 0 || weaponHotbarSlot > 8) {
            return false;
        }
        Player player = astPlayer.getBukkit();
        int originalHotbarSlot = player.getInventory().getHeldItemSlot();
        StatusSnapshot originalStatus = statusService == null ? null : astPlayer.getStatusSnapshot();
        StatusSnapshot temporaryWeaponStatus = null;
        player.getInventory().setHeldItemSlot(weaponHotbarSlot);
        try {
            if (!hasUsableMainHandWeapon(astPlayer)) {
                return false;
            }
            if (statusService != null) {
                statusService.refreshStatus(astPlayer);
                temporaryWeaponStatus = astPlayer.getStatusSnapshot();
            }
            SkillBindPreset preset = selectedPreset(astPlayer);
            if (preset == null || actionSlotIndex >= preset.getActiveSkillSlots().size()) {
                return false;
            }
            String skillId = preset.getActiveSkillSlots().get(actionSlotIndex);
            if (skillId == null || skillId.isBlank()) {
                return false;
            }
            if (SkillBindPreset.WEAPON_NORMAL_ATTACK_BINDING_ID.equals(skillId)) {
                if (itemWeaponAttackService == null) {
                    return false;
                }
                SkillCastResult result = itemWeaponAttackService.handleLeftClick(
                    astPlayer, player.getEyeLocation(), completionListener);
                return result.success();
            }
            PlayerSkillCaster caster = new PlayerSkillCaster(astPlayer);
            SkillCastResult result = completionListener == null
                ? skillService.castLearnedSkill(
                    caster,
                    skillId,
                    SkillCastTrigger.PLAYER_COMMAND,
                    player.getEyeLocation(),
                    null,
                    List.of()
                )
                : skillService.castLearnedSkill(
                    caster,
                    skillId,
                    SkillCastTrigger.PLAYER_COMMAND,
                    player.getEyeLocation(),
                    null,
                    List.of(),
                    completionListener
                );
            return result.success();
        } finally {
            player.getInventory().setHeldItemSlot(originalHotbarSlot);
            if (statusService != null) {
                statusService.refreshStatus(astPlayer);
                restoreTemporarilyClampedResources(astPlayer, originalStatus, temporaryWeaponStatus);
            }
            player.updateInventory();
        }
    }

    /**
     * 一時武器の最大値クランプで失われた現在リソースだけを、主手復帰後のスナップショットへ戻します。
     *
     * @param astPlayer 対象プレイヤー
     * @param originalStatus 切替前のステータス
     * @param temporaryWeaponStatus 一時武器へ切替後、発動前のステータス
     */
    private void restoreTemporarilyClampedResources(
        @NotNull AstPlayer astPlayer,
        @Nullable StatusSnapshot originalStatus,
        @Nullable StatusSnapshot temporaryWeaponStatus
    ) {
        if (originalStatus == null || temporaryWeaponStatus == null) {
            return;
        }
        double hpLoss = positiveDifference(originalStatus.getCurrentHp(), temporaryWeaponStatus.getCurrentHp());
        double mpLoss = positiveDifference(originalStatus.getCurrentMp(), temporaryWeaponStatus.getCurrentMp());
        double energyLoss = positiveDifference(
            originalStatus.getCurrentEnergy(), temporaryWeaponStatus.getCurrentEnergy());
        double shieldLoss = positiveDifference(
            originalStatus.getCurrentShield(), temporaryWeaponStatus.getCurrentShield());
        if (hpLoss == 0.0D && mpLoss == 0.0D && energyLoss == 0.0D && shieldLoss == 0.0D) {
            return;
        }

        StatusSnapshot restored = astPlayer.getStatusSnapshot();
        astPlayer.setStatusSnapshot(restored.withCurrentValues(
            restored.getCurrentHp() + hpLoss,
            restored.getCurrentMp() + mpLoss,
            restored.getCurrentEnergy() + energyLoss,
            restored.getCurrentShield() + shieldLoss
        ));
    }

    private double positiveDifference(double original, double temporary) {
        return Math.max(0.0D, original - temporary);
    }

    private @Nullable SkillBindPreset selectedPreset(@NotNull AstPlayer astPlayer) {
        UUID accountId = astPlayer.getAccount().getUuid();
        int selectedPresetIndex = presetService.selectedPresetIndex(accountId);
        return presetService.getPresets(accountId).stream()
            .filter(preset -> preset.isUnlocked() && preset.getPresetIndex() == selectedPresetIndex)
            .findFirst()
            .orElse(null);
    }

    private boolean hasUsableMainHandWeapon(@NotNull AstPlayer astPlayer) {
        return itemWeaponAttackService != null
            && itemWeaponAttackService.hasUsableMainHandWeapon(astPlayer);
    }

    private static @NotNull SlotAvailability availabilityFor(@NotNull SkillCastResult result) {
        if (result.success()) {
            return SlotAvailability.AVAILABLE;
        }
        PlayerMsgId messageId = result.messageId();
        if (messageId == PlayerMsgId.P_5892 || messageId == PlayerMsgId.P_5800) {
            return SlotAvailability.UNAVAILABLE;
        }
        if (messageId == PlayerMsgId.P_5802) {
            return SlotAvailability.COOLDOWN;
        }
        if (messageId == PlayerMsgId.P_5801) {
            return SlotAvailability.MANA;
        }
        if (messageId == PlayerMsgId.P_5806) {
            return SlotAvailability.ENERGY;
        }
        return SlotAvailability.BLOCKED;
    }

    private @NotNull Material parseMaterial(String value, @NotNull Material fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        Material material = MaterialNameResolver.match(value);
        return material == null ? fallback : material;
    }

    private record SlotView(
        String skillId,
        SkillDefinition definition,
        @NotNull String name,
        @NotNull Material material,
        boolean owned,
        @NotNull SlotAvailability availability,
        ResolvedLearnedSkill learnedResolution
    ) {
        private SlotView(
            String skillId,
            SkillDefinition definition,
            @NotNull String name,
            @NotNull Material material,
            boolean owned,
            @NotNull SlotAvailability availability
        ) {
            this(skillId, definition, name, material, owned, availability, null);
        }

        private boolean selectable() {
            // 所持済みだが使用許可を失ったスキルは赤表示のまま選択を許可し、
            // SkillService の統一経路から P_5863 をプレイヤーへ通知します。
            return availability == SlotAvailability.AVAILABLE
                || (availability == SlotAvailability.UNAVAILABLE
                    && skillId != null
                    && (owned && definition != null || !owned));
        }

        private boolean configured() {
            return skillId != null;
        }

        private @NotNull SlotView refreshAvailability(
            @NotNull SkillService skillService,
            @NotNull PlayerSkillCaster caster
        ) {
            if (!owned || definition == null || definition.getKind() != SkillKind.ACTIVE) {
                return this;
            }
            SlotAvailability nextAvailability;
            if (learnedResolution != null && !skillService.isPermitted(caster.player(), definition.getId())) {
                nextAvailability = SlotAvailability.UNAVAILABLE;
            } else {
                nextAvailability = availabilityFor(learnedResolution == null
                    ? skillService.canCast(caster, definition)
                    : skillService.canCast(caster, learnedResolution));
            }
            return nextAvailability == availability
                ? this
                : new SlotView(skillId, definition, name, material, true, nextAvailability, learnedResolution);
        }

        private int sprite() {
            if (!configured()) {
                return 0;
            }
            if (definition == null || material == Material.BARRIER) {
                return SkillIconCatalog.sprite("__unavailable__");
            }
            String spriteKey = SkillBindPreset.WEAPON_NORMAL_ATTACK_BINDING_ID.equals(skillId)
                ? skillId : definition.getId();
            return SkillIconCatalog.sprite(spriteKey);
        }

        private @Nullable CooldownView cooldown(
            @NotNull SkillService skillService,
            @NotNull PlayerSkillCaster caster
        ) {
            if (availability != SlotAvailability.COOLDOWN || definition == null || skillId == null) {
                return null;
            }
            String cooldownId = skillService.resolveCooldownId(definition.getId());
            long totalTicks = skillService.getCooldownDurationTicks(caster, cooldownId);
            if (totalTicks <= 0L) {
                totalTicks = learnedResolution == null
                    ? definition.getCooldownTicks()
                    : skillService.resolvedCooldownTicks(caster, learnedResolution);
            }
            totalTicks = Math.max(1L, totalTicks);
            long remainingTicks = Math.min(
                totalTicks,
                skillService.getRemainingCooldownTicks(caster, cooldownId)
            );
            return new CooldownView(remainingTicks, totalTicks);
        }
    }

    private record CooldownView(long remaining, long total) {
        private int filled() {
            return (int) Math.ceil((double) remaining / total * COOLDOWN_BAR_LENGTH);
        }

        private static String seconds(long ticks) {
            long tenths = ticks / 2 + ticks % 2;
            return (tenths / 10) + "." + (tenths % 10);
        }
    }

    private enum SlotAvailability {
        AVAILABLE('r'),
        COOLDOWN('c'),
        MANA('m'),
        ENERGY('e'),
        BLOCKED('b'),
        UNAVAILABLE('u');

        private final char hudCode;

        SlotAvailability(char hudCode) {
            this.hudCode = hudCode;
        }
    }

    private static @NotNull Component legacyComponent(@NotNull String text) {
        return LegacyComponentSerializer.legacySection().deserialize(
            ColorCodeUtil.translateAlternateColorCodes(text)
        );
    }

    private enum RingPhase {
        SELECTING,
        WAITING_CAST
    }

    /** 同じクライアント tick の左クリック候補が共有する確定入力です。 */
    static final class SelectionClick {
        private @Nullable Integer focus;
        private @Nullable AstPlayer requester;

        /** クリックが送られたクライアント tick の終端で対象となった枠を記録します。 */
        void captureFocus(int focus) {
            this.focus = focus;
        }

        /** 記録済みの枠を使い、終端を未観測の場合だけ現在の視点を取得します。 */
        int focusOr(@NotNull IntSupplier currentFocus) {
            return focus == null ? currentFocus.getAsInt() : focus;
        }
    }

    private static final class RingSession {
        private ActionRingAim aim;
        private final List<SlotView> slots;
        private final int[] spriteIds;
        private final CooldownView[] cooldownViews = new CooldownView[SLOT_COUNT];
        private final Player viewer;
        private final SkillService skillService;
        private final PlayerSkillCaster caster;
        private final SkillActionRingHud.View hud;
        private final @Nullable AttributeInstance blockBreakSpeedAttribute;
        private final double originalBlockBreakSpeed;
        private final int hotbarSlot;
        private final PlayerMsgId selectionInstruction;
        private int focusedIndex = -1;
        private @Nullable Vector followedDirection;
        private @Nullable SelectionClick currentClick;
        private int selectedIndex = -1;
        private int confirmedIndex = -1;
        private RingPhase phase = RingPhase.SELECTING;
        private long phaseElapsedTicks;
        private int introFrame;
        private int focusPulse = 3;

        private RingSession(
            @NotNull Player player,
            @NotNull List<SlotView> slots,
            @NotNull SkillService skillService,
            @NotNull PlayerSkillCaster caster,
            @NotNull SkillActionRingHud.View hud,
            @NotNull PlayerMsgId selectionInstruction
        ) {
            this.aim = ActionRingAim.from(player.getEyeLocation().getDirection());
            this.slots = slots;
            this.spriteIds = slots.stream().mapToInt(SlotView::sprite).toArray();
            this.viewer = player;
            this.skillService = skillService;
            this.caster = caster;
            this.hud = hud;
            this.selectionInstruction = selectionInstruction;
            this.hotbarSlot = player.getInventory().getHeldItemSlot();
            this.blockBreakSpeedAttribute = player.getAttribute(Attribute.BLOCK_BREAK_SPEED);
            this.originalBlockBreakSpeed = blockBreakSpeedAttribute == null ? 0.0D : blockBreakSpeedAttribute.getBaseValue();
        }

        private static @NotNull RingSession create(
            @NotNull Player player,
            @NotNull List<SlotView> slots,
            @NotNull SkillService skillService,
            @NotNull PlayerSkillCaster caster,
            @NotNull SkillActionRingHud.View hud,
            @NotNull PlayerMsgId selectionInstruction
        ) {
            RingSession session = new RingSession(player, slots, skillService, caster, hud, selectionInstruction);
            try {
                if (session.blockBreakSpeedAttribute != null) {
                    session.blockBreakSpeedAttribute.setBaseValue(SELECTING_BLOCK_BREAK_SPEED);
                }
                session.refreshSlotAvailability();
                session.renderHud();
                return session;
            } catch (RuntimeException | Error failure) {
                try {
                    session.destroy(false);
                } catch (RuntimeException | Error cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
                throw failure;
            }
        }

        private int hotbarSlot() {
            return hotbarSlot;
        }

        /** 視線と選択状態に合わせて固定 HUD を更新します。 */
        private boolean tick(@NotNull Player player) {
            if (hud.interrupted()) {
                return false;
            }
            phaseElapsedTicks++;
            if (selectionExpired()) {
                GuiSound.CLOSE.play(player);
                return false;
            }
            if (phase == RingPhase.SELECTING) {
                int focus = resolveFocusedIndex(player.getEyeLocation().getDirection(), true);
                refreshSelection(focus, true);
            }
            introFrame = Math.min(introFrame + 1, SkillActionRingHud.INTRO_FRAMES - 1);
            renderHud();
            return !hud.interrupted();
        }

        private boolean hasConfirmedSelection() {
            return phase == RingPhase.WAITING_CAST;
        }

        private boolean selectionExpired() {
            return phase == RingPhase.SELECTING && phaseElapsedTicks > RING_DISPLAY_LIMIT_TICKS;
        }

        /** 固定 HUD に、サーバーで確定した選択と表示状態を渡します。 */
        private void renderHud() {
            List<SkillActionRingHud.Slot> frameSlots = new ArrayList<>(slots.size());
            for (int index = 0; index < slots.size(); index++) {
                SlotView slot = slots.get(index);
                int sprite = spriteIds[index];
                if (sprite == 0) {
                    sprite = SkillIconCatalog.sprite("__unavailable__");
                }
                CooldownView cooldown = cooldownViews[index];
                frameSlots.add(new SkillActionRingHud.Slot(sprite, slot.availability().hudCode,
                    cooldown == null ? 0 : cooldown.filled()));
            }
            CooldownView cooldown = focusedIndex < 0 ? null : cooldownViews[focusedIndex];
            int cooldownTenths = cooldown == null ? -1
                : (int) Math.min(10_000L, cooldown.remaining() / 2L + cooldown.remaining() % 2L);
            hud.render(new SkillActionRingHud.Frame(List.copyOf(frameSlots), focusedIndex, confirmedIndex, timerFilled(),
                introFrame, (int) Math.min(phaseElapsedTicks, SkillActionRingHud.CONFIRM_FRAMES - 1),
                focusPulse, selectionInstruction == PlayerMsgId.P_5871, cooldownTenths,
                hudDetail(cooldown)));
        }

        private Component hudDetail(@Nullable CooldownView cooldown) {
            if (confirmedIndex >= 0) {
                return hudSkillDetail(slots.get(confirmedIndex), PlayerMsgResource.getComponent(PlayerMsgId.P_5886.getId()));
            }
            PlayerMsgId hint = selectionInstruction == PlayerMsgId.P_5871 ? PlayerMsgId.P_5890 : PlayerMsgId.P_5885;
            if (focusedIndex < 0) {
                return PlayerMsgResource.getComponent(hint.getId());
            }
            SlotView slot = slots.get(focusedIndex);
            Component status = cooldown != null
                ? Component.text(CooldownView.seconds(cooldown.remaining()) + "s", NamedTextColor.GOLD)
                : switch (slot.availability()) {
                    case MANA -> PlayerMsgResource.getComponent(PlayerMsgId.P_5887.getId());
                    case ENERGY -> PlayerMsgResource.getComponent(PlayerMsgId.P_5888.getId());
                    case BLOCKED, UNAVAILABLE, COOLDOWN -> PlayerMsgResource.getComponent(PlayerMsgId.P_5889.getId());
                    case AVAILABLE -> Component.empty();
                };
            return hudSkillDetail(slot, status);
        }

        /** 発動可否にかかわらず、設定色を保持したスキル名と独立した色の案内を並べます。 */
        private static Component hudSkillDetail(SlotView slot, Component status) {
            String name = PlainTextComponentSerializer.plainText().serialize(legacyComponent(slot.name()));
            if (name.isBlank()) {
                return status;
            }
            Component label = ColorCodeUtil.toComponent(slot.name(), "", NamedTextColor.WHITE).decorate(TextDecoration.BOLD);
            return status.equals(Component.empty()) ? label
                : Component.empty().append(label).append(Component.space()).append(status);
        }

        private boolean canActivateSelected() {
            return !hud.interrupted()
                && selectedIndex >= 0
                && selectedIndex < slots.size()
                && slots.get(selectedIndex).selectable();
        }

        private void refreshSlotAvailability() {
            for (int index = 0; index < slots.size(); index++) {
                SlotView slot = slots.get(index).refreshAvailability(skillService, caster);
                slots.set(index, slot);
                cooldownViews[index] = slot.cooldown(skillService, caster);
            }
        }

        /**
         * 現在の選択を確定し、残り時間ラベルを非表示にします。
         */
        private void confirmSelection() {
            confirmedIndex = selectedIndex;
            phase = RingPhase.WAITING_CAST;
            phaseElapsedTicks = 0L;
            renderHud();
        }

        private @Nullable SlotView selectedSlot() {
            if (confirmedIndex < 0 || confirmedIndex >= slots.size()) {
                return null;
            }
            return slots.get(confirmedIndex);
        }

        /**
         * 視線から決めた強調枠と、現在発動可能な枠を更新します。
         *
         * @param nextFocus 視線から決めた枠。中央は -1
         * @param periodic 定期更新で枠の切り替え音と演出を進める場合は true
         */
        private void refreshSelection(int nextFocus, boolean periodic) {
            refreshSlotAvailability();
            if (nextFocus != focusedIndex) {
                focusPulse = 0;
            } else if (periodic) {
                focusPulse = Math.min(3, focusPulse + 1);
            }
            focusedIndex = nextFocus;
            int nextSelectedIndex = focusedIndex >= 0 && slots.get(focusedIndex).selectable() ? focusedIndex : -1;
            if (nextSelectedIndex != selectedIndex) {
                selectedIndex = nextSelectedIndex;
                if (periodic && selectedIndex >= 0) {
                    GuiSound.RING_SWITCH.play(viewer);
                }
            }
        }

        /** Java 版の確定時は追従後の視点基準を試算し、次の定期更新まで基準を保持します。 */
        private int resolveFocusedIndex(@NotNull Vector direction, boolean periodic) {
            if (!periodic && direction.equals(followedDirection)) {
                return aim.focus(direction, slots.size(), focusedIndex);
            }
            ActionRingAim currentAim = aim.follow(direction, VIEW_FOLLOW_BLEND);
            if (periodic) {
                aim = currentAim;
                followedDirection = direction;
            }
            return currentAim.focus(direction, slots.size(), focusedIndex);
        }

        private int timerFilled() {
            long remainingTicks = Math.max(0L, RING_DISPLAY_LIMIT_TICKS - phaseElapsedTicks);
            return (int) Math.round((double) remainingTicks / RING_DISPLAY_LIMIT_TICKS * TIMER_BAR_LENGTH);
        }

        private void destroy(boolean animate) {
            try {
                hud.close(animate);
            } finally {
                if (blockBreakSpeedAttribute != null) {
                    blockBreakSpeedAttribute.setBaseValue(originalBlockBreakSpeed);
                }
            }
        }
    }
}
