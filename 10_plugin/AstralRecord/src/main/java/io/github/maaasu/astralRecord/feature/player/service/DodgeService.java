package io.github.maaasu.astralRecord.feature.player.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.combat.model.AstEntity;
import io.github.maaasu.astralRecord.feature.condition.model.ConditionApplyRequest;
import io.github.maaasu.astralRecord.feature.condition.model.ConditionType;
import io.github.maaasu.astralRecord.feature.condition.service.ConditionService;
import io.github.maaasu.astralRecord.feature.hud.service.PlayerHudService;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.model.DodgeCharges;
import io.github.maaasu.astralRecord.feature.status.model.StatusSnapshot;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.function.Consumer;
import java.util.function.ToDoubleFunction;

/**
 * プレイヤーのドッジ（短距離ダッシュ回避）アクションを制御するサービス。
 * <p>
 * ドッジは「しゃがみ開始から短時間以内にしゃがみを解除した」場合に発動候補となります。
 * 現在選択中のメインホットバー項目が武器である場合だけ、ドッジを発動できます。
 * 発動条件・スタミナ消費・演出（効果音/パーティクル）・
 * {@link AstPlayer#isDodging} フラグの ON/OFF を一元管理します。
 * <p>
 * 成功したドッジは登録済みの listener へ通知し、スキルなどのドッジ連動処理へ渡します。
 */
public class DodgeService {

    /** しゃがみ開始から解除までがこのミリ秒未満であればドッジ判定対象とする */
    public static final long QUICK_SNEAK_WINDOW_MS = 250L;

    /** 不足したドッジチャージを1つ回復する間隔。 */
    public static final long DODGE_CHARGE_COOLDOWN_MS = DodgeCharges.DODGE_CHARGE_COOLDOWN_MS;

    /** ドッジ中（ジャスト回避判定）フラグを true に保つ Tick 数（20Tick = 1秒） */
    private static final long DODGE_FLAG_DURATION_TICKS = 8L;

    /** ドッジ発動時に消費するエネルギー量 */
    public static final double DEFAULT_ENERGY_COST = 15.0D;

    /** ドッジの加速ベクトルの強さ（水平方向） */
    private static final double DODGE_HORIZONTAL_STRENGTH = 1.0D;

    /** 落下抑制のために加える上向き成分 */
    private static final double DODGE_VERTICAL_STRENGTH = 0.15D;

    /** 進行方向ベクトル採用に必要な最小移動距離の二乗（XZ 平面） */
    private static final double MIN_TRAVEL_SQ = 1.0E-4D;

    /** パーティクル数 */
    private static final int PARTICLE_COUNT = 6;

    private final AstralRecord plugin;
    private final StatusService statusService;
    private final ConditionService conditionService;
    private final InventoryService inventoryService;
    private final PlayerHudService playerHudService;
    private final ParticleDisplayService particleDisplayService;
    private Consumer<AstPlayer> successfulDodgeListener = ignored -> { };
    private ToDoubleFunction<AstPlayer> energyCostResolver = ignored -> DEFAULT_ENERGY_COST;

    /**
     * ドッジサービスを生成します。
     *
     * @param plugin プラグイン本体
     * @param statusService プレイヤーのエネルギーを扱うサービス
     * @param inventoryService 選択中ホットバー項目を解決するサービス
     * @param playerHudService ドッジ受付表示を扱うサービス
     * @param particleDisplayService ドッジ演出を扱うサービス
     * @param conditionService 凍結による操作制限を判定するサービス
     */
    public DodgeService(
        @NotNull AstralRecord plugin,
        @NotNull StatusService statusService,
        @NotNull InventoryService inventoryService,
        @NotNull PlayerHudService playerHudService,
        @NotNull ParticleDisplayService particleDisplayService,
        @NotNull ConditionService conditionService
    ) {
        this.plugin = plugin;
        this.statusService = statusService;
        this.inventoryService = inventoryService;
        this.playerHudService = playerHudService;
        this.particleDisplayService = particleDisplayService;
        this.conditionService = conditionService;
    }

    /**
     * 成功したドッジの通知先を設定します。
     *
     * @param listener ドッジ成功時に呼び出す listener
     */
    public void setSuccessfulDodgeListener(@NotNull Consumer<AstPlayer> listener) {
        this.successfulDodgeListener = listener;
    }

    /**
     * ドッジごとのエネルギー消費量を解決する処理を設定します。
     * <p>
     * resolver は受付条件の最終確認後、消費量不足を判定する直前に一度だけ呼び出されます。
     * 解決値は同じドッジの実消費へ使用されるため、条件付きの無償化を原子的に処理できます。
     *
     * @param resolver 対象プレイヤーから消費量を返す resolver
     */
    public void setEnergyCostResolver(@NotNull ToDoubleFunction<AstPlayer> resolver) {
        this.energyCostResolver = resolver;
    }

    /**
     * 地上スニーク入力からドッジ受付ウィンドウを開始します。
     * 現在選択中のメインホットバー項目が武器でない場合や凍結中は開始しません。
     *
     * @param astPlayer 対象プレイヤー
     * @return ドッジ受付を開始した場合は {@code true}
     */
    public boolean beginSneakWindow(@NotNull AstPlayer astPlayer) {
        clearSneakWindowState(astPlayer);

        if (!astPlayer.getAccount().getMode().shouldProcessGameplay()) {
            return false;
        }
        if (astPlayer.isSkillCasting() || !conditionService.canInteract(AstEntity.player(astPlayer))) {
            return false;
        }

        Player player = astPlayer.getBukkit();
        if (!player.isOnline() || player.isDead() || !isGrounded(player)) {
            return false;
        }
        if (!hasSelectedMainHandWeapon(astPlayer)) {
            return false;
        }

        long startedAtMs = System.currentTimeMillis();
        astPlayer.setSneakStartedAtMs(startedAtMs);
        astPlayer.setSneakStartedAtLocation(player.getLocation());
        astPlayer.setSneakDodgeWindowExpiresAtMs(startedAtMs + QUICK_SNEAK_WINDOW_MS);
        playerHudService.showDodgeWindow(astPlayer);
        return true;
    }

    /**
     * しゃがみ解除時にドッジ発動を試みます。
     * しゃがみ開始からの経過時間が {@link #QUICK_SNEAK_WINDOW_MS} 未満の場合のみ判定し、
     * 現在選択中のメインホットバー項目が武器でない場合、凍結中、またはチャージ・エネルギー不足の場合は発動しません。
     *
     * @param astPlayer 対象プレイヤー
     */
    public void tryTriggerOnSneakRelease(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldProcessGameplay()) {
            return;
        }
        if (astPlayer.isSkillCasting() || !conditionService.canInteract(AstEntity.player(astPlayer))) {
            clearSneakWindowState(astPlayer);
            playerHudService.restoreStatusActionBar(astPlayer);
            return;
        }

        long sneakStartedAt = astPlayer.getSneakStartedAtMs();
        Location sneakStartedAtLocation = astPlayer.getSneakStartedAtLocation();
        clearSneakWindowState(astPlayer);
        playerHudService.clearActionBarOverride(astPlayer);

        Player player = astPlayer.getBukkit();
        boolean quickRelease = sneakStartedAt > 0L && System.currentTimeMillis() - sneakStartedAt < QUICK_SNEAK_WINDOW_MS;
        if (quickRelease && player.isOnline() && !player.isDead() && isGrounded(player)
                && hasSelectedMainHandWeapon(astPlayer) && tryExecuteDodge(astPlayer, sneakStartedAtLocation)) {
            return;
        }
        playerHudService.refreshActionBar(astPlayer);
    }

    /**
     * キャストディスクが記録した開始座標からドッジを実行します。
     *
     * <p>ディスク固有のクールダウン・耐久消費は呼び出し元が管理します。
     * このメソッドは通常ドッジと同じ生存、地上、詠唱、凍結、チャージ、ENG の条件および演出を適用します。</p>
     *
     * @param astPlayer 対象プレイヤー
     * @param startedAtLocation ディスクを使用した瞬間の座標
     * @return ドッジを実行した場合は {@code true}
     */
    public boolean tryTriggerCastDiskDodge(
        @NotNull AstPlayer astPlayer,
        @NotNull Location startedAtLocation
    ) {
        if (!astPlayer.getAccount().getMode().shouldProcessGameplay() || astPlayer.isSkillCasting()
            || !conditionService.canInteract(AstEntity.player(astPlayer))) {
            return false;
        }
        Player player = astPlayer.getBukkit();
        if (!player.isOnline() || player.isDead() || !isGrounded(player)) {
            return false;
        }
        return tryExecuteDodge(astPlayer, startedAtLocation);
    }

    /**
     * キャストディスクのドッジ受付を開始できる状態か確認します。
     *
     * @param astPlayer 対象プレイヤー
     * @return プレイヤーモードで、生存中かつ地上にいて、詠唱・凍結中でなくチャージがある場合は {@code true}
     */
    public boolean canBeginCastDiskDodge(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldProcessGameplay() || astPlayer.isSkillCasting()
            || !conditionService.canInteract(AstEntity.player(astPlayer))) {
            return false;
        }
        Player player = astPlayer.getBukkit();
        if (!player.isOnline() || player.isDead() || !isGrounded(player)) {
            return false;
        }
        statusService.getStatus(astPlayer);
        if (astPlayer.getDodgeCharges().snapshot(System.currentTimeMillis()).current() == 0) {
            playDenied(player);
            return false;
        }
        return true;
    }

    /**
     * 凍結の付与・更新に成功したプレイヤーのドッジ受付を取り消し、HUD を再描画します。
     * 解除後も古いしゃがみ入力から発動できないようにします。
     *
     * @param request 同期的な付与成功通知。プレイヤーの凍結以外は変更しません
     */
    public void onConditionApplied(@NotNull ConditionApplyRequest request) {
        if (request.type() != ConditionType.FROZEN || !request.target().isPlayer()) return;
        AstPlayer player = request.target().player();
        if (player == null || player.getSneakStartedAtMs() <= 0L) return;
        clearSneakWindowState(player);
        playerHudService.refreshActionBar(player);
    }

    /**
     * 発動条件を満たしたドッジのチャージとエネルギーを確認し、成功時に両方を消費します。
     *
     * @param astPlayer            対象プレイヤー
     * @param sneakStartedAtLocation しゃがみ開始時の座標（null の場合は視線の反対方向にフォールバック）
     * @return ドッジが発動した場合は {@code true}
     */
    private boolean tryExecuteDodge(
        @NotNull AstPlayer astPlayer,
        Location sneakStartedAtLocation
    ) {
        Player player = astPlayer.getBukkit();
        if (!tryConsumeDodgeResources(astPlayer, System.currentTimeMillis())) {
            playDenied(player);
            return false;
        }
        playerHudService.refreshActionBar(astPlayer);

        Vector direction = computeDodgeDirection(player, sneakStartedAtLocation);
        player.setVelocity(direction);

        astPlayer.setDodging(true);
        successfulDodgeListener.accept(astPlayer);

        playDodgeEffects(astPlayer);

        plugin.getServer().getScheduler().runTaskLater(plugin, () -> astPlayer.setDodging(false), DODGE_FLAG_DURATION_TICKS);
        return true;
    }

    /**
     * 発動条件確認後、チャージ、ENGの順に残量を確認し、両方揃っている場合だけ消費します。
     *
     * @param astPlayer 対象プレイヤー
     * @param nowMs 発動判定時刻（ミリ秒）
     * @return 発動に必要なチャージとENGを消費できた場合は {@code true}
     */
    boolean tryConsumeDodgeResources(@NotNull AstPlayer astPlayer, long nowMs) {
        StatusSnapshot status = statusService.getStatus(astPlayer);
        DodgeCharges charges = astPlayer.getDodgeCharges();
        if (charges.snapshot(nowMs).current() == 0) {
            return false;
        }

        double energyCost = resolveEnergyCost(astPlayer);
        if (status.getCurrentEnergy() < energyCost || !charges.tryConsume(nowMs)) {
            return false;
        }
        statusService.consumeEnergy(astPlayer, energyCost);
        return true;
    }

    /**
     * ドッジ方向のベクトルを計算します。
     * しゃがみ開始から解除までのプレイヤー移動方向（XZ 平面）を採用し、
     * 移動量が小さい場合のみ視線の反対方向へフォールバックします。最後にジャンプ風の上昇成分を僅かに付加します。
     *
     * @param player                 対象 Bukkit プレイヤー
     * @param sneakStartedAtLocation しゃがみ開始時の座標
     * @return ドッジ用の {@link Vector}
     */
    private @NotNull Vector computeDodgeDirection(@NotNull Player player, Location sneakStartedAtLocation) {
        Vector direction = null;
        if (sneakStartedAtLocation != null && sneakStartedAtLocation.getWorld() == player.getWorld()) {
            Vector delta = player.getLocation().toVector().subtract(sneakStartedAtLocation.toVector());
            delta.setY(0.0D);
            if (delta.lengthSquared() > MIN_TRAVEL_SQ) {
                direction = delta.normalize();
            }
        }
        if (direction == null) {
            direction = player.getLocation().getDirection();
            direction.setY(0.0D);
            if (direction.lengthSquared() < 1.0E-6D) {
                direction = new Vector(0.0D, 0.0D, 1.0D);
            } else {
                direction.normalize();
            }
            direction.multiply(-1.0D);
        }
        direction.multiply(DODGE_HORIZONTAL_STRENGTH);
        direction.setY(DODGE_VERTICAL_STRENGTH);
        return direction;
    }

    /**
     * ドッジ成功時の効果音とパーティクルを再生します。
     *
     * @param player 対象 Bukkit プレイヤー
     */
    private void playDodgeEffects(@NotNull AstPlayer astPlayer) {
        Player player = astPlayer.getBukkit();
        player.getWorld().playSound(
            player.getLocation(),
            Sound.ENTITY_PLAYER_ATTACK_SWEEP,
            SoundCategory.PLAYERS,
            0.8f,
            1.6f
        );
        particleDisplayService.spawnForNearbyViewers(
            player.getLocation().add(0.0D, 0.2D, 0.0D),
            SharedParticleDefinitions.DODGE_CLOUD.withCount(PARTICLE_COUNT)
        );
    }

    /**
     * ドッジ発動失敗時（チャージ・エネルギー不足）のフィードバック音を再生します。
     *
     * @param player 対象 Bukkit プレイヤー
     */
    private void playDenied(@NotNull Player player) {
        player.playSound(
            player.getLocation(),
            Sound.BLOCK_NOTE_BLOCK_BASS,
            SoundCategory.PLAYERS,
            0.4f,
            0.7f
        );
    }

    private void clearSneakWindowState(@NotNull AstPlayer astPlayer) {
        astPlayer.setSneakStartedAtMs(0L);
        astPlayer.setSneakStartedAtLocation(null);
        astPlayer.setSneakDodgeWindowExpiresAtMs(0L);
    }

    /**
     * 現在選択中のメインホットバー項目が武器か判定します。
     * 装備条件や耐久値は確認せず、ホットバーのアイテムモデルが武器スロットを持つかだけを確認します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 現在選択中のメインホットバー項目が武器の場合は {@code true}
     */
    private boolean hasSelectedMainHandWeapon(@NotNull AstPlayer astPlayer) {
        ItemModel itemModel = inventoryService.getItemModelInHand(astPlayer, EquipmentSlot.HAND);
        return itemModel != null
            && itemModel.getEquipment() != null
            && itemModel.getEquipment().getSlot() == ItemEquipmentSlot.WEAPON;
    }

    private double resolveEnergyCost(@NotNull AstPlayer astPlayer) {
        double resolved = energyCostResolver.applyAsDouble(astPlayer);
        return Double.isFinite(resolved) && resolved >= 0.0D ? resolved : DEFAULT_ENERGY_COST;
    }

    /**
     * 共通の衝突面判定で接地を確認します。
     * @param player 対象プレイヤー
     * @return 足元に衝突面がある場合は {@code true}
     */
    private boolean isGrounded(@NotNull Player player) {
        return PlayerGroundSupport.isGrounded(player);
    }

}
