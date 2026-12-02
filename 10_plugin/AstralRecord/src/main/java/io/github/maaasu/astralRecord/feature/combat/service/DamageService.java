package io.github.maaasu.astralRecord.feature.combat.service;

import io.github.maaasu.astralRecord.feature.combat.model.AstEntity;
import io.github.maaasu.astralRecord.feature.combat.model.AttackType;
import io.github.maaasu.astralRecord.feature.combat.model.DamageBreakdown;
import io.github.maaasu.astralRecord.feature.combat.model.DamageContext;
import io.github.maaasu.astralRecord.feature.combat.model.DamageComponent;
import io.github.maaasu.astralRecord.feature.combat.model.DamageElement;
import io.github.maaasu.astralRecord.feature.combat.model.DamageResult;
import io.github.maaasu.astralRecord.feature.combat.model.DamageScaling;
import io.github.maaasu.astralRecord.feature.combat.model.DamageSource;
import io.github.maaasu.astralRecord.feature.combat.model.SkillAttackWear;
import io.github.maaasu.astralRecord.feature.combat.model.SuperStarCriticalMode;
import io.github.maaasu.astralRecord.feature.boss.service.BossChallengeService;
import io.github.maaasu.astralRecord.feature.defense.DefenseService;
import io.github.maaasu.astralRecord.feature.boss.service.BossMechanicService;
import io.github.maaasu.astralRecord.feature.dungeon.service.DungeonService;
import io.github.maaasu.astralRecord.feature.condition.model.ConditionType;
import io.github.maaasu.astralRecord.feature.condition.service.ConditionService;
import io.github.maaasu.astralRecord.feature.mob.model.MobDropResult;
import io.github.maaasu.astralRecord.feature.mob.model.MobDropResultItem;
import io.github.maaasu.astralRecord.feature.mob.model.MobInstance;
import io.github.maaasu.astralRecord.feature.mob.model.MobState;
import io.github.maaasu.astralRecord.feature.mob.service.MobCombatService;
import io.github.maaasu.astralRecord.feature.mob.service.MobDropPresentationService;
import io.github.maaasu.astralRecord.feature.mob.service.MobKnockbackService;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.item.service.EquipmentDurabilityService;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.death.PlayerDeathService;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.skill.active.service.TemporarySkillEffectService;
import io.github.maaasu.astralRecord.feature.skill.service.BastionStrikeSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.SeijakuIssenSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.JustDodgeSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.PassiveSkillService;
import io.github.maaasu.astralRecord.feature.skill.service.ArchmagePhoenixRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.MeleeDualCrestRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.WizardSpectralOrreryRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.executor.PaladinDefenseConversionSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.paladin.PaladinGuardRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.executor.active.paladin.PaladinGuardianProtectRuntimeService;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.feature.status.model.HealthRecoveryContext;
import io.github.maaasu.astralRecord.feature.status.model.HealthRecoveryNotification;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingService;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.feature.pet.service.PetRuntimeService;
import io.github.maaasu.astralRecord.shared.display.DisplayTextService;
import io.github.maaasu.astralRecord.shared.display.DisplayTextService.DamageNumberType;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * custom combat のダメージ適用を一元化するサービスです。
 */
public final class DamageService {

    private static final double MELEE_KNOCKBACK_MULTIPLIER = 0.55D;
    private static final double RANGED_KNOCKBACK_MULTIPLIER = 0.55D;
    private static final double MAGIC_KNOCKBACK_MULTIPLIER = 0.4D;
    private static final int RECOVERY_LOG_LABEL_MAX_CODE_POINTS = 12;

    private final StatusService statusService;
    private final MobService mobService;
    private final MobCombatService mobCombatService;
    private final MobKnockbackService knockbackService;
    private final DamageCalculator damageCalculator;
    private final DisplayTextService displayTextService;
    private final PlayerSettingService playerSettingService;
    private final ParticleDisplayService particleDisplayService;
    private final PlayerDeathService playerDeathService;
    private final SuperStarCriticalProjectileService superStarCriticalProjectileService;
    private BossChallengeService bossChallengeService;
    private DungeonService dungeonService;
    private DefenseService defenseService;
    private ConditionService conditionService;
    private EquipmentDurabilityService equipmentDurabilityService;
    private final ThreadLocal<SkillAttackWear> skillAttackWear = new ThreadLocal<>();
    private TemporarySkillEffectService temporarySkillEffectService;
    private CombatDpsTrackerService combatDpsTrackerService;
    private JustDodgeSkillRuntimeService justDodgeSkillRuntimeService;
    private BastionStrikeSkillRuntimeService bastionStrikeSkillRuntimeService;
    private SeijakuIssenSkillRuntimeService seijakuIssenSkillRuntimeService;
    private PassiveSkillService passiveSkillService;
    private ArchmagePhoenixRuntimeService archmagePhoenixRuntimeService;
    private MeleeDualCrestRuntimeService meleeDualCrestRuntimeService;
    private WizardSpectralOrreryRuntimeService wizardSpectralOrreryRuntimeService;
    private boolean skillbookHitsSuppressed;
    private PaladinGuardRuntimeService paladinGuardRuntimeService;
    private PaladinGuardianProtectRuntimeService paladinGuardianProtectRuntimeService;
    private PetRuntimeService petRuntimeService;
    private Consumer<AstPlayer> playerDamageListener = player -> { };
    private MobDeathListener mobDeathListener = (mob, deathLocation, killer) -> { };
    private MobPlayerDamageListener mobPlayerDamageListener = (mob, victim, damage, lethal) -> { };
    private @Nullable BossMechanicService bossMechanicService;

    /**
     * ボス固有の会場・参加者による被弾可否を共通ダメージ入口へ接続します。
     *
     * @param service 同期スレッドで判定するボスサービス。未設定時は追加制限なし
     */
    public void setBossMechanicService(@Nullable BossMechanicService service) {
        this.bossMechanicService = service;
    }

    /**
     * サービスを構築します。
     *
     * @param statusService プレイヤー HP 反映に使うサービス
     * @param mobService    Bukkit Entity から custom mob を解決するサービス
     */
    public DamageService(
            @NotNull StatusService statusService,
            @NotNull MobService mobService,
            @NotNull MobCombatService mobCombatService,
            @NotNull MobKnockbackService knockbackService,
            @NotNull DisplayTextService displayTextService,
            @NotNull PlayerSettingService playerSettingService,
            @NotNull ParticleDisplayService particleDisplayService
    ) {
        this(statusService, mobService, mobCombatService, knockbackService, displayTextService,
                playerSettingService, particleDisplayService, null, null);
    }

    /**
     * サービスを構築します。
     *
     * @param statusService プレイヤー HP 反映に使うサービス
     * @param mobService    Bukkit Entity から custom mob を解決するサービス
     * @param playerDeathService プレイヤー死亡状態管理サービス。未設定時は死亡状態判定を行いません
     */
    public DamageService(
            @NotNull StatusService statusService,
            @NotNull MobService mobService,
            @NotNull MobCombatService mobCombatService,
            @NotNull MobKnockbackService knockbackService,
            @NotNull DisplayTextService displayTextService,
            @NotNull PlayerSettingService playerSettingService,
            @NotNull ParticleDisplayService particleDisplayService,
            @Nullable PlayerDeathService playerDeathService
    ) {
        this(statusService, mobService, mobCombatService, knockbackService, displayTextService,
                playerSettingService, particleDisplayService, playerDeathService, null);
    }

    /**
     * 超星会心追尾弾を含むサービスを構築します。
     *
     * @param statusService プレイヤー HP 反映に使うサービス
     * @param mobService Bukkit Entity から custom mob を解決するサービス
     * @param mobCombatService Mob の死亡・報酬処理サービス
     * @param knockbackService ノックバック適用サービス
     * @param displayTextService ダメージ表示サービス
     * @param playerSettingService 表示設定サービス
     * @param particleDisplayService パーティクル表示サービス
     * @param playerDeathService プレイヤー死亡状態管理サービス。未設定時は死亡状態判定を行いません
     * @param plugin 追尾弾の更新タスクを所有するプラグイン。未設定時は追尾弾を生成しません
     */
    public DamageService(
            @NotNull StatusService statusService,
            @NotNull MobService mobService,
            @NotNull MobCombatService mobCombatService,
            @NotNull MobKnockbackService knockbackService,
            @NotNull DisplayTextService displayTextService,
            @NotNull PlayerSettingService playerSettingService,
            @NotNull ParticleDisplayService particleDisplayService,
            @Nullable PlayerDeathService playerDeathService,
            @Nullable Plugin plugin
    ) {
        this(statusService, mobService, mobCombatService, knockbackService, displayTextService,
                playerSettingService, particleDisplayService, playerDeathService, plugin, new DamageCalculator());
    }

    DamageService(
            @NotNull StatusService statusService,
            @NotNull MobService mobService,
            @NotNull MobCombatService mobCombatService,
            @NotNull MobKnockbackService knockbackService,
            @NotNull DisplayTextService displayTextService,
            @NotNull PlayerSettingService playerSettingService,
            @NotNull ParticleDisplayService particleDisplayService,
            @Nullable PlayerDeathService playerDeathService,
            @Nullable Plugin plugin,
            @NotNull DamageCalculator damageCalculator
    ) {
        this.statusService = statusService;
        this.mobService = mobService;
        this.mobCombatService = mobCombatService;
        this.knockbackService = knockbackService;
        this.damageCalculator = damageCalculator;
        this.displayTextService = displayTextService;
        this.playerSettingService = playerSettingService;
        this.particleDisplayService = particleDisplayService;
        this.playerDeathService = playerDeathService;
        this.superStarCriticalProjectileService = plugin == null
                ? null
                : new SuperStarCriticalProjectileService(plugin, mobService, particleDisplayService);
    }

    /**
     * 実行中の超星会心追尾弾を除去して更新処理を停止します。
     */
    public void stop() {
        if (superStarCriticalProjectileService != null) {
            superStarCriticalProjectileService.stop();
        }
    }

    /**
     * Sets the boss challenge service used to detect boss defeat.
     *
     * @param bossChallengeService boss challenge service, or null to disable the hook
     */
    public void setBossChallengeService(@Nullable BossChallengeService bossChallengeService) {
        this.bossChallengeService = bossChallengeService;
    }

    /**
     * スキル攻撃力のパッシブ変換状態を解決するサービスを設定します。
     *
     * @param passiveSkillService パッシブスキルサービス。{@code null} の場合は変換を適用しません
     */
    public void setPassiveSkillService(@Nullable PassiveSkillService passiveSkillService) {
        this.passiveSkillService = passiveSkillService;
    }

    /** @param runtime 確定した直接攻撃の Mob 命中通知先 */
    public void setArchmagePhoenixRuntimeService(@Nullable ArchmagePhoenixRuntimeService runtime) {
        this.archmagePhoenixRuntimeService = runtime;
    }

    /**
     * 近接スキルブックの有効命中通知先を接続します。
     *
     * @param runtime 紋章の実行状態。nullで通知を解除します
     */
    public void setMeleeDualCrestRuntimeService(@Nullable MeleeDualCrestRuntimeService runtime) {
        this.meleeDualCrestRuntimeService = runtime;
    }

    /**
     * 魔法スキルブックの有効命中通知先を接続します。
     *
     * @param runtime 天球儀の実行状態。nullで通知を解除します
     */
    public void setWizardSpectralOrreryRuntimeService(@Nullable WizardSpectralOrreryRuntimeService runtime) {
        this.wizardSpectralOrreryRuntimeService = runtime;
    }

    /**
     * 同期スレッド上の追撃と、その同期派生からスキルブックの再発動を抑止します。
     * 入れ子の呼出しと例外発生時も、呼出し前の抑止状態へ必ず戻します。
     *
     * @param action 抑止中に実行する処理。遅延処理は実行時に別途このメソッドで囲みます
     * @param <T> 処理結果の型
     * @return actionの戻り値。nullもそのまま返します
     * @throws RuntimeException actionが送出した例外をそのまま伝播します
     */
    public <T> T withSkillbookHitSuppressed(@NotNull Supplier<T> action) {
        boolean previous = skillbookHitsSuppressed;
        skillbookHitsSuppressed = true;
        try {
            return action.get();
        } finally {
            skillbookHitsSuppressed = previous;
        }
    }

    /** ガード獲得へ被ダメージ内訳を通知するサービスを設定します。 */
    public void setPaladinGuardRuntimeService(
            @Nullable PaladinGuardRuntimeService paladinGuardRuntimeService
    ) {
        this.paladinGuardRuntimeService = paladinGuardRuntimeService;
    }

    /** ガーディアンプロテクトのダメージ肩代わり先を設定します。 */
    public void setPaladinGuardianProtectRuntimeService(
            @Nullable PaladinGuardianProtectRuntimeService paladinGuardianProtectRuntimeService
    ) {
        this.paladinGuardianProtectRuntimeService = paladinGuardianProtectRuntimeService;
    }

    /**
     * ダンジョン死亡・固定報酬対象の連携先を設定します。
     *
     * @param dungeonService ダンジョンサービス。{@code null} で連携無効
     */
    public void setDungeonService(@Nullable DungeonService dungeonService) {
        this.dungeonService = dungeonService;
    }

    /** @param defenseService 防衛戦の所属・生存境界と反撃通知先。nullで連携を解除します */
    public void setDefenseService(@Nullable DefenseService defenseService) {
        this.defenseService = defenseService;
    }

    /**
     * Mob の報酬・破棄処理が完了した直後に呼ぶリスナーを設定します。
     * ダンジョンなど、Mob インスタンス単位で全滅を追跡する機能が利用します。
     *
     * @param mobDeathListener 死亡確定した Mob と死亡位置、最後の一撃のプレイヤー所有者の通知先。null で無効化
     */
    public void setMobDeathListener(@Nullable MobDeathListener mobDeathListener) {
        this.mobDeathListener = mobDeathListener == null ? (mob, deathLocation, killer) -> { } : mobDeathListener;
    }

    /**
     * 状態異常サービスを設定します。
     *
     * @param conditionService 状態異常サービス。null の場合は状態異常補正なし
     */
    public void setConditionService(@Nullable ConditionService conditionService) {
        this.conditionService = conditionService;
    }

    /**
     * 発動スキル由来の一時ダメージ倍率を設定します。
     *
     * @param temporarySkillEffectService 一時効果サービス。null の場合は補正なし
     */
    public void setTemporarySkillEffectService(
            @Nullable TemporarySkillEffectService temporarySkillEffectService
    ) {
        this.temporarySkillEffectService = temporarySkillEffectService;
    }

    public void setEquipmentDurabilityService(@Nullable EquipmentDurabilityService equipmentDurabilityService) {
        this.equipmentDurabilityService = equipmentDurabilityService;
    }

    /**
     * 1回のスキル命中処理だけ、発動単位の攻撃側耐久判定を適用します。
     * 遅延攻撃は同じ状態を渡して、このメソッドを命中時に再度呼び出します。
     *
     * @param wear 発動と派生攻撃で共有する状態。発動外は null
     * @param action 命中処理
     * @return 命中処理の結果
     */
    public <T> T withSkillAttackWear(@Nullable SkillAttackWear wear, @NotNull Supplier<T> action) {
        SkillAttackWear previous = skillAttackWear.get();
        if (wear == null) {
            skillAttackWear.remove();
        } else {
            skillAttackWear.set(wear);
        }
        try {
            return action.get();
        } finally {
            if (previous == null) {
                skillAttackWear.remove();
            } else {
                skillAttackWear.set(previous);
            }
        }
    }

    /**
     * 与ダメージトラッカーを設定します。
     *
     * @param combatDpsTrackerService DPS 集計サービス。null の場合は追跡を行いません。
     */
    public void setCombatDpsTrackerService(@Nullable CombatDpsTrackerService combatDpsTrackerService) {
        this.combatDpsTrackerService = combatDpsTrackerService;
    }

    /**
     * ドッジ成功後の直接攻撃無効化を行う runtime を設定します。
     *
     * @param runtimeService ジャスト回避 runtime。null の場合は無効化しない
     */
    public void setJustDodgeSkillRuntimeService(
            @Nullable JustDodgeSkillRuntimeService runtimeService
    ) {
        this.justDodgeSkillRuntimeService = runtimeService;
    }

    /**
     * シールド破壊時の攻撃無効化を行う runtime を設定します。
     *
     * @param runtimeService バスティオンストライク runtime。null の場合は無効化しない
     */
    public void setBastionStrikeSkillRuntimeService(
            @Nullable BastionStrikeSkillRuntimeService runtimeService
    ) {
        this.bastionStrikeSkillRuntimeService = runtimeService;
    }

    /**
     * 静寂一閃の直接被弾反撃を設定します。
     *
     * @param runtimeService 反撃状態の参照先。nullなら反撃しない
     */
    public void setSeijakuIssenSkillRuntimeService(
            @Nullable SeijakuIssenSkillRuntimeService runtimeService
    ) {
        this.seijakuIssenSkillRuntimeService = runtimeService;
    }

    /**
     * プレイヤーへ実ダメージを適用する直前に呼び出す listener を設定します。
     *
     * @param listener ダメージを受けたプレイヤーを受け取る listener
     */
    public void setPlayerDamageListener(@NotNull Consumer<AstPlayer> listener) {
        this.playerDamageListener = listener;
    }

    /** Mob からプレイヤーへ実際に反映された HP ダメージの通知先を設定します。 */
    public void setMobPlayerDamageListener(@NotNull MobPlayerDamageListener listener) {
        this.mobPlayerDamageListener = listener;
    }

    /** @param runtime 召喚ペットの HP、味方判定、追撃の連携先。null で連携解除 */
    public void setPetRuntimeService(@Nullable PetRuntimeService runtime) { this.petRuntimeService = runtime; }

    /**
     * プレイヤーに適用された HP 回復の実量を、設定に応じて表示とメッセージへ反映します。
     *
     * @param target 回復したプレイヤー
     * @param amount 実際に増加した HP
     */
    public void presentPlayerHealthRecovery(@NotNull AstPlayer target, double amount) {
        presentPlayerHealthRecovery(new HealthRecoveryNotification(target, amount, null, "HP回復"));
    }

    /**
     * プレイヤーに適用された HP 回復を、回復元と回復手段を含めて表示します。
     * 通常回復の実量を挑戦のヒール量へ加算した後、表示設定に従って回復者と対象者へ通知します。
     *
     * @param recovery HP回復の対象・実量・回復元・回復手段
     */
    public void presentPlayerHealthRecovery(@NotNull HealthRecoveryNotification recovery) {
        AstPlayer target = recovery.target();
        double amount = recovery.amount();
        if (!Double.isFinite(amount) || amount <= 0.0D) {
            return;
        }
        if (recovery.encounterHealing()) {
            AstPlayer healingSource = recovery.healer() == null ? target : recovery.healer();
            if (bossChallengeService != null) bossChallengeService.recordParticipantHealing(healingSource, target, amount);
            if (dungeonService != null) dungeonService.recordParticipantHealing(healingSource, target, amount);
        }
        UUID playerId = target.getUser().getUuid();
        if (playerSettingService.isDamageLogDisplayEnabled(playerId)) {
            displayTextService.spawnHealingNumber(
                    target.getBukkit().getLocation().clone().add(0.0D, 1.2D, 0.0D),
                    amount
            );
        }
        String sourceName = compactRecoveryLogLabel(recovery.sourceName(), "HP回復");
        AstPlayer healer = recovery.healer();
        UUID healerId = healer == null ? null : healer.getUser().getUuid();
        if (healerId == null || healerId.equals(playerId)) {
            if (playerSettingService.isDamageLogMessageEnabled(playerId)) {
                PlayerMessageService.getInstance().send(
                        target,
                        PlayerMsgId.P_5356,
                        formatCompactNumber(amount),
                        sourceName
                );
            }
            return;
        }

        if (playerSettingService.isDamageLogMessageEnabled(healerId)) {
            PlayerMessageService.getInstance().send(
                    healer,
                    PlayerMsgId.P_5354,
                    formatCompactNumber(amount),
                    compactRecoveryLogLabel(target.getBukkit().getName(), "プレイヤー"),
                    sourceName
            );
        }
        if (playerSettingService.isDamageLogMessageEnabled(playerId)) {
            PlayerMessageService.getInstance().send(
                    target,
                    PlayerMsgId.P_5355,
                    formatCompactNumber(amount),
                    compactRecoveryLogLabel(healer.getBukkit().getName(), "プレイヤー"),
                    sourceName
            );
        }
    }

    /**
     * Mob に適用された HP 回復の実量を、黄緑色の浮遊数値として表示します。
     *
     * @param target 回復した Mob
     * @param amount 実際に増加した HP
     */
    public void presentMobHealthRecovery(@NotNull MobInstance target, double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0D) {
            return;
        }
        displayTextService.spawnHealingNumber(
                target.currentLocation().clone().add(0.0D, 1.2D, 0.0D),
                amount
        );
    }

    /**
     * Bukkit の近接ダメージイベントを custom combat へ変換します。
     * 管理対象外の防具立へのクリエイティブプレイヤーの直接攻撃は、イベントを変更せずバニラの破壊処理に委ねます。
     *
     * @param event Bukkit ダメージイベント
     */
    public void handleEntityDamage(@NotNull EntityDamageByEntityEvent event) {
        double originalDamage = event.getDamage();
        AstEntity attacker = resolveEntity(event.getDamager());
        AstEntity victim = resolveEntity(event.getEntity());

        if (!victim.isManaged()
                && event.getEntity() instanceof ArmorStand
                && event.getDamager() instanceof Player player
                && player.getGameMode() == GameMode.CREATIVE) {
            return;
        }

        if (!attacker.isManaged() && !victim.isManaged()) {
            return;
        }

        event.setDamage(0.0D);
        event.setCancelled(true);

        if (!victim.isManaged()) {
            return;
        }

        if (isInvulnerable(victim)) {
            return;
        }

        if (attacker.isMob() && (victim.isPlayer() || victim.isPet())) {
            return;
        }

        if (attacker.isPet()) return;

        if (attacker.isManaged()) {
            attack(attacker, victim, AttackType.MELEE);
            return;
        }

        applyDamage(attacker, victim, originalDamage, AttackType.MELEE);
    }

    /**
     * 攻撃者ステータスを使って通常攻撃ダメージを適用します。
     *
     * @param attacker   攻撃者
     * @param victim     被弾者
     * @param attackType 攻撃種別
     * @return ダメージ結果
     */
    public @NotNull DamageResult attack(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType
    ) {
        return attack(attacker, victim, attackType, List.of(DamageComponent.defaultComponent()));
    }

    /**
     * 攻撃者のステータスを使って属性成分付き攻撃ダメージを適用します。
     *
     * @param attacker      攻撃者
     * @param victim        被弾者
     * @param attackType    攻撃種別
     * @param components 属性別の攻撃倍率
     * @return ダメージ結果
     */
    public @NotNull DamageResult attack(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components
    ) {
        return attack(attacker, victim, attackType, components, DamageSource.NORMAL_ATTACK);
    }

    /**
     * 攻撃者のステータスを使って、発生元を明示した攻撃ダメージを適用します。
     *
     * @param attacker   攻撃者
     * @param victim     被弾者
     * @param attackType 攻撃種別
     * @param components 属性別の攻撃倍率
     * @param source     通常攻撃・スキルなどの発生元
     * @return ダメージ結果
     */
    public @NotNull DamageResult attack(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageSource source
    ) {
        return attack(attacker, victim, attackType, components, source, 1.0D);
    }

    /**
     * 攻撃者固有のダメージ倍率を含めて、発生元を明示した攻撃ダメージを適用します。
     *
     * @param attacker 攻撃者
     * @param victim 被弾者
     * @param attackType 攻撃種別
     * @param components 属性別の攻撃倍率
     * @param source 通常攻撃・スキルなどの発生元
     * @param attackerDamageMultiplier 攻撃者固有のダメージ倍率
     * @return ダメージ結果
     */
    public @NotNull DamageResult attack(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageSource source,
            double attackerDamageMultiplier
    ) {
        return attack(attacker, victim, attackType, components, source, attackerDamageMultiplier, 1.0D);
    }

    /**
     * 通常攻撃へ継承された属性ダメージ増加分を、基礎ダメージへ属性ごとに加算して適用します。
     * 元の属性成分は維持し、加算分だけに各属性の耐性・貫通を適用します。
     * 無属性の増加・耐性は無属性成分だけへ反映し、有属性の加算分へ重ねません。
     *
     * @param attacker 攻撃者
     * @param victim 被弾者
     * @param attackType 攻撃種別
     * @param components 元の属性別攻撃倍率
     * @param source 発生元
     * @param attackerDamageMultiplier 攻撃者固有のダメージ倍率
     * @param additiveElements 基礎ダメージへ増加分を加算する属性
     * @return ダメージ結果
     */
    public @NotNull DamageResult attackWithAdditiveElements(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageSource source,
            double attackerDamageMultiplier,
            @NotNull Set<DamageElement> additiveElements
    ) {
        return applyDamage(attacker, victim, 0.0D, attackType, components,
                DamageScaling.ATTACKER_STATUS, source, attackerDamageMultiplier, 1.0D,
                SuperStarCriticalMode.ROLL, 0.0D, null, null, Set.copyOf(additiveElements), false);
    }

    /** 槍の通常攻撃の一段を、槍専用のシールドブレイク計算で適用します。 */
    public @NotNull DamageResult spearNormalAttack(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull List<DamageComponent> components,
            double attackerDamageMultiplier,
            @NotNull Set<DamageElement> additiveElements
    ) {
        return applyDamage(attacker, victim, 0.0D, AttackType.MELEE, components,
                DamageScaling.ATTACKER_STATUS, DamageSource.NORMAL_ATTACK, attackerDamageMultiplier, 1.0D,
                SuperStarCriticalMode.ROLL, 0.0D, null, null, Set.copyOf(additiveElements), true);
    }

    /**
     * 攻撃者固有倍率と、この一撃だけのシールドブレイク倍率を指定してダメージを適用します。
     *
     * @param attacker 攻撃者
     * @param victim 被弾者
     * @param attackType 攻撃種別
     * @param components 属性別の攻撃倍率
     * @param source 発生元
     * @param attackerDamageMultiplier 攻撃者固有のダメージ倍率
     * @param shieldBreakMultiplier この一撃のシールドダメージ倍率。通常攻撃は1.0
     * @return ダメージ結果
     */
    public @NotNull DamageResult attack(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageSource source,
            double attackerDamageMultiplier,
            double shieldBreakMultiplier
    ) {
        return applyDamage(
                attacker,
                victim,
                0.0D,
                attackType,
                components,
                DamageScaling.ATTACKER_STATUS,
                source,
                attackerDamageMultiplier,
                shieldBreakMultiplier
        );
    }

    /**
     * 外部で解決した攻撃力参照値を使い、通常の命中・防御・会心・属性補正を適用します。
     *
     * @param attacker 攻撃者
     * @param victim 被弾者
     * @param attackType 攻撃種別
     * @param components 属性別の攻撃倍率
     * @param source ダメージの発生元
     * @param resolvedAttackPower 外部で解決済みの攻撃力参照値
     * @return 実際に適用したダメージ結果
     */
    public @NotNull DamageResult attackWithResolvedAttackPower(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageSource source,
            double resolvedAttackPower
    ) {
        return applyDamage(
                attacker,
                victim,
                Math.max(0.0D, resolvedAttackPower),
                attackType,
                components,
                DamageScaling.EXTERNAL_ATTACK_POWER,
                source,
                1.0D
        );
    }

    /**
     * 一撃限定の超星会心発生率を指定して、攻撃ダメージを適用します。
     * 指定率は攻撃者の {@code SUPER_CRITICAL_RATE} を加算せず、この攻撃の主撃だけへ使用します。
     *
     * @param attacker 攻撃者
     * @param victim 被弾者
     * @param attackType 攻撃種別
     * @param components 属性別の攻撃倍率
     * @param source 通常攻撃・スキルなどの発生元
     * @param attackerDamageMultiplier 攻撃者固有のダメージ倍率
     * @param shieldBreakMultiplier この一撃のシールドダメージ倍率
     * @param superStarCriticalChance 一撃限定の超星会心発生率（%）
     * @return ダメージ結果
     */
    public @NotNull DamageResult attackWithSuperStarCriticalChance(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageSource source,
            double attackerDamageMultiplier,
            double shieldBreakMultiplier,
            double superStarCriticalChance
    ) {
        return applyDamage(
                attacker,
                victim,
                0.0D,
                attackType,
                components,
                DamageScaling.ATTACKER_STATUS,
                source,
                attackerDamageMultiplier,
                shieldBreakMultiplier,
                SuperStarCriticalMode.ROLL,
                0.0D,
                null,
                superStarCriticalChance
        );
    }

    /**
     * 攻撃者のシールドブレイク値に対する比率を、この一撃のシールドダメージとして適用します。
     * HPダメージの計算は通常の攻撃経路を維持し、シールドダメージだけを指定比率で置き換えます。
     *
     * @param attacker 攻撃者
     * @param victim 被弾者
     * @param attackType 攻撃種別
     * @param components 属性別の攻撃倍率
     * @param source 発生元
     * @param shieldBreakRatio 攻撃者のシールドブレイク値へ乗算する比率
     * @return 実際に適用したHP・シールドダメージ
     */
    public @NotNull DamageResult attackWithShieldBreakRatio(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageSource source,
            double shieldBreakRatio
    ) {
        return applyDamage(
                attacker,
                victim,
                0.0D,
                attackType,
                components,
                DamageScaling.ATTACKER_STATUS,
                source,
                1.0D,
                1.0D,
                SuperStarCriticalMode.ROLL,
                0.0D,
                shieldBreakRatio
        );
    }

    /**
     * 攻撃者のステータスを使い、この一撃だけ命中補正を加えて攻撃ダメージを適用します。
     * ダメージ倍率、会心、防御、属性などの通常の攻撃計算は維持します。
     *
     * @param attacker 攻撃者
     * @param victim 被弾者
     * @param attackType 攻撃種別
     * @param components 属性別の攻撃倍率
     * @param source 通常攻撃・スキルなどの発生元
     * @param attackerAccuracyBonus この一撃だけ攻撃者の命中率へ加算する補正値（%ポイント）
     * @return ダメージ結果
     */
    public @NotNull DamageResult attackWithAccuracyBonus(
            @NotNull AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageSource source,
            double attackerAccuracyBonus
    ) {
        return applyDamage(
                attacker,
                victim,
                0.0D,
                attackType,
                components,
                DamageScaling.ATTACKER_STATUS,
                source,
                1.0D,
                1.0D,
                SuperStarCriticalMode.ROLL,
                attackerAccuracyBonus,
                null
        );
    }

    /**
     * 外部で確定した基礎ダメージをそのまま適用します。
     *
     * @param attacker   攻撃者。存在しない場合は {@code null}
     * @param victim     被弾者
     * @param baseDamage 基礎ダメージ
     * @param attackType 攻撃種別
     * @return ダメージ結果
     */
    public @NotNull DamageResult applyDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            double baseDamage,
            @NotNull AttackType attackType
    ) {
        return applyDamage(attacker, victim, baseDamage, attackType,
                List.of(DamageComponent.defaultComponent()), DamageScaling.FIXED, DamageSource.OTHER, 1.0D);
    }

    /**
     * 持続ダメージやデバフ起点の固定値ダメージを適用します。
     *
     * @param attacker   原因元の攻撃者。存在しない場合は {@code null}
     * @param victim     被弾者
     * @param baseDamage 固定ダメージ
     * @return ダメージ結果
     */
    public @NotNull DamageResult applyEffectDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            double baseDamage
    ) {
        return applyDamage(attacker, victim, baseDamage, AttackType.MAGIC,
                List.of(DamageComponent.defaultComponent()), DamageScaling.FIXED, DamageSource.OTHER, 1.0D);
    }

    /**
     * 即死を要求する会場ギミックのHP被害を共通死亡処理へ渡します。
     * 防御・回避・シールド・一時倍率を通さず、残HPを一度だけ消費します。
     * @param attacker ギミックを所有するMob。報酬・死亡回数の帰属元
     * @param victim 生存する通常アカウントの参加プレイヤー
     * @return 実際に適用した固定HPダメージ。対象外・既死亡なら0
     */
    public @NotNull DamageResult applyLethalMechanicDamage(
            @NotNull AstEntity attacker, @NotNull AstEntity victim
    ) {
        if (defenseService != null && !defenseService.canDamage(attacker, victim)) return new DamageResult(0.0D);
        if (!victim.isPlayer() || victim.player() == null || isPlayerDead(victim.id())
                || !isMobCombatTarget(victim.player().getBukkit()) || isInvulnerable(victim)
                || !canApplyPlayerDamage(attacker, victim)
                || bossMechanicService != null && !bossMechanicService.canApplyCombatDamage(attacker, victim)) {
            return new DamageResult(0.0D);
        }
        ensureStatusLoaded(victim);
        DamageResult result = new DamageResult(0.0D).withAddedFixedHealthDamage(Math.max(0.0D, victim.currentHealth()));
        Location displayOrigin = captureDamageDisplayOrigin(attacker, victim, result);
        applyDamageResult(attacker, victim, result, AttackType.MAGIC, false);
        spawnDamageDisplay(displayOrigin, result, DamageNumberType.STANDARD);
        return result;
    }

    /**
     * 状態異常由来のダメージを custom combat 経路へ流します。
     *
     * @param attacker 付与元。環境由来なら null
     * @param victim 対象
     * @param baseDamage 基礎ダメージ
     * @param conditionType 状態異常種別
     * @return ダメージ結果
     */
    public @NotNull DamageResult applyConditionDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            double baseDamage,
            @NotNull ConditionType conditionType
    ) {
        if (!canDamageFishing(attacker, victim)) {
            return new DamageResult(0.0D);
        }
        if (!canApplyPlayerDamage(attacker, victim)) {
            return new DamageResult(0.0D);
        }
        if (bossMechanicService != null && !bossMechanicService.canApplyCombatDamage(attacker, victim)) {
            return new DamageResult(0.0D);
        }
        if (dungeonService != null && !dungeonService.canApplyCombatDamage(permissionEntity(attacker), permissionEntity(victim))) {
            return new DamageResult(0.0D);
        }
        if (attacker != null && attacker.isPlayer() && isPlayerDead(attacker.id())) {
            return new DamageResult(0.0D);
        }
        if (victim.isPlayer() && isPlayerDead(victim.id())) {
            return new DamageResult(0.0D);
        }
        if (isInvulnerable(victim)) {
            return new DamageResult(0.0D);
        }

        ensureStatusLoaded(attacker);
        ensureStatusLoaded(victim);
        double damage = Math.max(0.0D, baseDamage);
        if (conditionService != null) {
            damage *= conditionService.conditionDamageMultiplier(attacker, victim, conditionType);
            damage *= conditionService.damageDealtMultiplier(attacker);
        }
        damage *= temporaryDamageMultiplier(attacker, victim);
        damage *= finalDamageMultiplier(attacker);

        DamageResult result = capBossBoundaryDamage(victim, new DamageResult(damage, false));
        Location displayOrigin = captureDamageDisplayOrigin(attacker, victim, result);
        applyDamageResult(attacker, victim, result, AttackType.MAGIC, false);
        DamageNumberType displayType = switch (conditionType) {
            case BURNING -> DamageNumberType.BURNING;
            case SHOCKED -> DamageNumberType.SHOCKED;
            case POISON -> DamageNumberType.POISON;
            default -> DamageNumberType.CONDITION;
        };
        spawnDamageDisplay(displayOrigin, result, displayType);
        return result;
    }

    /**
     * プレイヤー間ダメージの許可状態を判定します。
     * PvP フラグはオンラインセッションの既定値を false とし、両者が有効な場合だけ許可します。
     */
    private boolean canApplyPlayerDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim
    ) {
        if (!isActivePet(victim) || attacker != null && !isActivePet(attacker)) {
            return false;
        }
        if (attacker == null || attacker.combatOwner() == null || victim.combatOwner() == null) {
            return true;
        }
        AstPlayer attackerPlayer = attacker.combatOwner();
        AstPlayer victimPlayer = victim.combatOwner();
        if (attackerPlayer.getBukkit().getUniqueId().equals(victimPlayer.getBukkit().getUniqueId())) return false;
        return attackerPlayer != null
                && victimPlayer != null
                && attackerPlayer.isPvpEnabled()
                && victimPlayer.isPvpEnabled();
    }

    /** ペットの場合だけ、召喚と所有者の生存・通常アカウント状態を検証します。 */
    private boolean isActivePet(@NotNull AstEntity entity) {
        if (!entity.isPet()) return true;
        var pet = entity.pet();
        return !pet.dead() && pet.entity().isValid() && pet.owner().getBukkit().isOnline()
                && !isPlayerDead(pet.owner().getBukkit().getUniqueId()) && AccountModeGuard.isGameplayPlayer(pet.owner());
    }

    /**
     * Bukkit Entity を combat で扱う統一エンティティへ解決します。
     *
     * @param entity Bukkit Entity
     * @return 解決済みエンティティ
     */
    public @NotNull AstEntity resolveEntity(@NotNull Entity entity) {
        if (entity instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Entity shooterEntity) {
                return resolveEntity(shooterEntity);
            }
        }

        if (petRuntimeService != null) {
            var pet = petRuntimeService.resolve(entity);
            if (pet != null) return AstEntity.pet(pet);
        }

        if (entity instanceof Player player) {
            if (isPlayerDead(player.getUniqueId())) {
                return AstEntity.bukkit(player);
            }
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null) {
                return AstEntity.player(astPlayer);
            }
        }

        var mob = mobService.getInstanceByEntity(entity);
        if (mob != null) {
            return AstEntity.mob(mob);
        }

        return AstEntity.bukkit(entity);
    }

    /** ダンジョン参加権限はペットの所有者で検証し、戦闘能力と HP はペット自身を使います。 */
    private @Nullable AstEntity permissionEntity(@Nullable AstEntity entity) {
        return entity != null && entity.isPet() ? AstEntity.player(entity.pet().owner()) : entity;
    }

    /**
     * Mob の攻撃候補にできるプレイヤーまたは召喚ペットを判定します。
     * @param entity 攻撃候補
     * @return 通常アカウントの生存中主人に属し、独自 HP も残る場合 true
     */
    public boolean isMobCombatTarget(@NotNull Entity entity) {
        if (!entity.isValid() || entity.isDead()) return false;
        AstEntity target = resolveEntity(entity);
        AstPlayer owner = target.combatOwner();
        return owner != null && owner.getBukkit().isOnline() && AccountModeGuard.isGameplayPlayer(owner)
                && !isPlayerDead(owner.getBukkit().getUniqueId()) && target.currentHealth() > 0.0D;
    }

    /**
     * 敵の範囲攻撃・飛び道具が共有する味方陣営の候補を取得します。
     * @param origin 判定中心
     * @param horizontalRadius 水平方向の候補半径
     * @param verticalRadius 垂直方向の候補半径
     * @return 有効なプレイヤーと召喚ペット。敵・NPC は含みません
     */
    public @NotNull List<LivingEntity> mobCombatTargets(@NotNull Location origin, double horizontalRadius,
                                                       double verticalRadius) {
        if (origin.getWorld() == null) return List.of();
        return origin.getWorld().getNearbyEntities(origin, horizontalRadius, verticalRadius, horizontalRadius)
                .stream().filter(LivingEntity.class::isInstance).map(LivingEntity.class::cast)
                .filter(this::isMobCombatTarget).toList();
    }

    /**
     * World 全体を対象とする既存 Mob スキルの候補にペットを追加します。
     * @param world 判定対象の World
     * @return 有効なプレイヤーとペット
     */
    public @NotNull List<LivingEntity> mobCombatTargets(@NotNull World world) {
        List<LivingEntity> targets = new ArrayList<>();
        targets.addAll(world.getPlayers().stream().filter(this::isMobCombatTarget).toList());
        if (petRuntimeService != null) targets.addAll(petRuntimeService.targets(new Location(world, 0, 0, 0), Double.MAX_VALUE));
        return targets;
    }

    /**
     * 通常の発生率判定を使って共通ダメージ処理を実行します。
     *
     * @param attacker 攻撃者。環境ダメージでは {@code null}
     * @param victim 被弾者
     * @param baseDamage 外部基礎ダメージ
     * @param attackType 攻撃種別
     * @param components 属性別ダメージ倍率
     * @param scaling 基礎ダメージの解決方法
     * @param source ダメージの発生元
     * @return 適用結果
     */
    private @NotNull DamageResult applyDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            double baseDamage,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageScaling scaling,
            @NotNull DamageSource source,
            double attackerDamageMultiplier
    ) {
        return applyDamage(attacker, victim, baseDamage, attackType, components, scaling, source,
                attackerDamageMultiplier, 1.0D);
    }

    private @NotNull DamageResult applyDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            double baseDamage,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageScaling scaling,
            @NotNull DamageSource source,
            double attackerDamageMultiplier,
            double shieldBreakMultiplier
    ) {
        return applyDamage(attacker, victim, baseDamage, attackType, components, scaling, source,
                attackerDamageMultiplier, shieldBreakMultiplier, SuperStarCriticalMode.ROLL);
    }

    /**
     * 超星会心モードを指定して共通ダメージ処理を実行します。
     *
     * @param attacker 攻撃者。環境ダメージでは {@code null}
     * @param victim 被弾者
     * @param baseDamage 外部基礎ダメージ
     * @param attackType 攻撃種別
     * @param components 属性別ダメージ倍率
     * @param scaling 基礎ダメージの解決方法
     * @param source ダメージの発生元
     * @param superStarCriticalMode 超星会心倍率の適用方法
     * @return 適用結果
     */
    private @NotNull DamageResult applyDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            double baseDamage,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageScaling scaling,
            @NotNull DamageSource source,
            double attackerDamageMultiplier,
            @NotNull SuperStarCriticalMode superStarCriticalMode
    ) {
        return applyDamage(attacker, victim, baseDamage, attackType, components, scaling, source,
                attackerDamageMultiplier, 1.0D, superStarCriticalMode);
    }

    private @NotNull DamageResult applyDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            double baseDamage,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageScaling scaling,
            @NotNull DamageSource source,
            double attackerDamageMultiplier,
            double shieldBreakMultiplier,
            @NotNull SuperStarCriticalMode superStarCriticalMode
    ) {
        return applyDamage(
                attacker,
                victim,
                baseDamage,
                attackType,
                components,
                scaling,
                source,
                attackerDamageMultiplier,
                shieldBreakMultiplier,
                superStarCriticalMode,
                0.0D,
                null
        );
    }

    private @NotNull DamageResult applyDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            double baseDamage,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageScaling scaling,
            @NotNull DamageSource source,
            double attackerDamageMultiplier,
            double shieldBreakMultiplier,
            @NotNull SuperStarCriticalMode superStarCriticalMode,
            double attackerAccuracyBonus,
            @Nullable Double shieldBreakRatio
    ) {
        return applyDamage(
                attacker,
                victim,
                baseDamage,
                attackType,
                components,
                scaling,
                source,
                attackerDamageMultiplier,
                shieldBreakMultiplier,
                superStarCriticalMode,
                attackerAccuracyBonus,
                shieldBreakRatio,
                null
        );
    }

    /**
     * 共通ダメージ処理へ一撃限定の命中補正を渡します。補正は攻撃者の命中率へ加算し、
     * 通常経路では0として扱います。
     *
     * @param attacker 攻撃者。環境ダメージでは {@code null}
     * @param victim 被弾者
     * @param baseDamage 外部基礎ダメージ
     * @param attackType 攻撃種別
     * @param components 属性別ダメージ倍率
     * @param scaling 基礎ダメージの解決方法
     * @param source ダメージの発生元
     * @param attackerDamageMultiplier 攻撃者固有のダメージ倍率
     * @param shieldBreakMultiplier シールドダメージ倍率
     * @param superStarCriticalMode 超星会心倍率の適用方法
     * @param attackerAccuracyBonus この一撃だけ命中率へ加算する補正値（%ポイント）
     * @param superStarCriticalRateOverride この一撃だけ使用する超星会心率。null の場合は攻撃者の status を使用
     * @return 適用結果
     */
    private @NotNull DamageResult applyDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            double baseDamage,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageScaling scaling,
            @NotNull DamageSource source,
            double attackerDamageMultiplier,
            double shieldBreakMultiplier,
            @NotNull SuperStarCriticalMode superStarCriticalMode,
            double attackerAccuracyBonus,
            @Nullable Double shieldBreakRatio,
            @Nullable Double superStarCriticalRateOverride
    ) {
        return applyDamage(attacker, victim, baseDamage, attackType, components, scaling, source,
                attackerDamageMultiplier, shieldBreakMultiplier, superStarCriticalMode,
                attackerAccuracyBonus, shieldBreakRatio, superStarCriticalRateOverride, Set.of(), false);
    }

    /** 基礎成分と独立した加算属性を含め、共通の反映・Shield・追尾弾処理を実行します。 */
    private @NotNull DamageResult applyDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            double baseDamage,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageScaling scaling,
            @NotNull DamageSource source,
            double attackerDamageMultiplier,
            double shieldBreakMultiplier,
            @NotNull SuperStarCriticalMode superStarCriticalMode,
            double attackerAccuracyBonus,
            @Nullable Double shieldBreakRatio,
            @Nullable Double superStarCriticalRateOverride,
            @NotNull Set<DamageElement> additiveElements,
            boolean spearNormalAttack
    ) {
        if (!canDamageFishing(attacker, victim)) {
            return new DamageResult(0.0D);
        }
        if (!canApplyPlayerDamage(attacker, victim)) {
            return new DamageResult(0.0D);
        }
        if (bossMechanicService != null && !bossMechanicService.canApplyCombatDamage(attacker, victim)) {
            return new DamageResult(0.0D);
        }
        if (dungeonService != null && !dungeonService.canApplyCombatDamage(permissionEntity(attacker), permissionEntity(victim))) {
            return new DamageResult(0.0D);
        }
        if (attacker != null && attacker.isPlayer() && isPlayerDead(attacker.id())) {
            return new DamageResult(0.0D);
        }
        if (victim.isPlayer() && isPlayerDead(victim.id())) {
            return new DamageResult(0.0D);
        }
        if (isInvulnerable(victim)) {
            return new DamageResult(0.0D);
        }
        if (conditionService != null && conditionService.isDamageImmune(victim)) {
            return new DamageResult(0.0D);
        }

        ensureStatusLoaded(attacker);
        ensureStatusLoaded(victim);

        DamageContext context = new DamageContext(
                attacker,
                victim,
                baseDamage,
                attackType,
                components,
                scaling,
                source,
                attackerDamageMultiplier,
                superStarCriticalMode,
                superStarCriticalRateOverride
        );
        DamageResult calculated = damageCalculator.calculate(
                context,
                attackerAccuracyBonus,
                usesDefenseConversion(victim),
                temporaryDefenseMultiplier(victim),
                temporaryEvasionMultiplier(victim),
                additiveElements
        );
        double postCalculationMultiplier = 1.0D;
        if (!calculated.evaded() && calculated.finalDamage() > 0.0D) {
            postCalculationMultiplier = finalDamageMultiplier(attacker)
                    * temporaryDamageMultiplier(attacker, victim);
            if (conditionService != null) {
                postCalculationMultiplier *= conditionService.damageTakenMultiplier(victim)
                        * conditionService.damageDealtMultiplier(attacker);
            }
            if (petRuntimeService != null) postCalculationMultiplier *= petRuntimeService.damageTakenMultiplier(victim);
            calculated = calculated.withFinalDamage(calculated.finalDamage() * postCalculationMultiplier);
        }
        DamageResult justDodgeDamage = calculated;
        if (!calculated.evaded()
                && calculated.finalDamage() <= 0.0D
                && isDirectDamage(source)
                && !hasActiveShield(victim)) {
            double fixedHealthDamage = fixedHealthDamage(attacker) * bossIncomingDamageMultiplier(victim);
            if (fixedHealthDamage > 0.0D) {
                justDodgeDamage = calculated.withAddedFixedHealthDamage(
                        fixedHealthDamage);
            }
        }
        if (justDodgeSkillRuntimeService != null
                && isDirectDamage(source)
                && justDodgeSkillRuntimeService.tryNegateDirectDamage(
                        victim,
                        source,
                        justDodgeDamage
                )) {
            return new DamageResult(0.0D);
        }
        if (seijakuIssenSkillRuntimeService != null
                && seijakuIssenSkillRuntimeService.tryCounterDirectDamage(
                        victim, attacker, source)) {
            return new DamageResult(0.0D);
        }
        Location superStarOrigin = shouldSpawnSuperStarCriticalProjectiles(attacker, victim, calculated, superStarCriticalMode)
                ? damageOrigin(victim)
                : null;
        long rechargeEventAtMs = System.currentTimeMillis();
        completeShieldRechargeIfReady(victim, rechargeEventAtMs);
        boolean shieldWasActive = hasActiveShield(victim);
        if (bastionStrikeSkillRuntimeService != null
                && shieldWouldBreak(attacker, victim, calculated, shieldBreakMultiplier,
                        shieldBreakRatio, spearNormalAttack)
                && bastionStrikeSkillRuntimeService.tryNegateShieldBreakingDirectDamage(victim, source)) {
            return new DamageResult(0.0D);
        }
        DamageResult result = applyShieldDamage(attacker, victim, calculated, shieldBreakMultiplier,
                shieldBreakRatio, spearNormalAttack);
        if (!shieldWasActive && isDirectDamage(source) && !result.evaded()) {
            result = result.withAddedFixedHealthDamage(
                    fixedHealthDamage(attacker) * bossIncomingDamageMultiplier(victim));
        }
        result = capBossBoundaryDamage(victim, result);
        double rawFixedHealthDamage = result.fixedHealthDamage();
        PaladinGuardianProtectRuntimeService.DamageShare protectionShare = null;
        if (victim.isPlayer() && victim.player() != null && paladinGuardianProtectRuntimeService != null) {
            protectionShare = paladinGuardianProtectRuntimeService.share(victim.player(), result.finalDamage());
            if (protectionShare != null
                    && isPlayerDead(protectionShare.protector().getBukkit().getUniqueId())) {
                paladinGuardianProtectRuntimeService.clear(
                        victim.player().getBukkit().getUniqueId(),
                        protectionShare.protector().getBukkit().getUniqueId()
                );
                protectionShare = null;
            }
            if (protectionShare != null) {
                double targetRatio = result.finalDamage() <= 0.0D
                        ? 1.0D
                        : protectionShare.targetDamage() / result.finalDamage();
                result = result.withScaledHealthDamage(targetRatio);
            }
        }
        boolean configuredPlayerRecharge = victim.isPlayer()
            && victim.player() != null
            && statusService.hasConfiguredShieldRecharge(victim.player());
        if (result.shieldBroken()) {
            startShieldRecharge(victim, rechargeEventAtMs);
        } else if (configuredPlayerRecharge
            && !result.evaded()
            && currentShield(victim) > 0.0D
            && (result.shieldDamage() > 0.0D || effectiveHealthDamage(victim, result) > 0.0D)) {
            startShieldRechargeWhileRetained(victim, rechargeEventAtMs);
        }
        applyShieldRechargeDelay(attacker, victim, result, source);
        completeShieldRechargeIfReady(victim, rechargeEventAtMs);
        playCriticalHitEffect(victim, result);
        boolean projectileDamage = superStarCriticalMode == SuperStarCriticalMode.FORCE;
        double victimCurrentHealthBefore = victim.currentHealth();
        double victimMaxHealth = victim.maxHealth();
        Location displayOrigin = captureDamageDisplayOrigin(attacker, victim, result);
        applyDamageResult(attacker, victim, result, attackType, !projectileDamage);
        if (petRuntimeService != null) petRuntimeService.onDamage(attacker, victim, result, source);
        if (archmagePhoenixRuntimeService != null
                && isDirectDamage(source)
                && !result.evaded()
                && (result.finalDamage() > 0.0D || result.shieldDamage() > 0.0D)
                && attacker != null && attacker.isPlayer() && attacker.player() != null
                && victim.isMob() && victim.mob() != null) {
            archmagePhoenixRuntimeService.onDirectMobHit(attacker.player(), victim.mob(), source);
        }
        if (!skillbookHitsSuppressed && !projectileDamage
                && isDirectDamage(source) && !result.evaded()
                && (result.finalDamage() > 0.0D || result.shieldDamage() > 0.0D)
                && attacker != null && attacker.isPlayer() && attacker.player() != null
                && victim.isMob() && victim.mob() != null) {
            withSkillbookHitSuppressed(() -> {
                if (meleeDualCrestRuntimeService != null) {
                    meleeDualCrestRuntimeService.onDirectMobHit(
                            attacker.player(), victim.mob(), attackType, source, skillAttackWear.get());
                }
                if (wizardSpectralOrreryRuntimeService != null) {
                    wizardSpectralOrreryRuntimeService.onMagicMobHit(
                            attacker.player(), victim.mob(), attackType, components, source, skillAttackWear.get());
                }
                return null;
            });
        }
        if (victim.isPlayer() && victim.player() != null && paladinGuardRuntimeService != null) {
            double rawDamage = calculated.breakdown().preDefenseDamage() * postCalculationMultiplier
                    + rawFixedHealthDamage;
            paladinGuardRuntimeService.recordDamage(
                    victim.player(), rawDamage, result.finalDamage(), victimMaxHealth
            );
        }
        if (protectionShare != null) {
            applyGuardianProtectDamage(protectionShare.protector(), protectionShare.protectorDamage(), attackType);
        }
        double victimCurrentHealthAfter = victim.currentHealth();
        if (!projectileDamage) {
            applyDurabilityWear(attacker, victim, result);
        }
        DamageNumberType displayType = attacker != null && attacker.isPet()
                ? DamageNumberType.PET : DamageNumberType.STANDARD;
        spawnDamageDisplay(displayOrigin, result, displayType);
        sendDamageLog(attacker, victim, result, context, victimCurrentHealthBefore, victimMaxHealth, victimCurrentHealthAfter);
        if (superStarOrigin != null && attacker != null) {
            spawnSuperStarCriticalProjectiles(
                    attacker,
                    victim.mob(),
                    superStarOrigin,
                    baseDamage,
                    attackType,
                    components,
                    scaling,
                    source,
                    attackerDamageMultiplier,
                    additiveElements
            );
        }
        return result;
    }

    /** 防御を再適用せず、肩代わり分をプロテクターのHPへ直接適用します。 */
    private void applyGuardianProtectDamage(
            @NotNull AstPlayer protector,
            double damage,
            @NotNull AttackType attackType
    ) {
        if (!(damage > 0.0D)
                || isPlayerDead(protector.getBukkit().getUniqueId())
                || protector.getBukkit().isInvulnerable()) {
            return;
        }
        AstEntity target = AstEntity.player(protector);
        double maximumHealth = target.maxHealth();
        DamageResult redirected = new DamageResult(damage);
        Location displayOrigin = captureDamageDisplayOrigin(null, target, redirected);
        applyDamageResult(null, target, redirected, attackType, false);
        if (paladinGuardRuntimeService != null) {
            paladinGuardRuntimeService.recordDamage(protector, damage, damage, maximumHealth);
        }
        spawnDamageDisplay(displayOrigin, redirected, DamageNumberType.STANDARD);
    }

    private boolean usesDefenseConversion(@NotNull AstEntity victim) {
        return victim.isPlayer()
                && passiveSkillService != null
                && passiveSkillService.isPassiveSkillActive(victim.player(), PaladinDefenseConversionSkillExecutor.ID);
    }

    /**
     * 主攻撃の結果から超星会心追尾弾を生成するか判定します。
     *
     * @param attacker 攻撃者
     * @param victim 被弾者
     * @param result 主攻撃の計算結果
     * @param mode 超星会心倍率の適用方法
     * @return 追尾弾を生成する場合は {@code true}
     */
    private boolean shouldSpawnSuperStarCriticalProjectiles(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull DamageResult result,
            @NotNull SuperStarCriticalMode mode
    ) {
        return superStarCriticalProjectileService != null
                && mode == SuperStarCriticalMode.ROLL
                && attacker != null
                && attacker.isPlayer()
                && victim.isMob()
                && result.superStarCritical()
                && !result.evaded()
                && result.finalDamage() > 0.0D;
    }

    /**
     * 元攻撃の再計算条件を保持した超星会心追尾弾を生成します。
     *
     * @param attacker 発生元プレイヤー
     * @param originVictim 追尾弾の生成元となった被弾 Mob
     * @param origin 生成位置
     * @param baseDamage 外部基礎ダメージ
     * @param attackType 攻撃種別
     * @param components 属性別ダメージ倍率
     * @param scaling 基礎ダメージの解決方法
     * @param source ダメージの発生元
     * @param attackerDamageMultiplier 攻撃者固有のダメージ倍率
     * @param additiveElements 主攻撃と同じく増加分を独立加算する属性
     */
    private void spawnSuperStarCriticalProjectiles(
            @NotNull AstEntity attacker,
            @NotNull MobInstance originVictim,
            @NotNull Location origin,
            double baseDamage,
            @NotNull AttackType attackType,
            @NotNull List<DamageComponent> components,
            @NotNull DamageScaling scaling,
            @NotNull DamageSource source,
            double attackerDamageMultiplier,
            @NotNull Set<DamageElement> additiveElements
    ) {
        if (superStarCriticalProjectileService == null) {
            return;
        }
        List<DamageComponent> componentSnapshot = List.copyOf(components);
        superStarCriticalProjectileService.spawn(attacker, originVictim, origin, target -> applyDamage(
                attacker,
                target,
                baseDamage,
                attackType,
                componentSnapshot,
                scaling,
                source,
                attackerDamageMultiplier,
                1.0D,
                SuperStarCriticalMode.FORCE,
                0.0D,
                null,
                null,
                additiveElements,
                false
        ));
    }

    /**
     * 被弾対象の身体中央に相当する追尾弾生成位置を返します。
     *
     * @param victim 被弾対象
     * @return 追尾弾生成位置
     */
    private @NotNull Location damageOrigin(@NotNull AstEntity victim) {
        Entity entity = victim.isMob() && victim.mob() != null
                ? resolveBukkitEntity(victim.mob().bukkitEntityId())
                : victim.bukkitEntity();
        double height = entity == null ? 1.8D : Math.max(0.2D, entity.getHeight());
        return victim.location().clone().add(0.0D, height * 0.5D, 0.0D);
    }

    /**
     * 成立した通常会心・超星会心のパーティクルとサウンドを被弾中心へ表示します。
     * 超星会心は小さな魔法会心の粒と短い火花を重ね、近傍 viewer を一括で解決します。
     *
     * @param victim 被弾対象
     * @param result shield 反映後のダメージ結果
     */
    private void playCriticalHitEffect(@NotNull AstEntity victim, @NotNull DamageResult result) {
        if (result.evaded()
                || (result.finalDamage() <= 0.0D && result.shieldDamage() <= 0.0D)
                || (!result.critical() && !result.superStarCritical())) {
            return;
        }

        Location center = damageOrigin(victim);
        World world = center.getWorld();
        if (world == null) {
            return;
        }

        if (result.critical()) {
            particleDisplayService.spawnForNearbyViewers(center, SharedParticleDefinitions.CRITICAL_HIT_CRIT);
            world.playSound(center, Sound.ENTITY_PLAYER_ATTACK_CRIT, SoundCategory.PLAYERS, 0.9F, 1.0F);
        }
        if (result.superStarCritical()) {
            particleDisplayService.spawnForNearbyViewers(
                    center,
                    List.of(
                            SharedParticleDefinitions.SUPER_STAR_CRITICAL_BURST_ENCHANTED_HIT,
                            SharedParticleDefinitions.SUPER_STAR_CRITICAL_IMPACT
                    )
            );
            world.playSound(center, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, SoundCategory.PLAYERS, 1.0F, 1.2F);
        }
    }

    /** バフ、一時与・被ダメージ倍率、専用フィールドの生存写本守による軽減を乗算します。 */
    private double temporaryDamageMultiplier(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim
    ) {
        double reduction = damageReductionMultiplier(victim.statValue(StatusType.DAMAGE_REDUCTION_RATE))
                * bossIncomingDamageMultiplier(victim);
        if (temporarySkillEffectService == null) {
            return reduction;
        }
        double outgoing = attacker == null
                ? 1.0D
                : temporarySkillEffectService.outgoingMultiplier(attacker);
        return reduction * outgoing * temporarySkillEffectService.incomingMultiplier(victim);
    }

    /** @return ボス大技中は0、専用魔女の生存写本守に応じた倍率、それ以外は1 */
    private double bossIncomingDamageMultiplier(@NotNull AstEntity victim) {
        return bossMechanicService == null ? 1.0D : bossMechanicService.incomingDamageMultiplier(victim);
    }

    /**
     * 共通の被ダメージ軽減率を0〜100%へ補正し、乗算係数へ変換します。
     *
     * @param percent 軽減率。非有限値は軽減なしとして扱う
     * @return 0〜1の被ダメージ倍率
     */
    static double damageReductionMultiplier(double percent) {
        return Double.isFinite(percent) ? 1.0D - Math.clamp(percent, 0.0D, 100.0D) / 100.0D : 1.0D;
    }

    /** 被弾者の一時効果、ペット効果、Mob個体固有の防御倍率を合成して返します。 */
    private double temporaryDefenseMultiplier(@NotNull AstEntity victim) {
        double existing = temporarySkillEffectService == null
                ? 1.0D
                : temporarySkillEffectService.defenseMultiplier(victim);
        double mobMultiplier = victim.isMob() && victim.mob() != null
                ? victim.mob().defenseMultiplier() : 1.0D;
        return existing * mobMultiplier
                * (petRuntimeService == null ? 1.0D : petRuntimeService.defenseMultiplier(victim));
    }

    /** 被弾者へ適用されている一時回避率倍率を返します。 */
    private double temporaryEvasionMultiplier(@NotNull AstEntity victim) {
        return temporarySkillEffectService == null
                ? 1.0D
                : temporarySkillEffectService.evasionMultiplier(victim);
    }

    /**
     * 攻撃者の最終ダメージ倍率を返します。
     *
     * <p>管理対象の攻撃者だけが {@link StatusType#FINAL_DAMAGE_MULTIPLIER} を使用します。
     * Mob テンプレートで未定義の場合だけ 100% を既定値とし、明示された 0 以下の値は 0% と扱います。</p>
     *
     * @param attacker 攻撃者。環境ダメージの場合は {@code null}
     * @return 最終ダメージへ乗算する倍率
     */
    private double finalDamageMultiplier(@Nullable AstEntity attacker) {
        if (attacker == null || !attacker.isManaged()) {
            return 1.0D;
        }
        if (attacker.isPet()) return 1.0D;
        if (attacker.isMob() && attacker.mob() != null) {
            double templateMultiplier = Math.max(
                    0.0D,
                    attacker.mob().template().statValue(StatusType.FINAL_DAMAGE_MULTIPLIER.name(), 100.0D)
            ) / 100.0D;
            return templateMultiplier * attacker.mob().outgoingDamageMultiplier();
        }
        double configured = attacker.statValue(StatusType.FINAL_DAMAGE_MULTIPLIER);
        return Math.max(0.0D, configured) / 100.0D;
    }

    private void applyDurabilityWear(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull DamageResult result
    ) {
        if (equipmentDurabilityService == null) {
            return;
        }
        SkillAttackWear wear = skillAttackWear.get();
        if (wear == null || attacker == null || !attacker.isPlayer() || !wear.belongsTo(attacker.id())
                || ((result.finalDamage() > 0.0D || result.shieldDamage() > 0.0D) && wear.claim())) {
            equipmentDurabilityService.consumeOnAttackHit(attacker, result);
        }
        equipmentDurabilityService.consumeOnDamageTaken(victim, result);
    }

    /** 有効シールドがある場合はHPを減らさず、換算したダメージをシールドへ反映します。 */
    private @NotNull DamageResult applyShieldDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull DamageResult result,
            double shieldBreakMultiplier,
            @Nullable Double shieldBreakRatio,
            boolean spearNormalAttack
    ) {
        if (result.finalDamage() <= 0.0D || !hasActiveShield(victim)) {
            return result;
        }

        double currentShield = currentShield(victim);
        double shieldDamage = calculateAppliedShieldDamage(attacker, victim, result, shieldBreakMultiplier,
                shieldBreakRatio, currentShield, spearNormalAttack);
        boolean shieldBroken = currentShield > 0.0D && currentShield - shieldDamage <= 0.0D;
        consumeShield(victim, shieldDamage);
        return DamageResult.shield(shieldDamage, shieldBroken, result);
    }

    /** 同じシールド換算規則を使い、この攻撃でシールドが尽きるかを判定します。 */
    private boolean shieldWouldBreak(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull DamageResult result,
            double shieldBreakMultiplier,
            @Nullable Double shieldBreakRatio,
            boolean spearNormalAttack
    ) {
        if (result.finalDamage() <= 0.0D || !hasActiveShield(victim)) {
            return false;
        }
        double currentShield = currentShield(victim);
        double shieldDamage = calculateAppliedShieldDamage(attacker, victim, result, shieldBreakMultiplier,
                shieldBreakRatio, currentShield, spearNormalAttack);
        return currentShield > 0.0D && currentShield - shieldDamage <= 0.0D;
    }

    /** 通常のシールド換算または指定ブレイク比率を適用し、残量までに制限します。 */
    private double calculateAppliedShieldDamage(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull DamageResult result,
            double shieldBreakMultiplier,
            @Nullable Double shieldBreakRatio,
            double currentShield,
            boolean spearNormalAttack
    ) {
        double shieldBreak = attacker == null ? 0.0D : Math.max(0.0D, attacker.statValue(StatusType.SHIELD_BREAK));
        double rawShieldDamage = shieldBreakRatio == null
                ? calculateShieldDamage(
                        result.finalDamage(),
                        victim.maxHealth(),
                        shieldBreak,
                        shieldBreakMultiplier,
                        Double.POSITIVE_INFINITY,
                        spearNormalAttack
                )
                : calculateShieldDamageFromBreakRatio(shieldBreak, shieldBreakRatio, Double.POSITIVE_INFINITY);
        return Math.min(currentShield, rawShieldDamage);
    }

    /**
     * 一撃のシールド換算値へ攻撃者加算とスキル固有倍率を適用し、実消費量へ丸めます。
     */
    static double calculateShieldDamage(
            double finalDamage,
            double victimMaxHealth,
            double shieldBreak,
            double shieldBreakMultiplier,
            double currentShield,
            boolean spearNormalAttack
    ) {
        double baseShieldDamage = Math.max(
                1.0D,
                Math.floor(Math.max(0.0D, finalDamage) / Math.max(1.0D, victimMaxHealth * 0.1D))
        );
        double shieldBreakContribution = spearNormalAttack
                ? Math.max(1.0D, shieldBreak / 4.0D)
                : Math.max(0.0D, shieldBreak);
        double calculated = (baseShieldDamage + shieldBreakContribution) * Math.max(0.0D, shieldBreakMultiplier);
        return Math.min(Math.max(0.0D, currentShield), calculated);
    }

    /**
     * 攻撃者のシールドブレイク値に比率を乗算した一撃分のシールドダメージを返します。
     *
     * @param shieldBreak 攻撃者のシールドブレイク値
     * @param shieldBreakRatio シールドブレイク値へ乗算する比率
     * @param currentShield 対象の現在Shield
     * @return 最小値1および現在Shield上限を反映したシールドダメージ
     */
    static double calculateShieldDamageFromBreakRatio(
            double shieldBreak,
            double shieldBreakRatio,
            double currentShield
    ) {
        double calculated = Math.max(
                1.0D,
                Math.max(0.0D, shieldBreak) * Math.max(0.0D, shieldBreakRatio)
        );
        return Math.min(Math.max(0.0D, currentShield), calculated);
    }

    /**
     * ダメージ結果をHP・シールド・報酬用の攻撃記録へ反映します。
     * ターゲット設定のないMobは、被弾しても敵対状態へ遷移しません。
     * 過剰HP被害を除く実HP・シールドダメージを、死亡・回復・モブ破棄より先に挑戦戦績へ記録します。
     *
     * @param attacker 攻撃者。環境ダメージでは {@code null}
     * @param victim 被弾者
     * @param result 適用するダメージ結果
     * @param attackType ノックバックに使う攻撃種別
     * @param knockback ノックバックを適用するか
     */
    private void applyDamageResult(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull DamageResult result,
            @NotNull AttackType attackType,
            boolean knockback
    ) {
        if (defenseService != null && !defenseService.canDamage(attacker, victim)) return;
        if (victim.isMob() && victim.mob() != null && victim.mob().state() == MobState.DEAD) {
            return;
        }

        recordEncounterDamage(attacker, victim, effectiveHealthDamage(victim, result) + result.shieldDamage());

        if (result.shieldDamage() > 0.0D || effectiveHealthDamage(victim, result) > 0.0D) {
            if (defenseService != null) defenseService.recordDamage(attacker, victim);
            long currentTick = Bukkit.getCurrentTick();
            if (attacker != null && attacker.isMob() && attacker.mob() != null) {
                attacker.mob().lastCombatActivityTick(currentTick);
            }
            if (victim.isMob() && victim.mob() != null) {
                victim.mob().lastCombatActivityTick(currentTick);
            }
        }

        if (result.shieldDamage() > 0.0D) {
            applyShieldThreat(attacker, victim, result.shieldDamage());
            playShieldEffect(victim, result.shieldBroken());
        }

        if (victim.isPlayer() && victim.player() != null
                && (result.shieldDamage() > 0.0D || result.finalDamage() > 0.0D)) {
            playerDamageListener.accept(victim.player());
        }
        if (result.finalDamage() <= 0.0D) {
            return;
        }
        if (attacker != null && attacker.isPlayer() && attacker.player() != null && combatDpsTrackerService != null) {
            combatDpsTrackerService.recordDamage(attacker.id(), result.finalDamage());
        }

        if (victim.isPlayer()) {
            if (victim.player() != null) {
                boolean mobAttacker = attacker != null && attacker.isMob() && attacker.mob() != null;
                MobInstance attackingMob = mobAttacker ? attacker.mob() : null;
                double appliedHealthDamage = Math.min(
                    Math.max(0.0D, victim.currentHealth()), result.finalDamage()
                );
                double effectiveLifeStealDamage = Math.min(
                        victim.currentHealth(),
                        Math.max(0.0D, result.finalDamage() - result.fixedHealthDamage())
                );
                var updated = statusService.consumeHp(victim.player(), result.finalDamage());
                if (attackingMob != null && appliedHealthDamage > 0.0D) {
                    mobPlayerDamageListener.onApplied(
                        attackingMob, victim.player(), appliedHealthDamage, updated.getCurrentHp() <= 0.0D
                    );
                }
                applyLifeSteal(attacker, effectiveLifeStealDamage);
                playPlayerHurtEffect(
                        victim.player().getBukkit(),
                        result.critical() || result.superStarCritical()
                );
                if (knockback) {
                    applyDamageKnockback(attacker, victim, attackType);
                }
                if (updated.getCurrentHp() <= 0.0D && playerDeathService != null) {
                    boolean handledByBoss = bossChallengeService != null
                            && bossChallengeService.handleParticipantDeath(victim.player(), victim.location());
                    boolean handledByDungeon = !handledByBoss && dungeonService != null
                            && dungeonService.handleParticipantDeath(victim.player(), victim.location());
                    if (!handledByBoss && !handledByDungeon) {
                        playerDeathService.startDeath(victim.player(), victim.location());
                    }
                }
            }
            return;
        }

        if (victim.isPet()) {
            victim.pet().damage(result.finalDamage());
            return;
        }

        if (!victim.isMob()) {
            return;
        }

        var mob = victim.mob();
        if (mob == null) return;
        double healthBefore = mob.currentHealth();
        double minimumHealth = minimumMobHealth(mob);
        double effectiveLifeStealDamage = Math.min(Math.max(0.0D, healthBefore - minimumHealth),
                Math.max(0.0D, result.finalDamage() - result.fixedHealthDamage()));
        double remainingHealth = healthBefore - result.finalDamage();
        mob.currentHealth(Math.max(Math.min(healthBefore, minimumHealth), remainingHealth));
        if (mob.currentHealth() > 0.0D && mobService.fishingCombat() != null)
            mobService.fishingCombat().healthChanged(mob);
        applyLifeSteal(attacker, effectiveLifeStealDamage);
        boolean survivedHit = mob.currentHealth() > 0.0D && mob.currentHealth() < healthBefore;
        playMobHurtEffect(mob, result.critical() || result.superStarCritical(), survivedHit);
        if (survivedHit && bossMechanicService != null) {
            bossMechanicService.handleHealthReduced(mob);
        }
        if (knockback) {
            applyDamageKnockback(attacker, victim, attackType);
        }
        if (attacker != null && attacker.combatOwner() != null) {
            AstPlayer owner = attacker.combatOwner();
            UUID ownerId = owner.getBukkit().getUniqueId();
            if (isPlayerDead(ownerId)) {
                return;
            }
            if (AccountModeGuard.isGameplayPlayer(owner)) {
                mob.threatTable().add(attacker.id(), threatFromDamage(attacker,result.finalDamage()));
                // ペット死亡後にも報酬受取人を解決できるよう主人の参加記録を残します。
                if (attacker.isPet()) mob.threatTable().add(ownerId, Math.ulp(1.0D));
                mob.lastAttackerUuid(ownerId);
                if (mob.template().targeting() != null && mob.state() == MobState.IDLE) {
                    mob.state(MobState.AGGRO);
                    mob.targetId(attacker.id());
                }
            }
        }
        if (mob.currentHealth() <= 0.0D) {
            mob.state(MobState.DEAD);
            Location deathLocation = mob.currentLocation();
            playMobDeathEffect(mob.bukkitEntityId(), deathLocation);
            if (mobService.fishingCombat() != null && mobService.fishingCombat().defeat(mob)) {
                return;
            }
            boolean bossMob = bossChallengeService != null && bossChallengeService.isBossMob(mob.instanceId());
            if (bossMob) {
                finishBossDeath(mob, deathLocation, mobCombatService, bossChallengeService, mobService);
            } else if (dungeonService != null && dungeonService.isDungeonMob(mob.instanceId())) {
                mobCombatService.handleDeath(mob, dungeonService.resolveMobRewardRecipients(mob.instanceId()),
                        (recipient, rewards) -> dungeonService.captureBossDropResult(
                                mob.instanceId(), recipient.getBukkit().getUniqueId(), rewards));
            } else {
                mobCombatService.handleDeath(mob);
            }
            mobDeathListener.onDefeated(mob, deathLocation.clone(), attacker == null ? null : attacker.combatOwner());
        }
    }

    /**
     * ボス報酬の部分配布は再試行せず、失敗時だけMob破棄を補償して討伐完了へ進めます。
     * @param mob 討伐が確定したボス個体
     * @param deathLocation 討伐位置
     * @param mobCombatService 通常の報酬配布とMob破棄
     * @param bossChallengeService 固定受取人と討伐結果待機の管理
     * @param mobService 報酬処理例外時だけ使う補償破棄
     * @implNote メインスレッドから一度呼び、配布中に例外が出ても再抽選せず結果待機へ通知します。
     */
    static void finishBossDeath(@NotNull MobInstance mob, @NotNull Location deathLocation,
                                @NotNull MobCombatService mobCombatService,
                                @NotNull BossChallengeService bossChallengeService,
                                @NotNull MobService mobService) {
        UUID bossId = mob.instanceId();
        try {
            mobCombatService.handleDeath(mob, bossChallengeService.resolveRewardRecipients(bossId),
                    (recipient, rewards) -> bossChallengeService.captureBossDropResult(
                            bossId, recipient.getBukkit().getUniqueId(), rewards));
        } catch (RuntimeException failure) {
            Logger.log(LogId.E_6511, failure, bossId);
            try {
                mobService.destroy(bossId);
            } catch (RuntimeException destroyFailure) {
                Logger.log(LogId.E_6512, destroyFailure, bossId);
            }
        } finally {
            bossChallengeService.handleBossDefeated(bossId, deathLocation);
        }
    }

    /**
     * 成立した一撃を挑戦へ一度だけ記録します。ペットの攻撃は主人へ帰属させます。
     * @param attacker 攻撃元。環境・肩代わりダメージは {@code null}
     * @param victim 被弾対象
     * @param amount 実HPと実シールド被害の合計
     */
    private void recordEncounterDamage(@Nullable AstEntity attacker, @NotNull AstEntity victim, double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0D) return;
        if (victim.isPlayer() && victim.player() != null) {
            if (bossChallengeService != null) bossChallengeService.recordParticipantDamageTaken(victim.player(), amount);
            if (dungeonService != null) dungeonService.recordParticipantDamageTaken(victim.player(), amount);
        }
        if (!victim.isMob() || victim.mob() == null || attacker == null || attacker.combatOwner() == null) return;
        AstPlayer owner = attacker.combatOwner();
        UUID ownerId = owner.getBukkit().getUniqueId();
        if (isPlayerDead(ownerId) || !AccountModeGuard.isGameplayPlayer(owner)) return;
        UUID mobId = victim.mob().instanceId();
        if (bossChallengeService != null) bossChallengeService.recordBossDamage(mobId, ownerId, amount);
        if (dungeonService != null) dungeonService.recordMobDamage(mobId, ownerId, amount);
    }

    /** Mob の死亡確定を破棄前の報告位置とともに受け取ります。 */
    @FunctionalInterface
    public interface MobDeathListener {
        void onDefeated(@NotNull MobInstance mob, @NotNull Location deathLocation, @Nullable AstPlayer killer);
    }

    /** Mob によるプレイヤーへの実 HP 被害を、死亡判定とともに受け取ります。 */
    @FunctionalInterface
    public interface MobPlayerDamageListener {
        void onApplied(@NotNull MobInstance mob, @NotNull AstPlayer victim, double damage, boolean lethal);
    }

    /**
     * HP へ実際に与えたダメージを基準に、攻撃プレイヤーのライフスティールを回復へ反映します。
     *
     * @param attacker              攻撃者。プレイヤー以外は回復しません
     * @param effectiveHealthDamage シールドを除く実HPダメージ
     */
    private void applyLifeSteal(@Nullable AstEntity attacker, double effectiveHealthDamage) {
        if (attacker == null || !attacker.isPlayer() || attacker.player() == null || effectiveHealthDamage <= 0.0D) {
            return;
        }
        double rate = Math.max(0.0D, attacker.statValue(StatusType.LIFE_STEAL));
        statusService.recoverHp(
                attacker.player(),
                effectiveHealthDamage * rate / 100.0D,
                HealthRecoveryContext.by(attacker.player(), "ライフスティール")
        );
    }

    /**
     * PETの実ダメージだけを脅威倍率で重み付けし、HPとシールドの減算値は変えません。
     * @param attacker 実ダメージを与えた戦闘主体
     * @param damage HPまたはシールドへ適用したダメージ
     * @return 脅威表へ加算する非負の重み付け値
     */
    private double threatFromDamage(@NotNull AstEntity attacker,double damage){
        if(!attacker.isPet())return damage;
        double configured=petRuntimeService==null?0.5D:petRuntimeService.threatMultiplier();
        double multiplier=Double.isFinite(configured)?Math.max(0.0D,Math.min(1.0D,configured)):0.5D;
        return damage*multiplier;
    }

    /**
     * シールド被害を報酬用の攻撃記録へ加算し、ターゲット設定のあるMobだけを敵対させます。
     *
     * @param attacker 攻撃者。プレイヤー以外は記録しません
     * @param victim 被弾者。Mob以外は記録しません
     * @param shieldDamage 適用済みのシールドダメージ
     */
    private void applyShieldThreat(@Nullable AstEntity attacker, @NotNull AstEntity victim, double shieldDamage) {
        if (attacker == null || attacker.combatOwner() == null || !victim.isMob() || victim.mob() == null) {
            return;
        }
        AstPlayer owner = attacker.combatOwner();
        UUID ownerId = owner.getBukkit().getUniqueId();
        if (isPlayerDead(ownerId)) {
            return;
        }
        if (!AccountModeGuard.isGameplayPlayer(owner)) {
            return;
        }
        var mob = victim.mob();
        mob.threatTable().add(attacker.id(), threatFromDamage(attacker,shieldDamage));
        if (attacker.isPet()) mob.threatTable().add(ownerId, Math.ulp(1.0D));
        mob.lastAttackerUuid(ownerId);
        if (mob.template().targeting() != null && mob.state() == MobState.IDLE) {
            mob.state(MobState.AGGRO);
            mob.targetId(attacker.id());
        }
    }

    private void ensureStatusLoaded(@Nullable AstEntity entity) {
        if (entity != null && entity.isPlayer()) {
            statusService.getStatus(entity.player());
        }
    }

    /**
     * 致死ダメージで実体が除去される前に、被弾時の表示位置を取得します。
     *
     * @param attacker 攻撃者。環境ダメージでは {@code null}
     * @param victim 被弾者
     * @param result 表示対象のダメージ結果
     * @return 表示位置。表示対象外なら null
     */
    private @Nullable Location captureDamageDisplayOrigin(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull DamageResult result
    ) {
        if ((!result.evaded() && result.shieldDamage() <= 0.0D && result.finalDamage() <= 0.0D)
                || !shouldDisplayDamage(attacker, victim)) {
            return null;
        }
        if (result.evaded()) {
            return victim.location().add(0.0D, 1.2D, 0.0D);
        }
        Entity entity = victim.isMob() && victim.mob() != null
                ? resolveBukkitEntity(victim.mob().bukkitEntityId())
                : victim.bukkitEntity();
        if (entity == null) {
            return victim.location().add(0.0D, 2.8D, 0.0D);
        }
        Location origin = entity.getLocation();
        origin.setY(entity.getBoundingBox().getMaxY() + 1.0D);
        return origin;
    }

    /**
     * 回避・シールド・HP ダメージを、被弾時に確定した位置に表示します。
     * @param origin 表示位置。表示しない場合は null
     * @param result 表示するダメージ結果
     * @param type HP ダメージの発生元に応じた表示種別
     */
    private void spawnDamageDisplay(
            @Nullable Location origin, @NotNull DamageResult result, @NotNull DamageNumberType type
    ) {
        if (origin == null) {
            return;
        }
        if (result.evaded()) {
            displayTextService.spawnEvadedText(origin);
        } else if (result.shieldDamage() > 0.0D) {
            displayTextService.spawnShieldDamageNumber(origin, result.shieldDamage());
        } else {
            displayTextService.spawnDamageNumber(
                    origin, result.finalDamage(), type, result.critical() || result.superStarCritical()
            );
        }
    }

    /**
     * 攻撃者・被弾者それぞれの設定に従って詳細ダメージログを送信します。
     *
     * @param attacker 攻撃者。環境ダメージでは null
     * @param victim 被弾者
     * @param result ダメージ結果
     * @param context ダメージ計算コンテキスト
     */
    private void sendDamageLog(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull DamageResult result,
            @NotNull DamageContext context,
            double victimCurrentHealthBefore,
            double victimMaxHealth,
            double victimCurrentHealthAfter
    ) {
        if (attacker != null && attacker.isPlayer() && attacker.player() != null
                && playerSettingService.isDamageLogMessageEnabled(attacker.player().getUser().getUuid())) {
            sendDamageLogMessage(
                    attacker.player(),
                    result,
                    context,
                    victimCurrentHealthBefore,
                    victimMaxHealth,
                    victimCurrentHealthAfter,
                    true
            );
        }

        if (victim.isPlayer() && victim.player() != null
                && (attacker == null || !attacker.id().equals(victim.id()))
                && playerSettingService.isDamageLogMessageEnabled(victim.player().getUser().getUuid())) {
            sendDamageLogMessage(
                    victim.player(),
                    result,
                    context,
                    victimCurrentHealthBefore,
                    victimMaxHealth,
                    victimCurrentHealthAfter,
                    false
            );
        }
    }

    /**
     * 与ダメージまたは被ダメージの詳細メッセージを送信します。
     *
     * @param recipient 送信先
     * @param result ダメージ結果
     * @param context ダメージ計算コンテキスト
     * @param victimCurrentHealthBefore 被弾者の最終反映前 HP
     * @param victimMaxHealth 被弾者の最大 HP
     * @param victimCurrentHealthAfter 被弾者の最終反映後 HP
     * @param outgoing 与ダメージログなら true
     */
    private void sendDamageLogMessage(
            @NotNull AstPlayer recipient,
            @NotNull DamageResult result,
            @NotNull DamageContext context,
            double victimCurrentHealthBefore,
            double victimMaxHealth,
            double victimCurrentHealthAfter,
            boolean outgoing
    ) {
        PlayerMessageService messages = PlayerMessageService.getInstance();
        if (result.evaded()) {
            messages.send(
                    recipient,
                    outgoing ? PlayerMsgId.P_5351 : PlayerMsgId.P_5353,
                    formatCompactNumber(result.hitChance()),
                formatCompactNumber(result.accuracy()),
                formatCompactNumber(result.evasion())
            );
            return;
        }

        messages.send(
                recipient,
                outgoing ? PlayerMsgId.P_5350 : PlayerMsgId.P_5352,
                damageSummary(result),
                attackTypeCode(context.attackType()),
                damageElementsCode(result.breakdown().elementResistances().stream()
                        .map(resistance -> new DamageComponent(resistance.element(), 1.0D))
                        .toList()),
                formatCompactNumber(result.breakdown().resolvedAttackPower()),
                formatCompactNumber(result.breakdown().rawDefense()),
                formatCompactNumber(result.breakdown().effectiveDefense()),
                resistanceSummary(result.breakdown()),
                formatCompactNumber(result.hitChance()),
                formatCompactNumber(result.accuracy()),
                formatCompactNumber(result.evasion()),
                criticalSummary(result),
                healthSummary(victimCurrentHealthBefore, victimMaxHealth, victimCurrentHealthAfter)
        );
    }

    /**
     * 成立した通常会心・超星会心を短縮形式で返します。
     *
     * @param result ダメージ結果
     * @return CRIT、S-CRIT、両方の連結、または空文字
     */
    static @NotNull String criticalSummary(@NotNull DamageResult result) {
        if (result.critical() && result.superStarCritical()) {
            return " &eCRIT&d+S-CRIT";
        }
        if (result.superStarCritical()) {
            return " &dS-CRIT";
        }
        return result.critical() ? " &eCRIT" : "";
    }

    /**
     * ダメージの反映先と値を短縮形式で返します。
     *
     * @param result ダメージ結果
     * @return 数値のみの反映先別ダメージ表示
     */
    static @NotNull String damageSummary(@NotNull DamageResult result) {
        if (result.shieldDamage() > 0.0D) {
            return "&b" + formatCompactNumber(result.shieldDamage()) + (result.shieldBroken() ? "!" : "");
        }
        if (result.finalDamage() > 0.0D) {
            return "&c" + formatCompactNumber(result.finalDamage());
        }
        return "&70";
    }

    private static @NotNull String healthSummary(
            double currentHealth,
            double maxHealth,
            double afterHealth
    ) {
        double normalizedCurrent = Math.max(0.0D, currentHealth);
        double normalizedMax = Math.max(0.0D, maxHealth);
        double normalizedAfter = Math.max(0.0D, afterHealth);
        return "(" + formatCompactNumber(normalizedCurrent) + "/" + formatCompactNumber(normalizedMax)
                + "->" + formatCompactNumber(normalizedAfter) + ")";
    }

    /**
     * 攻撃種別の英語短縮コードを返します。
     *
     * @param attackType 攻撃種別
     * @return MEL、RNG、MAG のいずれか
     */
    static @NotNull String attackTypeCode(@NotNull AttackType attackType) {
        return switch (attackType) {
            case MELEE -> "MEL";
            case RANGED -> "RNG";
            case MAGIC -> "MAG";
        };
    }

    /**
     * ダメージ属性の英語短縮コードを返します。
     *
     * @param element ダメージ属性
     * @return NON、FIR、ICE、LTN のいずれか
     */
    static @NotNull String damageElementCode(@NotNull DamageElement element) {
        return switch (element) {
            case FIRE -> "FIR";
            case ICE -> "ICE";
            case LIGHTNING -> "LTN";
            case NONE -> "NON";
        };
    }

    static @NotNull String damageElementsCode(@NotNull List<DamageComponent> components) {
        return components.stream()
                .filter(component -> component.ratio() > 0.0D)
                .map(DamageComponent::element)
                .distinct()
                .map(DamageService::damageElementCode)
                .reduce((left, right) -> left + "+" + right)
                .orElse("NON");
    }

    /**
     * 属性耐性を元値から実効値への短縮形式で返します。
     *
     * @param breakdown 計算時点の中間値
     * @return 属性なしは空文字、単属性は RESx&gt;y、複数属性は RES[F.../I...] 形式
     */
    static @NotNull String resistanceSummary(@NotNull DamageBreakdown breakdown) {
        List<DamageBreakdown.ElementResistance> resistances = breakdown.elementResistances();
        if (resistances.isEmpty()) {
            return "";
        }
        if (resistances.size() == 1) {
            DamageBreakdown.ElementResistance resistance = resistances.getFirst();
            return " RES" + formatCompactNumber(resistance.rawResistance())
                    + ">" + formatCompactNumber(resistance.effectiveResistance());
        }
        String values = resistances.stream()
                .map(resistance -> resistanceElementCode(resistance.element())
                        + formatCompactNumber(resistance.rawResistance())
                        + ">" + formatCompactNumber(resistance.effectiveResistance()))
                .reduce((left, right) -> left + "/" + right)
                .orElse("");
        return " RES[" + values + "]";
    }

    private static @NotNull String resistanceElementCode(@NotNull DamageElement element) {
        return switch (element) {
            case FIRE -> "F";
            case ICE -> "I";
            case LIGHTNING -> "L";
            case NONE -> "N";
        };
    }

    /**
     * 数値を小数第1位まで表示し、整数なら小数部を省略します。
     *
     * @param value 表示する値
     * @return 末尾の .0 を除いた文字列
     */
    static @NotNull String formatCompactNumber(double value) {
        String formatted = String.format(Locale.ROOT, "%.1f", value);
        return formatted.endsWith(".0") ? formatted.substring(0, formatted.length() - 2) : formatted;
    }

    /**
     * HP 回復ログの相手名・回復手段を1行用に正規化し、一定長へ短縮します。
     *
     * @param value 元の表示文字列
     * @param fallback 空値時の代替文字列
     * @return 色コードと改行を除いた短縮表示
     */
    static @NotNull String compactRecoveryLogLabel(@Nullable String value, @NotNull String fallback) {
        String normalized = ColorCodeUtil.stripColor(ColorCodeUtil.translateAlternateColorCodes(value));
        if (normalized == null || normalized.isBlank()) {
            normalized = fallback;
        }
        normalized = normalized.replace('\n', ' ').replace('\r', ' ').trim();
        int codePointCount = normalized.codePointCount(0, normalized.length());
        if (codePointCount <= RECOVERY_LOG_LABEL_MAX_CODE_POINTS) {
            return normalized;
        }
        int endIndex = normalized.offsetByCodePoints(0, RECOVERY_LOG_LABEL_MAX_CODE_POINTS - 1);
        return normalized.substring(0, endIndex) + "…";
    }

    private boolean hasActiveShield(@NotNull AstEntity victim) {
        return maxShield(victim) > 0.0D && currentShield(victim) > 0.0D;
    }

    private boolean isDirectDamage(@NotNull DamageSource source) {
        return source == DamageSource.NORMAL_ATTACK || source == DamageSource.SKILL;
    }

    private double fixedHealthDamage(@Nullable AstEntity attacker) {
        return attacker == null || !attacker.isManaged()
                ? 0.0D
                : Math.max(0.0D, attacker.statValue(StatusType.FIXED_HEALTH_DAMAGE));
    }

    private void startShieldRecharge(@NotNull AstEntity victim, long nowMs) {
        if (victim.isPlayer() && victim.player() != null) {
            statusService.startShieldRecharge(victim.player(), nowMs);
            return;
        }
        if (!victim.isMob() || victim.mob() == null || !victim.mob().template().shield().rechargeable()) {
            return;
        }
        double baseSeconds = Math.max(0.0D, victim.mob().template().shield().rechargeTimeSeconds());
        long durationMs = reducedDurationMs(
                baseSeconds * 1000.0D,
                victim.statValue(StatusType.SHIELD_RECHARGE_REDUCTION)
        );
        victim.mob().startShieldRecharge(nowMs, durationMs);
    }

    private void startShieldRechargeWhileRetained(@NotNull AstEntity victim, long nowMs) {
        if (victim.isPlayer() && victim.player() != null) {
            statusService.startShieldRechargeWhileRetained(victim.player(), nowMs);
        }
    }

    private void applyShieldRechargeDelay(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull DamageResult result,
            @NotNull DamageSource source
    ) {
        if (attacker == null || !attacker.isManaged() || !isDirectDamage(source) || result.evaded()) {
            return;
        }
        boolean eligibleHit = result.shieldBroken() || effectiveHealthDamage(victim, result) > 0.0D;
        if (!eligibleHit || !isShieldRecharging(victim)) {
            return;
        }
        double chance = attacker.statValue(StatusType.SHIELD_RECHARGE_DELAY_CHANCE);
        if (chance <= 0.0D
                || (chance < 100.0D && ThreadLocalRandom.current().nextDouble(100.0D) >= chance)) {
            return;
        }
        double rawSeconds = Math.max(0.0D, attacker.statValue(StatusType.SHIELD_RECHARGE_DELAY_SECONDS));
        if (rawSeconds <= 0.0D) {
            return;
        }
        if (victim.isPlayer() && victim.player() != null) {
            statusService.extendShieldRecharge(victim.player(), rawSeconds);
            return;
        }
        if (victim.isMob() && victim.mob() != null) {
            long additionalMs = reducedDurationMs(
                    rawSeconds * 1000.0D,
                    victim.statValue(StatusType.SHIELD_RECHARGE_REDUCTION)
            );
            victim.mob().extendShieldRecharge(additionalMs);
        }
    }

    private boolean isShieldRecharging(@NotNull AstEntity victim) {
        if (victim.isPlayer() && victim.player() != null) {
            return statusService.getShieldRechargeState(victim.player()) != null;
        }
        return victim.isMob() && victim.mob() != null && victim.mob().shieldRechargeState() != null;
    }

    private double effectiveHealthDamage(@NotNull AstEntity victim, @NotNull DamageResult result) {
        if (result.finalDamage() <= 0.0D) {
            return 0.0D;
        }
        if (victim.isPlayer() || victim.isPet()) {
            return Math.min(Math.max(0.0D, victim.currentHealth()), result.finalDamage());
        }
        if (victim.isMob() && victim.mob() != null) {
            double minimumHealth = minimumMobHealth(victim.mob());
            return Math.min(
                    Math.max(0.0D, victim.mob().currentHealth() - minimumHealth),
                    result.finalDamage()
            );
        }
        return 0.0D;
    }

    /**
     * 非致死とボス大技のHP境界を一か所で解決し、実ダメージ集計・吸収・実HPへ同じ下限を適用します。
     * @param mob 被弾個体 @return 許容する最小HP。対象外の通常Mobは0
     */
    private double minimumMobHealth(@NotNull io.github.maaasu.astralRecord.feature.mob.model.MobInstance mob) {
        return Math.max(mob.nonLethal() ? 1.0D : 0.0D,
            bossMechanicService == null ? 0.0D : bossMechanicService.minimumHealthAfterDamage(mob));
    }

    /**
     * 観測のHP境界を超える成分を適用・表示前に除き、HUD・脅威値・固定成分も実被害へ揃えます。
     * @param victim 被弾者 @param result シールド処理と固定成分加算後の結果
     * @return 対象外では元の結果、境界で止まる場合はHP成分だけを縮小した結果
     */
    private DamageResult capBossBoundaryDamage(@NotNull AstEntity victim, @NotNull DamageResult result) {
        if (!victim.isMob() || victim.mob() == null || bossMechanicService == null || result.finalDamage() <= 0
            || bossMechanicService.minimumHealthAfterDamage(victim.mob()) <= 0) return result;
        double applied = effectiveHealthDamage(victim, result);
        return applied >= result.finalDamage() ? result : result.withScaledHealthDamage(applied / result.finalDamage());
    }

    private void completeShieldRechargeIfReady(@NotNull AstEntity victim, long nowMs) {
        if (victim.isPlayer() && victim.player() != null) {
            statusService.completeShieldRechargeIfReady(victim.player(), nowMs);
            return;
        }
        if (victim.isMob() && victim.mob() != null) {
            victim.mob().completeShieldRechargeIfReady(nowMs);
        }
    }

    private long reducedDurationMs(double rawDurationMs, double reductionPercent) {
        double reduction = Math.clamp(reductionPercent, 0.0D, 100.0D);
        double reduced = Math.max(0.0D, rawDurationMs) * (1.0D - reduction / 100.0D);
        return reduced >= Long.MAX_VALUE ? Long.MAX_VALUE : Math.max(0L, Math.round(reduced));
    }

    private double currentShield(@NotNull AstEntity victim) {
        if (victim.isPlayer() && victim.player() != null) {
            return statusService.getStatus(victim.player()).getCurrentShield();
        }
        if (victim.isMob() && victim.mob() != null) {
            return victim.mob().currentShield();
        }
        return 0.0D;
    }

    private double maxShield(@NotNull AstEntity victim) {
        if (victim.isPlayer() && victim.player() != null) {
            return statusService.getShieldDisplayCapacity(victim.player());
        }
        if (victim.isMob() && victim.mob() != null && victim.mob().template().shield().active()) {
            return victim.mob().shieldDisplayCapacity();
        }
        return 0.0D;
    }

    private void consumeShield(@NotNull AstEntity victim, double amount) {
        if (amount <= 0.0D) {
            return;
        }
        if (victim.isPlayer() && victim.player() != null) {
            statusService.consumeShield(victim.player(), amount);
            return;
        }
        if (victim.isMob() && victim.mob() != null) {
            victim.mob().currentShield(victim.mob().currentShield() - amount, System.currentTimeMillis());
        }
    }

    private boolean shouldDisplayDamage(@Nullable AstEntity attacker, @NotNull AstEntity victim) {
        if (attacker != null && attacker.isPlayer()
                && !playerSettingService.isDamageLogDisplayEnabled(attacker.player().getUser().getUuid())) {
            return false;
        }
        return !victim.isPlayer() || playerSettingService.isDamageLogDisplayEnabled(victim.player().getUser().getUuid());
    }

    /**
     * Mob の被弾演出を再生します。
     * @param mob ダメージを受けた Mob
     * @param critical クリティカル時の演出を使う場合は true
     * @param healthReduced 生存した Mob の HP が実際に減少した場合は true
     */
    private void playMobHurtEffect(@NotNull MobInstance mob, boolean critical, boolean healthReduced) {
        Entity entity = resolveBukkitEntity(mob.bukkitEntityId());
        if (entity instanceof LivingEntity livingEntity) {
            livingEntity.playHurtAnimation(0.0F);
            livingEntity.setNoDamageTicks(0);
            if (healthReduced && bossMechanicService != null) {
                bossMechanicService.showHurt(mob, livingEntity);
            }
            Location location = livingEntity.getLocation();
            World world = location.getWorld();
            if (world != null) {
                particleDisplayService.spawnForNearbyViewers(
                        location.clone().add(0.0D, Math.max(0.6D, livingEntity.getHeight() * 0.5D), 0.0D),
                        SharedParticleDefinitions.DAMAGE_HIT_INDICATOR
                );
                Sound hurtSound = livingEntity.getHurtSound();
                if (hurtSound != null) {
                    world.playSound(location, hurtSound, SoundCategory.PLAYERS, 0.75F, critical ? 1.55F : 1.0F);
                }
                world.playSound(location, Sound.ENTITY_PLAYER_HURT, SoundCategory.PLAYERS, 0.75F, critical ? 1.55F : 1.0F);
            }
        }
    }

    private void playPlayerHurtEffect(@NotNull Player player, boolean critical) {
        player.playHurtAnimation(0.0F);
        player.setNoDamageTicks(0);
        Location location = player.getLocation();
        particleDisplayService.spawnForNearbyViewers(
                location.clone().add(0.0D, Math.max(0.6D, player.getHeight() * 0.5D), 0.0D),
                SharedParticleDefinitions.DAMAGE_HIT_INDICATOR
        );
        player.getWorld().playSound(location, Sound.ENTITY_PLAYER_HURT, SoundCategory.PLAYERS, 0.75F, critical ? 1.55F : 1.0F);
    }

    private void applyDamageKnockback(
            @Nullable AstEntity attacker,
            @NotNull AstEntity victim,
            @NotNull AttackType attackType
    ) {
        if (attacker == null || !attacker.isManaged() || !victim.isManaged()) {
            return;
        }
        knockbackService.apply(attacker, victim, knockbackMultiplier(attackType));
    }

    private double knockbackMultiplier(@NotNull AttackType attackType) {
        return switch (attackType) {
            case MELEE -> MELEE_KNOCKBACK_MULTIPLIER;
            case RANGED -> RANGED_KNOCKBACK_MULTIPLIER;
            case MAGIC -> MAGIC_KNOCKBACK_MULTIPLIER;
        };
    }

    private void playMobDeathEffect(@Nullable UUID entityId, @NotNull Location location) {
        Entity entity = resolveBukkitEntity(entityId);
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        particleDisplayService.spawnForNearbyViewers(
            location.clone().add(0.0D, 0.8D, 0.0D),
            SharedParticleDefinitions.MOB_DEATH_POOF
        );
        particleDisplayService.spawnForNearbyViewers(
            location.clone().add(0.0D, 0.9D, 0.0D),
            SharedParticleDefinitions.MOB_DEATH_CRIT
        );
        world.playSound(location, Sound.ENTITY_ARROW_HIT_PLAYER, SoundCategory.PLAYERS, 0.8F, 1.65F);
    }

    private void playShieldEffect(@NotNull AstEntity victim, boolean broken) {
        Entity entity = victim.isPlayer() && victim.player() != null
                ? victim.player().getBukkit()
                : victim.isMob() && victim.mob() != null
                    ? resolveBukkitEntity(victim.mob().bukkitEntityId())
                    : victim.bukkitEntity();
        Location location = victim.location();
        World world = location.getWorld();
        if (world == null) {
            return;
        }

        double height = entity == null ? 1.8D : Math.max(0.8D, entity.getHeight());
        double width = entity == null ? 0.6D : Math.max(0.6D, entity.getWidth());
        double radius = Math.max(width, height * 0.5D) * 0.65D + 0.25D;
        Location center = location.clone().add(0.0D, height * 0.5D, 0.0D);
        List<Location> particles = new ArrayList<>(18);
        for (int i = 0; i < 18; i++) {
            double yaw = Math.toRadians(i * 20.0D);
            double pitch = Math.toRadians((i % 6 - 2.5D) * 18.0D);
            double cosPitch = Math.cos(pitch);
            particles.add(center.clone().add(
                    Math.cos(yaw) * cosPitch * radius,
                    Math.sin(pitch) * radius,
                    Math.sin(yaw) * cosPitch * radius
            ));
        }
        particleDisplayService.spawnForNearbyViewers(
                center,
                particles,
                broken ? SharedParticleDefinitions.SHIELD_BREAK_DUST : SharedParticleDefinitions.SHIELD_HIT_DUST
        );
        world.playSound(location, broken ? Sound.ITEM_SHIELD_BREAK : Sound.ITEM_SHIELD_BLOCK, 0.85F, broken ? 0.8F : 1.2F);
    }

    private void spawnMobDeathResult(
            @NotNull Location deathLocation,
            @NotNull String mobName,
            @NotNull MobDropResult result
    ) {
        displayTextService.spawnResultText(deathLocation.clone().add(0.0D, 1.8D, 0.0D), formatMobDeathResult(mobName, result));
    }

    /**
     * Mob 討伐結果をアイテム数量と設定上のドロップ確率を含む文字列へ整形します。
     *
     * @param mobName Mob 表示名
     * @param result ドロップ結果
     * @return legacy color code を含むリザルト文字列
     */
    private @NotNull String formatMobDeathResult(@NotNull String mobName, @NotNull MobDropResult result) {
        StringBuilder text = new StringBuilder("&6&l討伐: &f").append(mobName);
        text.append("\n&eEXP &f+").append(result.exp());
        text.append("  &6Money &f+").append(result.money());
        text.append("\n&aDrop &f");
        if (result.items().isEmpty()) {
            text.append("なし");
            return text.toString();
        }
        boolean first = true;
        for (MobDropResultItem item : result.items()) {
            if (!first) {
                text.append("&7, &f");
            }
            text.append(item.itemId()).append(" x").append(item.amount())
                    .append(" &7(").append(MobDropPresentationService.formatDropRate(item.dropRate())).append("%)&f");
            first = false;
        }
        return text.toString();
    }

    private @Nullable Entity resolveBukkitEntity(@Nullable UUID entityId) {
        return entityId == null ? null : Bukkit.getEntity(entityId);
    }

    /** 釣り魚の所有権・接水・終了状態と防衛戦の所属境界を、通常攻撃と状態異常の両入口で再検査します。 */
    private boolean canDamageFishing(@Nullable AstEntity attacker, @NotNull AstEntity victim) {
        if (defenseService != null && !defenseService.canDamage(attacker, victim)) return false;
        var bridge = mobService.fishingCombat();
        return bridge == null || bridge.canDamage(attacker, victim);
    }

    private boolean isInvulnerable(@NotNull AstEntity victim) {
        if (victim.isPlayer() && victim.player() != null) {
            return victim.player().getBukkit().isInvulnerable();
        }
        return victim.isMob() && victim.mob() != null && victim.mob().damageImmune();
    }

    private boolean isPlayerDead(@NotNull UUID playerId) {
        return playerDeathService != null && playerDeathService.isDead(playerId);
    }
}
