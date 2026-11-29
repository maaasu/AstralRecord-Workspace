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
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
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

/**
 * スキル発動前のアクションリング表示と選択状態を管理します。
 */
public final class SkillActionRingService {
    private static final int SLOT_COUNT = SkillBindPreset.ACTION_RING_SLOT_COUNT;
    private static final double RING_DISTANCE = 3.0D;
    private static final double RING_RADIUS = 1.12D;
    // テクスチャの 128 px に対しアイコン中心の半径は 42 px、意匠の最大半径は 61 px。
    private static final double OUTLINE_SIZE = RING_RADIUS * 128.0D / 42.0D;
    private static final double OUTLINE_RADIUS = OUTLINE_SIZE * 61.0D / 128.0D;
    private static final double OUTLINE_DEPTH = 0.14D;
    private static final double BEDROCK_HUD_FOCUS_DEGREES = 3.0D;
    private static final double BEDROCK_HUD_RELEASE_DEGREES = 2.0D;
    private static final double VIEW_FOLLOW_BLEND = 0.50D;
    private static final double BEDROCK_WORLD_FOLLOW_BLEND = 0.85D;
    private static final double COLLISION_SAFETY_MARGIN = 0.06D;
    private static final int COLLISION_REFRESH_INTERVAL_TICKS = 4;
    private static final double ITEM_COLLISION_HALF_SIZE = 0.34D;
    private static final double TEXT_COLLISION_HALF_WIDTH = 1.40D;
    private static final double BEDROCK_STATUS_COLLISION_HALF_WIDTH = 0.60D;
    private static final double TEXT_COLLISION_HALF_HEIGHT = 0.24D;
    private static final int COLLISION_PERIMETER_SAMPLES = 12;
    private static final float LABEL_TEXT_SCALE = 0.60F;
    private static final float DETAIL_TEXT_SCALE = 0.44F;
    private static final float RIM_TEXT_SCALE = 0.48F;
    private static final double DETAIL_LABEL_OFFSET = 0.02D;
    private static final double CONFIRMED_LABEL_OFFSET = -0.43D;
    private static final double SCALE_RECOVERY_BLEND = 0.35D;
    private static final double BEDROCK_SCALE_RECOVERY_BLEND = 0.60D;
    private static final double SCALE_RECOVERY_EPSILON = 0.005D;
    private static final int TIMER_BAR_LENGTH = ActionRingPanel.TIMER_STEPS;
    private static final int COOLDOWN_BAR_LENGTH = ActionRingPanel.GAUGE_STEPS;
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
    private final SkillActionRingDisplay actionRingDisplay;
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
     * @param plugin scheduler とエンティティ生成に使用するプラグイン
     * @param presetService スキルバインド数の取得に使用するサービス
     * @param skillService 発動可否とクールダウンの参照先
     * @param ownershipService 習得スキルの参照先
     * @param permissionService スキル使用許可の参照先
     * @param resourcePackService 両版のパック適用状態の参照先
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
        this.actionRingDisplay = new SkillActionRingDisplay();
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
        if (sessions.containsKey(playerId)) {
            return false;
        }
        // 旧パックの一体型モデルは8方向固定です。少数の枠は個別の表示で描きます。
        boolean fullRing = slots.size() == SLOT_COUNT;
        // 統合版は呼び出し元でホットバーへ振り分けます。
        boolean bedrock = false;
        actionRingHud.closeImmediately(player);
        SkillActionRingHud.View hud = hasScreenHud(playerId, bedrock) ? actionRingHud.open(astPlayer, bedrock) : null;
        RingSession session;
        try {
            session = RingSession.create(
                player,
                slots,
                actionRingDisplay,
                skillService,
                caster,
                fullRing && (bedrock || resourcePackService.hasManagedJavaPack(playerId)),
                bedrock,
                fullRing && !bedrock && resourcePackService.hasActionRingPanel(playerId, SkillIconCatalog.revision()),
                hud,
                selectionInstruction
            );
        } catch (RuntimeException | Error failure) {
            if (hud != null) {
                hud.close(false);
            }
            throw failure;
        }
        if (hud != null && hud.interrupted()) {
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
    private boolean hasScreenHud(UUID playerId, boolean bedrock) {
        return bedrock ? resourcePackService.hasBedrockActionRingHud(playerId, SkillIconCatalog.bedrockHudRevision())
            : resourcePackService.hasActionRingPanel(playerId, SkillIconCatalog.hudRevision());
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
        Player player = astPlayer.getBukkit();
        RingSession session = sessions.get(player.getUniqueId());
        if (session == null || !player.isOnline() || astPlayer.getAccount().getMode() != AccountMode.PLAYER) {
            return false;
        }
        if (!hasUsableMainHandWeapon(astPlayer) || session.hasConfirmedSelection()) {
            GuiSound.DENY.play(player);
            return false;
        }
        if (session.hud != null && !session.hud.interrupted()) {
            session.refreshSelection(player.getEyeLocation(), false);
        }
        if (!session.canActivateSelected()) {
            if (session.hud != null) {
                session.renderHud();
            }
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
        long observedClientTicks = session.clientTicks;
        if (session.hasConfirmedSelection()) {
            return () -> activateConfirmed(astPlayer, session);
        }
        return () -> requestConfirmation(astPlayer, session, observedClientTicks);
    }

    /**
     * クライアントの同じ tick でクリックの後に送られる視線を受け取ってから確定します。
     *
     * @param player 終端パケットを送ったプレイヤー
     */
    public void onClientTickEnd(@NotNull Player player) {
        RingSession session = sessions.get(player.getUniqueId());
        if (session != null && session.hud != null && !session.hasConfirmedSelection()) {
            session.clientTicks++;
            finishConfirmation(player, session, session.pendingConfirmation);
        }
    }

    /**
     * 長押しを開始したリングが Java 版の固定 HUD を使うかを返します。
     *
     * @param player 長押しを開始したプレイヤー
     * @return 固定 HUD が表示中の場合は true
     */
    boolean usesFixedHud(@NotNull Player player) {
        RingSession session = sessions.get(player.getUniqueId());
        return session != null && session.hud != null;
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

    /** 終端待ちの確定を登録し、既に終端を受けた空振り補完や非対応クライアントにも対応します。 */
    private void requestConfirmation(@NotNull AstPlayer astPlayer, @NotNull RingSession session, long observedClientTicks) {
        Player player = astPlayer.getBukkit();
        if (sessions.get(player.getUniqueId()) != session || session.hasConfirmedSelection()
            || session.pendingConfirmation != null) {
            return;
        }
        if (session.hud == null || session.clientTicks != observedClientTicks) {
            confirmSelected(astPlayer);
            return;
        }
        Runnable confirmation = () -> confirmSelected(astPlayer);
        session.pendingConfirmation = confirmation;
        plugin.getServer().getScheduler().runTaskLater(plugin,
            () -> finishConfirmation(player, session, confirmation), CONFIRMATION_FALLBACK_TICKS);
    }

    /** 終端受信またはタイムアウトの早い方で、同じリングに残る確定操作を一度だけ実行します。 */
    private void finishConfirmation(@NotNull Player player, @NotNull RingSession session, @Nullable Runnable confirmation) {
        if (confirmation == null || session.pendingConfirmation != confirmation
            || sessions.get(player.getUniqueId()) != session) {
            return;
        }
        session.pendingConfirmation = null;
        if (player.isOnline()) {
            confirmation.run();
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
     * Java 版は次の右クリックで第1枠を発動するよう予約します。
     *
     * @param astPlayer 対象プレイヤー
     */
    public void prepareProgressionPresetSelection(@NotNull AstPlayer astPlayer) {
        Player player = astPlayer.getBukkit();
        close(player);
        if (astPlayer.isBedrock()) {
            forgetBedrockHotbar(player);
        } else {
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
            boolean packReady = session.hud == null || hasScreenHud(entry.getKey(), session.bedrock);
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

        private @NotNull String statusText(@Nullable CooldownView cooldown, boolean javaPanel, boolean bedrock) {
            return cooldown == null ? availability.label() : cooldown.text(javaPanel, bedrock);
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

        private @NotNull String color(boolean selected) {
            if (selected) {
                return ColorCodeUtil.YELLOW;
            }
            if (availability == SlotAvailability.COOLDOWN) {
                return ColorCodeUtil.GRAY;
            }
            if (availability != SlotAvailability.AVAILABLE) {
                return ColorCodeUtil.RED;
            }
            return ColorCodeUtil.GREEN;
        }
    }

    private record CooldownView(long remaining, long total) {
        private int filled() {
            return (int) Math.ceil((double) remaining / total * COOLDOWN_BAR_LENGTH);
        }

        private String text(boolean javaPanel, boolean bedrock) {
            String value = seconds(remaining);
            if (bedrock) {
                value += " / " + seconds(total);
            }
            String label = PlayerMsgResource.format(PlayerMsgId.P_5857.getId(), value);
            if (javaPanel || bedrock) {
                return label;
            }
            int filled = filled();
            return label + " " + ColorCodeUtil.YELLOW + "|".repeat(filled)
                + ColorCodeUtil.DARK_GRAY + "|".repeat(COOLDOWN_BAR_LENGTH - filled);
        }

        private static String seconds(long ticks) {
            long tenths = ticks / 2 + ticks % 2;
            return (tenths / 10) + "." + (tenths % 10);
        }
    }

    private enum SlotAvailability {
        AVAILABLE("", false, 'r'),
        COOLDOWN("", true, 'c'),
        MANA("MP", true, 'm'),
        ENERGY("ENG", true, 'e'),
        BLOCKED("NG", true, 'b'),
        UNAVAILABLE("", false, 'u');

        private final String label;
        private final boolean temporarilyUnavailable;
        private final char hudCode;

        SlotAvailability(@NotNull String label, boolean temporarilyUnavailable, char hudCode) {
            this.label = label;
            this.temporarilyUnavailable = temporarilyUnavailable;
            this.hudCode = hudCode;
        }

        private @NotNull String label() {
            return label;
        }

        private boolean temporarilyUnavailable() {
            return temporarilyUnavailable;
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

    private static final class RingSession {
        private ActionRingAim aim;
        private final List<SlotView> slots;
        private final List<ItemStack> iconItemStacks;
        private final long spriteIds;
        private final CooldownView[] cooldownViews = new CooldownView[SLOT_COUNT];
        private final boolean bedrock;
        private final boolean javaPanel;
        private final Player viewer;
        private final SkillActionRingDisplay actionRingDisplay;
        private final SkillService skillService;
        private final PlayerSkillCaster caster;
        private final List<SkillActionRingDisplay.DisplayEntity> icons;
        private final List<SkillActionRingDisplay.DisplayEntity> fallbackRim = new ArrayList<>();
        private final @Nullable SkillActionRingDisplay.Outline outline;
        private final @Nullable SkillActionRingHud.View hud;
        private final AttributeInstance blockBreakSpeedAttribute;
        private final Double originalBlockBreakSpeed;
        private final int hotbarSlot;
        private SkillActionRingDisplay.DisplayEntity timerLabel;
        private SkillActionRingDisplay.DisplayEntity instructionLabel;
        private SkillActionRingDisplay.DisplayEntity detailLabel;
        private Location renderedCenter;
        private Vector renderedNormal;
        private Vector renderedRight;
        private Vector renderedUp;
        private double renderedScale = Double.NaN;
        private boolean snappingMotion;
        private double layoutScale = 1.0D;
        private double collisionScale = 1.0D;
        private Location collisionEye;
        private Vector collisionNormal;
        private Vector collisionRight;
        private Vector collisionUp;
        private int ticksSinceCollisionCheck;
        private int focusedIndex = -1;
        private @Nullable Vector followedDirection;
        private long clientTicks;
        private @Nullable Runnable pendingConfirmation;
        private double bedrockHudYaw;
        private double bedrockHudPitch;
        private int selectedIndex = -1;
        private int renderedSelection = -1;
        private int renderedDimmedSlots = -1;
        private long renderedGauges = -1;
        private int confirmedIndex = -1;
        private RingPhase phase = RingPhase.SELECTING;
        private long phaseElapsedTicks;
        private int introFrame;
        private int focusPulse = 3;
        private PlayerMsgId selectionInstruction = PlayerMsgId.P_5854;

        private RingSession(
            @NotNull ActionRingAim aim,
            @NotNull List<SlotView> slots,
            @NotNull Player viewer,
            @NotNull SkillActionRingDisplay actionRingDisplay,
            @NotNull SkillService skillService,
            @NotNull PlayerSkillCaster caster,
            boolean useOutline,
            boolean bedrock,
            boolean javaPanel,
            @Nullable SkillActionRingHud.View hud,
            int hotbarSlot,
            AttributeInstance blockBreakSpeedAttribute,
            Double originalBlockBreakSpeed
        ) {
            this.aim = aim;
            this.slots = slots;
            this.iconItemStacks = new ArrayList<>(slots.size());
            this.spriteIds = packSprites(slots);
            this.bedrock = bedrock;
            this.javaPanel = javaPanel;
            this.viewer = viewer;
            this.actionRingDisplay = actionRingDisplay;
            this.skillService = skillService;
            this.caster = caster;
            this.hud = hud;
            this.outline = hud == null && useOutline ? actionRingDisplay.outline(bedrock, javaPanel) : null;
            this.icons = new ArrayList<>(slots.size());
            this.hotbarSlot = hotbarSlot;
            this.blockBreakSpeedAttribute = blockBreakSpeedAttribute;
            this.originalBlockBreakSpeed = originalBlockBreakSpeed;
        }

        private static @NotNull RingSession create(
            @NotNull Player player,
            @NotNull List<SlotView> slots,
            @NotNull SkillActionRingDisplay actionRingDisplay,
            @NotNull SkillService skillService,
            @NotNull PlayerSkillCaster caster,
            boolean useOutline,
            boolean bedrock,
            boolean javaPanel,
            @Nullable SkillActionRingHud.View hud,
            @NotNull PlayerMsgId selectionInstruction
        ) {
            Location eye = player.getEyeLocation();
            AttributeInstance blockBreakSpeed = player.getAttribute(Attribute.BLOCK_BREAK_SPEED);
            Double originalBlockBreakSpeed = blockBreakSpeed == null ? null : blockBreakSpeed.getBaseValue();
            RingSession session = new RingSession(
                ActionRingAim.from(eye.getDirection()),
                slots,
                player,
                actionRingDisplay,
                skillService,
                caster,
                useOutline,
                bedrock,
                javaPanel,
                hud,
                player.getInventory().getHeldItemSlot(),
                blockBreakSpeed,
                originalBlockBreakSpeed
            );
            try {
                if (blockBreakSpeed != null) {
                    blockBreakSpeed.setBaseValue(SELECTING_BLOCK_BREAK_SPEED);
                }
                session.selectionInstruction = selectionInstruction;
                session.bedrockHudYaw = eye.getYaw();
                session.bedrockHudPitch = eye.getPitch();
                if (hud == null) {
                    session.updateLayout(player);
                    session.spawnEntities(player);
                } else {
                    session.refreshSlotAvailability();
                    session.renderHud();
                }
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

        private static long packSprites(List<SlotView> slots) {
            long packed = 0;
            for (int index = 0; index < slots.size(); index++) {
                packed |= (long) slots.get(index).sprite() << (8 * index);
            }
            return packed;
        }

        private int spriteAt(int index) {
            return (int) ((spriteIds >>> (8 * index)) & 0xff);
        }

        /**
         * 現在の衝突回避レイアウトで表示 entity を生成します。
         *
         * @param player 表示を受け取るプレイヤー
         */
        private void spawnEntities(@NotNull Player player) {
            Location center = currentCenter();
            for (int index = 0; index < slots.size(); index++) {
                cooldownViews[index] = slots.get(index).cooldown(skillService, caster);
            }
            // 統合版の拡張は一体型モデルの内容を確認してから、不要な個別表示を抑止します。
            updateOutline(center, true);
            for (int index = 0; index < slots.size(); index++) {
                SlotView slot = slots.get(index);
                Location location = iconLocation(center, index);
                boolean separateIcon = !javaPanel || spriteAt(index) == 0;
                ItemStack item = separateIcon ? createIconItemStack(slot) : null;
                iconItemStacks.add(item);
                SkillActionRingDisplay.DisplayEntity icon = item != null ? actionRingDisplay.item(
                    location, item, scaledItemScale(slot, false),
                    outline != null ? outline.iconUuid(index) : null
                ) : null;
                if (icon != null) {
                    icon.spawn(player);
                }
                icons.add(icon);
            }
            if (bedrock && outline != null) {
                outline.syncBedrockIcons(player);
            }
            if (bedrock || outline == null) {
                for (int index = 0; index < slots.size(); index++) {
                    var dot = actionRingDisplay.text(fallbackRimLocation(center, index),
                        fallbackSlotMarker(index), scaledTextScale(RIM_TEXT_SCALE),
                        outline == null ? null : outline.fallbackUuid(index));
                    dot.spawn(player);
                    fallbackRim.add(dot);
                }
            }
            detailLabel = actionRingDisplay.text(detailLabelLocation(center), Component.empty(),
                scaledTextScale(DETAIL_TEXT_SCALE));
            detailLabel.spawn(player);
            if (!javaPanel) {
                timerLabel = actionRingDisplay.text(
                    timerLocation(center), legacyComponent(timerText()), scaledTextScale(LABEL_TEXT_SCALE),
                    outline != null ? outline.fallbackUuid(SLOT_COUNT) : null
                );
                timerLabel.spawn(player);
            }
            instructionLabel = actionRingDisplay.text(
                instructionLocation(center),
                PlayerMsgResource.getComponent(selectionInstruction.getId()),
                scaledTextScale(LABEL_TEXT_SCALE)
            );
            instructionLabel.spawn(player);
        }

        /**
         * スロット定義からアイコンを作成し、PLAYER_HEAD には設定済みのテクスチャを適用します。
         *
         * @param slot 表示するスロット
         * @return リングに表示するアイコンアイテム
         */
        private @NotNull ItemStack createIconItemStack(@NotNull SlotView slot) {
            ItemStack itemStack = new ItemStack(slot.material());
            SkillDefinition definition = slot.definition();
            HeadTextureItemStackSupport.apply(
                itemStack,
                definition == null ? null : definition.getIconTexture()
            );
            return itemStack;
        }

        /**
         * 視線、衝突および選択状態に合わせてリングを更新します。
         *
         * @param player 表示を受け取るプレイヤー
         * @return リング表示を継続する場合は {@code true}
         */
        private boolean tick(@NotNull Player player) {
            Location center = null;
            if (hud == null) {
                center = updateLayout(player);
                if (center.getWorld() == null) {
                    return false;
                }
            } else if (hud.interrupted()) {
                return false;
            }
            phaseElapsedTicks++;
            if (selectionExpired()) {
                GuiSound.CLOSE.play(player);
                return false;
            }
            if (phase == RingPhase.SELECTING) {
                refreshSelection(player.getEyeLocation(), true);
            }

            if (hud != null) {
                introFrame = Math.min(introFrame + animationStep(), SkillActionRingHud.INTRO_FRAMES - 1);
                renderHud();
                return !hud.interrupted();
            }

            if (!bedrock) {
                updateMotionSnapping(layoutScale < renderedScale);
            }
            boolean layoutChanged = renderedCenter == null
                || !renderedCenter.equals(center)
                || !renderedNormal.equals(aim.normal())
                || !renderedRight.equals(aim.right())
                || !renderedUp.equals(aim.up())
                || Double.compare(renderedScale, layoutScale) != 0
                || phase == RingPhase.WAITING_CAST && phaseElapsedTicks == 1;
            if (layoutChanged) {
                renderedCenter = center.clone();
                renderedNormal = aim.normal().clone();
                renderedRight = aim.right().clone();
                renderedUp = aim.up().clone();
                renderedScale = layoutScale;
            }
            updateOutline(center, layoutChanged);
            for (int index = 0; index < fallbackRim.size(); index++) {
                var dot = fallbackRim.get(index);
                if (layoutChanged) {
                    dot.teleport(player, fallbackRimLocation(center, index));
                }
                actionRingDisplay.updateText(player, dot, fallbackSlotMarker(index), scaledTextScale(RIM_TEXT_SCALE));
            }
            for (int index = 0; index < slots.size(); index++) {
                if (phase == RingPhase.WAITING_CAST && index != confirmedIndex) {
                    continue;
                }
                SlotView slot = slots.get(index);
                boolean selected = index == selectedIndex && slot.selectable();
                SkillActionRingDisplay.DisplayEntity icon = icons.get(index);
                if (icon != null) {
                    if (layoutChanged) {
                        icon.teleport(player, iconLocation(center, index));
                    }
                    actionRingDisplay.updateItem(player, icon, iconItemStacks.get(index), selected, scaledItemScale(slot, selected));
                }
            }
            updateDetailLabel(center, layoutChanged);
            updateTimer(center, layoutChanged);
            updateInstruction(center, layoutChanged);
            return true;
        }

        private void updateMotionSnapping(boolean snap) {
            if (snappingMotion == snap) {
                return;
            }
            snappingMotion = snap;
            if (outline != null) {
                outline.setMotionSnapping(viewer, snap);
            }
            for (var icon : icons) {
                if (icon != null) {
                    icon.setMotionSnapping(viewer, snap);
                }
            }
            for (var dot : fallbackRim) {
                dot.setMotionSnapping(viewer, snap);
            }
            if (timerLabel != null) {
                timerLabel.setMotionSnapping(viewer, snap);
            }
            detailLabel.setMotionSnapping(viewer, snap);
            instructionLabel.setMotionSnapping(viewer, snap);
        }

        private boolean hasConfirmedSelection() {
            return phase == RingPhase.WAITING_CAST;
        }

        private boolean selectionExpired() {
            return phase == RingPhase.SELECTING && phaseElapsedTicks > RING_DISPLAY_LIMIT_TICKS;
        }

        /** 両版の固定 HUD に、サーバーで確定した選択と表示状態を渡します。 */
        private void renderHud() {
            if (hud == null) {
                return;
            }
            List<SkillActionRingHud.Slot> frameSlots = new ArrayList<>(slots.size());
            for (int index = 0; index < slots.size(); index++) {
                SlotView slot = slots.get(index);
                int sprite = spriteAt(index);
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
                introFrame, (int) Math.min(phaseElapsedTicks * animationStep(), SkillActionRingHud.CONFIRM_FRAMES - 1),
                focusPulse, selectionInstruction == PlayerMsgId.P_5871, cooldownTenths,
                bedrock ? Component.empty() : hudDetail(cooldown)));
        }

        private int animationStep() {
            return bedrock ? SkillActionRingHud.BEDROCK_ANIMATION_STEP : 1;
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
            return (hud == null || !hud.interrupted())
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
            if (hud != null) {
                renderHud();
                return;
            }
            ticksSinceCollisionCheck = COLLISION_REFRESH_INTERVAL_TICKS;
            for (int index = 0; index < slots.size(); index++) {
                if (index != confirmedIndex) {
                    SkillActionRingDisplay.DisplayEntity icon = icons.get(index);
                    if (icon != null) {
                        icon.destroy(viewer);
                    }
                }
            }
            if (timerLabel != null) {
                actionRingDisplay.updateText(viewer, timerLabel, Component.empty(), scaledTextScale(LABEL_TEXT_SCALE));
            }
        }

        private @Nullable SlotView selectedSlot() {
            if (confirmedIndex < 0 || confirmedIndex >= slots.size()) {
                return null;
            }
            return slots.get(confirmedIndex);
        }

        /**
         * 視点追従と衝突回避を反映した現在のリング中心を更新します。
         * 視点・姿勢の変更時は即時、静止中は4 tickごとに衝突を再確認します。
         *
         * @param player リングを表示しているプレイヤー
         * @return 反映後のリング中心
         */
        private @NotNull Location updateLayout(@NotNull Player player) {
            Location eye = player.getEyeLocation();
            double blend = bedrock ? BEDROCK_WORLD_FOLLOW_BLEND : VIEW_FOLLOW_BLEND;
            aim = aim.follow(eye.getDirection(), blend);
            eye.setYaw(0);
            eye.setPitch(0);
            if (++ticksSinceCollisionCheck >= COLLISION_REFRESH_INTERVAL_TICKS
                || collisionEye == null
                || !collisionEye.equals(eye)
                || !collisionNormal.equals(aim.normal())
                || !collisionRight.equals(aim.right())
                || !collisionUp.equals(aim.up())) {
                collisionScale = resolveLayoutScale(eye);
                if (collisionEye == null) {
                    layoutScale = collisionScale;
                }
                collisionEye = eye.clone();
                collisionNormal = aim.normal().clone();
                collisionRight = aim.right().clone();
                collisionUp = aim.up().clone();
                ticksSinceCollisionCheck = 0;
            }
            // 手前への退避はすぐ反映し、障害物が外れたときだけ段階的に戻します。
            double recovery = collisionScale - layoutScale;
            double recoveryBlend = bedrock ? BEDROCK_SCALE_RECOVERY_BLEND : SCALE_RECOVERY_BLEND;
            layoutScale = recovery <= SCALE_RECOVERY_EPSILON ? collisionScale : layoutScale + recovery * recoveryBlend;
            return currentCenter(eye);
        }

        /**
         * 現在のレイアウト倍率でリング中心を返します。
         *
         * @return リング中心
         */
        private @NotNull Location currentCenter() {
            Location eye = viewer.getEyeLocation();
            eye.setYaw(0);
            eye.setPitch(0);
            return currentCenter(eye);
        }

        /**
         * 指定した視点位置と現在のレイアウト倍率からリング中心を返します。
         *
         * @param eye 視点位置
         * @return リング中心
         */
        private @NotNull Location currentCenter(@NotNull Location eye) {
            return eye.clone().add(aim.normal().clone().multiply(RING_DISTANCE * layoutScale));
        }

        /**
         * リング全体が衝突ブロックの手前に収まる最大倍率を返します。
         *
         * <p>中心、円周、アイコンおよび文字表示の代表的な外周を視点から ray trace し、
         * 非通過ブロックの collision shape に当たる場合だけ縮小します。</p>
         *
         * @param eye 視点位置
         * @return 0.0 から 1.0 のレイアウト倍率
         */
        private double resolveLayoutScale(@NotNull Location eye) {
            if (eye.getWorld() == null) {
                return 0.0D;
            }
            double scale = collisionFreeScale(eye, aim.normal().clone().multiply(RING_DISTANCE), 1.0D);
            Vector outlineCenter = aim.normal().clone().multiply(RING_DISTANCE + OUTLINE_DEPTH);
            for (int index = 0; index < COLLISION_PERIMETER_SAMPLES; index++) {
                double angle = ((Math.PI * 2.0D) / COLLISION_PERIMETER_SAMPLES) * index;
                Vector offset = outlineCenter.clone()
                    .add(aim.up().clone().multiply(Math.cos(angle) * OUTLINE_RADIUS))
                    .add(aim.right().clone().multiply(Math.sin(angle) * OUTLINE_RADIUS));
                scale = collisionFreeScale(eye, offset, scale);
            }
            Vector centerOffset = aim.normal().clone().multiply(RING_DISTANCE);
            if (phase == RingPhase.WAITING_CAST) {
                scale = collisionFreeBoxScale(eye, centerOffset, ITEM_COLLISION_HALF_SIZE, ITEM_COLLISION_HALF_SIZE, ITEM_COLLISION_HALF_SIZE, scale);
            } else {
                for (int index = 0; index < slots.size(); index++) {
                    Vector iconOffset = centerOffset.clone().add(slotOffset(index));
                    scale = collisionFreeBoxScale(eye, iconOffset, ITEM_COLLISION_HALF_SIZE, ITEM_COLLISION_HALF_SIZE, ITEM_COLLISION_HALF_SIZE, scale);
                }
                if (!javaPanel) {
                    Vector timerPosition = centerOffset.clone().subtract(aim.up().clone().multiply(0.30D));
                    scale = collisionFreeBoxScale(eye, timerPosition, TEXT_COLLISION_HALF_WIDTH, TEXT_COLLISION_HALF_HEIGHT, 0.02D, scale);
                }
            }
            if (!bedrock || phase == RingPhase.SELECTING) {
                Vector labelPosition = centerOffset.clone().add(aim.up().clone().multiply(detailLabelOffset()));
                double halfWidth = bedrock ? BEDROCK_STATUS_COLLISION_HALF_WIDTH : TEXT_COLLISION_HALF_WIDTH;
                scale = collisionFreeBoxScale(eye, labelPosition, halfWidth, TEXT_COLLISION_HALF_HEIGHT, 0.02D, scale);
            }
            Vector instructionPosition = centerOffset.clone().add(aim.up().clone().multiply(instructionOffset()));
            return collisionFreeBoxScale(
                eye,
                instructionPosition,
                TEXT_COLLISION_HALF_WIDTH,
                TEXT_COLLISION_HALF_HEIGHT,
                0.02D,
                scale
            );
        }

        /**
         * 指定位置を中心とするリング座標系の箱が衝突しない最大倍率を返します。
         *
         * @param eye 視点位置
         * @param center 箱の中心となる未縮小の視点相対位置
         * @param horizontalHalfWidth right 軸方向の半幅
         * @param verticalHalfHeight up 軸方向の半幅
         * @param depthHalfWidth normal 軸方向の半幅
         * @param currentScale 現在までに判明している最大倍率
         * @return 箱を考慮した最大倍率
         */
        private double collisionFreeBoxScale(
            @NotNull Location eye,
            @NotNull Vector center,
            double horizontalHalfWidth,
            double verticalHalfHeight,
            double depthHalfWidth,
            double currentScale
        ) {
            double scale = collisionFreeScale(eye, center, currentScale);
            for (int horizontalSign : new int[]{-1, 1}) {
                for (int verticalSign : new int[]{-1, 1}) {
                    for (int depthSign : new int[]{-1, 1}) {
                        Vector corner = center.clone()
                            .add(aim.right().clone().multiply(horizontalHalfWidth * horizontalSign))
                            .add(aim.up().clone().multiply(verticalHalfHeight * verticalSign))
                            .add(aim.normal().clone().multiply(depthHalfWidth * depthSign));
                        scale = collisionFreeScale(eye, corner, scale);
                    }
                }
            }
            return scale;
        }

        /**
         * 指定した未縮小の視点相対位置が衝突ブロックの手前に収まる最大倍率を返します。
         *
         * @param eye 視点位置
         * @param offset 未縮小の視点相対位置
         * @param currentScale 現在までに判明している最大倍率
         * @return この位置を反映した最大倍率
         */
        private double collisionFreeScale(@NotNull Location eye, @NotNull Vector offset, double currentScale) {
            double length = offset.length();
            if (currentScale <= 0.0D || length < ActionRingAim.ORIENTATION_EPSILON_SQUARED) {
                return Math.max(0.0D, currentScale);
            }
            RayTraceResult hit = eye.getWorld().rayTraceBlocks(
                eye,
                offset.clone().multiply(1.0D / length),
                length,
                FluidCollisionMode.NEVER,
                true
            );
            if (hit == null || hit.getHitBlock() == null
                || hit.getHitBlock().isPassable()
                || hit.getHitBlock().getCollisionShape().getBoundingBoxes().isEmpty()) {
                return currentScale;
            }
            double hitDistance = hit.getHitPosition().distance(eye.toVector());
            return Math.min(currentScale, Math.max(0.0D, (hitDistance - COLLISION_SAFETY_MARGIN) / length));
        }

        /**
         * 最新視線で強調枠と発動可能な枠を更新します。視線基準の継続追従と演出時間は定期更新で進めます。
         *
         * @param eye 選択を評価する視線
         * @param periodic 定期更新で枠の切り替え音と演出を進める場合は true
         */
        private void refreshSelection(@NotNull Location eye, boolean periodic) {
            refreshSlotAvailability();
            int nextFocus = resolveFocusedIndex(eye, periodic);
            if (nextFocus != focusedIndex) {
                focusPulse = 0;
            } else if (periodic) {
                focusPulse = Math.min(3, focusPulse + animationStep());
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
        private int resolveFocusedIndex(@NotNull Location eye, boolean periodic) {
            if (bedrock && hud != null) {
                return resolveBedrockHudFocus(eye);
            }
            Vector direction = eye.getDirection();
            if (hud == null || (!periodic && direction.equals(followedDirection))) {
                return aim.focus(direction, slots.size(), focusedIndex);
            }
            ActionRingAim currentAim = aim.follow(direction, VIEW_FOLLOW_BLEND);
            if (periodic) {
                aim = currentAim;
                followedDirection = direction;
            }
            return currentAim.focus(direction, slots.size(), focusedIndex);
        }

        /** 固定 HUD では上下を大きく向いても、水平入力を枠の選択に使います。 */
        private int resolveBedrockHudFocus(Location eye) {
            double horizontal = Math.IEEEremainder(eye.getYaw() - bedrockHudYaw, 360.0D);
            double vertical = bedrockHudPitch - eye.getPitch();
            double distance = Math.hypot(horizontal, vertical);
            double excess = distance - ActionRingAim.FOLLOW_DEAD_ZONE_DEGREES;
            if (excess > 0.0D) {
                double shift = Math.max(excess * VIEW_FOLLOW_BLEND, distance - ActionRingAim.FOLLOW_MAX_LAG_DEGREES);
                bedrockHudYaw = Math.IEEEremainder(bedrockHudYaw + horizontal * shift / distance, 360.0D);
                bedrockHudPitch -= vertical * shift / distance;
            }
            double deadZone = focusedIndex >= 0 ? BEDROCK_HUD_RELEASE_DEGREES : BEDROCK_HUD_FOCUS_DEGREES;
            return distance < deadZone ? -1
                : ActionRingLayout.focus(Math.atan2(horizontal, vertical), slots.size(), focusedIndex);
        }

        private @NotNull Vector slotOffset(int index) {
            double angle = ActionRingLayout.angle(index, slots.size());
            return aim.up().clone().multiply(Math.cos(angle) * RING_RADIUS)
                .add(aim.right().clone().multiply(Math.sin(angle) * RING_RADIUS));
        }

        /**
         * 指定スロットのアイコン表示位置を返します。
         *
         * @param center 現在のリング中心
         * @param index スロット番号
         * @return アイコン表示位置
         */
        private @NotNull Location iconLocation(@NotNull Location center, int index) {
            if (phase == RingPhase.WAITING_CAST && index == confirmedIndex) {
                return center.clone();
            }
            return center.clone().add(slotOffset(index).multiply(layoutScale));
        }

        private Location detailLabelLocation(Location center) {
            return center.clone().add(aim.up().clone().multiply(detailLabelOffset() * layoutScale));
        }

        private double detailLabelOffset() {
            return phase == RingPhase.SELECTING ? DETAIL_LABEL_OFFSET : CONFIRMED_LABEL_OFFSET;
        }

        /**
         * 残り時間ラベルの表示位置を返します。
         *
         * @param center 現在のリング中心
         * @return 残り時間ラベルの表示位置
         */
        private @NotNull Location timerLocation(@NotNull Location center) {
            return center.clone().subtract(aim.up().clone().multiply(0.30D * layoutScale));
        }

        /**
         * 現在のフェーズに対応する案内ラベルの表示位置を返します。
         *
         * @param center 現在のリング中心
         * @return 案内ラベルの表示位置
         */
        private @NotNull Location instructionLocation(@NotNull Location center) {
            return center.clone().add(aim.up().clone().multiply(instructionOffset() * layoutScale));
        }

        private double instructionOffset() {
            return phase == RingPhase.SELECTING ? 0.35D : 0.46D;
        }

        /**
         * 現在のレイアウト倍率をアイコンの基本倍率へ反映します。
         *
         * @return アイコンの表示倍率
         */
        private float scaledItemScale(SlotView slot, boolean selected) {
            double base = slot.availability() == SlotAvailability.COOLDOWN ? 0.52D : 0.65D;
            return (float) ((selected ? 0.73D : base) * layoutScale);
        }

        /**
         * 現在のレイアウト倍率を文字の基本倍率へ反映します。
         *
         * @param baseScale 衝突回避前の文字倍率
         * @return 文字の表示倍率
         */
        private float scaledTextScale(float baseScale) {
            return (float) (baseScale * layoutScale);
        }

        private Component fallbackSlotMarker(int index) {
            if (phase == RingPhase.WAITING_CAST && index != confirmedIndex) {
                return Component.empty();
            }
            SlotView slot = slots.get(index);
            if (selectedIndex == index) {
                return Component.text("◆", NamedTextColor.GOLD);
            }
            return Component.text("◆",
                slot.availability() == SlotAvailability.AVAILABLE ? NamedTextColor.AQUA : NamedTextColor.GRAY);
        }

        private void updateDetailLabel(Location center, boolean layoutChanged) {
            if (detailLabel == null) {
                return;
            }
            if (layoutChanged) {
                detailLabel.teleport(viewer, detailLabelLocation(center));
            }
            Component text = Component.empty();
            if (focusedIndex >= 0) {
                SlotView slot = slots.get(focusedIndex);
                String status = slot.statusText(cooldownViews[focusedIndex], javaPanel, bedrock);
                String detail = status;
                if (!bedrock) {
                    detail = status.isBlank() ? slot.name() : slot.name() + "\n" + status;
                }
                if (!detail.isBlank()) {
                    text = legacyComponent(slot.color(focusedIndex == selectedIndex) + detail);
                }
            }
            actionRingDisplay.updateText(viewer, detailLabel, text, scaledTextScale(DETAIL_TEXT_SCALE));
        }

        private void updateOutline(@NotNull Location center, boolean layoutChanged) {
            if (outline == null) {
                return;
            }
            int dimmedSlots = 0;
            long gauges = 0;
            if (phase == RingPhase.SELECTING) {
                for (int index = 0; index < slots.size(); index++) {
                    SlotView slot = slots.get(index);
                    if (slot.availability() != SlotAvailability.AVAILABLE) {
                        dimmedSlots |= 1 << index;
                    }
                    CooldownView view = cooldownViews[index];
                    if (view != null) {
                        gauges |= (long) view.filled() << (4 * index);
                    }
                }
                gauges |= (long) timerFilled() << 32;
            } else {
                gauges = ((long) (confirmedIndex + 1) << 37) | ((long) spriteAt(confirmedIndex) << 41);
            }
            int selected = selectedIndex + 1;
            boolean panelChanged = (bedrock || javaPanel) && gauges != renderedGauges;
            if (layoutChanged || selected != renderedSelection || dimmedSlots != renderedDimmedSlots || panelChanged) {
                Location location = center.clone().add(aim.normal().clone().multiply(OUTLINE_DEPTH * layoutScale));
                outline.update(viewer, location, aim.normal(), aim.right(), aim.up(), (float) (OUTLINE_SIZE * layoutScale),
                    selected, dimmedSlots, new ActionRingPanel(spriteIds, gauges));
                renderedSelection = selected;
                renderedDimmedSlots = dimmedSlots;
                renderedGauges = gauges;
            }
        }

        private Location fallbackRimLocation(Location center, int index) {
            double angle = ActionRingLayout.angle(index, slots.size());
            return center.clone()
                .add(aim.up().clone().multiply(Math.cos(angle) * OUTLINE_RADIUS * layoutScale))
                .add(aim.right().clone().multiply(Math.sin(angle) * OUTLINE_RADIUS * layoutScale));
        }

        /**
         * 残り時間ラベルの位置と文字倍率を更新します。
         *
         * @param center 現在のリング中心
         * @param layoutChanged レイアウトが変化した場合は {@code true}
         */
        private void updateTimer(@NotNull Location center, boolean layoutChanged) {
            if (timerLabel == null || phase == RingPhase.WAITING_CAST) {
                return;
            }
            Location timerLocation = timerLocation(center);
            if (layoutChanged) {
                timerLabel.teleport(viewer, timerLocation);
            }
            actionRingDisplay.updateText(viewer, timerLabel, legacyComponent(timerText()), scaledTextScale(LABEL_TEXT_SCALE));
        }

        /**
         * 操作案内ラベルの位置と文字倍率を更新します。
         *
         * @param center 現在のリング中心
         * @param layoutChanged レイアウトが変化した場合は {@code true}
         */
        private void updateInstruction(@NotNull Location center, boolean layoutChanged) {
            if (instructionLabel == null) {
                return;
            }
            Component instruction;
            if (phase == RingPhase.SELECTING) {
                instruction = PlayerMsgResource.getComponent(selectionInstruction.getId());
            } else {
                instruction = PlayerMsgResource.getComponent(PlayerMsgId.P_5855.getId());
            }
            Location instructionLocation = instructionLocation(center);
            if (layoutChanged) {
                instructionLabel.teleport(viewer, instructionLocation);
            }
            actionRingDisplay.updateText(viewer, instructionLabel, instruction, scaledTextScale(LABEL_TEXT_SCALE));
        }

        private int timerFilled() {
            long remainingTicks = Math.max(0L, RING_DISPLAY_LIMIT_TICKS - phaseElapsedTicks);
            return (int) Math.round((double) remainingTicks / RING_DISPLAY_LIMIT_TICKS * TIMER_BAR_LENGTH);
        }

        private @NotNull String timerText() {
            int filled = timerFilled();
            StringBuilder bar = new StringBuilder(TIMER_BAR_LENGTH + 16);
            bar.append(ColorCodeUtil.GREEN);
            for (int index = 0; index < filled; index++) {
                bar.append('|');
            }
            bar.append(ColorCodeUtil.DARK_GRAY);
            for (int index = filled; index < TIMER_BAR_LENGTH; index++) {
                bar.append('|');
            }
            return bar.toString();
        }

        private void destroy(boolean animate) {
            try {
                destroyPresentation(animate);
            } finally {
                restoreBlockBreakSpeed();
            }
        }

        private void destroyPresentation(boolean animate) {
            if (hud != null) {
                hud.close(animate);
                return;
            }
            if (!viewer.isOnline()) {
                return;
            }
            for (SkillActionRingDisplay.DisplayEntity icon : icons) {
                if (icon != null) {
                    icon.destroy(viewer);
                }
            }
            icons.clear();
            if (detailLabel != null) {
                detailLabel.destroy(viewer);
                detailLabel = null;
            }
            for (var dot : fallbackRim) {
                dot.destroy(viewer);
            }
            fallbackRim.clear();
            if (outline != null) {
                outline.destroy(viewer);
            }
            if (timerLabel != null) {
                timerLabel.destroy(viewer);
                timerLabel = null;
            }
            if (instructionLabel != null) {
                instructionLabel.destroy(viewer);
                instructionLabel = null;
            }
        }

        private void restoreBlockBreakSpeed() {
            if (blockBreakSpeedAttribute != null && originalBlockBreakSpeed != null) {
                blockBreakSpeedAttribute.setBaseValue(originalBlockBreakSpeed);
            }
        }

    }
}
