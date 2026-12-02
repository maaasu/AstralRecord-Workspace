package io.github.maaasu.astralRecord.feature.boss.service;

import io.github.maaasu.astralRecord.feature.boss.service.SunbirdPackDisplay.Effect;
import io.github.maaasu.astralRecord.feature.boss.service.SunbirdPackDisplay.Shape;
import io.github.maaasu.astralRecord.feature.boss.service.SunbirdPackDisplay.Style;
import io.github.maaasu.astralRecord.feature.combat.model.AstEntity;
import io.github.maaasu.astralRecord.feature.combat.model.AttackType;
import io.github.maaasu.astralRecord.feature.combat.model.DamageComponent;
import io.github.maaasu.astralRecord.feature.combat.model.DamageElement;
import io.github.maaasu.astralRecord.feature.combat.model.DamageSource;
import io.github.maaasu.astralRecord.feature.combat.service.DamageService;
import io.github.maaasu.astralRecord.feature.condition.service.ConditionService;
import io.github.maaasu.astralRecord.feature.dungeon.service.DungeonService;
import io.github.maaasu.astralRecord.feature.mob.model.MobInstance;
import io.github.maaasu.astralRecord.feature.mob.model.MobState;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.party.model.Party;
import io.github.maaasu.astralRecord.feature.party.service.PartyService;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import io.github.maaasu.astralRecord.feature.skill.active.service.TemporarySkillEffectService;
import io.github.maaasu.astralRecord.feature.skill.service.BindCircleRuntimeService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinition;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Witch;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/**
 * ボス固有のフェーズ、予兆攻撃、召喚、地形破壊を同期 tick で管理します。
 */
public final class BossMechanicService {

    private static final long TICK_PERIOD = 5L;
    private static final double TARGET_RANGE = 32.0D;
    private static final double COLOSSUS_RUNE_LANES_MAX_LENGTH = TARGET_RANGE;
    private static final double COLOSSUS_RUNE_LANES_HALF_WIDTH = 1.0D;
    private static final double ALDA_SHOCKWAVE_MAX_LENGTH = 22.0D;
    private static final double ALDA_SHOCKWAVE_HALF_WIDTH = 1.25D;
    private static final long ALDA_SHOCKWAVE_TELEGRAPH_TICKS = 30L;
    private static final double ALDA_SHOCKWAVE_DAMAGE_RATIO = 0.68D;
    private static final double ALDA_SHOCKWAVE_PUSH_STRENGTH = 0.65D;
    private static final int ALDA_SHOCKWAVE_DISPLAY_COUNT = 16;
    private static final double ALDA_COLLAPSE_INNER_RADIUS = 2.8D;
    private static final double ALDA_COLLAPSE_OUTER_RADIUS = 7.0D;
    private static final long ALDA_COLLAPSE_TELEGRAPH_TICKS = 40L;
    private static final long ALDA_COLLAPSE_FOLLOW_UP_TELEGRAPH_TICKS = 10L;
    private static final double ALDA_COLLAPSE_DAMAGE_RATIO = 0.95D;
    private static final double ALDA_COLLAPSE_PUSH_STRENGTH = 0.7D;
    private static final double ALDA_COLLAPSE_MIN_SEPARATION = 16.0D;
    private static final int ALDA_COLLAPSE_DISPLAY_COUNT_PER_ANCHOR = 6;
    private static final double GRANBAL_ROOT_FAN_LENGTH = 16.0D;
    private static final double GRANBAL_ROOT_FAN_ANGLE_DEGREES = 70.0D;
    private static final long GRANBAL_ROOT_FAN_TELEGRAPH_TICKS = 30L;
    private static final double GRANBAL_ROOT_FAN_DAMAGE_RATIO = 0.60D;
    private static final double GRANBAL_ROOT_FAN_PUSH_STRENGTH = 0.45D;
    private static final int GRANBAL_ROOT_FAN_TELEGRAPH_RAYS = 7;
    private static final double GRANBAL_PETAL_RADIUS = 2.4D;
    private static final double GRANBAL_PETAL_OFFSET = 4.5D;
    private static final int GRANBAL_PETAL_COUNT = 6;
    private static final long GRANBAL_PETAL_TELEGRAPH_TICKS = 36L;
    private static final double GRANBAL_PETAL_DAMAGE_RATIO = 0.75D;
    private static final double GRANBAL_PETAL_PUSH_STRENGTH = 0.45D;
    private static final double GRANBAL_IMPACT_PARTICLE_SPACING = 0.85D;
    private static final long ALDA_EXPOSURE_DURATION_TICKS = 60L;
    private static final double ALDA_EXPOSURE_DAMAGE_MULTIPLIER = 1.50D;
    private static final int ALDA_EXPOSURE_DISPLAY_COUNT = 8;
    private static final String ALDA_EXPOSURE_EFFECT_ID = "forgotten-alda-shield-break";
    private static final double LINE_PARTICLE_INTERVAL = 0.25D;
    private static final double SUNBIRD_FLARE_RADIUS = 5.0D;
    private static final double SUNBIRD_SUNSTRIKE_RADIUS = 3.0D;
    private static final double SUNBIRD_BEAM_LENGTH = 24.0D;
    private static final double SUNBIRD_BEAM_HALF_WIDTH = 1.25D;
    private static final double SUNBIRD_NOVA_RADIUS = 12.0D;
    private static final long SUNBIRD_NOVA_TELEGRAPH_TICKS = 60L;
    private static final double SUNBIRD_BIRD_METEOR_SAFE_RADIUS = 3.0D;
    private static final double SUNBIRD_BIRD_METEOR_SAFE_HEIGHT = 2.5D;
    private static final int SUNBIRD_BIRD_METEOR_SAFE_RING_POINT_COUNT = 36;
    private static final int SUNBIRD_BIRD_METEOR_SAFE_LAYER_COUNT = 3;
    private static final int SUNBIRD_BIRD_METEOR_SAFE_VERTICAL_LINE_COUNT = 12;
    private static final double SUNBIRD_BIRD_METEOR_EXPLOSION_GRID_SPACING = 1.06D;
    private static final double SUNBIRD_BIRD_METEOR_DAMAGE_RATIO = 30.0D;
    private static final double SUNBIRD_BIRD_METEOR_ACCURACY_BONUS = 1000.0D;
    private static final long SUNBIRD_BIRD_METEOR_TELEGRAPH_TICKS = 80L;
    private static final long SUNBIRD_BIRD_METEOR_CHARGE_TICKS = 100L;
    private static final double SUNBIRD_BIRD_METEOR_CHARGE_RADIUS = 2.5D;
    private static final int SUNBIRD_BIRD_METEOR_CHARGE_RING_POINT_COUNT = 56;
    private static final int SUNBIRD_BIRD_METEOR_CHARGE_SPIRAL_POINT_COUNT = 48;
    private static final double SUNBIRD_BIRD_METEOR_CHARGE_HEIGHT = 2.2D;
    private static final int SUNBIRD_NOVA_DISPLAY_COUNT = 12;
    private static final int SUNBIRD_NOVA_INNER_RING_POINT_COUNT = 36;
    private static final int SUNBIRD_NOVA_MIDDLE_RING_POINT_COUNT = 48;
    private static final int SUNBIRD_NOVA_OUTER_RING_POINT_COUNT = 64;
    private static final double SUNBIRD_NOVA_ACCURACY_BONUS = 25.0D;
    private static final long SUNBIRD_TELEPORT_INTERVAL_TICKS = 240L;
    private static final double SUNBIRD_TELEPORT_RADIUS = 7.0D;
    private static final int SUNBIRD_TELEPORT_POINT_COUNT = 6;
    private static final double SUNBIRD_ARENA_RADIUS = 18.0D;
    private static final int SUNBIRD_ARENA_BOUNDARY_POINT_COUNT = 64;
    private static final int SUNBIRD_ARENA_BOUNDARY_UPPER_LAYER_COUNT = 8;
    private static final int SUNBIRD_ARENA_BOUNDARY_LOWER_LAYER_COUNT = 2;
    private static final double SUNBIRD_ARENA_BOUNDARY_LAYER_HEIGHT = 0.5D;
    private static final double SUNBIRD_ARENA_BOUNDARY_HORIZONTAL_JITTER = 0.12D;
    private static final double SUNBIRD_ARENA_BOUNDARY_VERTICAL_JITTER = 0.04D;
    private static final long SUNBIRD_ARENA_PULSE_INTERVAL_TICKS = 20L;
    private static final double SUNBIRD_ARENA_DAMAGE_RATIO = 0.18D;
    private static final double SUNBIRD_TACKLE_DESTINATION_RADIUS = 9.0D;
    private static final double SUNBIRD_TACKLE_HALF_WIDTH = 1.5D;
    private static final long SUNBIRD_TACKLE_TELEGRAPH_TICKS = 10L;
    private static final double CHARON_RIVER_LENGTH = 22.0D;
    private static final double CHARON_RIVER_HALF_WIDTH = 2.8D;
    private static final double CHARON_RIVER_SPREAD = Math.toRadians(28.0D);
    private static final double CHARON_TOLL_RADIUS = 4.8D;
    private static final double CHARON_TOLL_FLANK_DISTANCE = 7.0D;
    private static final double CHARON_LANTERN_DANGER_RADIUS = 20.0D;
    private static final double CHARON_LANTERN_SAFE_RADIUS = 4.0D;
    private static final long CHARON_LANTERN_TELEGRAPH_TICKS = 120L;
    private static final long CHARON_RECOVERY_TICKS = 40L;

    private final JavaPlugin plugin;
    private final MobService mobService;
    private final DamageService damageService;
    private final DungeonService dungeonService;
    private final BossChallengeService bossChallengeService;
    private final PartyService partyService;
    private final ConditionService conditionService;
    private final ParticleDisplayService particleDisplayService;
    private final CharonRitualController charonRitualController;
    private final EmpusaSpellController empusaSpellController;
    private final VesperalaEncounterController vesperalaEncounterController;
    private final VentosEncounterController ventosEncounterController;
    private final GreatrootEncounterController greatrootEncounterController;
    private final KnockerEncounterController knockerEncounterController;
    private final SeleneaEncounterController seleneaEncounterController;
    private final SeleneaSupportController seleneaSupportController;
    private final AstraiosEncounterController astraiosEncounterController;
    private final Map<UUID, Set<UUID>> astraiosDirectParticipants = new HashMap<>();
    private final HorologiumEncounterController horologiumEncounterController;
    private final Map<UUID, Set<UUID>> horologiumDirectParticipants = new HashMap<>();
    private final NyxeronEncounterController nyxeronEncounterController;
    private final Map<UUID, Set<UUID>> nyxeronDirectParticipants = new HashMap<>();
    private final Map<UUID, Set<UUID>> seleneaDirectParticipants = new HashMap<>();
    private final Map<UUID, Long> seleneaRangeNoticeUntil = new HashMap<>();
    private @Nullable BindCircleRuntimeService bindCircleRuntimeService;
    private final Map<UUID, BossRuntime> runtimes = new HashMap<>();
    private final List<PendingMechanic> pendingMechanics = new ArrayList<>();
    private final List<PendingMechanic> deferredPendingMechanics = new ArrayList<>();
    private final Map<UUID, BirdMeteorChargeState> birdMeteorChargeStates = new HashMap<>();
    private final Map<UUID, BirdMeteorState> birdMeteorStates = new HashMap<>();
    private final Map<UUID, BossBar> charonLanternBars = new HashMap<>();
    private @Nullable TemporarySkillEffectService temporarySkillEffectService;

    private final SunbirdPackDisplay sunbirdDisplay;
    private final SeleneaPackDisplay seleneaDisplay;
    private final MossZombiePackDisplay mossZombieDisplay;
    private final MorgrasSporeRitual morgrasRitual;
    private final NyxeronPackDisplay nyxeronDisplay;
    private final Map<PendingMechanic, List<Effect>> sunbirdWarnings = new HashMap<>();

    private BukkitTask tickTask;
    private long clockTicks;
    private long motionClockTicks;

    /**
     * ボス固有ギミックを管理するサービスを作成します。
     *
     * @param plugin taskを登録するPlugin
     * @param mobService ボスMobとBukkit Entityを解決するサービス
     * @param damageService ギミックdamageを適用するサービス
     * @param dungeonService Dungeon内の地形変更可否を判定するサービス
     * @param bossChallengeService ボス挑戦の確定参加人数を解決するサービス
     * @param partyService 直接召喚されたボスの対象パーティーを解決するサービス
     * @param conditionService ボスのAI実行可否を判定する状態異常サービス
     * @param particleDisplayService ギミック演出を表示するサービス
     * @param resourcePackService サンバードの対応パックを確認するサービス
     */
    public BossMechanicService(
        @NotNull JavaPlugin plugin,
        @NotNull MobService mobService,
        @NotNull DamageService damageService,
        @NotNull DungeonService dungeonService,
        @NotNull BossChallengeService bossChallengeService,
        @NotNull PartyService partyService,
        @NotNull ConditionService conditionService,
        @NotNull ParticleDisplayService particleDisplayService,
        @NotNull ResourcePackService resourcePackService
    ) {
        this.plugin = plugin;
        this.mobService = mobService;
        this.damageService = damageService;
        this.dungeonService = dungeonService;
        this.bossChallengeService = bossChallengeService;
        this.partyService = partyService;
        this.conditionService = conditionService;
        this.particleDisplayService = particleDisplayService;
        this.sunbirdDisplay = new SunbirdPackDisplay(plugin, resourcePackService);
        this.seleneaDisplay = new SeleneaPackDisplay(plugin, resourcePackService);
        this.mossZombieDisplay = new MossZombiePackDisplay(plugin, resourcePackService, particleDisplayService);
        this.morgrasRitual = new MorgrasSporeRitual(mobService, dungeonService, this::morgrasParticipants,
            this::morgrasWalkingSteps,
            (boss, player) -> damagePlayer(boss, player, AttackType.MAGIC, DamageElement.NONE, 0.45D));
        this.nyxeronDisplay = new NyxeronPackDisplay(plugin, resourcePackService);
        this.charonRitualController = new CharonRitualController(
            mobService,
            particleDisplayService,
            center -> nearbyManagedPlayers(center, TARGET_RANGE),
            this::charonParticipantCount,
            (boss, player, ratio) -> damagePlayer(boss, player, AttackType.MAGIC, DamageElement.NONE, ratio)
        );
        this.empusaSpellController = new EmpusaSpellController(
            mobService,
            particleDisplayService,
            center -> nearbyManagedPlayers(center, TARGET_RANGE),
            (boss, player, element, ratio) -> damagePlayer(boss, player, AttackType.MAGIC, element, ratio)
        );
        this.vesperalaEncounterController = new VesperalaEncounterController(
            mobService, particleDisplayService, this::vesperalaParticipants,
            (boss, player, ratio) -> damagePlayer(boss, player, AttackType.MAGIC, DamageElement.NONE, ratio)
        );
        this.ventosEncounterController = new VentosEncounterController(
            particleDisplayService,
            center -> nearbyManagedPlayers(center, TARGET_RANGE),
            (boss, player, element, ratio) -> damagePlayer(boss, player, AttackType.MELEE, element, ratio)
        );
        this.greatrootEncounterController = new GreatrootEncounterController(
            mobService, particleDisplayService, this::greatrootParticipants,
            (boss, player, ratio) -> damagePlayer(boss, player, AttackType.MELEE, DamageElement.NONE, ratio)
        );
        this.knockerEncounterController = new KnockerEncounterController(
            mobService,
            particleDisplayService,
            this::knockerParticipants,
            (boss, player, ratio) -> damagePlayer(boss, player, AttackType.MELEE, DamageElement.NONE, ratio)
        );
        this.astraiosEncounterController = new AstraiosEncounterController(
            mobService, particleDisplayService, this::astraiosParticipants,
            (boss, player, ratio) -> damagePlayer(boss, player, AttackType.MAGIC, DamageElement.NONE, ratio, 1000.0D)
        );
        this.horologiumEncounterController = new HorologiumEncounterController(
            mobService, particleDisplayService, this::horologiumParticipants,
            (boss, player, ratio) -> damagePlayer(boss, player, AttackType.MAGIC, DamageElement.NONE, ratio, 1000.0D),
            boss -> {
                if (!bossChallengeService.abortForMechanicFailure(boss.instanceId()))
                    mobService.destroy(boss.instanceId());
            },
            boss -> bossChallengeService.isBossMob(boss.instanceId())
        );
        this.nyxeronEncounterController = new NyxeronEncounterController(
            mobService, particleDisplayService, this::nyxeronParticipants,
            (boss, player, ratio) -> damagePlayer(boss, player, AttackType.MAGIC, DamageElement.NONE, ratio, 1000.0D),
            boss -> {
                if (!bossChallengeService.abortForMechanicFailure(boss.instanceId()))
                    mobService.destroy(boss.instanceId());
            },
            nyxeronDisplay
        );
        this.seleneaEncounterController = new SeleneaEncounterController(
            mobService, particleDisplayService, this::seleneaParticipants,
            (boss, player, ratio) -> damagePlayer(boss, player, AttackType.MAGIC, DamageElement.NONE, ratio),
            this::seleneaPartySize, seleneaDisplay
        );
        this.seleneaSupportController = new SeleneaSupportController(
            plugin, mobService, particleDisplayService, this::seleneaParticipants,
            (boss, player) -> damageService.applyLethalMechanicDamage(
                AstEntity.mob(boss), damageService.resolveEntity(player)), seleneaDisplay
        );
    }

    /**
     * セレネア専用フィールドのマスタIDに基づく実ワールド判定を設定します。
     * @param resolver 元ワールドと登録済みインスタンスを判定する同期関数
     */
    public void setSeleneaFieldResolver(@NotNull Predicate<MobInstance> resolver) {
        seleneaSupportController.setFieldResolver(resolver);
        seleneaEncounterController.setFieldResolver(resolver);
    }

    /**
     * 苔むしたゾンビの Mob スキルが要求する攻撃姿勢を、外観表示へ渡します。
     * @param motion Mob スキルと共有する姿勢。null の場合は待機・歩行だけを表示します
     */
    public void setMossZombieMotion(@Nullable io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieMotion motion) {
        mossZombieDisplay.setMotion(motion);
        morgrasRitual.setMotion(motion);
    }

    /**
     * 取消されていないプレイヤー転送の際、通常波が瞬間移動を歩行経路として補間するのを防ぎます。
     * @param playerId 転送参加者。命中・回避の通過済み記録は維持します
     */
    public void handlePlayerTeleport(@NotNull UUID playerId) {
        seleneaEncounterController.forgetParticipantPosition(playerId);
    }

    /**
     * ボス大技の開始待ち・発動中は無敵、生存写本守がある場合はその割合で軽減します。
     * @param victim 被弾対象
     * @return 大技保護中は0、専用魔女では0〜1、それ以外では1
     */
    public double incomingDamageMultiplier(@NotNull AstEntity victim) {
        if (!victim.isMob() || victim.mob() == null) return 1.0D;
        if (morgrasRitual.protectedNow(victim.mob()) || astraiosEncounterController.protectedNow(victim.mob())) return 0.0D;
        if (seleneaEncounterController.ultimateProtected(victim.mob())) return 0.0D;
        if (HorologiumEncounterController.BOSS_ID.equals(victim.mob().template().id()))
            return horologiumEncounterController.incomingDamageMultiplier(victim.mob(), clockTicks);
        if (NyxeronEncounterController.BOSS_ID.equals(victim.mob().template().id()))
            return nyxeronEncounterController.incomingDamageMultiplier(victim.mob(), clockTicks);
        try {
            return seleneaSupportController.incomingDamageMultiplier(victim.mob(), clockTicks);
        } catch (RuntimeException exception) {
            Logger.log(LogId.E_6509, exception, victim.id());
            return 1.0D;
        }
    }

    /**
     * 未完了のボス儀式を一撃で飛ばさないため、共通ダメージ処理へHP下限を渡します。
     * @param boss 被弾個体 @return 次の境界HP、対象外は0
     */
    public double minimumHealthAfterDamage(@NotNull MobInstance boss) {
        if (MossZombiePackDisplay.BOSS_ID.equals(boss.template().id())) return morgrasRitual.healthFloor(boss);
        return Math.max(astraiosEncounterController.healthFloor(boss), nyxeronEncounterController.healthFloor(boss));
    }

    /**
     * シールド破壊時の一時被ダメージ倍率を適用するサービスを設定します。
     *
     * @param temporarySkillEffectService 一時効果サービス。null の場合は露出の倍率を適用しません
     */
    public void setTemporarySkillEffectService(@Nullable TemporarySkillEffectService temporarySkillEffectService) {
        this.temporarySkillEffectService = temporarySkillEffectService;
        knockerEncounterController.setTemporarySkillEffectService(temporarySkillEffectService);
        seleneaEncounterController.setTemporarySkillEffectService(temporarySkillEffectService);
        seleneaSupportController.setTemporarySkillEffectService(temporarySkillEffectService);
        vesperalaEncounterController.setTemporarySkillEffectService(temporarySkillEffectService);
        greatrootEncounterController.setTemporarySkillEffectService(temporarySkillEffectService);
    }

    /**
     * 通常ギミック停止と必殺技時の拘束解除に使う専用状態を設定します。
     *
     * @param bindCircleRuntimeService バインドサークル拘束管理
     */
    public void setBindCircleRuntimeService(@NotNull BindCircleRuntimeService bindCircleRuntimeService) {
        this.bindCircleRuntimeService = bindCircleRuntimeService;
    }

    /** 初回20tick後から、共通ギミックを5tick・セレネアの通常弾と波を1tick周期で進めます。 */
    public void start() {
        if (tickTask != null) {
            return;
        }
        sunbirdDisplay.start();
        seleneaDisplay.start();
        mossZombieDisplay.start();
        nyxeronDisplay.start();
        clockTicks = 0L;
        motionClockTicks = TICK_PERIOD - 1L;
        tickTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::pulse, 20L, 1L);
    }

    /** 同じtick軸を使い、全Mob走査・主呪文は従来の5tick間隔、通常弾と波だけを中間tickでも更新します。 */
    private void pulse() {
        motionClockTicks++;
        sunbirdDisplay.animate(motionClockTicks);
        seleneaDisplay.animate(motionClockTicks);
        mossZombieDisplay.animate(motionClockTicks);
        nyxeronDisplay.animate(motionClockTicks);
        nyxeronEncounterController.pulse(motionClockTicks);
        if (motionClockTicks % TICK_PERIOD == 0L) {
            tick();
        } else {
            seleneaEncounterController.tickPressure(motionClockTicks, boss ->
                conditionService.canRunAi(AstEntity.mob(boss))
                    && (bindCircleRuntimeService == null || !bindCircleRuntimeService.isBound(boss.instanceId())));
        }
    }

    /**
     * ボス Mob 破棄時に、そのボスへ紐付くギミック状態と演出個体を即時解放します。
     *
     * @param bossInstanceId 破棄されたボス Mob のインスタンス ID
     */
    public void handleMobDestroyed(@NotNull UUID bossInstanceId) {
        BossRuntime runtime = runtimes.remove(bossInstanceId);
        if (runtime != null) {
            destroySummons(runtime);
            cleanupAldaExposure(bossInstanceId, runtime);
            clearCharonRecovery(runtime);
        }
        sunbirdDisplay.clear(bossInstanceId);
        seleneaDisplay.clear(bossInstanceId);
        morgrasRitual.clear(bossInstanceId);
        mossZombieDisplay.clear(bossInstanceId);
        finishBirdMeteorCharge(bossInstanceId);
        removePendingForBoss(bossInstanceId);
        charonRitualController.clear(bossInstanceId);
        empusaSpellController.clear(bossInstanceId);
        vesperalaEncounterController.clear(bossInstanceId);
        ventosEncounterController.clear(bossInstanceId);
        greatrootEncounterController.handleDestroyed(bossInstanceId);
        knockerEncounterController.clear(bossInstanceId);
        seleneaEncounterController.clear(bossInstanceId);
        seleneaSupportController.clear(bossInstanceId);
        seleneaDirectParticipants.remove(bossInstanceId);
        astraiosEncounterController.clear(bossInstanceId);
        astraiosDirectParticipants.remove(bossInstanceId);
        horologiumEncounterController.clear(bossInstanceId);
        horologiumDirectParticipants.remove(bossInstanceId);
        nyxeronEncounterController.clear(bossInstanceId);
        nyxeronDirectParticipants.remove(bossInstanceId);
    }

    /**
     * HP が減少して生存したサンバードとセレネアの被弾表示を更新します。
     * @param boss ダメージ適用後の Mob
     * @param entity 対応する Bukkit 実体
     */
    public void showHurt(@NotNull MobInstance boss, @NotNull Entity entity) {
        if (tickTask == null) return;
        if (BossMechanicProfile.MIDGARD_SAVANNA_SUNBIRD.equals(boss.template().id())) {
            sunbirdDisplay.hurt(boss.instanceId(), entity, motionClockTicks);
        } else if (SeleneaEncounterController.BOSS_ID.equals(boss.template().id())) {
            seleneaDisplay.hurt(boss.instanceId(), motionClockTicks);
        } else if (MossZombiePackDisplay.BOSS_ID.equals(boss.template().id())) {
            mossZombieDisplay.hurt(boss.instanceId(), entity, motionClockTicks);
        } else if (NyxeronEncounterController.BOSS_ID.equals(boss.template().id())) {
            nyxeronEncounterController.hurt(boss.instanceId(), motionClockTicks);
        }
    }

    /**
     * HPを削った一撃の被弾表示後、同じ同期処理内で墓守の閾値を照合します。
     * 通常AIと進行中の予告が次に動く前に、儀式が移動・攻撃を引き継ぎます。
     * @param boss 共通ダメージ処理でHPが実際に減少し、生存した個体
     */
    public void handleHealthReduced(@NotNull MobInstance boss) {
        if (tickTask != null && MossZombiePackDisplay.BOSS_ID.equals(boss.template().id())) {
            tickMorgrasRitual(boss, motionClockTicks);
        }
    }

    private void tickMorgrasRitual(MobInstance boss, long tick) {
        try {
            morgrasRitual.tick(boss, tick);
        } catch (RuntimeException exception) {
            morgrasRitual.finish(boss.instanceId());
            Logger.log(LogId.E_6516, exception, boss.instanceId());
        }
    }

    /** 定期処理、未発動の予兆、召喚個体を回収します。 */
    public void stop() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        for (PendingMechanic pending : pendingMechanics) {
            removePendingVisuals(pending);
            releaseScriptedAction(pending);
        }
        pendingMechanics.clear();
        for (PendingMechanic pending : deferredPendingMechanics) {
            removePendingVisuals(pending);
            releaseScriptedAction(pending);
        }
        deferredPendingMechanics.clear();
        for (UUID bossInstanceId : List.copyOf(birdMeteorStates.keySet())) {
            finishBirdMeteor(bossInstanceId);
        }
        for (UUID bossInstanceId : List.copyOf(birdMeteorChargeStates.keySet())) {
            finishBirdMeteorCharge(bossInstanceId);
        }
        for (BossRuntime runtime : runtimes.values()) {
            destroySummons(runtime);
            cleanupAldaExposure(runtime.bossInstanceId, runtime);
            clearCharonRecovery(runtime);
        }
        runtimes.clear();
        charonRitualController.clearAll();
        empusaSpellController.clearAll();
        vesperalaEncounterController.clearAll();
        ventosEncounterController.clearAll();
        greatrootEncounterController.clearAll();
        knockerEncounterController.clearAll();
        seleneaEncounterController.clearAll();
        seleneaSupportController.clearAll();
        seleneaDirectParticipants.clear();
        astraiosEncounterController.clearAll();
        astraiosDirectParticipants.clear();
        horologiumEncounterController.clearAll();
        horologiumDirectParticipants.clear();
        nyxeronEncounterController.clearAll();
        nyxeronDirectParticipants.clear();
        seleneaRangeNoticeUntil.clear();
        sunbirdDisplay.stop();
        seleneaDisplay.stop();
        morgrasRitual.clearAll();
        mossZombieDisplay.stop();
        nyxeronDisplay.stop();
    }

    /**
     * ボス固有ギミックを進行し、AIを停止する状態異常中は通常ギミックを中断します。
     *
     * <p>サンバードのHP30%必殺は例外とし、状態異常中でも開始・進行します。</p>
     */
    private void tick() {
        clockTicks += TICK_PERIOD;
        seleneaRangeNoticeUntil.entrySet().removeIf(entry -> entry.getValue() <= clockTicks);
        processPendingMechanics();

        Set<UUID> activeBosses = new HashSet<>();
        Set<UUID> activeSunbirds = new HashSet<>();
        Set<UUID> activeEmpusas = new HashSet<>();
        Set<UUID> activeVesperalas = new HashSet<>();
        Set<UUID> activeVentoses = new HashSet<>();
        Set<UUID> activeGreatroots = new HashSet<>();
        Set<UUID> activeKnockers = new HashSet<>();
        Set<UUID> activeSeleneas = new HashSet<>();
        Set<UUID> activeAstraioses = new HashSet<>();
        Set<UUID> activeHorologiums = new HashSet<>();
        Set<UUID> activeNyxerons = new HashSet<>();
        Set<UUID> activeMossZombies = new HashSet<>();
        for (MobInstance boss : List.copyOf(mobService.getInstances())) {
            // 通常攻撃はMobスキルが担当し、終盤の儀式だけをボスの時計で進めます。
            if (MossZombiePackDisplay.BOSS_ID.equals(boss.template().id())) {
                Entity entity = mobService.entityController().getEntity(boss);
                if (boss.currentHealth() > 0.0D && entity != null && entity.isValid() && !entity.isDead()) {
                    activeMossZombies.add(boss.instanceId());
                    tickMorgrasRitual(boss, clockTicks);
                    try {
                        mossZombieDisplay.update(boss.instanceId(), entity, clockTicks);
                    } catch (RuntimeException exception) {
                        Logger.log(LogId.E_6515, exception);
                    }
                } else {
                    morgrasRitual.interrupt(boss.instanceId());
                }
                continue;
            }
            BossMechanicProfile profile = BossMechanicProfile.find(boss.template().id());
            boolean empusa = BossMechanicProfile.EMPUSA_WITCH.equals(boss.template().id());
            boolean vesperala = VesperalaEncounterController.BOSS_ID.equals(boss.template().id());
            boolean knocker = KnockerEncounterController.BOSS_ID.equals(boss.template().id());
            boolean selenea = SeleneaEncounterController.BOSS_ID.equals(boss.template().id());
            boolean ventos = VentosEncounterController.BOSS_ID.equals(boss.template().id());
            boolean greatroot = GreatrootEncounterController.BOSS_ID.equals(boss.template().id());
            boolean astraios = AstraiosEncounterController.BOSS_ID.equals(boss.template().id());
            boolean horologium = HorologiumEncounterController.BOSS_ID.equals(boss.template().id());
            boolean nyxeron = NyxeronEncounterController.BOSS_ID.equals(boss.template().id());
            if ((profile == null && !empusa && !knocker && !vesperala && !ventos && !selenea && !greatroot && !astraios
                && !horologium && !nyxeron)
                || boss.currentHealth() <= 0.0D) {
                continue;
            }
            // 実体が一時的に無効でも、生存中の個体は調律の進捗を保持する。
            if (nyxeron) activeNyxerons.add(boss.instanceId());
            Entity entity = mobService.entityController().getEntity(boss);
            if (entity == null || !entity.isValid() || entity.isDead()) {
                if (nyxeron) nyxeronEncounterController.suspend(boss.instanceId(), clockTicks);
                continue;
            }

            if (astraios) {
                activeAstraioses.add(boss.instanceId());
                if (!bossChallengeService.isBossMob(boss.instanceId())
                    && (boss.state() == MobState.LEASHED || boss.state() == MobState.IDLE)) {
                    astraiosEncounterController.clear(boss.instanceId());
                    astraiosDirectParticipants.remove(boss.instanceId());
                } else {
                    boolean canAct = conditionService.canRunAi(AstEntity.mob(boss))
                        && conditionService.canCastSkill(AstEntity.mob(boss))
                        && (bindCircleRuntimeService == null || !bindCircleRuntimeService.isBound(boss.instanceId()));
                    astraiosEncounterController.tick(boss, entity, clockTicks, canAct,
                        bossChallengeService.isBossMob(boss.instanceId()) || dungeonService.isDungeonMob(boss.instanceId()));
                }
                continue;
            }

            if (nyxeron) {
                activeNyxerons.add(boss.instanceId());
                if (!bossChallengeService.isBossMob(boss.instanceId())
                    && (boss.state() == MobState.LEASHED || boss.state() == MobState.IDLE)) {
                    nyxeronEncounterController.clear(boss.instanceId());
                    nyxeronDirectParticipants.remove(boss.instanceId());
                } else {
                    boolean canAct = conditionService.canRunAi(AstEntity.mob(boss))
                        && conditionService.canCastSkill(AstEntity.mob(boss))
                        && (bindCircleRuntimeService == null || !bindCircleRuntimeService.isBound(boss.instanceId()));
                    nyxeronEncounterController.tick(boss, entity, clockTicks, canAct,
                        bossChallengeService.isBossMob(boss.instanceId()) || dungeonService.isDungeonMob(boss.instanceId()));
                }
                continue;
            }

            if (horologium) {
                activeHorologiums.add(boss.instanceId());
                if (!bossChallengeService.isBossMob(boss.instanceId())
                    && (boss.state() == MobState.LEASHED || boss.state() == MobState.IDLE)) {
                    horologiumEncounterController.clear(boss.instanceId());
                    horologiumDirectParticipants.remove(boss.instanceId());
                } else {
                    boolean canAct = conditionService.canRunAi(AstEntity.mob(boss))
                        && conditionService.canCastSkill(AstEntity.mob(boss))
                        && (bindCircleRuntimeService == null || !bindCircleRuntimeService.isBound(boss.instanceId()));
                    horologiumEncounterController.tick(boss, entity, clockTicks, canAct,
                        bossChallengeService.isBossMob(boss.instanceId()) || dungeonService.isDungeonMob(boss.instanceId()));
                }
                continue;
            }

            if (greatroot) {
                activeGreatroots.add(boss.instanceId());
                if (boss.state() == MobState.LEASHED || boss.state() == MobState.IDLE) {
                    greatrootEncounterController.clear(boss.instanceId());
                } else {
                    // CC中でも召喚消失・25秒の無敵期限・退出cleanupを進める。
                    boolean canAct = (boss.state() == MobState.AGGRO || boss.state() == MobState.COMBAT)
                        && conditionService.canRunAi(AstEntity.mob(boss))
                        && conditionService.canCastSkill(AstEntity.mob(boss))
                        && (bindCircleRuntimeService == null || !bindCircleRuntimeService.isBound(boss.instanceId()));
                    greatrootEncounterController.tick(boss, entity, clockTicks, canAct);
                }
                continue;
            }

            if (selenea) {
                activeSeleneas.add(boss.instanceId());
                boolean dedicatedField = seleneaSupportController.isField(boss);
                seleneaEncounterController.observeHealthThreshold(boss);
                try {
                    if (dedicatedField || boss.state() != MobState.LEASHED && boss.state() != MobState.IDLE) {
                        seleneaEncounterController.maintainPresentation(boss, entity);
                    }
                    seleneaSupportController.tick(boss, entity, clockTicks);
                } catch (RuntimeException exception) {
                    Logger.log(LogId.E_6509, exception, boss.instanceId());
                }
                if (mobService.getInstance(boss.instanceId()) != boss || boss.currentHealth() <= 0.0D) {
                    activeSeleneas.remove(boss.instanceId());
                    continue;
                }
                if (!dedicatedField && (boss.state() == MobState.LEASHED || boss.state() == MobState.IDLE)) {
                    seleneaEncounterController.clear(boss.instanceId());
                    seleneaDirectParticipants.remove(boss.instanceId());
                } else if (!conditionService.canRunAi(AstEntity.mob(boss))
                    || (bindCircleRuntimeService != null && bindCircleRuntimeService.isBound(boss.instanceId()))) {
                    seleneaEncounterController.cancelCast(boss.instanceId());
                } else {
                    seleneaEncounterController.tick(boss, entity, clockTicks);
                }
                if (dedicatedField) {
                    // 外周足場への転送を通常AIの敵対解除・帰還として扱わない。
                    boss.scriptedAction(true);
                    mobService.stopPathfinding(boss);
                }
                if (entity instanceof Witch witch && witch.isValid() && !witch.isDead()
                    && mobService.getInstance(boss.instanceId()) == boss && boss.currentHealth() > 0) {
                    try {
                        seleneaDisplay.body(boss.instanceId(), witch, clockTicks,
                            seleneaEncounterController.presentationPose(boss.instanceId()),
                            boss.damageImmune() || seleneaEncounterController.presentationImmune(boss.instanceId()));
                    } catch (RuntimeException exception) {
                        seleneaDisplay.clearBody(boss.instanceId());
                        Logger.log(LogId.E_6514, exception);
                    }
                }
                continue;
            }

            if (vesperala) {
                activeVesperalas.add(boss.instanceId());
                if (boss.state() == MobState.LEASHED || boss.state() == MobState.IDLE) {
                    vesperalaEncounterController.clear(boss.instanceId());
                } else if ((boss.state() != MobState.AGGRO && boss.state() != MobState.COMBAT)
                    || !conditionService.canRunAi(AstEntity.mob(boss))
                    || !conditionService.canCastSkill(AstEntity.mob(boss))
                    || (bindCircleRuntimeService != null && bindCircleRuntimeService.isBound(boss.instanceId()))) {
                    vesperalaEncounterController.cancelCast(boss.instanceId());
                } else {
                    vesperalaEncounterController.tick(boss, entity, clockTicks);
                }
                continue;
            }

            if (knocker) {
                activeKnockers.add(boss.instanceId());
                if (boss.state() == MobState.LEASHED || boss.state() == MobState.IDLE) {
                    knockerEncounterController.clear(boss.instanceId());
                } else if ((boss.state() != MobState.AGGRO && boss.state() != MobState.COMBAT)
                    || knockerParticipants(boss).isEmpty()
                    || !conditionService.canRunAi(AstEntity.mob(boss))
                    || (bindCircleRuntimeService != null && bindCircleRuntimeService.isBound(boss.instanceId()))) {
                    knockerEncounterController.cancelCast(boss.instanceId());
                } else {
                    knockerEncounterController.tick(boss, entity, clockTicks);
                }
                continue;
            }

            if (ventos) {
                activeVentoses.add(boss.instanceId());
                if (boss.state() == MobState.LEASHED || boss.state() == MobState.IDLE) {
                    ventosEncounterController.clear(boss.instanceId());
                } else if (!isCharonEngaged(boss, entity)
                    || !conditionService.canRunAi(AstEntity.mob(boss))
                    || (bindCircleRuntimeService != null && bindCircleRuntimeService.isBound(boss.instanceId()))) {
                    ventosEncounterController.cancelCast(boss.instanceId());
                } else {
                    ventosEncounterController.tick(boss, entity, clockTicks);
                }
                continue;
            }

            if (empusa) {
                activeEmpusas.add(boss.instanceId());
                boolean engaged = isCharonEngaged(boss, entity);
                if (boss.state() == MobState.LEASHED || boss.state() == MobState.IDLE) {
                    empusaSpellController.clear(boss.instanceId());
                } else if (!engaged) {
                    empusaSpellController.cancelCast(boss.instanceId());
                } else if (!conditionService.canRunAi(AstEntity.mob(boss))
                    || (bindCircleRuntimeService != null && bindCircleRuntimeService.isBound(boss.instanceId()))) {
                    empusaSpellController.cancelCast(boss.instanceId());
                } else {
                    empusaSpellController.tick(boss, entity, clockTicks);
                }
                continue;
            }

            activeBosses.add(boss.instanceId());
            if (BossMechanicProfile.MIDGARD_SAVANNA_SUNBIRD.equals(boss.template().id())) {
                activeSunbirds.add(boss.instanceId());
                boolean casting = boss.scriptedAction() || isBirdMeteorCharging(boss.instanceId())
                    || sunbirdWarnings.keySet().stream().anyMatch(pending -> pending.bossInstanceId().equals(boss.instanceId()));
                try {
                    sunbirdDisplay.body(boss.instanceId(), entity, clockTicks, casting);
                } catch (RuntimeException exception) {
                    sunbirdDisplay.clear(boss.instanceId());
                    Logger.log(LogId.E_6513, exception);
                }
            }
            BossRuntime runtime = runtimes.computeIfAbsent(
                boss.instanceId(),
                ignored -> new BossRuntime(
                    boss.instanceId(),
                    1,
                    clockTicks + 40L,
                    clockTicks + SUNBIRD_TELEPORT_INTERVAL_TICKS,
                    clockTicks,
                    boss.currentShield()
                )
            );
            if (BossMechanicProfile.CHARON_FERRYMAN.equals(boss.template().id())) {
                if (!isCharonEngaged(boss, entity)
                    || !conditionService.canRunAi(AstEntity.mob(boss))
                    || (bindCircleRuntimeService != null && bindCircleRuntimeService.isBound(boss.instanceId()))) {
                    clearCharonRecovery(runtime);
                    removePendingForBoss(boss.instanceId());
                    charonRitualController.clear(boss.instanceId());
                    continue;
                }
                if (charonRitualController.tick(boss, entity, clockTicks)) {
                    continue;
                }
                if (runtime.recoveryUntilTick > 0L) {
                    if (clockTicks < runtime.recoveryUntilTick) {
                        continue;
                    }
                    clearCharonRecovery(runtime);
                }
            }
            int observedPhase = profile.phaseForHealth(boss.currentHealth(), boss.maxHealth());
            if (!conditionService.canRunAi(AstEntity.mob(boss))
                || (bindCircleRuntimeService != null && bindCircleRuntimeService.isBound(boss.instanceId()))) {
                cleanupAldaExposure(boss.instanceId(), runtime);
                if (isPendingSunbirdFinalPhase(boss, runtime, observedPhase)) {
                    runtime.phase = observedPhase;
                    handlePhaseTransition(profile, boss, entity, runtime);
                }
                processBirdMeteorCharge(boss);
                continue;
            }

            processAldaShieldBreak(boss, entity, runtime);
            if (observedPhase > runtime.phase) {
                // 一撃で50%・25%を跨いでも、カロンの2つの儀式を順番に開始する。
                runtime.phase = BossMechanicProfile.CHARON_FERRYMAN.equals(boss.template().id())
                    ? runtime.phase + 1 : observedPhase;
                handlePhaseTransition(profile, boss, entity, runtime);
            }
            processBirdMeteorCharge(boss);
            processAldaExposure(boss, entity, runtime);
            processSunbirdArena(boss, entity, runtime);
            processSunbirdTeleport(boss, entity, runtime);
            if (boss.scriptedAction() || clockTicks < runtime.nextActionTick) {
                continue;
            }

            if (BossMechanicProfile.CHARON_FERRYMAN.equals(boss.template().id())
                && charonRitualController.summonDue(boss.instanceId(), clockTicks)
                && pendingMechanics.stream().noneMatch(pending -> pending.bossInstanceId().equals(boss.instanceId()))
                && charonRitualController.startPillars(boss, entity, clockTicks)) {
                runtime.nextActionTick = clockTicks + 80L;
                continue;
            }

            BossMechanicProfile.Mechanic mechanic = profile.mechanic(runtime.phase, runtime.actionIndex);
            if (mechanic == null) {
                continue;
            }
            if (queueMechanic(boss, entity, mechanic)) {
                runtime.actionIndex++;
                runtime.nextActionTick = clockTicks + profile.intervalTicks(runtime.phase);
            } else {
                runtime.nextActionTick = clockTicks + 20L;
            }
        }
        sunbirdDisplay.retain(activeSunbirds, clockTicks);
        mossZombieDisplay.retain(activeMossZombies);
        empusaSpellController.retain(activeEmpusas);
        vesperalaEncounterController.retain(activeVesperalas);
        ventosEncounterController.retain(activeVentoses);
        greatrootEncounterController.retain(activeGreatroots);
        knockerEncounterController.retain(activeKnockers);
        seleneaEncounterController.retain(activeSeleneas);
        seleneaSupportController.retain(activeSeleneas);
        seleneaDisplay.retain(activeSeleneas);
        seleneaDirectParticipants.keySet().retainAll(activeSeleneas);
        astraiosEncounterController.retain(activeAstraioses);
        astraiosDirectParticipants.keySet().retainAll(activeAstraioses);
        horologiumEncounterController.retain(activeHorologiums);
        horologiumDirectParticipants.keySet().retainAll(activeHorologiums);
        nyxeronEncounterController.retain(activeNyxerons);
        nyxeronDirectParticipants.keySet().retainAll(activeNyxerons);

        Iterator<Map.Entry<UUID, BossRuntime>> iterator = runtimes.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, BossRuntime> entry = iterator.next();
            if (activeBosses.contains(entry.getKey())) {
                continue;
            }
            destroySummons(entry.getValue());
            cleanupAldaExposure(entry.getKey(), entry.getValue());
            clearCharonRecovery(entry.getValue());
            charonRitualController.clear(entry.getKey());
            finishBirdMeteorCharge(entry.getKey());
            removePendingForBoss(entry.getKey());
            iterator.remove();
        }
    }

    /**
     * サンバード戦の半径18ブロック境界を表示し、外周へ継続ダメージと帰還タックルを適用します。
     *
     * @param boss 対象ボス
     * @param entity 対象ボスの実体
     * @param runtime ボス固有の実行状態
     */
    private void processSunbirdArena(
        @NotNull MobInstance boss,
        @NotNull Entity entity,
        @NotNull BossRuntime runtime
    ) {
        if (!BossMechanicProfile.MIDGARD_SAVANNA_SUNBIRD.equals(boss.template().id())) {
            return;
        }

        Location center = boss.spawnLocation();
        boolean birdMeteorActive = isBirdMeteorActive(boss.instanceId());
        boolean birdMeteorCharging = isBirdMeteorCharging(boss.instanceId());
        if (clockTicks >= runtime.nextArenaPulseTick) {
            renderSunbirdArenaBoundary(center);
            if (!birdMeteorCharging) {
                damagePlayersOutsideSunbirdArena(boss, center);
            }
            runtime.nextArenaPulseTick = clockTicks + SUNBIRD_ARENA_PULSE_INTERVAL_TICKS;
        }

        if (birdMeteorActive
            || birdMeteorCharging
            || boss.scriptedAction()
            || horizontalDistanceSquared(entity.getLocation(), center) <= SUNBIRD_ARENA_RADIUS * SUNBIRD_ARENA_RADIUS) {
            return;
        }
        List<Player> safePlayers = nearbyManagedPlayers(center, SUNBIRD_ARENA_RADIUS);
        if (safePlayers.isEmpty()) {
            return;
        }

        Player target = nearestPlayer(entity.getLocation(), safePlayers);
        Location destination = sunbirdTackleDestination(center, target.getLocation());
        Vector direction = horizontalDirection(entity.getLocation(), destination, entity.getFacing().getDirection());
        boss.scriptedAction(true);
        addPending(
            boss,
            BossMechanicProfile.Mechanic.SUNBIRD_RETURN_TACKLE,
            entity.getLocation(),
            direction,
            SUNBIRD_TACKLE_TELEGRAPH_TICKS,
            destination
        );
        runtime.nextActionTick = Math.max(runtime.nextActionTick, clockTicks + 30L);
    }

    /**
     * スポーン地点から半径18ブロックより外側にいる管理対象Playerへ火属性ダメージを与えます。
     *
     * @param boss ダメージ発生元
     * @param center 安全圏の中心
     */
    private void damagePlayersOutsideSunbirdArena(
        @NotNull MobInstance boss,
        @NotNull Location center
    ) {
        double safeRadiusSquared = SUNBIRD_ARENA_RADIUS * SUNBIRD_ARENA_RADIUS;
        List<Location> impactLocations = new ArrayList<>();
        for (Player player : managedPlayersInWorld(center)) {
            if (horizontalDistanceSquared(player.getLocation(), center) <= safeRadiusSquared) {
                continue;
            }
            impactLocations.add(player.getLocation().add(0.0D, 0.6D, 0.0D));
            damagePlayer(boss, player, AttackType.MAGIC, DamageElement.FIRE, SUNBIRD_ARENA_DAMAGE_RATIO);
        }
        particleDisplayService.spawnForNearbyViewers(
            BossDamageAreaEffect.limit(impactLocations), SharedParticleDefinitions.BOSS_DAMAGE_AREA_EXPLOSION
        );
    }

    /**
     * 境界外のサンバードが帰還タックルで到達する、境界内の地点を返します。
     *
     * @param spawnLocation 安全圏中心
     * @param targetLocation タックル対象の現在地点
     * @return 水平距離9ブロック以内へ丸めた到達地点
     */
    static @NotNull Location sunbirdTackleDestination(
        @NotNull Location spawnLocation,
        @NotNull Location targetLocation
    ) {
        Vector offset = targetLocation.toVector().subtract(spawnLocation.toVector()).setY(0.0D);
        if (offset.lengthSquared() > SUNBIRD_TACKLE_DESTINATION_RADIUS * SUNBIRD_TACKLE_DESTINATION_RADIUS) {
            offset.normalize().multiply(SUNBIRD_TACKLE_DESTINATION_RADIUS);
        }
        Location destination = spawnLocation.clone().add(offset);
        destination.setY(targetLocation.getY() + 1.0D);
        return destination;
    }

    /**
     * サンバードを一定間隔でスポーン地点周辺へ転移させます。
     *
     * <p>必殺技などの専用行動中と、周囲に管理対象プレイヤーがいない間は実行せず、
     * 条件が整うまで短い間隔で再判定します。</p>
     *
     * @param boss 転移対象のボス
     * @param entity 転移前のBukkit Entity
     * @param runtime ボス固有の実行状態
     */
    private void processSunbirdTeleport(
        @NotNull MobInstance boss,
        @NotNull Entity entity,
        @NotNull BossRuntime runtime
    ) {
        if (!BossMechanicProfile.MIDGARD_SAVANNA_SUNBIRD.equals(boss.template().id())
            || clockTicks < runtime.nextTeleportTick) {
            return;
        }
        if (boss.scriptedAction() || nearbyManagedPlayers(entity.getLocation(), TARGET_RANGE).isEmpty()) {
            runtime.nextTeleportTick = clockTicks + 20L;
            return;
        }

        Location origin = entity.getLocation();
        Location destination = sunbirdTeleportDestination(boss.spawnLocation(), runtime.teleportIndex);
        runtime.teleportIndex++;
        renderSunbirdTeleport(boss.instanceId(), origin);
        mobService.resetPosition(boss, destination);
        renderSunbirdTeleport(boss.instanceId(), destination);
        runtime.nextTeleportTick = clockTicks + SUNBIRD_TELEPORT_INTERVAL_TICKS;
        runtime.nextActionTick = Math.max(runtime.nextActionTick, clockTicks + 20L);
    }

    /**
     * スポーン地点を中心とする6地点から、転移回数に対応する移動先を返します。
     *
     * @param spawnLocation スポーン地点
     * @param teleportIndex 0始まりの転移回数
     * @return スポーン地点から水平7ブロック離れた転移先
     */
    static @NotNull Location sunbirdTeleportDestination(
        @NotNull Location spawnLocation,
        int teleportIndex
    ) {
        double angle = Math.PI * 2.0D * Math.floorMod(teleportIndex, SUNBIRD_TELEPORT_POINT_COUNT)
            / SUNBIRD_TELEPORT_POINT_COUNT;
        return spawnLocation.clone().add(
            Math.cos(angle) * SUNBIRD_TELEPORT_RADIUS,
            0.0D,
            Math.sin(angle) * SUNBIRD_TELEPORT_RADIUS
        );
    }

    /**
     * 転移前後の地点へ太陽色の円と閃光を表示します。
     *
     * @param bossId 転移するボスのインスタンスID
     * @param center 演出中心
     */
    private void renderSunbirdTeleport(UUID bossId, @NotNull Location center) {
        showSunbirdBurst(bossId, Shape.circle(Style.IMPACT, center, 1.8D, 1.6D));
        renderCircle(center, 1.8D, SharedParticleDefinitions.SUNBIRD_SOLAR_FLAME, 20);
        renderRange(
            center,
            List.of(center.clone().add(0.0D, 1.0D, 0.0D)),
            SharedParticleDefinitions.SUNBIRD_SOLAR_FLASH
        );
    }

    /**
     * 予約済みギミックの予兆と実行を進行し、AI停止中の通常ギミックを即時に取り消します。
     *
     * <p>サンバードのHP30%必殺であるバードメテオだけは取り消さず、予兆と実行を継続します。</p>
     */
    private void processPendingMechanics() {
        if (!deferredPendingMechanics.isEmpty()) {
            pendingMechanics.addAll(deferredPendingMechanics);
            deferredPendingMechanics.clear();
        }
        Iterator<PendingMechanic> iterator = pendingMechanics.iterator();
        while (iterator.hasNext()) {
            PendingMechanic pending = iterator.next();
            MobInstance boss = mobService.getInstance(pending.bossInstanceId());
            Entity entity = boss == null ? null : mobService.entityController().getEntity(boss);
            if (boss != null && pending.mechanic() == BossMechanicProfile.Mechanic.SUNBIRD_BIRD_METEOR
                && bindCircleRuntimeService != null) {
                bindCircleRuntimeService.releaseForUltimate(boss.instanceId());
            }
            boolean noManagedTarget = pending.mechanic() != BossMechanicProfile.Mechanic.SUNBIRD_BIRD_METEOR
                && pending.mechanic() != BossMechanicProfile.Mechanic.SUNBIRD_RETURN_TACKLE
                && entity != null
                && nearbyManagedPlayers(entity.getLocation(), TARGET_RANGE).isEmpty();
            boolean mechanicBlocked = boss != null
                && pending.mechanic() != BossMechanicProfile.Mechanic.SUNBIRD_BIRD_METEOR
                && (!conditionService.canRunAi(AstEntity.mob(boss))
                    || (bindCircleRuntimeService != null && bindCircleRuntimeService.isBound(boss.instanceId())));
            boolean charonDisengaged = boss != null && entity != null
                && BossMechanicProfile.CHARON_FERRYMAN.equals(boss.template().id())
                && !isCharonEngaged(boss, entity);
            if (boss == null || entity == null || !entity.isValid() || entity.isDead() || boss.currentHealth() <= 0.0D
                || entity.getWorld() != pending.anchor().getWorld()
                || noManagedTarget
                || mechanicBlocked || charonDisengaged) {
                removePendingVisuals(pending);
                releaseScriptedAction(pending);
                iterator.remove();
                continue;
            }
            if (clockTicks < pending.executeAtTick()) {
                if (pending.mechanic() == BossMechanicProfile.Mechanic.SUNBIRD_BIRD_METEOR) {
                    updateBirdMeteorBossBar(pending);
                }
                renderTelegraph(pending);
                continue;
            }
            executeMechanic(boss, pending);
            removePendingVisuals(pending);
            releaseScriptedAction(pending);
            iterator.remove();
        }
        if (!deferredPendingMechanics.isEmpty()) {
            pendingMechanics.addAll(deferredPendingMechanics);
            deferredPendingMechanics.clear();
        }
    }

    /**
     * 凍結中でも開始を許可するサンバードのHP30%必殺が未開始かを判定します。
     *
     * @param boss 判定対象のボス
     * @param runtime ボスのギミック実行時状態
     * @param observedPhase 現在HPから算出したフェーズ
     * @return サンバードが最終フェーズへ到達し、必殺をまだ開始していない場合はtrue
     */
    private boolean isPendingSunbirdFinalPhase(
        @NotNull MobInstance boss,
        @NotNull BossRuntime runtime,
        int observedPhase
    ) {
        return BossMechanicProfile.MIDGARD_SAVANNA_SUNBIRD.equals(boss.template().id())
            && observedPhase >= 2
            && observedPhase > runtime.phase
            && !runtime.finalPhaseTriggered;
    }

    /** アルダ巨神兵のシールドが0へ到達した瞬間を検出します。 */
    private void processAldaShieldBreak(
        @NotNull MobInstance boss,
        @NotNull Entity entity,
        @NotNull BossRuntime runtime
    ) {
        if (!BossMechanicProfile.FORGOTTEN_ALDA_COLOSSUS.equals(boss.template().id())) {
            return;
        }
        double currentShield = Math.max(0.0D, boss.currentShield());
        boolean broken = runtime.observedShield > 0.0D && currentShield <= 0.0D;
        runtime.observedShield = currentShield;
        if (broken && runtime.exposureUntilTick <= clockTicks) {
            startAldaExposure(boss, entity, runtime);
        }
    }

    /** シールド破壊後の露出・硬直と、その表示を進行させます。 */
    private void processAldaExposure(
        @NotNull MobInstance boss,
        @NotNull Entity entity,
        @NotNull BossRuntime runtime
    ) {
        if (!BossMechanicProfile.FORGOTTEN_ALDA_COLOSSUS.equals(boss.template().id())
            || runtime.exposureUntilTick <= 0L) {
            return;
        }
        if (clockTicks >= runtime.exposureUntilTick) {
            finishAldaExposure(boss.instanceId(), runtime);
            return;
        }
        boss.scriptedAction(true);
        animateAldaExposureDisplays(entity.getLocation(), runtime.exposureDisplayEntityIds);
        renderAldaExposure(entity.getLocation(), clockTicks);
    }

    /** シールド破壊演出を開始し、短時間だけ被ダメージを増幅します。 */
    private void startAldaExposure(
        @NotNull MobInstance boss,
        @NotNull Entity entity,
        @NotNull BossRuntime runtime
    ) {
        removePendingForBoss(boss.instanceId());
        runtime.exposureUntilTick = clockTicks + ALDA_EXPOSURE_DURATION_TICKS;
        runtime.exposureWasGlowing = entity.isGlowing();
        runtime.exposureDisplayEntityIds = spawnAldaExposureDisplays(entity.getLocation());
        boss.scriptedAction(true);
        entity.setGlowing(true);
        if (temporarySkillEffectService != null) {
            temporarySkillEffectService.apply(
                boss.instanceId(),
                ALDA_EXPOSURE_EFFECT_ID,
                ALDA_EXPOSURE_DURATION_TICKS,
                ALDA_EXPOSURE_DAMAGE_MULTIPLIER,
                1.0D,
                1.0D
            );
        }
        renderCircle(entity.getLocation(), 3.2D, SharedParticleDefinitions.MOB_ALDA_SHIELD_BREAK, 36);
        renderRange(
            entity.getLocation(),
            List.of(entity.getLocation().add(0.0D, 1.8D, 0.0D)),
            SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION
        );
        World world = entity.getWorld();
        world.playSound(entity.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1.2F, 0.7F);
        world.playSound(entity.getLocation(), Sound.ENTITY_IRON_GOLEM_DAMAGE, 1.0F, 0.55F);
        runtime.nextActionTick = Math.max(runtime.nextActionTick, runtime.exposureUntilTick + 20L);
    }

    /** 露出表示、倍率、硬直を解除します。 */
    private void finishAldaExposure(@NotNull UUID bossInstanceId, @NotNull BossRuntime runtime) {
        removeDisplayEntities(runtime.exposureDisplayEntityIds);
        runtime.exposureDisplayEntityIds = List.of();
        runtime.exposureUntilTick = 0L;
        if (temporarySkillEffectService != null) {
            temporarySkillEffectService.clear(bossInstanceId, ALDA_EXPOSURE_EFFECT_ID);
        }
        MobInstance boss = mobService.getInstance(bossInstanceId);
        if (boss != null) {
            boss.scriptedAction(false);
            Entity entity = mobService.entityController().getEntity(boss);
            if (entity != null && entity.isValid()) {
                entity.setGlowing(runtime.exposureWasGlowing);
            }
        }
    }

    /** Mob破棄後にも参照を残さず、露出表示を回収します。 */
    private void cleanupAldaExposure(@NotNull UUID bossInstanceId, @NotNull BossRuntime runtime) {
        boolean exposureActive = runtime.exposureUntilTick > 0L
            || !runtime.exposureDisplayEntityIds.isEmpty();
        removeDisplayEntities(runtime.exposureDisplayEntityIds);
        runtime.exposureDisplayEntityIds = List.of();
        runtime.exposureUntilTick = 0L;
        if (!exposureActive) {
            return;
        }
        if (temporarySkillEffectService != null) {
            temporarySkillEffectService.clear(bossInstanceId, ALDA_EXPOSURE_EFFECT_ID);
        }
        MobInstance boss = mobService.getInstance(bossInstanceId);
        if (boss != null) {
            boss.scriptedAction(false);
            Entity entity = mobService.entityController().getEntity(boss);
            if (entity != null && entity.isValid()) {
                entity.setGlowing(runtime.exposureWasGlowing);
            }
        }
    }

    /** 露出中の鉄片を巨像の周囲で回転させます。 */
    private void animateAldaExposureDisplays(
        @NotNull Location center,
        @NotNull List<UUID> displayEntityIds
    ) {
        for (int index = 0; index < displayEntityIds.size(); index++) {
            Entity entity = Bukkit.getEntity(displayEntityIds.get(index));
            if (!(entity instanceof BlockDisplay display) || !display.isValid()) {
                continue;
            }
            double angle = clockTicks * 0.12D + Math.PI * 2.0D * index / displayEntityIds.size();
            double radius = 2.1D + 0.25D * Math.sin(clockTicks * 0.16D + index);
            double height = 0.55D + (index % 4) * 0.55D;
            display.teleport(center.clone().add(
                Math.cos(angle) * radius,
                height,
                Math.sin(angle) * radius
            ));
            float scale = 0.34F + (index % 3) * 0.06F;
            display.setTransformation(new Transformation(
                new Vector3f(-scale / 2.0F, -scale / 2.0F, -scale / 2.0F),
                new Quaternionf().rotateXYZ(index * 0.7F, (float) angle, clockTicks * 0.08F),
                new Vector3f(scale, scale, scale),
                new Quaternionf()
            ));
        }
    }

    /** 露出中の螺旋状パーティクルを表示します。 */
    private void renderAldaExposure(@NotNull Location center, long tick) {
        List<Location> locations = new ArrayList<>(24);
        for (int index = 0; index < 24; index++) {
            double fraction = (double) index / 23.0D;
            double angle = tick * 0.18D + fraction * Math.PI * 4.0D;
            locations.add(center.clone().add(
                Math.cos(angle) * (1.0D + fraction * 1.5D),
                0.25D + fraction * 2.6D,
                Math.sin(angle) * (1.0D + fraction * 1.5D)
            ));
        }
        renderRange(center, locations, SharedParticleDefinitions.MOB_ALDA_LEAP_CORE);
        renderRange(center, circleLocations(center.clone().add(0.0D, 0.18D, 0.0D), 2.8D, 32),
            SharedParticleDefinitions.MOB_ALDA_SHIELD_BREAK);
    }

    /** フェーズ移行時に、巨像のコアが起動する円環を表示します。 */
    private void renderAldaPhaseBurst(@NotNull Location center, int phase) {
        renderCircle(center, 3.0D + phase, SharedParticleDefinitions.MOB_ALDA_SHOCKWAVE, 32 + phase * 8);
        renderRange(
            center,
            List.of(center.clone().add(0.0D, 1.8D + phase * 0.2D, 0.0D)),
            SharedParticleDefinitions.MOB_ALDA_LEAP_CORE
        );
    }

    /** 指定された一時表示 Entity を安全に削除します。 */
    private void removeDisplayEntities(@NotNull List<UUID> displayEntityIds) {
        for (UUID entityId : displayEntityIds) {
            Entity entity = Bukkit.getEntity(entityId);
            if (entity != null) {
                entity.remove();
            }
        }
    }

    /** 巨像の露出演出に使う鉄片 BlockDisplay を生成します。 */
    private @NotNull List<UUID> spawnAldaExposureDisplays(@NotNull Location center) {
        World world = center.getWorld();
        if (world == null) {
            return List.of();
        }
        List<UUID> displayEntityIds = new ArrayList<>(ALDA_EXPOSURE_DISPLAY_COUNT);
        for (int index = 0; index < ALDA_EXPOSURE_DISPLAY_COUNT; index++) {
            BlockDisplay display = world.spawn(center, BlockDisplay.class, entity -> {
                entity.setPersistent(false);
                entity.setInvulnerable(true);
                entity.setGravity(false);
                entity.setBlock(Material.IRON_BLOCK.createBlockData());
                entity.setBrightness(new Display.Brightness(15, 15));
                entity.setViewRange(48.0F);
                entity.setDisplayWidth(1.0F);
                entity.setDisplayHeight(1.0F);
                entity.setTeleportDuration(1);
                entity.setInterpolationDuration(2);
            });
            displayEntityIds.add(display.getUniqueId());
        }
        return List.copyOf(displayEntityIds);
    }

    /**
     * ボスのHPフェーズ遷移に伴う固有ギミックとシールド再展開を処理します。
     *
     * <p>サンバードの30%境界ではバードメテオの事前チャージを開始して終了し、シールドを増加・再展開しません。
     * カロンはHP50%・25%それぞれの境界儀式を開始します。
     * それ以外の対象では、有効なシールドを現在の表示容量まで再展開した後、フェーズ固有の演出を処理します。</p>
     *
     * <p>呼び出し元はメインスレッド上で、{@code runtime.phase} を更新済みの状態で実行する必要があります。
     * 処理により、シールド値、ボスの専用行動状態、未発動ギミック、演出用Entity、次回行動時刻を変更します。</p>
     *
     * @param profile 対象ボスのフェーズ・ギミック定義
     * @param boss 対象ボスの実行時インスタンス
     * @param entity 対象ボスに紐付くBukkit Entity
     * @param runtime 対象ボスのギミック実行時状態
     */
    private void handlePhaseTransition(
        @NotNull BossMechanicProfile profile,
        @NotNull MobInstance boss,
        @NotNull Entity entity,
        @NotNull BossRuntime runtime
    ) {
        if (BossMechanicProfile.MIDGARD_SAVANNA_SUNBIRD.equals(boss.template().id())
            && runtime.phase >= 2
            && !runtime.finalPhaseTriggered) {
            runtime.finalPhaseTriggered = true;
            removePendingForBoss(boss.instanceId());
            boss.scriptedAction(true);
            Location anchor = boss.spawnLocation();
            startBirdMeteorCharge(boss, anchor);
            runtime.nextActionTick = clockTicks + SUNBIRD_BIRD_METEOR_CHARGE_TICKS
                + SUNBIRD_BIRD_METEOR_TELEGRAPH_TICKS + 20L;
            return;
        }

        if (BossMechanicProfile.CHARON_FERRYMAN.equals(boss.template().id())) {
            removePendingForBoss(boss.instanceId());
            clearCharonRecovery(runtime);
            charonRitualController.startPhase(boss, entity, runtime.phase, clockTicks);
            runtime.nextActionTick = clockTicks + 20L;
            return;
        }

        if (boss.template().shield().active()) {
            boss.currentShield(boss.shieldDisplayCapacity(), System.currentTimeMillis());
            runtime.observedShield = boss.currentShield();
        }

        Location center = entity.getLocation().add(0.0D, 0.5D, 0.0D);
        renderCircle(center, 3.0D + runtime.phase, SharedParticleDefinitions.BOSS_MECHANIC_SOUL_FIRE, 28);
        if (BossMechanicProfile.FORGOTTEN_ALDA_COLOSSUS.equals(boss.template().id())) {
            renderAldaPhaseBurst(center, runtime.phase);
        }
        entity.getWorld().playSound(center, "entity.warden.sonic_boom", 1.2F, runtime.phase == 3 ? 0.65F : 0.85F);
        runtime.nextActionTick = Math.min(runtime.nextActionTick, clockTicks + 25L);

        if (runtime.phase < 2 || runtime.summonsTriggered) {
            return;
        }
        runtime.summonsTriggered = true;
    }

    /**
     * バードメテオの詠唱状態を開始し、ボスを一時的に無敵にします。
     *
     * @param boss 対象ボス
     * @param arenaCenter 境界の中心
     */
    private void startBirdMeteor(
        @NotNull MobInstance boss,
        @NotNull Location arenaCenter
    ) {
        finishBirdMeteor(boss.instanceId());
        mobService.setDamageImmune(boss, true);

        BossBar bossBar = Bukkit.createBossBar("§cバードメテオ", BarColor.RED, BarStyle.SOLID);
        bossBar.setProgress(1.0D);
        bossBar.setVisible(true);
        birdMeteorStates.put(
            boss.instanceId(),
            new BirdMeteorState(randomBirdMeteorSafeZoneCenter(arenaCenter), bossBar)
        );
    }

    /**
     * バードメテオ開始前の5秒間、サンバードを上空へ固定して吸収演出を開始します。
     *
     * @param boss 対象ボス
     * @param arenaCenter バードメテオの攻撃範囲中心
     */
    private void startBirdMeteorCharge(
        @NotNull MobInstance boss,
        @NotNull Location arenaCenter
    ) {
        if (bindCircleRuntimeService != null) {
            bindCircleRuntimeService.releaseForUltimate(boss.instanceId());
        }
        finishBirdMeteorCharge(boss.instanceId());
        finishBirdMeteor(boss.instanceId());
        Location chargeLocation = arenaCenter.clone().add(0.0D, 5.0D, 0.0D);
        mobService.setDamageImmune(boss, true);
        mobService.resetPosition(boss, chargeLocation);
        birdMeteorChargeStates.put(
            boss.instanceId(),
            new BirdMeteorChargeState(arenaCenter, chargeLocation, clockTicks + SUNBIRD_BIRD_METEOR_CHARGE_TICKS)
        );
        renderSunbirdBirdMeteorCharge(chargeLocation);
        showSunbirdBurst(boss.instanceId(), Shape.circle(Style.IMPACT, chargeLocation.clone().subtract(0, 1.8D, 0),
            SUNBIRD_BIRD_METEOR_CHARGE_RADIUS, SUNBIRD_BIRD_METEOR_CHARGE_HEIGHT));
    }

    /**
     * バードメテオ開始前のチャージ時間を進行させ、終了時に本来の予兆を開始します。
     *
     * @param boss チャージ中のボス
     */
    private void processBirdMeteorCharge(@NotNull MobInstance boss) {
        BirdMeteorChargeState state = birdMeteorChargeStates.get(boss.instanceId());
        if (state == null) {
            return;
        }
        if (bindCircleRuntimeService != null) {
            bindCircleRuntimeService.releaseForUltimate(boss.instanceId());
        }
        if (clockTicks >= state.finishTick()) {
            birdMeteorChargeStates.remove(boss.instanceId());
            mobService.resetPosition(boss, state.arenaCenter());
            Entity entity = mobService.entityController().getEntity(boss);
            Vector direction = entity == null
                ? new Vector(0.0D, 0.0D, 1.0D)
                : entity.getFacing().getDirection();
            startBirdMeteor(boss, state.arenaCenter());
            addPending(
                boss,
                BossMechanicProfile.Mechanic.SUNBIRD_BIRD_METEOR,
                state.arenaCenter(),
                direction,
                SUNBIRD_BIRD_METEOR_TELEGRAPH_TICKS
            );
            return;
        }

        mobService.resetPosition(boss, state.chargeLocation());
        renderSunbirdBirdMeteorCharge(state.chargeLocation());
        if ((state.finishTick() - clockTicks) % 20L == 0L) {
            showSunbirdBurst(boss.instanceId(), Shape.circle(Style.IMPACT, state.chargeLocation().clone().subtract(0, 1.8D, 0),
                SUNBIRD_BIRD_METEOR_CHARGE_RADIUS, SUNBIRD_BIRD_METEOR_CHARGE_HEIGHT));
        }
    }

    /**
     * サンバードがバードメテオ開始前のチャージ中か判定します。
     *
     * @param bossInstanceId 判定対象のボスインスタンスID
     * @return チャージ中ならtrue
     */
    private boolean isBirdMeteorCharging(@NotNull UUID bossInstanceId) {
        return birdMeteorChargeStates.containsKey(bossInstanceId);
    }

    /**
     * バードメテオ開始前のチャージ演出を、周囲の閲覧者へ表示します。
     *
     * <p>下方の太陽粒子を回転させ、二本の炎の螺旋をボス位置へ収束させることで、
     * エネルギーを吸収しているように見せます。</p>
     *
     * @param center チャージ中のサンバード位置
     */
    private void renderSunbirdBirdMeteorCharge(@NotNull Location center) {
        List<Location> ringLocations = new ArrayList<>(SUNBIRD_BIRD_METEOR_CHARGE_RING_POINT_COUNT);
        List<Location> spiralLocations = new ArrayList<>(SUNBIRD_BIRD_METEOR_CHARGE_SPIRAL_POINT_COUNT * 2);
        double phase = clockTicks * 0.18D;
        for (int index = 0; index < SUNBIRD_BIRD_METEOR_CHARGE_RING_POINT_COUNT; index++) {
            double angle = phase + Math.PI * 2.0D * index / SUNBIRD_BIRD_METEOR_CHARGE_RING_POINT_COUNT;
            ringLocations.add(center.clone().add(
                Math.cos(angle) * SUNBIRD_BIRD_METEOR_CHARGE_RADIUS,
                -1.8D,
                Math.sin(angle) * SUNBIRD_BIRD_METEOR_CHARGE_RADIUS
            ));
        }
        for (int strand = 0; strand < 2; strand++) {
            for (int index = 0; index < SUNBIRD_BIRD_METEOR_CHARGE_SPIRAL_POINT_COUNT; index++) {
                double progress = (index + 0.5D) / SUNBIRD_BIRD_METEOR_CHARGE_SPIRAL_POINT_COUNT;
                double angle = phase * (strand == 0 ? 1.0D : -1.0D)
                    + strand * Math.PI + progress * Math.PI * 3.0D;
                double radius = SUNBIRD_BIRD_METEOR_CHARGE_RADIUS * (1.0D - progress * 0.88D);
                double height = -1.8D + progress * SUNBIRD_BIRD_METEOR_CHARGE_HEIGHT;
                spiralLocations.add(center.clone().add(
                    Math.cos(angle) * radius,
                    height,
                    Math.sin(angle) * radius
                ));
            }
        }
        renderRange(center, ringLocations, SharedParticleDefinitions.SUNBIRD_SOLAR_DUST);
        renderRange(center, spiralLocations, SharedParticleDefinitions.SUNBIRD_SOLAR_FLAME);
    }

    /**
     * バードメテオ詠唱中の BossBar を更新し、周囲の管理対象Playerへ同期します。
     *
     * @param pending バードメテオ予兆
     */
    private void updateBirdMeteorBossBar(@NotNull PendingMechanic pending) {
        BirdMeteorState state = birdMeteorStates.get(pending.bossInstanceId());
        if (state == null) {
            return;
        }
        long remainingTicks = Math.max(0L, pending.executeAtTick() - clockTicks);
        double progress = Math.clamp(
            (double) remainingTicks / SUNBIRD_BIRD_METEOR_TELEGRAPH_TICKS,
            0.0D,
            1.0D
        );
        BossBar bossBar = state.bossBar();
        bossBar.setTitle("§cバードメテオ");
        bossBar.setProgress(progress);

        Set<UUID> visiblePlayerIds = nearbyManagedPlayers(pending.anchor(), TARGET_RANGE).stream()
            .map(Player::getUniqueId)
            .collect(java.util.stream.Collectors.toSet());
        for (Player player : List.copyOf(bossBar.getPlayers())) {
            if (!visiblePlayerIds.contains(player.getUniqueId())) {
                bossBar.removePlayer(player);
            }
        }
        for (UUID playerId : visiblePlayerIds) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && !bossBar.getPlayers().contains(player)) {
                bossBar.addPlayer(player);
            }
        }
    }

    /**
     * バードメテオの表示と一時無敵を解除します。
     *
     * @param bossInstanceId 対象ボスのインスタンスID
     */
    private void finishBirdMeteor(@NotNull UUID bossInstanceId) {
        BirdMeteorState state = birdMeteorStates.remove(bossInstanceId);
        if (state != null) {
            BossBar bossBar = state.bossBar();
            bossBar.removeAll();
            bossBar.setProgress(0.0D);
            bossBar.setVisible(false);
        }

        MobInstance boss = mobService.getInstance(bossInstanceId);
        if (boss == null) {
            return;
        }
        restoreTemplateDamageImmunity(boss);
    }

    /**
     * チャージまたはバードメテオ終了後に、Mob定義の無敵設定へ戻します。
     *
     * @param boss 対象ボス
     */
    private void restoreTemplateDamageImmunity(@NotNull MobInstance boss) {
        boolean templateDamageImmune = boss.template().damageImmune();
        mobService.setDamageImmune(boss, templateDamageImmune);
    }

    /**
     * バードメテオ開始前のチャージ状態を解除します。
     *
     * @param bossInstanceId 対象ボスのインスタンスID
     */
    private void finishBirdMeteorCharge(@NotNull UUID bossInstanceId) {
        if (birdMeteorChargeStates.remove(bossInstanceId) == null) {
            return;
        }
        MobInstance boss = mobService.getInstance(bossInstanceId);
        if (boss != null) {
            restoreTemplateDamageImmunity(boss);
        }
    }

    private boolean isBirdMeteorActive(@NotNull UUID bossInstanceId) {
        return birdMeteorStates.containsKey(bossInstanceId);
    }

    /**
     * 境界内に安全円柱全体が収まるよう、中心から半径15ブロック以内の地点を一様に選びます。
     *
     * @param arenaCenter 境界の中心
     * @return 安全円柱の中心
     */
    private static @NotNull Location randomBirdMeteorSafeZoneCenter(@NotNull Location arenaCenter) {
        double maximumOffset = SUNBIRD_ARENA_RADIUS - SUNBIRD_BIRD_METEOR_SAFE_RADIUS;
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double angle = random.nextDouble(0.0D, Math.PI * 2.0D);
        double distance = Math.sqrt(random.nextDouble()) * maximumOffset;
        return arenaCenter.clone().add(
            Math.cos(angle) * distance,
            0.0D,
            Math.sin(angle) * distance
        );
    }

    private void spawnAdds(
        @NotNull Location center,
        @NotNull String templateId,
        int count,
        @NotNull BossRuntime runtime
    ) {
        for (int index = 0; index < count; index++) {
            double angle = (Math.PI * 2.0D * index) / count;
            Location spawn = center.clone().add(Math.cos(angle) * 3.5D, 0.0D, Math.sin(angle) * 3.5D);
            MobInstance summoned = mobService.spawn(templateId, spawn);
            if (summoned == null) {
                continue;
            }
            summoned.keepWhenUnobserved(true);
            runtime.summonedMobIds.add(summoned.instanceId());
        }
    }

    private void destroySummons(@NotNull BossRuntime runtime) {
        for (UUID summonId : runtime.summonedMobIds) {
            mobService.destroy(summonId);
        }
        runtime.summonedMobIds.clear();
    }

    /**
     * フェーズローテーションの次の攻撃を予兆キューへ追加します。
     *
     * <p>天陽崩落は通常ローテーションでも専用行動として扱い、発動時の位置から移動せずに詠唱します。</p>
     *
     * @param boss 発動するボス
     * @param entity 発動時点の実体
     * @param mechanic 発動するギミック
     * @return 対象を解決して予約できた場合は {@code true}
     */
    private boolean queueMechanic(
        @NotNull MobInstance boss,
        @NotNull Entity entity,
        @NotNull BossMechanicProfile.Mechanic mechanic
    ) {
        Location bossLocation = entity.getLocation();
        List<Player> targets = nearbyManagedPlayers(bossLocation, TARGET_RANGE);
        if (targets.isEmpty()) {
            return false;
        }
        Player primaryTarget = nearestPlayer(bossLocation, targets);
        Location targetLocation = primaryTarget.getLocation();
        Vector direction = horizontalDirection(bossLocation, targetLocation, entity.getFacing().getDirection());
        long telegraphTicks = telegraphTicks(mechanic);
        if (mechanic == BossMechanicProfile.Mechanic.CHARON_LANTERN) {
            boss.scriptedAction(true);
            addPending(boss, mechanic, targetLocation, direction, telegraphTicks);
            return true;
        }
        if (mechanic == BossMechanicProfile.Mechanic.CHARON_TOLL) {
            List<Location> anchors = charonTollAnchors(targetLocation, direction, targets, primaryTarget);
            addPending(boss, mechanic, anchors.getFirst(), direction, telegraphTicks, null,
                anchors.subList(1, anchors.size()));
            return true;
        }
        if (mechanic == BossMechanicProfile.Mechanic.SUNBIRD_SOLAR_NOVA) {
            boss.scriptedAction(true);
            addPending(boss, mechanic, bossLocation, direction, telegraphTicks);
            return true;
        }
        if (mechanic == BossMechanicProfile.Mechanic.ALDA_PRIMORDIAL_COLLAPSE) {
            List<Location> anchors = resolveAldaCollapseAnchors(bossLocation, targetLocation, direction, targets, primaryTarget);
            addPending(
                boss,
                mechanic,
                anchors.getFirst(),
                direction,
                telegraphTicks,
                null,
                anchors.subList(1, anchors.size())
            );
            return true;
        }
        if (mechanic == BossMechanicProfile.Mechanic.GRANBAL_PETAL_BURST) {
            List<Location> anchors = resolveGranbalPetalAnchors(targetLocation);
            addPending(
                boss,
                mechanic,
                anchors.getFirst(),
                direction,
                telegraphTicks,
                null,
                anchors.subList(1, anchors.size())
            );
            return true;
        }
        Location anchor = mechanic == BossMechanicProfile.Mechanic.SUNBIRD_SUNSTRIKE
            ? targetLocation
            : bossLocation;

        addPending(boss, mechanic, anchor, direction, telegraphTicks);
        return true;
    }

    /**
     * 渡し賃の中心を対象最大4人の足元と、最寄り対象の左右へ固定します。
     *
     * @param primary 最寄り対象の現在位置
     * @param direction ボスから最寄り対象への水平方向
     * @param targets 詠唱開始時の有効な対象
     * @param primaryPlayer 最寄り対象。先頭の円として必ず含めます
     * @return 最大6地点の円中心。後から対象が動いても追尾しません
     */
    private static @NotNull List<Location> charonTollAnchors(
        @NotNull Location primary, @NotNull Vector direction,
        @NotNull List<Player> targets, @NotNull Player primaryPlayer
    ) {
        List<Location> anchors = new ArrayList<>();
        anchors.add(primary.clone());
        targets.stream().filter(player -> !player.getUniqueId().equals(primaryPlayer.getUniqueId()))
            .limit(3).map(Player::getLocation).forEach(anchors::add);
        Vector side = new Vector(-direction.getZ(), 0.0D, direction.getX()).normalize()
            .multiply(CHARON_TOLL_FLANK_DISTANCE);
        anchors.add(primary.clone().add(side));
        anchors.add(primary.clone().subtract(side));
        return List.copyOf(anchors);
    }

    /**
     * 渡し賃の初撃後に対象を再捕捉し、35tickの新しい予兆を伴う追撃を予約します。
     *
     * @param boss 初撃を実行したカロン
     * @param initial 初撃の方向。追撃も円中心を予約時点で固定します
     */
    private void queueCharonTollEcho(@NotNull MobInstance boss, @NotNull PendingMechanic initial) {
        List<Player> targets = nearbyManagedPlayers(boss.currentLocation(), TARGET_RANGE);
        if (targets.isEmpty()) {
            return;
        }
        Player primary = nearestPlayer(boss.currentLocation(), targets);
        List<Location> anchors = charonTollAnchors(primary.getLocation(), initial.direction(), targets, primary);
        PendingMechanic echo = createPending(boss, BossMechanicProfile.Mechanic.CHARON_TOLL_ECHO,
            anchors.getFirst(), initial.direction(), telegraphTicks(BossMechanicProfile.Mechanic.CHARON_TOLL_ECHO),
            null, anchors.subList(1, anchors.size()));
        deferredPendingMechanics.add(echo);
        announcePending(echo);
    }

    /** 始源崩落の2地点を、重ならない円として解決します。 */
    private @NotNull List<Location> resolveAldaCollapseAnchors(
        @NotNull Location bossLocation,
        @NotNull Location primaryTarget,
        @NotNull Vector direction,
        @NotNull List<Player> targets,
        @NotNull Player primaryPlayer
    ) {
        Player secondaryPlayer = targets.stream()
            .filter(player -> !player.getUniqueId().equals(primaryPlayer.getUniqueId()))
            .max((left, right) -> Double.compare(
                horizontalDistanceSquared(left.getLocation(), primaryTarget),
                horizontalDistanceSquared(right.getLocation(), primaryTarget)
            ))
            .orElse(null);
        Location secondary = secondaryPlayer == null ? null : secondaryPlayer.getLocation();
        if (secondary == null
            || horizontalDistanceSquared(primaryTarget, secondary) < ALDA_COLLAPSE_MIN_SEPARATION
                * ALDA_COLLAPSE_MIN_SEPARATION) {
            Vector side = new Vector(-direction.getZ(), 0.0D, direction.getX());
            if (side.lengthSquared() <= 0.001D) {
                side = new Vector(1.0D, 0.0D, 0.0D);
            }
            secondary = primaryTarget.clone().add(side.normalize().multiply(ALDA_COLLAPSE_MIN_SEPARATION));
            secondary.setY(bossLocation.getY());
        }
        return List.of(primaryTarget.clone(), secondary.clone());
    }

    /** 対象地点を花芯とし、周囲へ等間隔に6枚の花弁中心を配置します。 */
    private @NotNull List<Location> resolveGranbalPetalAnchors(@NotNull Location center) {
        List<Location> anchors = new ArrayList<>(GRANBAL_PETAL_COUNT + 1);
        anchors.add(center.clone());
        for (int index = 0; index < GRANBAL_PETAL_COUNT; index++) {
            double angle = Math.PI * 2.0D * index / GRANBAL_PETAL_COUNT;
            anchors.add(center.clone().add(
                Math.cos(angle) * GRANBAL_PETAL_OFFSET,
                0.0D,
                Math.sin(angle) * GRANBAL_PETAL_OFFSET
            ));
        }
        return List.copyOf(anchors);
    }

    /**
     * 到達地点を持たない通常ギミックを予兆キューへ追加します。
     *
     * @param boss 発動するボス
     * @param mechanic 発動するギミック
     * @param anchor 予兆中心
     * @param direction 攻撃方向
     * @param delayTicks 発動までのtick数
     */
    private void addPending(
        @NotNull MobInstance boss,
        @NotNull BossMechanicProfile.Mechanic mechanic,
        @NotNull Location anchor,
        @NotNull Vector direction,
        long delayTicks
    ) {
        addPending(boss, mechanic, anchor, direction, delayTicks, null, List.of());
    }

    /**
     * 帰還タックルを含むギミックを予兆キューへ追加します。
     *
     * @param boss 発動するボス
     * @param mechanic 発動するギミック
     * @param anchor 予兆中心
     * @param direction 攻撃方向
     * @param delayTicks 発動までのtick数
     * @param destination 発動後の到達地点。移動しないギミックは {@code null}
     */
    private void addPending(
        @NotNull MobInstance boss,
        @NotNull BossMechanicProfile.Mechanic mechanic,
        @NotNull Location anchor,
        @NotNull Vector direction,
        long delayTicks,
        @Nullable Location destination
    ) {
        addPending(boss, mechanic, anchor, direction, delayTicks, destination, List.of());
    }

    /** 2地点攻撃など、追加の予兆中心を持つギミックを予約します。 */
    private void addPending(
        @NotNull MobInstance boss,
        @NotNull BossMechanicProfile.Mechanic mechanic,
        @NotNull Location anchor,
        @NotNull Vector direction,
        long delayTicks,
        @Nullable Location destination,
        @NotNull List<Location> additionalAnchors
    ) {
        PendingMechanic pending = createPending(
            boss,
            mechanic,
            anchor,
            direction,
            delayTicks,
            destination,
            additionalAnchors
        );
        pendingMechanics.add(pending);
        announcePending(pending);
    }

    /** 既存予兆の処理中に、次の予兆を安全に繰り越します。 */
    private void deferPending(
        @NotNull MobInstance boss,
        @NotNull BossMechanicProfile.Mechanic mechanic,
        @NotNull Location anchor,
        @NotNull Vector direction,
        long delayTicks
    ) {
        PendingMechanic pending = createPending(
            boss,
            mechanic,
            anchor,
            direction,
            delayTicks,
            null,
            List.of()
        );
        deferredPendingMechanics.add(pending);
        announcePending(pending);
    }

    /** 予兆データを生成します。表示Entityはこの予兆へ所有させます。 */
    private @NotNull PendingMechanic createPending(
        @NotNull MobInstance boss,
        @NotNull BossMechanicProfile.Mechanic mechanic,
        @NotNull Location anchor,
        @NotNull Vector direction,
        long delayTicks,
        @Nullable Location destination,
        @NotNull List<Location> additionalAnchors
    ) {
        return new PendingMechanic(
            boss.instanceId(),
            mechanic,
            anchor,
            direction,
            clockTicks + delayTicks,
            spawnPendingDisplays(mechanic, anchor, additionalAnchors),
            destination,
            additionalAnchors
        );
    }

    /** 予兆の表示と開始音を共通化します。 */
    private void announcePending(@NotNull PendingMechanic pending) {
        if (pending.mechanic() == BossMechanicProfile.Mechanic.SUNBIRD_BIRD_METEOR) {
            updateBirdMeteorBossBar(pending);
        }
        renderTelegraph(pending);
        World world = pending.anchor().getWorld();
        if (world != null) {
            world.playSound(pending.anchor(), "block.note_block.bass", 0.9F, 0.65F);
        }
    }

    /**
     * ギミックごとの予兆時間を返します。
     *
     * @param mechanic 対象ギミック
     * @return 予兆tick数
     */
    private long telegraphTicks(@NotNull BossMechanicProfile.Mechanic mechanic) {
        return switch (mechanic) {
            case COLOSSUS_QUAKE -> 25L;
            case COLOSSUS_RUNE_LANES, SUNBIRD_SOLAR_BEAM -> 30L;
            case COLOSSUS_COLLAPSE -> 35L;
            case ALDA_RUIN_SHOCKWAVE -> ALDA_SHOCKWAVE_TELEGRAPH_TICKS;
            case ALDA_PRIMORDIAL_COLLAPSE -> ALDA_COLLAPSE_TELEGRAPH_TICKS;
            case ALDA_PRIMORDIAL_COLLAPSE_FOLLOW_UP -> ALDA_COLLAPSE_FOLLOW_UP_TELEGRAPH_TICKS;
            case GRANBAL_ROOT_FAN -> GRANBAL_ROOT_FAN_TELEGRAPH_TICKS;
            case GRANBAL_PETAL_BURST -> GRANBAL_PETAL_TELEGRAPH_TICKS;
            case SUNBIRD_SOLAR_FLARE -> 20L;
            case SUNBIRD_SUNSTRIKE -> 25L;
            case SUNBIRD_SOLAR_NOVA -> SUNBIRD_NOVA_TELEGRAPH_TICKS;
            case SUNBIRD_BIRD_METEOR -> SUNBIRD_BIRD_METEOR_TELEGRAPH_TICKS;
            case SUNBIRD_RETURN_TACKLE -> SUNBIRD_TACKLE_TELEGRAPH_TICKS;
            case CHARON_RIVER -> 40L;
            case CHARON_TOLL -> 45L;
            case CHARON_TOLL_ECHO -> 35L;
            case CHARON_LANTERN -> CHARON_LANTERN_TELEGRAPH_TICKS;
        };
    }

    /** ギミック種別に応じた一時 BlockDisplay を生成します。 */
    private @NotNull List<UUID> spawnPendingDisplays(
        @NotNull BossMechanicProfile.Mechanic mechanic,
        @NotNull Location anchor,
        @NotNull List<Location> additionalAnchors
    ) {
        return switch (mechanic) {
            case SUNBIRD_SOLAR_NOVA -> spawnSunbirdRitualDisplays(anchor, SUNBIRD_NOVA_DISPLAY_COUNT);
            case ALDA_RUIN_SHOCKWAVE -> spawnAldaShockwaveDisplays(anchor);
            case ALDA_PRIMORDIAL_COLLAPSE -> spawnAldaCollapseDisplays(anchor, additionalAnchors);
            case ALDA_PRIMORDIAL_COLLAPSE_FOLLOW_UP -> spawnAldaCollapseDisplays(anchor, List.of());
            default -> List.of();
        };
    }

    /** 4方向衝撃波の伸長を表す石片を生成します。 */
    private @NotNull List<UUID> spawnAldaShockwaveDisplays(@NotNull Location center) {
        World world = center.getWorld();
        if (world == null) {
            return List.of();
        }
        List<UUID> displayEntityIds = new ArrayList<>(ALDA_SHOCKWAVE_DISPLAY_COUNT);
        for (int index = 0; index < ALDA_SHOCKWAVE_DISPLAY_COUNT; index++) {
            BlockDisplay display = world.spawn(center, BlockDisplay.class, entity -> configureAldaDisplay(
                entity, Material.POLISHED_DEEPSLATE, 48.0F
            ));
            displayEntityIds.add(display.getUniqueId());
        }
        return List.copyOf(displayEntityIds);
    }

    /** 2地点の崩落予告を表す黒曜石片を生成します。 */
    private @NotNull List<UUID> spawnAldaCollapseDisplays(
        @NotNull Location firstAnchor,
        @NotNull List<Location> additionalAnchors
    ) {
        World world = firstAnchor.getWorld();
        if (world == null) {
            return List.of();
        }
        int centerCount = 1 + additionalAnchors.size();
        int displayCount = centerCount * ALDA_COLLAPSE_DISPLAY_COUNT_PER_ANCHOR;
        List<UUID> displayEntityIds = new ArrayList<>(displayCount);
        for (int index = 0; index < displayCount; index++) {
            // 予告Entityは中心へ一度置き、renderTelegraphの初回更新で配置します。
            BlockDisplay display = world.spawn(firstAnchor, BlockDisplay.class, entity -> configureAldaDisplay(
                entity, Material.CRYING_OBSIDIAN, 48.0F
            ));
            displayEntityIds.add(display.getUniqueId());
        }
        return List.copyOf(displayEntityIds);
    }

    /** 衝撃波の石片を中心から4方向へ伸長させます。 */
    private void animateAldaShockwaveDisplays(@NotNull PendingMechanic pending) {
        List<LineSegment> segments = resolveCrossSegments(
            pending.anchor(), pending.direction(), ALDA_SHOCKWAVE_MAX_LENGTH
        );
        double progress = telegraphProgress(pending, ALDA_SHOCKWAVE_TELEGRAPH_TICKS);
        int perArm = Math.max(1, ALDA_SHOCKWAVE_DISPLAY_COUNT / segments.size());
        for (int index = 0; index < pending.displayEntityIds().size(); index++) {
            Entity entity = Bukkit.getEntity(pending.displayEntityIds().get(index));
            if (!(entity instanceof BlockDisplay display) || !display.isValid()) {
                continue;
            }
            int arm = Math.min(segments.size() - 1, index / perArm);
            int slot = index % perArm;
            LineSegment segment = segments.get(arm);
            double slotProgress = (slot + 0.5D) / perArm;
            double distance = Math.min(
                segment.length(),
                1.0D + slotProgress * Math.max(0.0D, segment.length() - 1.0D)
                    * (0.35D + progress * 0.65D)
            );
            Location target = pending.anchor().clone().add(
                segment.direction().clone().multiply(distance)
            ).add(0.0D, 0.3D + 0.08D * Math.sin(clockTicks * 0.20D + index), 0.0D);
            animateAldaDisplay(
                display, target, 0.24F + (slot % 2) * 0.06F,
                clockTicks * 0.10F + index, clockTicks * 0.13F + arm, clockTicks * 0.08F
            );
        }
    }

    /** 崩落地点の石片を回転・収束させます。 */
    private void animateAldaCollapseDisplays(@NotNull PendingMechanic pending) {
        List<Location> centers = new ArrayList<>(1 + pending.additionalAnchors().size());
        centers.add(pending.anchor());
        centers.addAll(pending.additionalAnchors());
        long duration = pending.mechanic() == BossMechanicProfile.Mechanic.ALDA_PRIMORDIAL_COLLAPSE
            ? ALDA_COLLAPSE_TELEGRAPH_TICKS
            : ALDA_COLLAPSE_FOLLOW_UP_TELEGRAPH_TICKS;
        double progress = telegraphProgress(pending, duration);
        int perCenter = ALDA_COLLAPSE_DISPLAY_COUNT_PER_ANCHOR;
        for (int index = 0; index < pending.displayEntityIds().size(); index++) {
            Entity entity = Bukkit.getEntity(pending.displayEntityIds().get(index));
            if (!(entity instanceof BlockDisplay display) || !display.isValid()) {
                continue;
            }
            int centerIndex = Math.min(centers.size() - 1, index / perCenter);
            int slot = index % perCenter;
            double angle = clockTicks * 0.12D + Math.PI * 2.0D * slot / perCenter;
            double radius = ALDA_COLLAPSE_OUTER_RADIUS * (0.62D - progress * 0.20D);
            Location target = centers.get(centerIndex).clone().add(
                Math.cos(angle) * radius,
                0.45D + (slot % 3) * 0.35D + progress * 0.4D,
                Math.sin(angle) * radius
            );
            animateAldaDisplay(
                display, target, 0.28F + (slot % 3) * 0.05F,
                (float) (slot * 0.85F + progress * 2.0D), (float) angle, clockTicks * 0.09F
            );
        }
    }

    /** 予兆開始からの描画進行度を0〜1へ丸めます。 */
    private double telegraphProgress(@NotNull PendingMechanic pending, long durationTicks) {
        if (durationTicks <= 0L) {
            return 1.0D;
        }
        long remainingTicks = Math.max(0L, pending.executeAtTick() - clockTicks);
        return 1.0D - Math.clamp((double) remainingTicks / durationTicks, 0.0D, 1.0D);
    }

    /** アルダ用BlockDisplayの共通設定を適用します。 */
    private void configureAldaDisplay(
        @NotNull BlockDisplay display,
        @NotNull Material material,
        float viewRange
    ) {
        display.setPersistent(false);
        display.setInvulnerable(true);
        display.setGravity(false);
        display.setBlock(material.createBlockData());
        display.setBrightness(new Display.Brightness(15, 15));
        display.setViewRange(viewRange);
        display.setDisplayWidth(1.0F);
        display.setDisplayHeight(1.0F);
        display.setTeleportDuration(1);
        display.setInterpolationDuration(2);
    }

    /** アルダ用BlockDisplayを指定位置・回転へ更新します。 */
    private void animateAldaDisplay(
        @NotNull BlockDisplay display,
        @NotNull Location location,
        float scale,
        float xRotation,
        float yRotation,
        float zRotation
    ) {
        display.teleport(location);
        display.setTransformation(new Transformation(
            new Vector3f(-scale / 2.0F, -scale / 2.0F, -scale / 2.0F),
            new Quaternionf().rotateXYZ(xRotation, yRotation, zRotation),
            new Vector3f(scale, scale, scale),
            new Quaternionf()
        ));
    }

    /** 始源崩落の円形予兆を表示します。 */
    private void renderAldaCollapseTelegraph(@NotNull Location center) {
        renderCircle(center, ALDA_COLLAPSE_INNER_RADIUS, SharedParticleDefinitions.BOSS_ATTACK_WARNING, 28);
        renderCircle(center, ALDA_COLLAPSE_OUTER_RADIUS, SharedParticleDefinitions.BOSS_ATTACK_WARNING, 48);
        renderRange(
            center,
            List.of(center.clone().add(0.0D, 1.0D, 0.0D)),
            SharedParticleDefinitions.BOSS_ATTACK_WARNING
        );
    }

    /** 花芯と6枚の花弁へ、花形の円形予兆を表示します。 */
    private void renderGranbalPetalTelegraph(@NotNull PendingMechanic pending) {
        List<Location> anchors = granbalPetalAnchors(pending);
        renderRange(
            pending.anchor(),
            circleLocations(anchors.getFirst(), GRANBAL_PETAL_RADIUS, 24),
            SharedParticleDefinitions.BOSS_ATTACK_WARNING
        );
        List<Location> petals = new ArrayList<>();
        for (Location anchor : anchors.subList(1, anchors.size())) {
            petals.addAll(circleLocations(anchor, GRANBAL_PETAL_RADIUS, 20));
        }
        renderRange(pending.anchor(), petals, SharedParticleDefinitions.BOSS_ATTACK_WARNING);
    }

    /** グランバルの花形攻撃が保持する花芯と花弁の全中心を返します。 */
    private @NotNull List<Location> granbalPetalAnchors(@NotNull PendingMechanic pending) {
        List<Location> anchors = new ArrayList<>(1 + pending.additionalAnchors().size());
        anchors.add(pending.anchor());
        anchors.addAll(pending.additionalAnchors());
        return List.copyOf(anchors);
    }

    /**
     * 共通のアングリービレジャーで攻撃予見を、安全装飾で回避範囲を表示します。
     *
     * @param pending 表示対象のギミック情報
     */
    private void renderTelegraph(@NotNull PendingMechanic pending) {
        syncSunbirdWarning(pending);
        switch (pending.mechanic()) {
            case COLOSSUS_QUAKE -> renderCircle(pending.anchor(), 4.5D, SharedParticleDefinitions.BOSS_ATTACK_WARNING, 28);
            case COLOSSUS_RUNE_LANES -> renderCross(
                pending.anchor(), pending.direction(), COLOSSUS_RUNE_LANES_MAX_LENGTH,
                COLOSSUS_RUNE_LANES_HALF_WIDTH,
                SharedParticleDefinitions.BOSS_ATTACK_WARNING
            );
            case COLOSSUS_COLLAPSE -> {
                renderCircle(pending.anchor(), 2.8D, SharedParticleDefinitions.BOSS_ATTACK_WARNING, 20);
                renderCircle(pending.anchor(), 7.0D, SharedParticleDefinitions.BOSS_ATTACK_WARNING, 36);
            }
            case ALDA_RUIN_SHOCKWAVE -> {
                renderCross(
                    pending.anchor(), pending.direction(), ALDA_SHOCKWAVE_MAX_LENGTH,
                    ALDA_SHOCKWAVE_HALF_WIDTH, SharedParticleDefinitions.BOSS_ATTACK_WARNING
                );
                animateAldaShockwaveDisplays(pending);
            }
            case ALDA_PRIMORDIAL_COLLAPSE -> {
                renderAldaCollapseTelegraph(pending.anchor());
                for (Location anchor : pending.additionalAnchors()) {
                    renderAldaCollapseTelegraph(anchor);
                }
                animateAldaCollapseDisplays(pending);
            }
            case ALDA_PRIMORDIAL_COLLAPSE_FOLLOW_UP -> {
                renderAldaCollapseTelegraph(pending.anchor());
                animateAldaCollapseDisplays(pending);
            }
            case GRANBAL_ROOT_FAN -> renderCone(
                pending.anchor(), pending.direction(), GRANBAL_ROOT_FAN_LENGTH,
                GRANBAL_ROOT_FAN_ANGLE_DEGREES, GRANBAL_ROOT_FAN_TELEGRAPH_RAYS,
                SharedParticleDefinitions.BOSS_ATTACK_WARNING
            );
            case GRANBAL_PETAL_BURST -> renderGranbalPetalTelegraph(pending);
            case CHARON_RIVER -> renderCharonRiver(pending, SharedParticleDefinitions.BOSS_ATTACK_WARNING);
            case CHARON_TOLL, CHARON_TOLL_ECHO -> renderCharonToll(pending,
                SharedParticleDefinitions.BOSS_ATTACK_WARNING);
            case CHARON_LANTERN -> {
                updateCharonLanternBossBar(pending);
                renderCircle(
                    pending.anchor(), CHARON_LANTERN_DANGER_RADIUS,
                    SharedParticleDefinitions.BOSS_ATTACK_WARNING, 96
                );
                BossParticleEffect.safeArea(particleDisplayService, pending.anchor(),
                    circleLocations(pending.anchor(), CHARON_LANTERN_SAFE_RADIUS, 28));
            }
            case SUNBIRD_SOLAR_FLARE -> renderSunbirdFallback(pending, circleLocations(pending.anchor(), SUNBIRD_FLARE_RADIUS, 32));
            case SUNBIRD_SUNSTRIKE -> renderSunbirdFallback(pending, circleLocations(pending.anchor(), SUNBIRD_SUNSTRIKE_RADIUS, 24));
            case SUNBIRD_SOLAR_BEAM -> renderSunbirdFallback(pending,
                laneParticleLocations(pending.anchor(), pending.direction(), SUNBIRD_BEAM_LENGTH, SUNBIRD_BEAM_HALF_WIDTH));
            case SUNBIRD_SOLAR_NOVA -> {
                renderSunbirdFallback(pending, circleLocations(pending.anchor(), 4.0D, SUNBIRD_NOVA_INNER_RING_POINT_COUNT));
                renderSunbirdFallback(pending, circleLocations(pending.anchor(), 8.0D, SUNBIRD_NOVA_MIDDLE_RING_POINT_COUNT));
                renderSunbirdFallback(pending,
                    circleLocations(pending.anchor(), SUNBIRD_NOVA_RADIUS, SUNBIRD_NOVA_OUTER_RING_POINT_COUNT));
                animateSunbirdRitualDisplays(pending);
            }
            case SUNBIRD_BIRD_METEOR -> renderBirdMeteorTelegraph(pending);
            case SUNBIRD_RETURN_TACKLE -> renderSunbirdFallback(pending,
                laneParticleLocations(pending.anchor(), pending.direction(), pending.travelDistance(), SUNBIRD_TACKLE_HALF_WIDTH));
        }
        if (pending.mechanic() == BossMechanicProfile.Mechanic.CHARON_RIVER
            || pending.mechanic() == BossMechanicProfile.Mechanic.CHARON_TOLL
            || pending.mechanic() == BossMechanicProfile.Mechanic.CHARON_TOLL_ECHO
            || pending.mechanic() == BossMechanicProfile.Mechanic.CHARON_LANTERN) {
            renderCharonCountdown(pending);
        }
    }

    /** 攻撃の命中寸法からパックの警告モデルを一度だけ作り、閲覧者を同期します。 */
    private void syncSunbirdWarning(PendingMechanic pending) {
        List<Effect> effects = sunbirdWarnings.get(pending);
        if (effects == null) {
            Location anchor = pending.anchor();
            List<Shape> shapes = switch (pending.mechanic()) {
                case SUNBIRD_SOLAR_FLARE -> List.of(Shape.circle(Style.CIRCLE, anchor, SUNBIRD_FLARE_RADIUS, 1));
                case SUNBIRD_SUNSTRIKE -> List.of(Shape.circle(Style.CIRCLE, anchor, SUNBIRD_SUNSTRIKE_RADIUS, 1));
                case SUNBIRD_SOLAR_BEAM -> List.of(Shape.lane(Style.LINE, anchor, pending.direction(),
                    SUNBIRD_BEAM_LENGTH, SUNBIRD_BEAM_HALF_WIDTH, 1));
                case SUNBIRD_SOLAR_NOVA -> List.of(Shape.circle(Style.CIRCLE, anchor, SUNBIRD_NOVA_RADIUS, 1));
                case SUNBIRD_BIRD_METEOR -> {
                    Location safe = birdMeteorSafeZoneCenter(pending);
                    yield List.of(
                        Shape.circle(Style.BOUNDARY, anchor, SUNBIRD_ARENA_RADIUS, 1),
                        Shape.circle(Style.SAFE, safe, SUNBIRD_BIRD_METEOR_SAFE_RADIUS, 1),
                        Shape.circle(Style.SAFE, safe.clone().add(0, SUNBIRD_BIRD_METEOR_SAFE_HEIGHT - 0.07D, 0),
                            SUNBIRD_BIRD_METEOR_SAFE_RADIUS, 1));
                }
                case SUNBIRD_RETURN_TACKLE -> pending.travelDistance() > 0.0D
                    ? List.of(Shape.lane(Style.LINE, anchor, pending.direction(),
                        pending.travelDistance(), SUNBIRD_TACKLE_HALF_WIDTH, 1))
                    : List.of();
                default -> List.of();
            };
            if (shapes.isEmpty()) return;
            effects = sunbirdDisplay.warnings(shapes);
            sunbirdWarnings.put(pending, effects);
        }
        try {
            effects.forEach(Effect::sync);
        } catch (RuntimeException exception) {
            effects.forEach(Effect::remove);
            sunbirdWarnings.remove(pending);
            Logger.log(LogId.E_6513, exception);
        }
    }

    /** 未適用の Java 接続と統合版へ、境界の粒子を引き続き送ります。 */
    private void renderSunbirdFallback(PendingMechanic pending, List<Location> points) {
        List<Effect> effects = sunbirdWarnings.get(pending);
        if (effects == null) {
            renderRange(pending.anchor(), points, SharedParticleDefinitions.BOSS_ATTACK_WARNING);
            return;
        }
        particleDisplayService.spawnForNearbyViewers(pending.anchor(), points, SharedParticleDefinitions.BOSS_ATTACK_WARNING,
            viewer -> effects.stream().noneMatch(effect -> effect.visibleTo(viewer)));
    }

    /** 発動と同じ位置で、衝撃波、光柱、ビーム、突進の残光を再生します。 */
    private void renderSunbirdPackImpact(PendingMechanic pending) {
        Location anchor = pending.anchor();
        Shape shape = switch (pending.mechanic()) {
            case SUNBIRD_SOLAR_FLARE -> Shape.circle(Style.IMPACT, anchor, SUNBIRD_FLARE_RADIUS, 0.85D);
            case SUNBIRD_SUNSTRIKE -> Shape.circle(Style.IMPACT, anchor, SUNBIRD_SUNSTRIKE_RADIUS, 5.0D);
            case SUNBIRD_SOLAR_BEAM -> Shape.lane(Style.IMPACT_LINE, anchor, pending.direction(),
                SUNBIRD_BEAM_LENGTH, SUNBIRD_BEAM_HALF_WIDTH, 1.65D);
            case SUNBIRD_SOLAR_NOVA -> Shape.circle(Style.IMPACT, anchor, SUNBIRD_NOVA_RADIUS, 2.0D);
            case SUNBIRD_BIRD_METEOR -> Shape.circle(Style.IMPACT, anchor.clone().add(0, 5.0D, 0),
                SUNBIRD_ARENA_RADIUS * 0.45D, 3.0D);
            case SUNBIRD_RETURN_TACKLE -> pending.travelDistance() > 0.0D
                ? Shape.lane(Style.IMPACT_LINE, anchor, pending.direction(), pending.travelDistance(), SUNBIRD_TACKLE_HALF_WIDTH, 0.85D)
                : null;
            default -> null;
        };
        if (shape != null) {
            sunbirdDisplay.strike(pending.bossInstanceId(), clockTicks);
            showSunbirdBurst(pending.bossInstanceId(), shape);
        }
    }

    /** 描画に失敗しても攻撃処理を継続し、従来の発動エフェクトを表示します。 */
    private void showSunbirdBurst(UUID bossId, Shape shape) {
        try {
            sunbirdDisplay.burst(bossId, shape, clockTicks + 10L);
        } catch (RuntimeException exception) {
            Logger.log(LogId.E_6513, exception);
        }
    }

    /**
     * 予兆の残り時間を、攻撃中心の上空で縮むアングリービレジャーの輪として表示します。
     *
     * @param pending カロンの未発動予兆
     */
    private void renderCharonCountdown(@NotNull PendingMechanic pending) {
        double remaining = Math.clamp(
            (double) (pending.executeAtTick() - clockTicks) / telegraphTicks(pending.mechanic()),
            0.0D, 1.0D
        );
        List<Location> centers = pending.mechanic() == BossMechanicProfile.Mechanic.CHARON_TOLL
            || pending.mechanic() == BossMechanicProfile.Mechanic.CHARON_TOLL_ECHO
            ? charonTollCenters(pending) : List.of(pending.anchor());
        List<Location> points = new ArrayList<>();
        for (Location center : centers) {
            points.addAll(circleLocations(center.clone().add(0.0D, 1.8D, 0.0D),
                0.3D + remaining * 1.2D, 16));
        }
        particleDisplayService.spawnForNearbyViewers(points, SharedParticleDefinitions.BOSS_ATTACK_WARNING);
    }

    /**
     * 通常の魂灯の爆破までの秒数と安全輪への避難指示をBossBarへ表示します。
     * 予兆の開始と同期tick更新で呼び出し、同じworldの近傍管理対象Playerへ同期します。
     *
     * @param pending 通常の魂灯の未発動予兆。完了・中断時はremovePendingVisualsで回収すること
     */
    private void updateCharonLanternBossBar(@NotNull PendingMechanic pending) {
        long remainingTicks = Math.max(0L, pending.executeAtTick() - clockTicks);
        String title = PlayerMsgResource.format(PlayerMsgId.P_6542.getId(), (remainingTicks + 19L) / 20L);
        BossBar bar = charonLanternBars.computeIfAbsent(pending.bossInstanceId(),
            ignored -> Bukkit.createBossBar(title, BarColor.RED, BarStyle.SEGMENTED_10));
        bar.setTitle(title);
        bar.setProgress(Math.clamp((double) remainingTicks / CHARON_LANTERN_TELEGRAPH_TICKS, 0.0D, 1.0D));
        List<Player> players = nearbyManagedPlayers(pending.anchor(), TARGET_RANGE);
        bar.getPlayers().stream().filter(player -> !players.contains(player)).toList().forEach(bar::removePlayer);
        players.stream().filter(player -> !bar.getPlayers().contains(player)).forEach(bar::addPlayer);
    }

    /**
     * 予兆終了時に範囲演出と対応するギミック効果を適用します。
     *
     * @param boss ギミックを発動するボス
     * @param pending 発動時刻を過ぎた予兆情報
     */
    private void executeMechanic(@NotNull MobInstance boss, @NotNull PendingMechanic pending) {
        World world = pending.anchor().getWorld();
        if (world == null) {
            return;
        }
        renderImpact(pending);
        switch (pending.mechanic()) {
            case COLOSSUS_QUAKE -> {
                damageCircle(boss, pending.anchor(), 0.0D, 4.5D, AttackType.MELEE, DamageElement.NONE, 0.78D, 0.55D);
                breakCrater(boss, pending.anchor(), 3.0D);
            }
            case COLOSSUS_RUNE_LANES -> damageCross(
                boss, pending.anchor(), pending.direction(), COLOSSUS_RUNE_LANES_MAX_LENGTH,
                COLOSSUS_RUNE_LANES_HALF_WIDTH,
                AttackType.MAGIC, DamageElement.LIGHTNING, 0.68D
            );
            case COLOSSUS_COLLAPSE -> {
                damageCircle(boss, pending.anchor(), 2.8D, 7.0D, AttackType.MAGIC, DamageElement.NONE, 0.95D, 0.7D);
                breakRing(boss, pending.anchor(), 3.0D, 6.0D);
            }
            case ALDA_RUIN_SHOCKWAVE -> damageCross(
                boss, pending.anchor(), pending.direction(), ALDA_SHOCKWAVE_MAX_LENGTH,
                ALDA_SHOCKWAVE_HALF_WIDTH, AttackType.MELEE, DamageElement.NONE,
                ALDA_SHOCKWAVE_DAMAGE_RATIO, ALDA_SHOCKWAVE_PUSH_STRENGTH
            );
            case ALDA_PRIMORDIAL_COLLAPSE -> {
                damageCircle(
                    boss, pending.anchor(), ALDA_COLLAPSE_INNER_RADIUS, ALDA_COLLAPSE_OUTER_RADIUS,
                    AttackType.MELEE, DamageElement.NONE, ALDA_COLLAPSE_DAMAGE_RATIO,
                    ALDA_COLLAPSE_PUSH_STRENGTH
                );
                if (!pending.additionalAnchors().isEmpty()) {
                    deferPending(
                        boss,
                        BossMechanicProfile.Mechanic.ALDA_PRIMORDIAL_COLLAPSE_FOLLOW_UP,
                        pending.additionalAnchors().getFirst(),
                        pending.direction(),
                        ALDA_COLLAPSE_FOLLOW_UP_TELEGRAPH_TICKS
                    );
                }
            }
            case ALDA_PRIMORDIAL_COLLAPSE_FOLLOW_UP -> damageCircle(
                boss, pending.anchor(), ALDA_COLLAPSE_INNER_RADIUS, ALDA_COLLAPSE_OUTER_RADIUS,
                AttackType.MELEE, DamageElement.NONE, ALDA_COLLAPSE_DAMAGE_RATIO,
                ALDA_COLLAPSE_PUSH_STRENGTH
            );
            case GRANBAL_ROOT_FAN -> damageCone(
                boss, pending.anchor(), pending.direction(), GRANBAL_ROOT_FAN_LENGTH,
                GRANBAL_ROOT_FAN_ANGLE_DEGREES, AttackType.MELEE, DamageElement.NONE,
                GRANBAL_ROOT_FAN_DAMAGE_RATIO, GRANBAL_ROOT_FAN_PUSH_STRENGTH
            );
            case GRANBAL_PETAL_BURST -> damageGranbalPetalBurst(boss, pending);
            case CHARON_RIVER -> damageCharonRiver(boss, pending);
            case CHARON_TOLL, CHARON_TOLL_ECHO -> {
                damageCharonToll(boss, pending);
                if (pending.mechanic() == BossMechanicProfile.Mechanic.CHARON_TOLL) {
                    queueCharonTollEcho(boss, pending);
                }
            }
            case CHARON_LANTERN -> {
                damageCharonLantern(boss, pending.anchor());
                BossRuntime runtime = runtimes.get(boss.instanceId());
                if (runtime != null) {
                    runtime.recoveryUntilTick = clockTicks + CHARON_RECOVERY_TICKS;
                    runtime.nextActionTick = Math.max(runtime.nextActionTick, runtime.recoveryUntilTick + 20L);
                }
            }
            case SUNBIRD_SOLAR_FLARE -> damageCircle(
                boss, pending.anchor(), 0.0D, SUNBIRD_FLARE_RADIUS,
                AttackType.MAGIC, DamageElement.FIRE, 0.65D, 0.75D
            );
            case SUNBIRD_SUNSTRIKE -> damageCircle(
                boss, pending.anchor(), 0.0D, SUNBIRD_SUNSTRIKE_RADIUS,
                AttackType.MAGIC, DamageElement.FIRE, 0.75D, 0.25D
            );
            case SUNBIRD_SOLAR_BEAM -> damageLine(
                boss, pending.anchor(), pending.direction(), SUNBIRD_BEAM_LENGTH, SUNBIRD_BEAM_HALF_WIDTH,
                AttackType.MAGIC, DamageElement.FIRE, 0.85D, 0.35D
            );
            case SUNBIRD_SOLAR_NOVA -> damageCircle(
                boss, pending.anchor(), 0.0D, SUNBIRD_NOVA_RADIUS,
                AttackType.MAGIC, DamageElement.FIRE, 1.45D, 1.1D, SUNBIRD_NOVA_ACCURACY_BONUS
            );
            case SUNBIRD_BIRD_METEOR -> damagePlayersOutsideBirdMeteorSafeZone(
                boss, pending.anchor(), birdMeteorSafeZoneCenter(pending)
            );
            case SUNBIRD_RETURN_TACKLE -> {
                damageLine(
                    boss, pending.anchor(), pending.direction(), pending.travelDistance(), SUNBIRD_TACKLE_HALF_WIDTH,
                    AttackType.MELEE, DamageElement.FIRE, 1.00D, 0.45D
                );
                if (pending.destination() != null) {
                    mobService.resetPosition(boss, pending.destination());
                }
            }
        }
        world.playSound(pending.anchor(), "entity.generic.explode", 1.0F, 0.85F);
    }

    /**
     * 基準方向と左右28度の河道を、描画と命中判定で共用します。
     * @param direction 予約時の単位水平方向
     * @return 独立した3方向のVector
     */
    private static @NotNull List<Vector> charonRiverDirections(@NotNull Vector direction) {
        return List.of(direction.clone().rotateAroundY(-CHARON_RIVER_SPREAD), direction.clone(),
            direction.clone().rotateAroundY(CHARON_RIVER_SPREAD));
    }

    /**
     * 三河道の境界と中央線を一括表示します。
     * @param pending 予約済みの河道
     * @param particle 予兆または発動の粒子定義
     */
    private void renderCharonRiver(@NotNull PendingMechanic pending, @NotNull SharedParticleDefinition particle) {
        List<Location> points = new ArrayList<>();
        for (Vector direction : charonRiverDirections(pending.direction())) {
            Vector side = new Vector(-direction.getZ(), 0.0D, direction.getX()).normalize()
                .multiply(CHARON_RIVER_HALF_WIDTH);
            appendLine(points, pending.anchor(), direction, CHARON_RIVER_LENGTH);
            appendLine(points, pending.anchor().clone().add(side), direction, CHARON_RIVER_LENGTH);
            appendLine(points, pending.anchor().clone().subtract(side), direction, CHARON_RIVER_LENGTH);
        }
        renderRange(pending.anchor(), points, particle);
    }

    /**
     * 三河道が交わる場所でも、同じ斉射によるダメージと押し出しは一度だけ適用します。
     * @param boss 攻撃元のカロン
     * @param pending 予兆と同じ原点・方向を持つ予約
     */
    private void damageCharonRiver(@NotNull MobInstance boss, @NotNull PendingMechanic pending) {
        List<Vector> directions = charonRiverDirections(pending.direction());
        for (Player player : nearbyManagedPlayers(pending.anchor(), CHARON_RIVER_LENGTH + CHARON_RIVER_HALF_WIDTH)) {
            if (directions.stream().anyMatch(direction -> insideLine(player.getLocation(), pending.anchor(), direction,
                CHARON_RIVER_LENGTH, CHARON_RIVER_HALF_WIDTH))) {
                damagePlayer(boss, player, AttackType.MAGIC, DamageElement.NONE, 0.68D);
                pushAway(player, pending.anchor(), 0.35D);
            }
        }
    }

    /**
     * 予約済みの渡し賃の全円中心を表示・命中判定用に返します。
     * @param pending 初撃または追撃の予約
     * @return 原点と追加中心を含む新しいリスト
     */
    private static @NotNull List<Location> charonTollCenters(@NotNull PendingMechanic pending) {
        List<Location> centers = new ArrayList<>(1 + pending.additionalAnchors().size());
        centers.add(pending.anchor());
        centers.addAll(pending.additionalAnchors());
        return centers;
    }

    /**
     * 各円の周囲に48点を残し、全円の予兆または発動を一括表示します。
     * @param pending 固定した円中心を持つ予約
     * @param particle 予兆または発動の粒子定義
     */
    private void renderCharonToll(@NotNull PendingMechanic pending, @NotNull SharedParticleDefinition particle) {
        List<Location> points = new ArrayList<>();
        for (Location center : charonTollCenters(pending)) {
            points.addAll(circleLocations(center, CHARON_TOLL_RADIUS, 48));
        }
        particleDisplayService.spawnForNearbyViewers(points, particle);
    }

    /**
     * 複数の渡し賃の円に入っていても、1波ごとに各Playerへ一度だけ攻撃します。
     * @param boss 攻撃元のカロン
     * @param pending 予兆と同じ円中心を持つ予約
     */
    private void damageCharonToll(@NotNull MobInstance boss, @NotNull PendingMechanic pending) {
        Map<UUID, Player> hits = new HashMap<>();
        for (Location center : charonTollCenters(pending)) {
            for (Player player : nearbyManagedPlayers(center, CHARON_TOLL_RADIUS + 1.0D)) {
                if (horizontalDistanceSquared(player.getLocation(), center) <= CHARON_TOLL_RADIUS * CHARON_TOLL_RADIUS) {
                    hits.put(player.getUniqueId(), player);
                }
            }
        }
        for (Player player : hits.values()) {
            damagePlayer(boss, player, AttackType.MAGIC, DamageElement.NONE, 0.62D);
        }
    }

    /**
     * 全円盤から均等に爆発点を抽出し、後方の円が表示上限から欠落しないようにします。
     * @param pending 初撃または追撃の予約
     * @return 全円盤に分散した最大96地点
     */
    private static @NotNull List<Location> charonTollDamageLocations(@NotNull PendingMechanic pending) {
        List<Location> points = new ArrayList<>();
        for (Location center : charonTollCenters(pending)) {
            points.addAll(circleDamageLocations(center, 0.0D, CHARON_TOLL_RADIUS));
        }
        return BossDamageAreaEffect.limit(points);
    }

    /**
     * 三河道の命中面を共通の方向と幅でサンプリングします。
     * @param pending 河道の予約
     * @return 命中面に含まれる最大96地点
     */
    private static @NotNull List<Location> charonRiverDamageLocations(@NotNull PendingMechanic pending) {
        List<Vector> directions = charonRiverDirections(pending.direction());
        return BossDamageAreaEffect.sampleArea(pending.anchor(), CHARON_RIVER_LENGTH + CHARON_RIVER_HALF_WIDTH, 1.2D,
            point -> directions.stream().anyMatch(direction -> insideLine(point, pending.anchor(), direction,
                CHARON_RIVER_LENGTH, CHARON_RIVER_HALF_WIDTH)));
    }

    /**
     * 魂灯の緑の円周上を含む安全域を除き、危険円内だけを攻撃します。
     *
     * @param boss ダメージ発生元
     * @param center 詠唱開始時の対象地点
     */
    private void damageCharonLantern(@NotNull MobInstance boss, @NotNull Location center) {
        double safeSquared = CHARON_LANTERN_SAFE_RADIUS * CHARON_LANTERN_SAFE_RADIUS;
        double dangerSquared = CHARON_LANTERN_DANGER_RADIUS * CHARON_LANTERN_DANGER_RADIUS;
        for (Player player : nearbyManagedPlayers(center, CHARON_LANTERN_DANGER_RADIUS)) {
            double distanceSquared = horizontalDistanceSquared(player.getLocation(), center);
            if (distanceSquared <= safeSquared || distanceSquared > dangerSquared) {
                continue;
            }
            damagePlayer(boss, player, AttackType.MAGIC, DamageElement.NONE, 1.0D);
        }
    }

    /**
     * 円形範囲内の管理対象Playerへ通常の命中判定でダメージを適用します。
     *
     * @param boss ダメージ発生元
     * @param center 円形範囲の中心
     * @param innerRadius 内側の無効範囲半径
     * @param outerRadius 外側の有効範囲半径
     * @param attackType 攻撃種別
     * @param element ダメージ属性
     * @param ratio 攻撃倍率
     * @param pushStrength ノックバック強度
     */
    private void damageCircle(
        @NotNull MobInstance boss,
        @NotNull Location center,
        double innerRadius,
        double outerRadius,
        @NotNull AttackType attackType,
        @NotNull DamageElement element,
        double ratio,
        double pushStrength
    ) {
        damageCircle(
                boss,
                center,
                innerRadius,
                outerRadius,
                attackType,
                element,
                ratio,
                pushStrength,
                0.0D
        );
    }

    /**
     * 円形範囲内の管理対象Playerへ、一撃限定の命中補正を加えてダメージを適用します。
     * 命中補正は%ポイントとして命中率へ加算し、他の攻撃処理へ持ち越しません。
     *
     * @param boss ダメージ発生元
     * @param center 円形範囲の中心
     * @param innerRadius 内側の無効範囲半径
     * @param outerRadius 外側の有効範囲半径
     * @param attackType 攻撃種別
     * @param element ダメージ属性
     * @param ratio 攻撃倍率
     * @param pushStrength ノックバック強度
     * @param accuracyBonus この一撃だけ命中率へ加算する補正値（%ポイント）
     */
    private void damageCircle(
        @NotNull MobInstance boss,
        @NotNull Location center,
        double innerRadius,
        double outerRadius,
        @NotNull AttackType attackType,
        @NotNull DamageElement element,
        double ratio,
        double pushStrength,
        double accuracyBonus
    ) {
        double innerSquared = innerRadius * innerRadius;
        double outerSquared = outerRadius * outerRadius;
        for (Player player : nearbyManagedPlayers(center, outerRadius + 1.0D)) {
            double distanceSquared = horizontalDistanceSquared(player.getLocation(), center);
            if (distanceSquared < innerSquared || distanceSquared > outerSquared) {
                continue;
            }
            damagePlayer(boss, player, attackType, element, ratio, accuracyBonus);
            pushAway(player, center, pushStrength);
        }
    }

    /**
     * バードメテオの安全範囲（X/Zの水平距離）の外側にいる管理対象Playerへ即死級ダメージを与えます。
     *
     * @param boss ダメージ発生元
     * @param arenaCenter 判定する境界の中心
     * @param safeZoneCenter 安全範囲の中心
     */
    private void damagePlayersOutsideBirdMeteorSafeZone(
        @NotNull MobInstance boss,
        @NotNull Location arenaCenter,
        @NotNull Location safeZoneCenter
    ) {
        double safeRadiusSquared = SUNBIRD_BIRD_METEOR_SAFE_RADIUS * SUNBIRD_BIRD_METEOR_SAFE_RADIUS;
        for (Player player : nearbyManagedPlayers(arenaCenter, SUNBIRD_ARENA_RADIUS)) {
            if (horizontalDistanceSquared(player.getLocation(), safeZoneCenter) <= safeRadiusSquared) {
                continue;
            }
            damagePlayer(
                boss,
                player,
                AttackType.MAGIC,
                DamageElement.FIRE,
                SUNBIRD_BIRD_METEOR_DAMAGE_RATIO,
                SUNBIRD_BIRD_METEOR_ACCURACY_BONUS
            );
        }
    }

    private void damageLine(
        @NotNull MobInstance boss,
        @NotNull Location origin,
        @NotNull Vector direction,
        double length,
        double width,
        @NotNull AttackType attackType,
        @NotNull DamageElement element,
        double ratio,
        double pushStrength
    ) {
        for (Player player : nearbyManagedPlayers(origin, length + width)) {
            if (!insideLine(player.getLocation(), origin, direction, length, width)) {
                continue;
            }
            damagePlayer(boss, player, attackType, element, ratio);
            pushAway(player, origin, pushStrength);
        }
    }

    /**
     * 壁で区切られた交差ルーンの線分内にいるプレイヤーへダメージを適用します。
     *
     * @param boss 攻撃するボス
     * @param origin 交差の中心
     * @param direction 基準となる向き
     * @param length 壁がない場合の各方向の最大長
     * @param width 各線分の半幅
     * @param attackType 攻撃種別
     * @param element ダメージ属性
     * @param ratio 攻撃倍率
     */
    private void damageCross(
        @NotNull MobInstance boss,
        @NotNull Location origin,
        @NotNull Vector direction,
        double length,
        double width,
        @NotNull AttackType attackType,
        @NotNull DamageElement element,
        double ratio
    ) {
        damageCross(boss, origin, direction, length, width, attackType, element, ratio, 0.0D);
    }

    /** 壁で区切られた交差範囲へダメージとノックバックを適用します。 */
    private void damageCross(
        @NotNull MobInstance boss,
        @NotNull Location origin,
        @NotNull Vector direction,
        double length,
        double width,
        @NotNull AttackType attackType,
        @NotNull DamageElement element,
        double ratio,
        double pushStrength
    ) {
        List<LineSegment> segments = resolveCrossSegments(origin, direction, length);
        for (Player player : nearbyManagedPlayers(origin, length + width)) {
            Location point = player.getLocation();
            boolean hit = segments.stream().anyMatch(segment -> insideLine(
                point,
                origin,
                segment.direction(),
                segment.length(),
                width
            ));
            if (hit) {
                damagePlayer(boss, player, attackType, element, ratio);
                pushAway(player, origin, pushStrength);
            }
        }
    }

    /**
     * 前方扇形内のPlayerへ1回だけダメージと起点からのノックバックを適用します。
     *
     * @param boss ダメージ発生元
     * @param origin 扇形の起点
     * @param direction 扇形の中心方向
     * @param length 扇形の最大距離
     * @param angleDegrees 扇形の全角度
     * @param attackType 攻撃種別
     * @param element 攻撃属性
     * @param ratio 攻撃力倍率
     * @param pushStrength ノックバック強度
     */
    private void damageCone(
        @NotNull MobInstance boss,
        @NotNull Location origin,
        @NotNull Vector direction,
        double length,
        double angleDegrees,
        @NotNull AttackType attackType,
        @NotNull DamageElement element,
        double ratio,
        double pushStrength
    ) {
        for (Player player : nearbyManagedPlayers(origin, length)) {
            if (insideCone(player.getLocation(), origin, direction, length, angleDegrees)) {
                damagePlayer(boss, player, attackType, element, ratio);
                pushAway(player, origin, pushStrength);
            }
        }
    }

    /** 扇形ギミックの被弾判定と発動時表示に共通の水平判定を行います。 */
    private static boolean insideCone(
        @NotNull Location point,
        @NotNull Location origin,
        @NotNull Vector direction,
        double length,
        double angleDegrees
    ) {
        Vector normalizedDirection = direction.clone().setY(0.0D);
        if (normalizedDirection.lengthSquared() <= 0.001D) {
            return false;
        }
        Vector offset = point.toVector().subtract(origin.toVector()).setY(0.0D);
        double distance = offset.length();
        return distance > 0.001D && distance <= length
            && offset.normalize().dot(normalizedDirection.normalize())
                >= Math.cos(Math.toRadians(angleDegrees / 2.0D));
    }

    /** 花芯と花弁の重複範囲を和集合として扱い、各Playerへ1回だけダメージを適用します。 */
    private void damageGranbalPetalBurst(
        @NotNull MobInstance boss,
        @NotNull PendingMechanic pending
    ) {
        List<Location> anchors = granbalPetalAnchors(pending);
        double radiusSquared = GRANBAL_PETAL_RADIUS * GRANBAL_PETAL_RADIUS;
        double searchRadius = GRANBAL_PETAL_OFFSET + GRANBAL_PETAL_RADIUS;
        for (Player player : nearbyManagedPlayers(pending.anchor(), searchRadius)) {
            Location playerLocation = player.getLocation();
            Location nearestAnchor = null;
            double nearestDistanceSquared = Double.MAX_VALUE;
            for (Location anchor : anchors) {
                double distanceSquared = horizontalDistanceSquared(playerLocation, anchor);
                if (distanceSquared < nearestDistanceSquared) {
                    nearestDistanceSquared = distanceSquared;
                    nearestAnchor = anchor;
                }
            }
            if (nearestAnchor == null || nearestDistanceSquared > radiusSquared) {
                continue;
            }
            damagePlayer(
                boss,
                player,
                AttackType.MAGIC,
                DamageElement.NONE,
                GRANBAL_PETAL_DAMAGE_RATIO
            );
            pushAway(player, nearestAnchor, GRANBAL_PETAL_PUSH_STRENGTH);
        }
    }

    /**
     * 管理対象Playerへ通常の命中判定でダメージを適用します。
     *
     * @param boss ダメージ発生元
     * @param player 被弾Player
     * @param attackType 攻撃種別
     * @param element ダメージ属性
     * @param ratio 攻撃倍率
     */
    private void damagePlayer(
        @NotNull MobInstance boss,
        @NotNull Player player,
        @NotNull AttackType attackType,
        @NotNull DamageElement element,
        double ratio
    ) {
        damagePlayer(boss, player, attackType, element, ratio, 0.0D);
    }

    /**
     * 管理対象Playerへ、一撃限定の命中補正を加えてダメージを適用します。
     * 命中補正は%ポイントとして命中率へ加算し、後続攻撃へ持ち越しません。
     *
     * @param boss ダメージ発生元
     * @param player 被弾Player
     * @param attackType 攻撃種別
     * @param element ダメージ属性
     * @param ratio 攻撃倍率
     * @param accuracyBonus この一撃だけ命中率へ加算する補正値（%ポイント）
     */
    private void damagePlayer(
        @NotNull MobInstance boss,
        @NotNull Player player,
        @NotNull AttackType attackType,
        @NotNull DamageElement element,
        double ratio,
        double accuracyBonus
    ) {
        AstEntity victim = damageService.resolveEntity(player);
        if (!victim.isPlayer()) {
            return;
        }
        if (accuracyBonus > 0.0D) {
            damageService.attackWithAccuracyBonus(
                AstEntity.mob(boss),
                victim,
                attackType,
                List.of(new DamageComponent(element, ratio)),
                DamageSource.SKILL,
                accuracyBonus
            );
            return;
        }
        damageService.attack(
                AstEntity.mob(boss),
                victim,
                attackType,
                List.of(new DamageComponent(element, ratio)),
                DamageSource.SKILL
        );
    }

    private void pushAway(@NotNull Player player, @NotNull Location center, double strength) {
        if (strength <= 0.0D) {
            return;
        }
        Vector push = player.getLocation().toVector().subtract(center.toVector()).setY(0.0D);
        if (push.lengthSquared() <= 0.001D) {
            push = new Vector(1.0D, 0.0D, 0.0D);
        }
        push.normalize().multiply(strength).setY(Math.min(0.55D, 0.2D + strength * 0.25D));
        player.setVelocity(player.getVelocity().add(push));
    }

    static boolean insideLine(
        @NotNull Location point,
        @NotNull Location origin,
        @NotNull Vector direction,
        double length,
        double width
    ) {
        Vector normalized = direction.clone().setY(0.0D);
        if (normalized.lengthSquared() <= 0.001D) {
            return false;
        }
        normalized.normalize();
        Vector offset = point.toVector().subtract(origin.toVector()).setY(0.0D);
        double projection = offset.dot(normalized);
        if (projection < 0.0D || projection > length) {
            return false;
        }
        Vector nearest = normalized.multiply(projection);
        return offset.subtract(nearest).lengthSquared() <= width * width;
    }

    private static double horizontalDistanceSquared(@NotNull Location left, @NotNull Location right) {
        double x = left.getX() - right.getX();
        double z = left.getZ() - right.getZ();
        return x * x + z * z;
    }

    /**
     * クノッカーの攻撃・鐘操作を、生存中の確定参加者へ限定します。
     * 管理者による直接召喚時だけ、現在の標的とそのパーティーを対象にします。
     *
     * @param boss 同期tickで処理中のクノッカー
     * @return 同じworldのスポーン地点から32m以内にいる戦闘可能な参加者
     */
    private @NotNull List<Player> knockerParticipants(@NotNull MobInstance boss) {
        Set<UUID> ids;
        if (bossChallengeService.isBossMob(boss.instanceId())) {
            ids = bossChallengeService.participantIdsForBossMob(boss.instanceId());
        } else {
            UUID targetId = boss.targetId();
            if (targetId == null) {
                return List.of();
            }
            Entity target = Bukkit.getEntity(targetId);
            var owner = target == null ? null : damageService.resolveEntity(target).combatOwner();
            if (owner == null) {
                return List.of();
            }
            UUID ownerId = owner.getBukkit().getUniqueId();
            Party party = partyService.findParty(ownerId);
            ids = party == null ? Set.of(ownerId) : Set.copyOf(party.members());
        }
        Location center = boss.spawnLocation();
        return ids.stream().map(Bukkit::getPlayer).filter(java.util.Objects::nonNull)
            .filter(player -> player.getWorld() == center.getWorld())
            .filter(player -> horizontalDistanceSquared(player.getLocation(), center) <= TARGET_RANGE * TARGET_RANGE)
            .filter(damageService::isMobCombatTarget)
            .filter(player -> player.getGameMode() != org.bukkit.GameMode.CREATIVE
                && player.getGameMode() != org.bukkit.GameMode.SPECTATOR)
            .toList();
    }

    /**
     * クノッカーとヴェスパーラへの攻撃を、同じ会場内でギミックに参加できる所有者へ限定します。
     * ペット・遅延攻撃も所有者の現在位置で判定し、環境や対象外からの攻撃を拒否します。
     *
     * @param attacker 共通戦闘の攻撃者。環境ダメージではnull
     * @param victim 共通戦闘の被弾者
     * @return 専用会場制約のないMobはtrue。対象ボスでは場内参加者または直接召喚の初撃だけtrue
     */
    public boolean canApplyCombatDamage(@Nullable AstEntity attacker, @NotNull AstEntity victim) {
        if (victim.isMob() && HorologiumEncounterController.BOSS_ID.equals(victim.mob().template().id())) {
            var owner = attacker == null ? null : attacker.combatOwner();
            if (owner == null || !damageService.isMobCombatTarget(owner.getBukkit())
                || owner.getBukkit().getGameMode() == org.bukkit.GameMode.CREATIVE
                || owner.getBukkit().getGameMode() == org.bukkit.GameMode.SPECTATOR
                || !HorologiumEncounterController.inside(owner.getBukkit().getLocation(), victim.mob().spawnLocation())) return false;
            MobInstance boss = victim.mob();
            if (!bossChallengeService.isBossMob(boss.instanceId()) && !dungeonService.isDungeonMob(boss.instanceId())) {
                horologiumDirectParticipants.computeIfAbsent(boss.instanceId(), ignored -> {
                    Party party = partyService.findParty(owner.getBukkit().getUniqueId());
                    return party == null ? Set.of(owner.getBukkit().getUniqueId()) : Set.copyOf(party.members());
                });
            }
            return horologiumParticipants(boss).contains(owner.getBukkit());
        }
        if (victim.isMob() && NyxeronEncounterController.BOSS_ID.equals(victim.mob().template().id())) {
            var owner = attacker == null ? null : attacker.combatOwner();
            if (owner == null || !damageService.isMobCombatTarget(owner.getBukkit())
                || owner.getBukkit().getGameMode() == org.bukkit.GameMode.CREATIVE
                || owner.getBukkit().getGameMode() == org.bukkit.GameMode.SPECTATOR
                || !NyxeronArena.inside(owner.getBukkit().getLocation(), victim.mob().spawnLocation())) return false;
            MobInstance boss = victim.mob();
            if (!bossChallengeService.isBossMob(boss.instanceId()) && !dungeonService.isDungeonMob(boss.instanceId())) {
                nyxeronDirectParticipants.computeIfAbsent(boss.instanceId(), ignored -> {
                    Party party = partyService.findParty(owner.getBukkit().getUniqueId());
                    return party == null ? Set.of(owner.getBukkit().getUniqueId()) : Set.copyOf(party.members());
                });
            }
            return nyxeronParticipants(boss).contains(owner.getBukkit());
        }
        if (victim.isMob() && AstraiosEncounterController.BOSS_ID.equals(victim.mob().template().id())) {
            var owner = attacker == null ? null : attacker.combatOwner();
            if (owner == null || !damageService.isMobCombatTarget(owner.getBukkit())
                || owner.getBukkit().getGameMode() == org.bukkit.GameMode.CREATIVE
                || owner.getBukkit().getGameMode() == org.bukkit.GameMode.SPECTATOR
                || !AstraiosArena.contains(owner.getBukkit().getLocation(), victim.mob().spawnLocation())) return false;
            MobInstance boss = victim.mob();
            if (!bossChallengeService.isBossMob(boss.instanceId()) && !dungeonService.isDungeonMob(boss.instanceId())) {
                astraiosDirectParticipants.computeIfAbsent(boss.instanceId(), ignored -> {
                    Party party = partyService.findParty(owner.getBukkit().getUniqueId());
                    return party == null ? Set.of(owner.getBukkit().getUniqueId()) : Set.copyOf(party.members());
                });
            }
            return astraiosParticipants(boss).contains(owner.getBukkit());
        }
        if (victim.isMob() && greatrootEncounterController.ownsAdd(victim.id())) {
            MobInstance ownerBoss = greatrootEncounterController.ownerForAdd(victim.id());
            var owner = attacker == null ? null : attacker.combatOwner();
            if (ownerBoss == null || owner == null || !greatrootParticipants(ownerBoss).contains(owner.getBukkit())) return false;
            return GreatrootArena.contains(victim.location(), ownerBoss.spawnLocation());
        }
        if (victim.isMob() && GreatrootEncounterController.BOSS_ID.equals(victim.mob().template().id())) {
            var owner = attacker == null ? null : attacker.combatOwner();
            if (owner == null || !GreatrootArena.contains(owner.getBukkit().getLocation(), victim.mob().spawnLocation())) return false;
            MobInstance boss = victim.mob();
            if (!dungeonService.isDungeonMob(boss.instanceId()) && !bossChallengeService.isBossMob(boss.instanceId())
                && (boss.state() == MobState.IDLE || boss.targetId() == null)) {
                return damageService.isMobCombatTarget(owner.getBukkit());
            }
            return greatrootParticipants(boss).contains(owner.getBukkit());
        }
        if (victim.isMob() && seleneaSupportController.ownsAdd(victim.id())) {
            MobInstance ownerBoss = seleneaSupportController.ownerForAdd(victim.id());
            var owner = attacker == null ? null : attacker.combatOwner();
            if (ownerBoss == null || owner == null || !seleneaEligible(ownerBoss, owner.getBukkit())) return false;
            if (!bossChallengeService.isBossMob(ownerBoss.instanceId())
                && !dungeonService.isDungeonMob(ownerBoss.instanceId())) {
                captureSeleneaParty(ownerBoss, owner.getBukkit());
            }
            return seleneaParticipants(ownerBoss).contains(owner.getBukkit());
        }
        if (victim.isMob() && SeleneaEncounterController.BOSS_ID.equals(victim.mob().template().id())) {
            var owner = attacker == null ? null : attacker.combatOwner();
            if (owner == null) return false;
            Player player = owner.getBukkit();
            MobInstance boss = victim.mob();
            if (!seleneaEligible(boss, player)) return false;
            boolean field = seleneaSupportController.isField(boss);
            if (!SeleneaArena.inAttackArena(player.getLocation(), boss.spawnLocation(),
                field ? SeleneaArena.FIELD_RADIUS : SeleneaArena.RADIUS, field)) {
                if (field && seleneaParticipants(boss).contains(player)) notifySeleneaAttackRange(player);
                return false;
            }
            if (!bossChallengeService.isBossMob(boss.instanceId()) && !dungeonService.isDungeonMob(boss.instanceId())) {
                captureSeleneaParty(boss, player);
            }
            return seleneaParticipants(boss).contains(player);
        }
        if (victim.isMob() && VesperalaEncounterController.BOSS_ID.equals(victim.mob().template().id())) {
            var owner = attacker == null ? null : attacker.combatOwner();
            if (owner == null) return false;
            Player player = owner.getBukkit();
            MobInstance boss = victim.mob();
            if (!damageService.isMobCombatTarget(player)
                || !VesperalaEncounterController.inArena(player.getLocation(), boss.spawnLocation())) return false;
            if (!dungeonService.isDungeonMob(boss.instanceId()) && !bossChallengeService.isBossMob(boss.instanceId())
                && (boss.state() == MobState.IDLE || boss.targetId() == null)) return true;
            return vesperalaParticipants(boss).contains(player);
        }
        if (!victim.isMob() || !KnockerEncounterController.BOSS_ID.equals(victim.mob().template().id())) {
            return true;
        }
        var owner = attacker == null ? null : attacker.combatOwner();
        if (owner == null) {
            return false;
        }
        Player player = owner.getBukkit();
        MobInstance boss = victim.mob();
        if (!damageService.isMobCombatTarget(player)
            || player.getGameMode() == org.bukkit.GameMode.CREATIVE
            || player.getGameMode() == org.bukkit.GameMode.SPECTATOR
            || !KnockerEncounterController.inArena(player.getLocation(), boss.spawnLocation())) {
            return false;
        }
        if (!bossChallengeService.isBossMob(boss.instanceId())
            && (boss.state() == MobState.IDLE || boss.targetId() == null)) {
            return true;
        }
        return knockerParticipants(boss).contains(player);
    }

    /** 中央壇の攻撃資格を、同一プレイヤーには二秒に一度だけ案内します。 */
    private void notifySeleneaAttackRange(@NotNull Player player) {
        UUID id = player.getUniqueId();
        if (seleneaRangeNoticeUntil.containsKey(id)) return;
        seleneaRangeNoticeUntil.put(id, clockTicks + 40L);
        io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService.getInstance()
            .send(player, PlayerMsgId.P_7687);
    }

    /**
     * 館主の対象をダンジョン・挑戦の確定参加者へ限定します。直接召喚では標的所有者のパーティーを使用します。
     * @param boss 同期処理中の館主
     * @return 同一worldの生存する戦闘可能な参加者
     */
    private @NotNull List<Player> vesperalaParticipants(@NotNull MobInstance boss) {
        if (dungeonService.isDungeonMob(boss.instanceId())) {
            return dungeonService.resolveMobRewardRecipients(boss.instanceId()).stream().map(AstPlayer::getBukkit)
                .filter(damageService::isMobCombatTarget).toList();
        }
        return knockerParticipants(boss);
    }

    /** 移動速度と拘束を考慮して、3秒の予告内で余裕を持って歩ける距離を返します。 */
    private int morgrasWalkingSteps(Player player) {
        if (!conditionService.canMove(damageService.resolveEntity(player))
            || bindCircleRuntimeService != null && bindCircleRuntimeService.isBound(player.getUniqueId())) return 0;
        var speed = player.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED);
        double ratio = speed == null ? 1.0D : speed.getValue() / 0.1D;
        return (int) Math.clamp(Math.floor(MorgrasRefugePlan.MAX_STEPS * ratio), 0, MorgrasRefugePlan.MAX_STEPS);
    }

    /** 胞子が届くのはモルグラスと同じ攻略部屋の参加者。直接召喚時は標的のパーティーを使います。 */
    private @NotNull List<Player> morgrasParticipants(@NotNull MobInstance boss) {
        if (!dungeonService.isDungeonMob(boss.instanceId())) return knockerParticipants(boss);
        return dungeonService.resolveMobRewardRecipients(boss.instanceId()).stream().map(AstPlayer::getBukkit)
            .filter(damageService::isMobCombatTarget)
            .filter(player -> player.getGameMode() != org.bukkit.GameMode.CREATIVE
                && player.getGameMode() != org.bukkit.GameMode.SPECTATOR)
            .filter(player -> dungeonService.canApplyCombatDamage(AstEntity.mob(boss), damageService.resolveEntity(player)))
            .toList();
    }

    /**
     * 根洞の確定参加者を攻略中のボス部屋へ限定します。直接召喚は既存の標的所有者・パーティー経路を使います。
     * @param boss 生存する根脈の心守
     * @return 同一会場にいる戦闘可能な参加者。終了中・別部屋・見学者は含みません
     */
    private @NotNull List<Player> greatrootParticipants(@NotNull MobInstance boss) {
        List<Player> candidates = dungeonService.isDungeonMob(boss.instanceId())
            ? dungeonService.resolveMobRewardRecipients(boss.instanceId()).stream().map(AstPlayer::getBukkit)
                .filter(player -> dungeonService.canApplyCombatDamage(
                    damageService.resolveEntity(player), AstEntity.mob(boss))).toList()
            : knockerParticipants(boss);
        return candidates.stream().filter(damageService::isMobCombatTarget)
            .filter(player -> player.getGameMode() != org.bukkit.GameMode.CREATIVE
                && player.getGameMode() != org.bukkit.GameMode.SPECTATOR)
            .filter(player -> GreatrootArena.contains(player.getLocation(), boss.spawnLocation())).toList();
    }

    /**
     * 時計盤の確定参加者を返します。場外へ出た参加者も表示・終了処理のため24mまで追跡します。
     * @param boss 所有個体
     * @return 見学者・死亡者・別worldを除いた参加者
     */
    private @NotNull List<Player> horologiumParticipants(@NotNull MobInstance boss) {
        Set<UUID> ids = bossChallengeService.isBossMob(boss.instanceId())
            ? bossChallengeService.participantIdsForBossMob(boss.instanceId())
            : dungeonService.isDungeonMob(boss.instanceId())
                ? dungeonService.resolveMobRewardRecipients(boss.instanceId()).stream()
                    .map(p -> p.getBukkit().getUniqueId()).collect(java.util.stream.Collectors.toSet())
                : horologiumDirectParticipants.getOrDefault(boss.instanceId(), Set.of());
        Location center = boss.spawnLocation();
        return ids.stream().map(Bukkit::getPlayer).filter(java.util.Objects::nonNull)
            .filter(damageService::isMobCombatTarget)
            .filter(p -> p.getGameMode() != org.bukkit.GameMode.CREATIVE && p.getGameMode() != org.bukkit.GameMode.SPECTATOR)
            .filter(p -> p.getWorld() == center.getWorld() && Math.abs(p.getY() - center.getY()) <= 6.0D
                && horizontalDistanceSquared(p.getLocation(), center) <= 24.0D * 24.0D)
            .filter(p -> !dungeonService.isDungeonMob(boss.instanceId())
                || dungeonService.canApplyCombatDamage(damageService.resolveEntity(p), AstEntity.mob(boss))).toList();
    }

    /**
     * 影輪の天球儀の確定参加者を返します。壁外への逸脱も表示回収のため44m・高さ±10mまで追跡します。
     * @param boss 所有個体
     * @return 生存する戦闘参加者。見学者・別world・別ダンジョン部屋は除外
     */
    private @NotNull List<Player> nyxeronParticipants(@NotNull MobInstance boss) {
        Set<UUID> ids = bossChallengeService.isBossMob(boss.instanceId())
            ? bossChallengeService.participantIdsForBossMob(boss.instanceId())
            : dungeonService.isDungeonMob(boss.instanceId())
                ? dungeonService.resolveMobRewardRecipients(boss.instanceId()).stream()
                    .map(p -> p.getBukkit().getUniqueId()).collect(java.util.stream.Collectors.toSet())
                : nyxeronDirectParticipants.getOrDefault(boss.instanceId(), Set.of());
        Location center = boss.spawnLocation();
        return ids.stream().map(Bukkit::getPlayer).filter(java.util.Objects::nonNull)
            .filter(damageService::isMobCombatTarget)
            .filter(p -> p.getGameMode() != org.bukkit.GameMode.CREATIVE && p.getGameMode() != org.bukkit.GameMode.SPECTATOR)
            .filter(p -> p.getWorld() == center.getWorld() && Math.abs(p.getY() - center.getY()) <= 10.0D
                && horizontalDistanceSquared(p.getLocation(), center) <= 44.0D * 44.0D)
            .filter(p -> !dungeonService.isDungeonMob(boss.instanceId())
                || dungeonService.canApplyCombatDamage(damageService.resolveEntity(p), AstEntity.mob(boss))).toList();
    }

    /**
     * 観測台の確定参加者を返します。場外への逃走者も境界判定のため40m・高さ±8mまで追跡します。
     * @param boss 所有個体
     * @return 生存する戦闘参加者。見学者・別world・別ダンジョン部屋は除外
     */
    private @NotNull List<Player> astraiosParticipants(@NotNull MobInstance boss) {
        Set<UUID> ids = bossChallengeService.isBossMob(boss.instanceId())
            ? bossChallengeService.participantIdsForBossMob(boss.instanceId())
            : dungeonService.isDungeonMob(boss.instanceId())
                ? dungeonService.resolveMobRewardRecipients(boss.instanceId()).stream()
                    .map(p -> p.getBukkit().getUniqueId()).collect(java.util.stream.Collectors.toSet())
                : astraiosDirectParticipants.getOrDefault(boss.instanceId(), Set.of());
        Location center = boss.spawnLocation();
        return ids.stream().map(Bukkit::getPlayer).filter(java.util.Objects::nonNull)
            .filter(damageService::isMobCombatTarget)
            .filter(p -> p.getGameMode() != org.bukkit.GameMode.CREATIVE && p.getGameMode() != org.bukkit.GameMode.SPECTATOR)
            .filter(p -> p.getWorld() == center.getWorld() && Math.abs(p.getY() - center.getY()) <= 8.0D
                && horizontalDistanceSquared(p.getLocation(), center) <= 40.0D * 40.0D)
            .filter(p -> !dungeonService.isDungeonMob(boss.instanceId())
                || dungeonService.canApplyCombatDamage(damageService.resolveEntity(p), AstEntity.mob(boss))).toList();
    }

    /**
     * セレネアの挑戦・ダンジョン確定参加者、または直接召喚の固定パーティーを返します。
     * @param boss 同期処理中の魔女
     * @return 通常会場では32m・高さ±3m、専用フィールドでは四方向の足場と跳躍を含む生存参加者
     */
    private @NotNull List<Player> seleneaParticipants(@NotNull MobInstance boss) {
        Set<UUID> ids;
        if (bossChallengeService.isBossMob(boss.instanceId())) {
            ids = bossChallengeService.participantIdsForBossMob(boss.instanceId());
        } else if (dungeonService.isDungeonMob(boss.instanceId())) {
            ids = dungeonService.resolveMobRewardRecipients(boss.instanceId()).stream()
                .map(player -> player.getBukkit().getUniqueId()).collect(java.util.stream.Collectors.toSet());
        } else {
            if (!seleneaDirectParticipants.containsKey(boss.instanceId()) && boss.targetId() != null) {
                Entity target = Bukkit.getEntity(boss.targetId());
                var owner = target == null ? null : damageService.resolveEntity(target).combatOwner();
                if (owner != null) captureSeleneaParty(boss, owner.getBukkit());
            }
            ids = seleneaDirectParticipants.getOrDefault(boss.instanceId(), Set.of());
        }
        return ids.stream().map(Bukkit::getPlayer).filter(java.util.Objects::nonNull)
            .filter(player -> seleneaEligible(boss, player)).toList();
    }

    /** @param boss 管理中の魔女 @return 一時的な死亡・場外移動を除外しない確定名簿の人数 */
    private int seleneaPartySize(@NotNull MobInstance boss) {
        if (bossChallengeService.isBossMob(boss.instanceId())) {
            return bossChallengeService.participantIdsForBossMob(boss.instanceId()).size();
        }
        if (dungeonService.isDungeonMob(boss.instanceId())) {
            return dungeonService.participantCountForMob(boss.instanceId());
        }
        return seleneaDirectParticipants.getOrDefault(boss.instanceId(), Set.of()).size();
    }

    /**
     * 直接召喚の最初の接敵時だけ、場内のパーティー最大6人を確定し共通HP補正を一度適用します。
     * 挑戦・ダンジョンの既存補正とは併用せず、途中の死亡・退出で最大HPを再計算しません。
     * @param boss 直接召喚された魔女
     * @param owner 初撃または標的の戦闘所有者
     */
    private void captureSeleneaParty(@NotNull MobInstance boss, @NotNull Player owner) {
        if (seleneaDirectParticipants.containsKey(boss.instanceId()) || !seleneaEligible(boss, owner)
            || !seleneaSupportController.isField(boss)
                && !SeleneaArena.inArena(owner.getLocation(), boss.spawnLocation())) return;
        Set<UUID> roster = new LinkedHashSet<>();
        roster.add(owner.getUniqueId());
        Party party = partyService.findParty(owner.getUniqueId());
        if (party != null) {
            party.members().stream().sorted().map(Bukkit::getPlayer).filter(java.util.Objects::nonNull)
                .filter(player -> seleneaEligible(boss, player))
                .filter(player -> seleneaSupportController.isField(boss)
                    || SeleneaArena.inArena(player.getLocation(), boss.spawnLocation()))
                .filter(player -> !player.getUniqueId().equals(owner.getUniqueId())).limit(5)
                .forEach(player -> roster.add(player.getUniqueId()));
        }
        seleneaDirectParticipants.put(boss.instanceId(), Set.copyOf(roster));
        BossMobScalingService.apply(boss, roster.size());
    }

    /** @return 見学・死亡を除き、通常会場の戦闘階または専用フィールドの足場・跳躍領域にいるならtrue */
    private boolean seleneaEligible(@NotNull MobInstance boss, @NotNull Player player) {
        return player.isOnline() && !player.isDead() && damageService.isMobCombatTarget(player)
            && player.getGameMode() != org.bukkit.GameMode.CREATIVE
            && player.getGameMode() != org.bukkit.GameMode.SPECTATOR
            && (seleneaSupportController.isField(boss)
                ? SeleneaArena.inFieldArena(player.getLocation(), boss.spawnLocation())
                : SeleneaArena.sameFloor(player.getLocation(), boss.spawnLocation())
                    && SeleneaArena.squared(player.getLocation(), boss.spawnLocation()) <= TARGET_RANGE * TARGET_RANGE);
    }

    private @NotNull List<Player> nearbyManagedPlayers(@NotNull Location center, double radius) {
        World world = center.getWorld();
        if (world == null) {
            return List.of();
        }
        double radiusSquared = radius * radius;
        return world.getPlayers().stream()
            .filter(Player::isValid)
            .filter(player -> horizontalDistanceSquared(player.getLocation(), center) <= radiusSquared)
            .filter(player -> AccountModeGuard.isGameplayPlayer(AstPlayerCache.get(player)))
            .filter(player -> damageService.resolveEntity(player).isPlayer())
            .toList();
    }

    /**
     * カロンの召喚を補正する人数を、挑戦・ダンジョンの確定参加者から解決します。
     *
     * @param boss 召喚を開始するカロン
     * @return 確定参加人数。直接召喚の場合は対象パーティー人数、対象未所属なら1
     */
    private int charonParticipantCount(@NotNull MobInstance boss) {
        int participantCount = bossChallengeService.participantCountForBossMob(boss.instanceId());
        if (participantCount > 0) {
            return participantCount;
        }
        participantCount = dungeonService.participantCountForMob(boss.instanceId());
        if (participantCount > 0) {
            return participantCount;
        }
        UUID targetId = boss.targetId();
        Party party = targetId == null ? null : partyService.findParty(targetId);
        return party == null ? 1 : party.size();
    }

    /**
     * 指定worldにいる有効な管理対象Playerを返します。
     *
     * @param center 対象worldを持つ基準地点
     * @return world内の管理対象Player
     */
    private @NotNull List<Player> managedPlayersInWorld(@NotNull Location center) {
        World world = center.getWorld();
        if (world == null) {
            return List.of();
        }
        return world.getPlayers().stream()
            .filter(Player::isValid)
            .filter(player -> AccountModeGuard.isGameplayPlayer(AstPlayerCache.get(player)))
            .filter(player -> damageService.resolveEntity(player).isPlayer())
            .toList();
    }

    private @NotNull Player nearestPlayer(@NotNull Location center, @NotNull List<Player> players) {
        Player nearest = players.getFirst();
        double nearestDistance = horizontalDistanceSquared(nearest.getLocation(), center);
        for (Player player : players.subList(1, players.size())) {
            double distance = horizontalDistanceSquared(player.getLocation(), center);
            if (distance < nearestDistance) {
                nearest = player;
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    private @NotNull Vector horizontalDirection(
        @NotNull Location origin,
        @NotNull Location target,
        @NotNull Vector fallback
    ) {
        Vector direction = target.toVector().subtract(origin.toVector()).setY(0.0D);
        if (direction.lengthSquared() <= 0.001D) {
            direction = fallback.clone().setY(0.0D);
        }
        if (direction.lengthSquared() <= 0.001D) {
            direction = new Vector(0.0D, 0.0D, 1.0D);
        }
        return direction.normalize();
    }

    /**
     * サンバードの安全圏境界を、同じ円周の上8層・下2層表示として1回の近傍閲覧者判定で表示します。
     *
     * @param center 安全圏の中心
     */
    private void renderSunbirdArenaBoundary(@NotNull Location center) {
        int layerCount = SUNBIRD_ARENA_BOUNDARY_UPPER_LAYER_COUNT
            + SUNBIRD_ARENA_BOUNDARY_LOWER_LAYER_COUNT;
        List<Location> locations = new ArrayList<>(
            SUNBIRD_ARENA_BOUNDARY_POINT_COUNT * layerCount
        );
        for (int layer = -SUNBIRD_ARENA_BOUNDARY_LOWER_LAYER_COUNT;
             layer < SUNBIRD_ARENA_BOUNDARY_UPPER_LAYER_COUNT;
             layer++) {
            Location layerCenter = center.clone().add(
                0.0D,
                layer * SUNBIRD_ARENA_BOUNDARY_LAYER_HEIGHT,
                0.0D
            );
            locations.addAll(
                randomizedCircleLocations(
                    layerCenter, SUNBIRD_ARENA_RADIUS, SUNBIRD_ARENA_BOUNDARY_POINT_COUNT
                )
            );
        }
        renderRange(center, locations, SharedParticleDefinitions.SUNBIRD_ARENA_BOUNDARY);
    }

    /**
     * バードメテオの安全円柱を共通の緑の輪郭とエンドロッド装飾で表示します。
     *
     * @param pending バードメテオ予兆
     */
    private void renderBirdMeteorTelegraph(@NotNull PendingMechanic pending) {
        BossParticleEffect.safeArea(particleDisplayService, pending.anchor(),
            birdMeteorSafeZoneParticleLocations(birdMeteorSafeZoneCenter(pending)));
    }

    /**
     * バードメテオの安全円柱中心を返します。
     *
     * @param pending バードメテオ予兆
     * @return 安全円柱の中心
     */
    private @NotNull Location birdMeteorSafeZoneCenter(@NotNull PendingMechanic pending) {
        BirdMeteorState state = birdMeteorStates.get(pending.bossInstanceId());
        return state == null ? pending.anchor().clone() : state.safeZoneCenter().clone();
    }

    /**
     * 安全円柱の上下円と側面の表示地点を作成します。
     *
     * @param center 安全円柱の中心
     * @return 共通安全表示の輪郭地点
     */
    static @NotNull List<Location> birdMeteorSafeZoneParticleLocations(@NotNull Location center) {
        List<Location> locations = new ArrayList<>(
            SUNBIRD_BIRD_METEOR_SAFE_RING_POINT_COUNT * SUNBIRD_BIRD_METEOR_SAFE_LAYER_COUNT
                + SUNBIRD_BIRD_METEOR_SAFE_VERTICAL_LINE_COUNT * 6
        );
        double ringHeight = Math.max(
            0.0D,
            SUNBIRD_BIRD_METEOR_SAFE_HEIGHT - 0.15D
        );
        for (int layer = 0; layer < SUNBIRD_BIRD_METEOR_SAFE_LAYER_COUNT; layer++) {
            double height = SUNBIRD_BIRD_METEOR_SAFE_LAYER_COUNT <= 1
                ? 0.0D
                : ringHeight * layer / (SUNBIRD_BIRD_METEOR_SAFE_LAYER_COUNT - 1);
            locations.addAll(circleLocations(center.clone().add(0.0D, height, 0.0D),
                SUNBIRD_BIRD_METEOR_SAFE_RADIUS, SUNBIRD_BIRD_METEOR_SAFE_RING_POINT_COUNT));
        }

        for (int index = 0; index < SUNBIRD_BIRD_METEOR_SAFE_VERTICAL_LINE_COUNT; index++) {
            double angle = Math.PI * 2.0D * index / SUNBIRD_BIRD_METEOR_SAFE_VERTICAL_LINE_COUNT;
            double x = Math.cos(angle) * SUNBIRD_BIRD_METEOR_SAFE_RADIUS;
            double z = Math.sin(angle) * SUNBIRD_BIRD_METEOR_SAFE_RADIUS;
            for (double height = 0.15D; height < SUNBIRD_BIRD_METEOR_SAFE_HEIGHT; height += LINE_PARTICLE_INTERVAL) {
                locations.add(center.clone().add(x, height, z));
            }
            locations.add(center.clone().add(x, SUNBIRD_BIRD_METEOR_SAFE_HEIGHT, z));
        }
        return List.copyOf(locations);
    }

    /**
     * 安全円柱を除く境界内へ、発動時の爆発パーティクル地点を作成します。
     *
     * @param arenaCenter 境界の中心
     * @param safeZoneCenter 安全円柱の中心
     * @return 爆発パーティクル表示地点
     */
    static @NotNull List<Location> birdMeteorExplosionParticleLocations(
        @NotNull Location arenaCenter,
        @NotNull Location safeZoneCenter
    ) {
        int gridRadius = (int) Math.ceil(SUNBIRD_ARENA_RADIUS / SUNBIRD_BIRD_METEOR_EXPLOSION_GRID_SPACING);
        double safeRadiusSquared = SUNBIRD_BIRD_METEOR_SAFE_RADIUS * SUNBIRD_BIRD_METEOR_SAFE_RADIUS;
        double arenaRadiusSquared = SUNBIRD_ARENA_RADIUS * SUNBIRD_ARENA_RADIUS;
        List<Location> locations = new ArrayList<>();
        for (int xIndex = -gridRadius; xIndex <= gridRadius; xIndex++) {
            double x = xIndex * SUNBIRD_BIRD_METEOR_EXPLOSION_GRID_SPACING;
            for (int zIndex = -gridRadius; zIndex <= gridRadius; zIndex++) {
                double z = zIndex * SUNBIRD_BIRD_METEOR_EXPLOSION_GRID_SPACING;
                if (x * x + z * z > arenaRadiusSquared) {
                    continue;
                }
                Location point = arenaCenter.clone().add(x, 0.15D, z);
                if (horizontalDistanceSquared(point, safeZoneCenter) <= safeRadiusSquared) {
                    continue;
                }
                locations.add(point);
            }
        }
        return List.copyOf(locations);
    }

    /**
     * 円形の攻撃範囲を1回の近傍閲覧者判定で表示します。
     *
     * @param center 円の中心
     * @param radius 円の半径
     * @param particle 表示する共通パーティクル定義
     * @param points 標準密度での円周上の表示地点数
     */
    private void renderCircle(
        @NotNull Location center,
        double radius,
        @NotNull SharedParticleDefinition particle,
        int points
    ) {
        renderRange(center, circleLocations(center, radius, points), particle);
    }

    /**
     * 円周へ送信するパーティクル地点を生成します。
     *
     * @param center 円の中心
     * @param radius 円の半径
     * @param points 標準密度での円周上の地点数
     * @return 中心から指定水平距離にある最大密度向け候補地点一覧
     */
    static @NotNull List<Location> circleLocations(
        @NotNull Location center,
        double radius,
        int points
    ) {
        int candidateCount = points * 2;
        List<Location> locations = new ArrayList<>(candidateCount);
        for (int index = 0; index < candidateCount; index++) {
            double angle = (Math.PI * 2.0D * index) / candidateCount;
            locations.add(center.clone().add(Math.cos(angle) * radius, 0.15D, Math.sin(angle) * radius));
        }
        return List.copyOf(locations);
    }

    /**
     * 円周上の各パーティクル地点へ、境界を視認しやすくする小さな位置揺らぎを加えます。
     *
     * @param center 円の中心
     * @param radius 円の半径
     * @param points 標準密度での円周上の地点数
     * @return 位置揺らぎを加えた地点一覧
     */
    private static @NotNull List<Location> randomizedCircleLocations(
        @NotNull Location center,
        double radius,
        int points
    ) {
        List<Location> locations = new ArrayList<>(circleLocations(center, radius, points));
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (Location location : locations) {
            location.add(
                random.nextDouble(-SUNBIRD_ARENA_BOUNDARY_HORIZONTAL_JITTER, SUNBIRD_ARENA_BOUNDARY_HORIZONTAL_JITTER),
                random.nextDouble(-SUNBIRD_ARENA_BOUNDARY_VERTICAL_JITTER, SUNBIRD_ARENA_BOUNDARY_VERTICAL_JITTER),
                random.nextDouble(-SUNBIRD_ARENA_BOUNDARY_HORIZONTAL_JITTER, SUNBIRD_ARENA_BOUNDARY_HORIZONTAL_JITTER)
            );
        }
        return List.copyOf(locations);
    }

    /**
     * 線形レーンの中央と両端を1回の近傍閲覧者判定で表示します。
     *
     * @param origin レーンの始点
     * @param direction レーンの向き
     * @param length レーンの長さ
     * @param halfWidth レーンの半幅
     * @param particle 表示する共通パーティクル定義
     */
    private void renderLane(
        @NotNull Location origin,
        @NotNull Vector direction,
        double length,
        double halfWidth,
        @NotNull SharedParticleDefinition particle
    ) {
        renderRange(origin, laneParticleLocations(origin, direction, length, halfWidth), particle);
    }

    /** レーンの中央と両端から、従来の代替パーティクル地点を求めます。 */
    private static List<Location> laneParticleLocations(Location origin, Vector direction, double length, double halfWidth) {
        Vector side = new Vector(-direction.getZ(), 0.0D, direction.getX()).normalize().multiply(halfWidth);
        List<Location> locations = new ArrayList<>();
        appendLine(locations, origin, direction, length);
        appendLine(locations, origin.clone().add(side), direction, length);
        appendLine(locations, origin.clone().subtract(side), direction, length);
        return locations;
    }

    /**
     * 壁で区切られた交差ルーンの4方向を1回の近傍閲覧者判定で表示します。
     *
     * @param origin 交差の中心
     * @param direction 基準となる向き
     * @param maximumLength 壁がない場合の各方向の安全な最大長
     * @param halfWidth 各方向の命中帯の半幅
     * @param particle 表示する共通パーティクル定義
     */
    private void renderCross(
        @NotNull Location origin,
        @NotNull Vector direction,
        double maximumLength,
        double halfWidth,
        @NotNull SharedParticleDefinition particle
    ) {
        renderRange(origin, crossParticleLocations(origin, direction, maximumLength, halfWidth), particle);
    }

    /**
     * 扇形の複数放射線と外周弧を1回の近傍閲覧者判定で表示します。
     *
     * @param origin 扇形の起点
     * @param direction 扇形の中心方向
     * @param length 扇形の長さ
     * @param angleDegrees 扇形の全角度
     * @param rayCount 境界を含む放射線の本数
     * @param particle 表示する共通パーティクル定義
     */
    private void renderCone(
        @NotNull Location origin,
        @NotNull Vector direction,
        double length,
        double angleDegrees,
        int rayCount,
        @NotNull SharedParticleDefinition particle
    ) {
        Vector centerDirection = direction.clone().setY(0.0D);
        if (centerDirection.lengthSquared() <= 0.001D) {
            return;
        }
        centerDirection.normalize();
        int boundedRayCount = Math.max(2, rayCount);
        double halfAngle = angleDegrees / 2.0D;
        List<Location> locations = new ArrayList<>();
        for (int index = 0; index < boundedRayCount; index++) {
            double progress = (double) index / (boundedRayCount - 1);
            double angle = -halfAngle + angleDegrees * progress;
            appendLine(
                locations,
                origin,
                centerDirection.clone().rotateAroundY(Math.toRadians(angle)),
                length
            );
        }
        int arcPointCount = Math.max(32, boundedRayCount * 6);
        for (int index = 0; index < arcPointCount; index++) {
            double progress = (double) index / (arcPointCount - 1);
            double angle = -halfAngle + angleDegrees * progress;
            locations.add(origin.clone().add(
                centerDirection.clone().rotateAroundY(Math.toRadians(angle)).multiply(length)
            ).add(0.0D, 0.15D, 0.0D));
        }
        renderRange(origin, locations, particle);
    }

    /**
     * 指定した線分上のパーティクル地点を追加します。
     *
     * @param locations 追加先の地点一覧
     * @param origin 線分の始点
     * @param direction 線分の向き
     * @param length 線分の長さ
     */
    private static void appendLine(
        @NotNull List<Location> locations,
        @NotNull Location origin,
        @NotNull Vector direction,
        double length
    ) {
        Vector step = direction.clone().setY(0.0D).normalize();
        for (double distance = 0.5D; distance <= length; distance += LINE_PARTICLE_INTERVAL) {
            locations.add(origin.clone().add(step.clone().multiply(distance)).add(0.0D, 0.15D, 0.0D));
        }
    }

    /**
     * 交差ルーンの中心線と命中帯境界のパーティクル地点を作成します。
     *
     * @param origin 交差の中心
     * @param direction 基準となる向き
     * @param maximumLength 壁がない場合の各方向の安全な最大長
     * @param halfWidth 各方向の命中帯の半幅
     * @return 中心線と両境界線を含む表示地点
     */
    static @NotNull List<Location> crossParticleLocations(
        @NotNull Location origin,
        @NotNull Vector direction,
        double maximumLength,
        double halfWidth
    ) {
        List<Location> locations = new ArrayList<>();
        for (LineSegment segment : resolveCrossSegments(origin, direction, maximumLength)) {
            Vector side = new Vector(-segment.direction().getZ(), 0.0D, segment.direction().getX())
                .normalize()
                .multiply(halfWidth);
            appendLine(locations, origin, segment.direction(), segment.length());
            appendLine(locations, origin.clone().add(side), segment.direction(), segment.length());
            appendLine(locations, origin.clone().subtract(side), segment.direction(), segment.length());
        }
        return List.copyOf(locations);
    }

    /**
     * 範囲内の閲覧者を一度だけ解決し、全地点へ共通パーティクルを送信します。
     *
     * @param center 閲覧者探索の中心
     * @param locations 表示地点
     * @param particle 表示する共通パーティクル定義
     */
    private void renderRange(
        @NotNull Location center,
        @NotNull List<Location> locations,
        @NotNull SharedParticleDefinition particle
    ) {
        particleDisplayService.spawnForNearbyViewers(center, locations, particle);
    }

    /**
     * 扇形の命中面全体へ最大密度向けの候補地点を作成します。
     *
     * @param origin 扇形の起点
     * @param direction 扇形の中心方向
     * @param length 扇形の長さ
     * @param angleDegrees 扇形の全角度
     * @param spacing 標準密度時に相当する格子間隔
     * @return 扇形内の候補地点
     */
    private static @NotNull List<Location> coneAreaParticleLocations(
        @NotNull Location origin,
        @NotNull Vector direction,
        double length,
        double angleDegrees,
        double spacing
    ) {
        Vector centerDirection = direction.clone().setY(0.0D);
        if (centerDirection.lengthSquared() <= 0.001D || length <= 0.0D || spacing <= 0.0D) {
            return List.of();
        }
        centerDirection.normalize();
        double candidateSpacing = spacing / Math.sqrt(2.0D);
        double angleRadians = Math.toRadians(angleDegrees);
        double halfAngle = angleDegrees / 2.0D;
        List<Location> locations = new ArrayList<>();
        for (double radius = candidateSpacing * 0.5D; radius <= length; radius += candidateSpacing) {
            int pointCount = Math.max(2, (int) Math.ceil(radius * angleRadians / candidateSpacing) + 1);
            for (int index = 0; index < pointCount; index++) {
                double progress = (double) index / (pointCount - 1);
                double angle = -halfAngle + angleDegrees * progress;
                locations.add(origin.clone().add(
                    centerDirection.clone().rotateAroundY(Math.toRadians(angle)).multiply(radius)
                ).add(0.0D, 0.25D, 0.0D));
            }
        }
        return List.copyOf(locations);
    }

    /**
     * 円形の命中面全体へ最大密度向けの格子候補地点を作成します。
     *
     * @param center 円形の中心
     * @param radius 円形の半径
     * @param spacing 標準密度時に相当する格子間隔
     * @return 円内の候補地点
     */
    private static @NotNull List<Location> circleAreaParticleLocations(
        @NotNull Location center,
        double radius,
        double spacing
    ) {
        if (radius <= 0.0D || spacing <= 0.0D) {
            return List.of();
        }
        double radiusSquared = radius * radius;
        double candidateSpacing = spacing / Math.sqrt(2.0D);
        List<Location> locations = new ArrayList<>();
        for (double x = -radius; x <= radius; x += candidateSpacing) {
            for (double z = -radius; z <= radius; z += candidateSpacing) {
                if (x * x + z * z > radiusSquared) {
                    continue;
                }
                locations.add(center.clone().add(x, 0.25D, z));
            }
        }
        return List.copyOf(locations);
    }

    /** 花芯と6枚の花弁の命中面を、重なりを許容した一つの表示地点一覧へまとめます。 */
    private @NotNull List<Location> granbalPetalImpactLocations(@NotNull PendingMechanic pending) {
        List<Location> locations = new ArrayList<>();
        for (Location anchor : granbalPetalAnchors(pending)) {
            locations.addAll(circleAreaParticleLocations(
                anchor,
                GRANBAL_PETAL_RADIUS,
                GRANBAL_IMPACT_PARTICLE_SPACING
            ));
        }
        return List.copyOf(locations);
    }

    /**
     * 予兆が完了した瞬間に、実際に攻撃する範囲をパーティクルで再表示します。
     *
     * @param pending 発動するギミックの予兆情報
     */
    private void renderImpact(@NotNull PendingMechanic pending) {
        renderTelegraph(pending);
        renderSunbirdPackImpact(pending);
        switch (pending.mechanic()) {
            case COLOSSUS_QUAKE -> renderCircle(
                pending.anchor(), 4.5D, SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION, 28
            );
            case COLOSSUS_RUNE_LANES -> renderCross(
                pending.anchor(), pending.direction(), COLOSSUS_RUNE_LANES_MAX_LENGTH,
                COLOSSUS_RUNE_LANES_HALF_WIDTH, SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION
            );
            case COLOSSUS_COLLAPSE -> {
                renderCircle(pending.anchor(), 2.8D, SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION, 20);
                renderCircle(pending.anchor(), 7.0D, SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION, 36);
            }
            case ALDA_RUIN_SHOCKWAVE -> renderCross(
                pending.anchor(), pending.direction(), ALDA_SHOCKWAVE_MAX_LENGTH,
                ALDA_SHOCKWAVE_HALF_WIDTH, SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION
            );
            case ALDA_PRIMORDIAL_COLLAPSE, ALDA_PRIMORDIAL_COLLAPSE_FOLLOW_UP -> {
                renderCircle(
                    pending.anchor(), ALDA_COLLAPSE_INNER_RADIUS,
                    SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION, 24
                );
                renderCircle(
                    pending.anchor(), ALDA_COLLAPSE_OUTER_RADIUS,
                    SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION, 44
                );
            }
            case GRANBAL_ROOT_FAN -> renderRange(
                pending.anchor(),
                coneAreaParticleLocations(
                    pending.anchor(), pending.direction(), GRANBAL_ROOT_FAN_LENGTH,
                    GRANBAL_ROOT_FAN_ANGLE_DEGREES, GRANBAL_IMPACT_PARTICLE_SPACING
                ),
                SharedParticleDefinitions.MOB_GRANBAL_IMPACT
            );
            case GRANBAL_PETAL_BURST -> renderRange(
                pending.anchor(),
                granbalPetalImpactLocations(pending),
                SharedParticleDefinitions.MOB_GRANBAL_IMPACT
            );
            case CHARON_RIVER -> renderCharonRiver(pending, SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION);
            case CHARON_TOLL, CHARON_TOLL_ECHO -> renderCharonToll(pending,
                SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION);
            case CHARON_LANTERN -> {
                renderCircle(
                    pending.anchor(), CHARON_LANTERN_DANGER_RADIUS,
                    SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION, 96
                );
                renderCircle(
                    pending.anchor(), CHARON_LANTERN_SAFE_RADIUS,
                    SharedParticleDefinitions.BOSS_MECHANIC_SOUL_FIRE, 28
                );
            }
            case SUNBIRD_SOLAR_FLARE -> renderCircle(
                pending.anchor(), SUNBIRD_FLARE_RADIUS, SharedParticleDefinitions.SUNBIRD_SOLAR_IMPACT, 32
            );
            case SUNBIRD_SUNSTRIKE -> {
                renderCircle(pending.anchor(), SUNBIRD_SUNSTRIKE_RADIUS, SharedParticleDefinitions.SUNBIRD_SOLAR_IMPACT, 24);
                renderRange(
                    pending.anchor(),
                    List.of(pending.anchor().clone().add(0.0D, 1.0D, 0.0D)),
                    SharedParticleDefinitions.SUNBIRD_SOLAR_FLASH
                );
            }
            case SUNBIRD_SOLAR_BEAM -> renderLane(
                pending.anchor(), pending.direction(), SUNBIRD_BEAM_LENGTH, SUNBIRD_BEAM_HALF_WIDTH,
                SharedParticleDefinitions.SUNBIRD_SOLAR_IMPACT
            );
            case SUNBIRD_SOLAR_NOVA -> {
                renderCircle(
                    pending.anchor(), SUNBIRD_NOVA_RADIUS, SharedParticleDefinitions.SUNBIRD_SOLAR_IMPACT,
                    SUNBIRD_NOVA_OUTER_RING_POINT_COUNT
                );
                renderRange(
                    pending.anchor(),
                    List.of(pending.anchor().clone().add(0.0D, 2.0D, 0.0D)),
                    SharedParticleDefinitions.SUNBIRD_SOLAR_FLASH
                );
            }
            case SUNBIRD_BIRD_METEOR -> {
                renderRange(
                    pending.anchor(),
                    birdMeteorExplosionParticleLocations(pending.anchor(), birdMeteorSafeZoneCenter(pending)),
                    SharedParticleDefinitions.BOSS_MECHANIC_EXPLOSION
                );
                renderRange(
                    pending.anchor(),
                    List.of(birdMeteorSafeZoneCenter(pending).add(0.0D, SUNBIRD_BIRD_METEOR_SAFE_HEIGHT, 0.0D)),
                    SharedParticleDefinitions.SUNBIRD_SOLAR_FLASH
                );
            }
            case SUNBIRD_RETURN_TACKLE -> renderLane(
                pending.anchor(), pending.direction(), pending.travelDistance(), SUNBIRD_TACKLE_HALF_WIDTH,
                SharedParticleDefinitions.SUNBIRD_SOLAR_IMPACT
            );
        }
        renderDamageArea(pending);
    }

    /** 発動したギミックの実際の水平命中面へ、最大96地点の爆発を一括表示します。 */
    private void renderDamageArea(@NotNull PendingMechanic pending) {
        if (pending.mechanic() == BossMechanicProfile.Mechanic.CHARON_TOLL
            || pending.mechanic() == BossMechanicProfile.Mechanic.CHARON_TOLL_ECHO) {
            particleDisplayService.spawnForNearbyViewers(charonTollDamageLocations(pending),
                SharedParticleDefinitions.BOSS_DAMAGE_AREA_EXPLOSION);
            return;
        }
        Location center = pending.anchor();
        List<Location> locations = switch (pending.mechanic()) {
            case COLOSSUS_QUAKE -> circleDamageLocations(center, 0.0D, 4.5D);
            case COLOSSUS_COLLAPSE -> circleDamageLocations(center, 2.8D, 7.0D);
            case ALDA_PRIMORDIAL_COLLAPSE, ALDA_PRIMORDIAL_COLLAPSE_FOLLOW_UP ->
                circleDamageLocations(center, ALDA_COLLAPSE_INNER_RADIUS, ALDA_COLLAPSE_OUTER_RADIUS);
            case CHARON_TOLL, CHARON_TOLL_ECHO -> charonTollDamageLocations(pending);
            case CHARON_LANTERN -> BossDamageAreaEffect.sampleArea(
                center, CHARON_LANTERN_DANGER_RADIUS, 1.5D,
                point -> horizontalDistanceSquared(point, center)
                    > CHARON_LANTERN_SAFE_RADIUS * CHARON_LANTERN_SAFE_RADIUS
                    && horizontalDistanceSquared(point, center)
                    <= CHARON_LANTERN_DANGER_RADIUS * CHARON_LANTERN_DANGER_RADIUS
            );
            case SUNBIRD_SOLAR_FLARE -> circleDamageLocations(center, 0.0D, SUNBIRD_FLARE_RADIUS);
            case SUNBIRD_SUNSTRIKE -> circleDamageLocations(center, 0.0D, SUNBIRD_SUNSTRIKE_RADIUS);
            case SUNBIRD_SOLAR_NOVA -> circleDamageLocations(center, 0.0D, SUNBIRD_NOVA_RADIUS);
            case COLOSSUS_RUNE_LANES -> crossDamageLocations(
                center, pending.direction(), COLOSSUS_RUNE_LANES_MAX_LENGTH, COLOSSUS_RUNE_LANES_HALF_WIDTH
            );
            case ALDA_RUIN_SHOCKWAVE -> crossDamageLocations(
                center, pending.direction(), ALDA_SHOCKWAVE_MAX_LENGTH, ALDA_SHOCKWAVE_HALF_WIDTH
            );
            case CHARON_RIVER -> charonRiverDamageLocations(pending);
            case SUNBIRD_SOLAR_BEAM -> lineDamageLocations(
                center, pending.direction(), SUNBIRD_BEAM_LENGTH, SUNBIRD_BEAM_HALF_WIDTH
            );
            case SUNBIRD_RETURN_TACKLE -> lineDamageLocations(
                center, pending.direction(), pending.travelDistance(), SUNBIRD_TACKLE_HALF_WIDTH
            );
            case GRANBAL_ROOT_FAN -> BossDamageAreaEffect.sampleArea(
                center, GRANBAL_ROOT_FAN_LENGTH, 1.3D,
                point -> insideCone(point, center, pending.direction(),
                    GRANBAL_ROOT_FAN_LENGTH, GRANBAL_ROOT_FAN_ANGLE_DEGREES)
            );
            case GRANBAL_PETAL_BURST -> BossDamageAreaEffect.limit(granbalPetalImpactLocations(pending));
            case SUNBIRD_BIRD_METEOR -> BossDamageAreaEffect.limit(
                birdMeteorExplosionParticleLocations(center, birdMeteorSafeZoneCenter(pending))
            );
        };
        renderRange(center, locations, SharedParticleDefinitions.BOSS_DAMAGE_AREA_EXPLOSION);
    }

    /** 円・環のダメージ判定と同じ水平距離へ表示地点を配置します。 */
    private static @NotNull List<Location> circleDamageLocations(
        @NotNull Location center, double innerRadius, double outerRadius
    ) {
        double innerSquared = innerRadius * innerRadius;
        double outerSquared = outerRadius * outerRadius;
        return BossDamageAreaEffect.sampleArea(center, outerRadius, 1.5D, point -> {
            double distanceSquared = horizontalDistanceSquared(point, center);
            return distanceSquared >= innerSquared && distanceSquared <= outerSquared;
        });
    }

    /** 線形攻撃の命中判定を使って表示地点を配置します。 */
    private static @NotNull List<Location> lineDamageLocations(
        @NotNull Location origin, @NotNull Vector direction, double length, double halfWidth
    ) {
        return BossDamageAreaEffect.sampleArea(origin, length + halfWidth, 1.2D,
            point -> insideLine(point, origin, direction, length, halfWidth));
    }

    /** 壁で切られた四方向の命中線分内だけへ表示地点を配置します。 */
    private static @NotNull List<Location> crossDamageLocations(
        @NotNull Location origin, @NotNull Vector direction, double length, double halfWidth
    ) {
        List<LineSegment> segments = resolveCrossSegments(origin, direction, length);
        return BossDamageAreaEffect.sampleArea(origin, length + halfWidth, 1.2D,
            point -> segments.stream().anyMatch(segment -> insideLine(
                point, origin, segment.direction(), segment.length(), halfWidth
            )));
    }

    /**
     * 必殺技の詠唱中だけ、太陽儀式を表す BlockDisplay を生成します。
     *
     * @param center 儀式中心
     * @param displayCount 生成する表示 Entity 数
     * @return 生成した表示 Entity の UUID
     */
    private @NotNull List<UUID> spawnSunbirdRitualDisplays(@NotNull Location center, int displayCount) {
        World world = center.getWorld();
        if (world == null) {
            return List.of();
        }
        List<UUID> displayIds = new ArrayList<>(displayCount);
        for (int index = 0; index < displayCount; index++) {
            double angle = Math.PI * 2.0D * index / displayCount;
            Location spawn = center.clone().add(Math.cos(angle) * 6.0D, 0.8D, Math.sin(angle) * 6.0D);
            BlockDisplay display = world.spawn(spawn, BlockDisplay.class, entity -> {
                entity.setPersistent(false);
                entity.setInvulnerable(true);
                entity.setGravity(false);
                entity.setBlock(Material.GOLD_BLOCK.createBlockData());
                entity.setBrightness(new Display.Brightness(15, 15));
                entity.setViewRange(48.0F);
                entity.setDisplayWidth(1.0F);
                entity.setDisplayHeight(1.0F);
                entity.setTeleportDuration((int) TICK_PERIOD);
                entity.setTransformation(new Transformation(
                    new Vector3f(-0.4F, -0.4F, -0.4F),
                    new Quaternionf(),
                    new Vector3f(0.8F, 0.8F, 0.8F),
                    new Quaternionf()
                ));
            });
            displayIds.add(display.getUniqueId());
        }
        return List.copyOf(displayIds);
    }

    private void animateSunbirdRitualDisplays(@NotNull PendingMechanic pending) {
        animateSunbirdRitualDisplays(pending, SUNBIRD_NOVA_TELEGRAPH_TICKS);
    }

    /**
     * 指定した詠唱時間に対する進行度で、太陽儀式Displayを回転・収束させます。
     *
     * @param pending 対象予兆
     * @param telegraphTicks 詠唱全体のtick数
     */
    private void animateSunbirdRitualDisplays(
        @NotNull PendingMechanic pending,
        long telegraphTicks
    ) {
        long remainingTicks = Math.max(0L, pending.executeAtTick() - clockTicks);
        double progress = 1.0D - Math.clamp(
            (double) remainingTicks / telegraphTicks,
            0.0D,
            1.0D
        );
        double radius = 6.0D - progress * 2.5D;
        int displayCount = pending.displayEntityIds().size();
        for (int index = 0; index < pending.displayEntityIds().size(); index++) {
            Entity entity = Bukkit.getEntity(pending.displayEntityIds().get(index));
            if (!(entity instanceof BlockDisplay display) || !display.isValid()) {
                continue;
            }
            double angle = Math.PI * 2.0D * index / displayCount + progress * Math.PI * 2.0D;
            Location target = pending.anchor().clone().add(
                Math.cos(angle) * radius,
                0.8D + progress * 2.2D,
                Math.sin(angle) * radius
            );
            display.teleport(target);
        }
    }

    /** 予兆が所有する表示Entityと通常魂灯のBossBarを完了・中断時に回収します。 */
    private void removePendingVisuals(@NotNull PendingMechanic pending) {
        List<Effect> warning = sunbirdWarnings.remove(pending);
        if (warning != null) warning.forEach(Effect::remove);
        if (pending.mechanic() == BossMechanicProfile.Mechanic.CHARON_LANTERN) {
            BossBar bar = charonLanternBars.remove(pending.bossInstanceId());
            if (bar != null) {
                bar.setProgress(0.0D);
                bar.removeAll();
                bar.setVisible(false);
            }
        }
        for (UUID entityId : pending.displayEntityIds()) {
            Entity entity = Bukkit.getEntity(entityId);
            if (entity != null) {
                entity.remove();
            }
        }
    }

    /**
     * 専用行動として通常AIを停止したギミックの完了・中断時に状態を解放します。
     *
     * @param pending 完了または中断したギミック
     */
    private void releaseScriptedAction(@NotNull PendingMechanic pending) {
        if (pending.mechanic() != BossMechanicProfile.Mechanic.SUNBIRD_SOLAR_NOVA
            && pending.mechanic() != BossMechanicProfile.Mechanic.SUNBIRD_BIRD_METEOR
            && pending.mechanic() != BossMechanicProfile.Mechanic.SUNBIRD_RETURN_TACKLE
            && pending.mechanic() != BossMechanicProfile.Mechanic.CHARON_LANTERN) {
            return;
        }
        MobInstance boss = mobService.getInstance(pending.bossInstanceId());
        if (pending.mechanic() == BossMechanicProfile.Mechanic.SUNBIRD_BIRD_METEOR) {
            finishBirdMeteor(pending.bossInstanceId());
        }
        BossRuntime runtime = runtimes.get(pending.bossInstanceId());
        if (boss != null && (runtime == null || runtime.recoveryUntilTick <= clockTicks)) {
            boss.scriptedAction(false);
        }
    }

    /**
     * 追跡と有効な対象が残る間だけ、カロンの予兆を継続します。
     *
     * @param boss カロンのMob個体
     * @param entity Bukkit実体
     * @return 対象が同じworldの管理対象Playerとして有効ならtrue
     */
    private boolean isCharonEngaged(@NotNull MobInstance boss, @NotNull Entity entity) {
        if (boss.state() != MobState.AGGRO && boss.state() != MobState.COMBAT) {
            return false;
        }
        UUID targetId = boss.targetId();
        if (targetId == null) {
            return false;
        }
        Player target = Bukkit.getPlayer(targetId);
        return target != null && target.isValid() && target.getWorld() == entity.getWorld()
            && nearbyManagedPlayers(entity.getLocation(), TARGET_RANGE).contains(target);
    }

    /**
     * 魂灯後の攻撃停止を解除し、Mob AIへ制御を戻します。
     *
     * @param runtime カロンの実行状態
     */
    private void clearCharonRecovery(@NotNull BossRuntime runtime) {
        runtime.recoveryUntilTick = 0L;
        MobInstance boss = mobService.getInstance(runtime.bossInstanceId);
        if (boss != null && BossMechanicProfile.CHARON_FERRYMAN.equals(boss.template().id())) {
            boss.scriptedAction(false);
        }
    }

    private void removePendingForBoss(@NotNull UUID bossInstanceId) {
        Iterator<PendingMechanic> iterator = pendingMechanics.iterator();
        while (iterator.hasNext()) {
            PendingMechanic pending = iterator.next();
            if (!pending.bossInstanceId().equals(bossInstanceId)) {
                continue;
            }
            removePendingVisuals(pending);
            releaseScriptedAction(pending);
            iterator.remove();
        }
        iterator = deferredPendingMechanics.iterator();
        while (iterator.hasNext()) {
            PendingMechanic pending = iterator.next();
            if (!pending.bossInstanceId().equals(bossInstanceId)) {
                continue;
            }
            removePendingVisuals(pending);
            releaseScriptedAction(pending);
            iterator.remove();
        }
        finishBirdMeteor(bossInstanceId);
    }

    /**
     * 交差ルーンの各腕を、壁との衝突または指定上限までの線分へ解決します。
     *
     * @param origin 交差の中心
     * @param direction 基準となる向き
     * @param maximumLength 壁がない場合の各方向の最大長
     * @return 前後左右の攻撃線分
     */
    private static @NotNull List<LineSegment> resolveCrossSegments(
        @NotNull Location origin,
        @NotNull Vector direction,
        double maximumLength
    ) {
        Vector forward = direction.clone().setY(0.0D).normalize();
        Vector side = new Vector(-forward.getZ(), 0.0D, forward.getX());
        Vector backward = forward.clone().multiply(-1.0D);
        Vector oppositeSide = side.clone().multiply(-1.0D);
        return List.of(
            new LineSegment(forward, wallLimitedLength(origin, forward, maximumLength)),
            new LineSegment(backward, wallLimitedLength(origin, backward, maximumLength)),
            new LineSegment(side, wallLimitedLength(origin, side, maximumLength)),
            new LineSegment(oppositeSide, wallLimitedLength(origin, oppositeSide, maximumLength))
        );
    }

    /**
     * 指定方向の壁までの長さを、必ず指定上限以内で返します。
     *
     * @param origin 探索の始点
     * @param direction 探索方向
     * @param maximumLength 呼び出し側が要求する最大長（交差ルーンの安全上限以内へ丸める）
     * @return 壁がない場合は上限、壁がある場合は衝突地点までの長さ
     */
    static double wallLimitedLength(
        @NotNull Location origin,
        @NotNull Vector direction,
        double maximumLength
    ) {
        double boundedLength = cappedCrossArmLength(maximumLength, maximumLength);
        World world = origin.getWorld();
        Vector normalized = direction.clone().setY(0.0D);
        if (world == null || boundedLength <= 0.0D || normalized.lengthSquared() <= 0.001D) {
            return boundedLength;
        }
        normalized.normalize();
        RayTraceResult hit = world.rayTraceBlocks(
            origin,
            normalized,
            boundedLength,
            FluidCollisionMode.NEVER,
            true
        );
        if (hit == null || hit.getHitPosition() == null) {
            return boundedLength;
        }
        return cappedCrossArmLength(maximumLength, origin.toVector().distance(hit.getHitPosition()));
    }

    /**
     * 交差ルーンの壁までの距離を、安全上限の範囲へ丸めます。
     *
     * @param maximumLength 呼び出し側が要求する最大長
     * @param collisionDistance 壁との衝突地点までの距離
     * @return 0以上かつ交差ルーンの安全上限以下の有効長
     */
    static double cappedCrossArmLength(double maximumLength, double collisionDistance) {
        double boundedLength = Math.clamp(maximumLength, 0.0D, COLOSSUS_RUNE_LANES_MAX_LENGTH);
        return Math.clamp(collisionDistance, 0.0D, boundedLength);
    }

    private void breakCrater(@NotNull MobInstance boss, @NotNull Location center, double radius) {
        if (!mayBreakTerrain(boss, center)) {
            return;
        }
        int removed = 0;
        int blockRadius = (int) Math.ceil(radius);
        int y = Math.max(center.getWorld().getMinHeight(), center.getBlockY() - 1);
        for (int x = -blockRadius; x <= blockRadius && removed < BossTerrainPolicy.MAX_BLOCKS_PER_MECHANIC; x++) {
            for (int z = -blockRadius; z <= blockRadius && removed < BossTerrainPolicy.MAX_BLOCKS_PER_MECHANIC; z++) {
                if (x * x + z * z > radius * radius) {
                    continue;
                }
                removed += breakBlock(center.getWorld().getBlockAt(center.getBlockX() + x, y, center.getBlockZ() + z));
            }
        }
    }

    private void breakRing(
        @NotNull MobInstance boss,
        @NotNull Location center,
        double innerRadius,
        double outerRadius
    ) {
        if (!mayBreakTerrain(boss, center)) {
            return;
        }
        int removed = 0;
        int radius = (int) Math.ceil(outerRadius);
        int y = Math.max(center.getWorld().getMinHeight(), center.getBlockY() - 1);
        double innerSquared = innerRadius * innerRadius;
        double outerSquared = outerRadius * outerRadius;
        for (int x = -radius; x <= radius && removed < BossTerrainPolicy.MAX_BLOCKS_PER_MECHANIC; x++) {
            for (int z = -radius; z <= radius && removed < BossTerrainPolicy.MAX_BLOCKS_PER_MECHANIC; z++) {
                double distanceSquared = x * x + z * z;
                if (distanceSquared < innerSquared || distanceSquared > outerSquared) {
                    continue;
                }
                removed += breakBlock(center.getWorld().getBlockAt(center.getBlockX() + x, y, center.getBlockZ() + z));
            }
        }
    }

    private void breakFissure(
        @NotNull MobInstance boss,
        @NotNull Location origin,
        @NotNull Vector direction,
        double length
    ) {
        if (!mayBreakTerrain(boss, origin)) {
            return;
        }
        Vector forward = direction.clone().setY(0.0D).normalize();
        Vector side = new Vector(-forward.getZ(), 0.0D, forward.getX());
        int removed = 0;
        int y = Math.max(origin.getWorld().getMinHeight(), origin.getBlockY() - 1);
        for (double distance = 1.0D; distance <= length && removed < BossTerrainPolicy.MAX_BLOCKS_PER_MECHANIC; distance += 1.0D) {
            for (int width = -1; width <= 1 && removed < BossTerrainPolicy.MAX_BLOCKS_PER_MECHANIC; width++) {
                Vector offset = forward.clone().multiply(distance).add(side.clone().multiply(width));
                Block block = origin.getWorld().getBlockAt(
                    (int) Math.floor(origin.getX() + offset.getX()),
                    y,
                    (int) Math.floor(origin.getZ() + offset.getZ())
                );
                removed += breakBlock(block);
            }
        }
    }

    private boolean mayBreakTerrain(@NotNull MobInstance boss, @NotNull Location location) {
        World world = location.getWorld();
        return world != null && BossTerrainPolicy.mayBreak(
            boss.template().id(),
            dungeonService.isDungeonWorld(world)
        );
    }

    private int breakBlock(@NotNull Block block) {
        Material material = block.getType();
        if (!BossTerrainPolicy.isBreakable(material)) {
            return 0;
        }
        block.setType(Material.AIR, false);
        return 1;
    }

    /**
     * 方向と壁で制限済みの長さを持つ、交差ルーンの一方向分の線分です。
     */
    private record LineSegment(@NotNull Vector direction, double length) {
        private LineSegment {
            direction = direction.clone().setY(0.0D).normalize();
            length = Math.max(0.0D, length);
        }
    }

    private static final class BossRuntime {
        private final UUID bossInstanceId;
        private int phase;
        private int actionIndex;
        private long nextActionTick;
        private long nextTeleportTick;
        private long nextArenaPulseTick;
        private int teleportIndex;
        private boolean summonsTriggered;
        private boolean finalPhaseTriggered;
        private double observedShield;
        private long exposureUntilTick;
        private long recoveryUntilTick;
        private boolean exposureWasGlowing;
        private List<UUID> exposureDisplayEntityIds = List.of();
        private final Set<UUID> summonedMobIds = new LinkedHashSet<>();

        private BossRuntime(
            @NotNull UUID bossInstanceId,
            int phase,
            long nextActionTick,
            long nextTeleportTick,
            long nextArenaPulseTick,
            double observedShield
        ) {
            this.bossInstanceId = bossInstanceId;
            this.phase = phase;
            this.nextActionTick = nextActionTick;
            this.nextTeleportTick = nextTeleportTick;
            this.nextArenaPulseTick = nextArenaPulseTick;
            this.observedShield = Math.max(0.0D, observedShield);
        }
    }

    private record BirdMeteorState(
        @NotNull Location safeZoneCenter,
        @NotNull BossBar bossBar
    ) {
        private BirdMeteorState {
            safeZoneCenter = safeZoneCenter.clone();
        }
    }

    private record BirdMeteorChargeState(
        @NotNull Location arenaCenter,
        @NotNull Location chargeLocation,
        long finishTick
    ) {
        private BirdMeteorChargeState {
            arenaCenter = arenaCenter.clone();
            chargeLocation = chargeLocation.clone();
        }
    }

    private record PendingMechanic(
        @NotNull UUID bossInstanceId,
        @NotNull BossMechanicProfile.Mechanic mechanic,
        @NotNull Location anchor,
        @NotNull Vector direction,
        long executeAtTick,
        @NotNull List<UUID> displayEntityIds,
        @Nullable Location destination,
        @NotNull List<Location> additionalAnchors
    ) {
        private PendingMechanic {
            anchor = anchor.clone();
            direction = direction.clone().setY(0.0D).normalize();
            displayEntityIds = List.copyOf(displayEntityIds);
            destination = destination == null ? null : destination.clone();
            additionalAnchors = additionalAnchors.stream().map(Location::clone).toList();
        }

        private double travelDistance() {
            if (destination == null) {
                return 0.0D;
            }
            double x = destination.getX() - anchor.getX();
            double z = destination.getZ() - anchor.getZ();
            return Math.sqrt(x * x + z * z);
        }
    }
}
