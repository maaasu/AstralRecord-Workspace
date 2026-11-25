package io.github.maaasu.astralRecord.feature.dungeon.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.resourcepack.service.GameplaySound;
import io.github.maaasu.astralRecord.feature.account.service.AccountDisplayNameFormatter;
import io.github.maaasu.astralRecord.feature.adventurerecord.model.AdventureDungeonRecord;
import io.github.maaasu.astralRecord.feature.adventurerecord.repository.AdventureRecordRepository;
import io.github.maaasu.astralRecord.feature.adventurerecord.service.AdventureRecordStateService;
import io.github.maaasu.astralRecord.feature.boss.service.BossMobScalingService;
import io.github.maaasu.astralRecord.feature.combat.model.AstEntity;
import io.github.maaasu.astralRecord.feature.dungeon.generation.DungeonBlockPlanner;
import io.github.maaasu.astralRecord.feature.dungeon.generation.DungeonEncounterPlanner;
import io.github.maaasu.astralRecord.feature.dungeon.generation.DungeonLayoutPlanner;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonBlockPlan;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonDefinition;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonLayout;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonMapRoomState;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonRoomShape;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonRewardEntry;
import io.github.maaasu.astralRecord.feature.history.model.ActivityPlayerSnapshot;
import io.github.maaasu.astralRecord.feature.history.service.PlayerActivityHistoryService;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonSidebarInfo;
import io.github.maaasu.astralRecord.feature.dungeon.gui.DungeonCancelGui;
import io.github.maaasu.astralRecord.feature.dungeon.gui.DungeonArchiveGui;
import io.github.maaasu.astralRecord.feature.dungeon.gui.DungeonMapGui;
import io.github.maaasu.astralRecord.feature.dungeon.gui.DungeonEmergencyTeleportGui;
import io.github.maaasu.astralRecord.feature.dungeon.gui.DungeonRewardGui;
import io.github.maaasu.astralRecord.feature.dungeon.repository.DungeonDefinitionRepository;
import io.github.maaasu.astralRecord.feature.dungeon.view.DungeonCancelController;
import io.github.maaasu.astralRecord.feature.dungeon.view.DungeonEntryText;
import io.github.maaasu.astralRecord.feature.dungeon.view.DungeonGenerationCutin;
import io.github.maaasu.astralRecord.feature.dungeon.view.DungeonRoomStatusText;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemReference;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.mob.model.MobInstance;
import io.github.maaasu.astralRecord.feature.mob.model.MobDropResult;
import io.github.maaasu.astralRecord.feature.mob.model.MobDropResultItem;
import io.github.maaasu.astralRecord.feature.mob.model.MobState;
import io.github.maaasu.astralRecord.feature.mob.model.MobTemplate;
import io.github.maaasu.astralRecord.feature.mob.service.MobDropPresentationService;
import io.github.maaasu.astralRecord.feature.mob.service.MobDropPresentationService.RewardResult;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.mob.service.MobDropService;
import io.github.maaasu.astralRecord.feature.loot.model.LootModel;
import io.github.maaasu.astralRecord.feature.loot.service.LootService;
import io.github.maaasu.astralRecord.feature.party.model.Party;
import io.github.maaasu.astralRecord.feature.party.service.PartyService;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.combat.model.EncounterCombatStatistics;
import io.github.maaasu.astralRecord.feature.combat.service.EncounterResultFormatter;
import io.github.maaasu.astralRecord.feature.player.afk.service.AfkService;
import io.github.maaasu.astralRecord.feature.player.death.PlayerDeathService;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.model.WorldSpawnLocation;
import io.github.maaasu.astralRecord.feature.world.model.WorldType;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeDeathPolicy;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeParticipationRegistry;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeStartCountdown;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeCountdownPresentation;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeLevelConfirmation;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeWaitingStatus;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeWaitingHubArrivalGuard;
import io.github.maaasu.astralRecord.shared.challenge.InstanceCreationQueue;
import io.github.maaasu.astralRecord.shared.challenge.InstanceCreationQueueConfig;
import io.github.maaasu.astralRecord.shared.challenge.InstanceQueueTitleRenderer;
import io.github.maaasu.astralRecord.shared.display.CombatRewardPlaque;
import io.github.maaasu.astralRecord.shared.display.DisplayAnchor;
import io.github.maaasu.astralRecord.shared.display.DisplayTextOptions;
import io.github.maaasu.astralRecord.shared.display.DisplayTextService;
import io.github.maaasu.astralRecord.shared.display.ReceptionModelView;
import io.github.maaasu.astralRecord.shared.effect.InvulnerabilityVisualService;
import io.github.maaasu.astralRecord.shared.gui.sound.GuiSound;
import io.github.maaasu.astralRecord.shared.teleport.PlayerTeleportService;
import io.github.maaasu.astralRecord.shared.masterdata.tag.MasterTagIds;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.time.Duration;
import java.time.Instant;

/**
 * ダンジョンマスタ、セッション進行、部屋戦闘、ゲート解放を一元管理します。
 * アクティブセッションは開始時のマスタと Mob テンプレートを保持するため、reload の影響を受けません。
 */
public final class DungeonService {
    /** 受付ゲート候補と中心までの距離です。 */
    public record DungeonEntryHit(@NotNull String dungeonId, double hitDistance) {
    }

    /** 管理者向けに表示する稼働中ダンジョンセッションの識別情報です。 */
    public record AdminSessionInfo(@NotNull UUID sessionId, @NotNull String description) {
    }
    private static final String INSTANCE_ROOT_PATH = "plugins/AstralRecord/_world_instances/dungeon";
    private static final long ENTRY_VISUAL_PERIOD_TICKS = 10L;
    private static final long ENTRY_START_PERIOD_TICKS = 20L;
    private static final long GENERATION_SAMPLE_PERIOD_TICKS = 5L;
    private static final long PLAYER_ROOM_ENTRY_INVULNERABILITY_TICKS = InvulnerabilityVisualService.THREE_SECONDS_TICKS;
    private static final long DUNGEON_MOB_POSITION_CHECK_PERIOD_TICKS = 1L;
    private static final long CARTOGRAPH_MAP_UPDATE_PERIOD_TICKS = 4L;
    private static final long ROOM_BOSS_BAR_UPDATE_PERIOD_TICKS = 5L;
    private static final long MOB_RETURN_SEARCH_RETRY_TICKS = 20L;
    private static final double ENTRY_PROMPT_Y_OFFSET = 3.2D;
    private static final double ENTRY_VIEW_DISTANCE_SQUARED = 48.0D * 48.0D;
    private static final long CLEAR_RETURN_DELAY_TICKS = 30L * 20L;
    private static final long END_RETRY_DELAY_TICKS = 5L * 20L;
    private static final long DEFAULT_CHALLENGE_TIME_LIMIT_SECONDS = 600L;
    private static final double RETURN_GATE_RADIUS_SQUARED = 2.25D * 2.25D;
    private static final Material ACTIVE_ROOM_GATE_MATERIAL = Material.GLASS;
    private static final String REWARD_SOURCE = "dungeon_clear";
    private static final Title.Times GENERATION_TITLE_TIMES = Title.Times.times(
            Duration.ZERO, Duration.ofSeconds(3L), Duration.ofMillis(100L));
    private static final long GENERATION_TITLE_LIFETIME_NANOS = GENERATION_TITLE_TIMES.fadeIn()
            .plus(GENERATION_TITLE_TIMES.stay()).plus(GENERATION_TITLE_TIMES.fadeOut()).toNanos();
    private static final Title.Times HUB_TRANSFER_INTRO_TIMES = Title.Times.times(
            Duration.ofMillis(100L), Duration.ofMillis(300L), Duration.ofMillis(100L));
    private static final Title.Times HUB_TRANSFER_TEXT_TIMES = Title.Times.times(
            Duration.ZERO, Duration.ofMillis(500L), Duration.ZERO);
    private static final Title.Times COUNTDOWN_TITLE_TIMES = Title.Times.times(
            Duration.ofMillis(100L), Duration.ofMillis(900L), Duration.ofMillis(100L));
    private final AstralRecord plugin;
    private final DungeonDefinitionRepository repository;
    private final DungeonDefinitionValidator validator;
    private final DungeonLayoutPlanner layoutPlanner;
    private final DungeonBlockPlanner blockPlanner;
    private final DungeonEncounterPlanner encounterPlanner;
    private final DungeonInstanceWorldService instanceWorldService;
    private final WorldService worldService;
    private final PartyService partyService;
    private final MobService mobService;
    private final PlayerMessageService messageService;
    private final ParticleDisplayService particleDisplayService;
    private final DungeonGateReleaseService gateReleaseService;
    private final DisplayTextService displayTextService;
    private final ReceptionModelView receptionModelView;
    private final PlayerDeathService playerDeathService;
    private final MobDropService mobDropService;
    private final InventoryService inventoryService;
    private final ItemService itemService;
    private final LootService lootService;
    private final AdventureRecordRepository adventureRecordRepository;
    private final AdventureRecordStateService adventureRecordStateService;
    private final CartographDurabilityService cartographDurabilityService;
    private final CartographSessionRegistry cartographBindings = new CartographSessionRegistry();
    private final CartographHeldMap cartographHeldMap;
    private final DungeonCancelGui cancelGui;
    private final DungeonRewardGui rewardGui;
    private final DungeonMapGui mapGui;
    private final DungeonEmergencyTeleportGui emergencyTeleportGui;
    private final DungeonArchiveGui archiveGui;
    private final InstanceCreationQueue creationQueue;
    private final ChallengeParticipationRegistry challengeParticipationRegistry;
    private final ChallengeWaitingHubArrivalGuard arrivalGuard;
    private final ChallengeLevelConfirmation levelConfirmation;
    private final String hubWorldId;
    private @Nullable InvulnerabilityVisualService invulnerabilityVisualService;
    private @Nullable StatusService statusService;
    private @Nullable ResourcePackService resourcePackService;
    private AfkService afkService;
    private @NotNull BiConsumer<AstPlayer, String> clearListener = (player, dungeonId) -> { };
    private @NotNull BiConsumer<AstPlayer, String> cartographTeleportListener = (player, dungeonId) -> { };
    private @Nullable PlayerActivityHistoryService historyService;

    private volatile Map<String, LoadedDefinition> loadedDefinitions = Map.of();
    private final Map<UUID, Session> sessionsById = new LinkedHashMap<>();
    private final Map<UUID, UUID> sessionIdByParticipant = new HashMap<>();
    private final Map<UUID, UUID> sessionIdByBusyParticipant = new HashMap<>();
    private final Map<UUID, UUID> sessionIdByWorld = new HashMap<>();
    private final Map<String, UUID> sessionIdByPartyKey = new HashMap<>();
    private final Map<UUID, UUID> dungeonDeathSessionByParticipant = new HashMap<>();
    private final Map<UUID, UUID> recoverySessionByParticipant = new HashMap<>();
    private final Map<UUID, MobBinding> mobBindings = new HashMap<>();
    private final Map<UUID, Long> nextMobReturnSearchTick = new HashMap<>();
    private final Map<UUID, DungeonCancelController> cancelControllers = new HashMap<>();
    private final Map<UUID, UUID> sessionIdByCancelInteraction = new HashMap<>();
    private final Map<String, EntryPromptDisplay> entryPromptDisplays = new HashMap<>();
    private final Map<UUID, List<DungeonArchiveGui.ArchiveDungeon>> archiveByAccount = new HashMap<>();
    private final Set<UUID> loadedArchiveAccounts = new HashSet<>();
    private final Set<UUID> loadingArchiveAccounts = new HashSet<>();
    private BukkitTask entryVisualTask;
    private BukkitTask dungeonMobPositionTask;
    private BukkitTask cartographMapTask;
    private long mobPositionTick;
    private boolean stopping;

    /**
     * ダンジョン定義、生成処理、待機ハブ転送、受付演出に必要な依存を構成します。
     *
     * @param plugin Plugin 本体
     * @param repository ダンジョン定義リポジトリ
     * @param worldService World 管理サービス
     * @param partyService パーティー管理サービス
     * @param mobService Mob 管理サービス
     * @param messageService プレイヤーメッセージサービス
     * @param particleDisplayService パーティクル表示サービス
     * @param displayTextService TextDisplay 管理サービス
     * @param receptionModelView 受付モデルの描画サービス
     * @param playerDeathService 死亡・復帰サービス
     * @param mobDropService クリア報酬抽選サービス
     * @param inventoryService 報酬付与先インベントリ
     * @param itemService アイテム定義サービス
     * @param itemStackFactory 報酬 GUI の ItemStack 生成サービス
     * @param lootService ロード済みルートテーブルサービス
     * @param adventureRecordRepository 踏破記録読込リポジトリ
     * @param adventureRecordStateService 踏破差分の完成スナップショット参加サービス
     * @param hubWorldId 生成待機中に参加者を退避する HUB World ID
     */
    public DungeonService(
            @NotNull AstralRecord plugin,
            @NotNull DungeonDefinitionRepository repository,
            @NotNull WorldService worldService,
            @NotNull PartyService partyService,
            @NotNull MobService mobService,
            @NotNull PlayerMessageService messageService,
            @NotNull ParticleDisplayService particleDisplayService,
            @NotNull DisplayTextService displayTextService,
            @NotNull ReceptionModelView receptionModelView,
            @NotNull PlayerDeathService playerDeathService,
            @NotNull MobDropService mobDropService,
            @NotNull InventoryService inventoryService,
            @NotNull ItemService itemService,
            @NotNull ItemStackFactory itemStackFactory,
            @NotNull LootService lootService,
            @NotNull AdventureRecordRepository adventureRecordRepository,
            @NotNull AdventureRecordStateService adventureRecordStateService,
            @NotNull String hubWorldId
    ) {
        this(
                plugin,
                repository,
                worldService,
                partyService,
                mobService,
                messageService,
                particleDisplayService,
                displayTextService,
            receptionModelView,
                playerDeathService,
                mobDropService,
                inventoryService,
                itemService,
                itemStackFactory,
                lootService,
                adventureRecordRepository,
                adventureRecordStateService,
                hubWorldId,
                new InstanceCreationQueue(InstanceCreationQueueConfig.DEFAULT_DUNGEON),
                new ChallengeParticipationRegistry(),
                new ChallengeWaitingHubArrivalGuard()
        );
    }

    /**
     * ダンジョンサービスをインスタンス作成枠キュー付きで構成します。
     *
     * @param plugin Plugin 本体
     * @param repository ダンジョン定義リポジトリ
     * @param worldService World 管理サービス
     * @param partyService パーティー管理サービス
     * @param mobService Mob 管理サービス
     * @param messageService プレイヤーメッセージサービス
     * @param particleDisplayService パーティクル表示サービス
     * @param displayTextService TextDisplay サービス
     * @param receptionModelView 受付モデルの描画サービス
     * @param playerDeathService 死亡・復帰サービス
     * @param mobDropService クリア報酬抽選サービス
     * @param inventoryService 報酬付与先インベントリ
     * @param itemService アイテム定義サービス
     * @param itemStackFactory 報酬GUIのItemStack生成サービス
     * @param lootService ルートテーブルサービス
     * @param adventureRecordRepository 踏破記録読込リポジトリ
     * @param adventureRecordStateService 踏破差分の完成スナップショット参加サービス
     * @param hubWorldId 生成待機中に参加者を退避するHub World ID
     * @param creationQueue インスタンス作成枠キュー
     * @param challengeParticipationRegistry Dungeon/Boss 共通の挑戦参加予約
     */
    public DungeonService(
            @NotNull AstralRecord plugin,
            @NotNull DungeonDefinitionRepository repository,
            @NotNull WorldService worldService,
            @NotNull PartyService partyService,
            @NotNull MobService mobService,
            @NotNull PlayerMessageService messageService,
            @NotNull ParticleDisplayService particleDisplayService,
            @NotNull DisplayTextService displayTextService,
            @NotNull ReceptionModelView receptionModelView,
            @NotNull PlayerDeathService playerDeathService,
            @NotNull MobDropService mobDropService,
            @NotNull InventoryService inventoryService,
            @NotNull ItemService itemService,
            @NotNull ItemStackFactory itemStackFactory,
            @NotNull LootService lootService,
            @NotNull AdventureRecordRepository adventureRecordRepository,
            @NotNull AdventureRecordStateService adventureRecordStateService,
            @NotNull String hubWorldId,
            @NotNull InstanceCreationQueue creationQueue,
            @NotNull ChallengeParticipationRegistry challengeParticipationRegistry
    ) {
        this(
                plugin,
                repository,
                worldService,
                partyService,
                mobService,
                messageService,
                particleDisplayService,
                displayTextService,
            receptionModelView,
                playerDeathService,
                mobDropService,
                inventoryService,
                itemService,
                itemStackFactory,
                lootService,
                adventureRecordRepository,
                adventureRecordStateService,
                hubWorldId,
                creationQueue,
                challengeParticipationRegistry,
                new ChallengeWaitingHubArrivalGuard()
        );
    }

    /**
     * Dungeonサービスを共通挑戦予約とHub到着抑止付きで構成します。
     *
     * @param plugin Plugin 本体
     * @param repository ダンジョン定義リポジトリ
     * @param worldService World 管理サービス
     * @param partyService Party 管理サービス
     * @param mobService Mob サービス
     * @param messageService プレイヤーメッセージサービス
     * @param particleDisplayService パーティクル表示サービス
     * @param displayTextService TextDisplay サービス
     * @param receptionModelView 受付モデルの描画サービス
     * @param playerDeathService 死亡・復帰サービス
     * @param mobDropService クリア報酬抽選サービス
     * @param inventoryService 報酬付与先インベントリ
     * @param itemService アイテム定義サービス
     * @param itemStackFactory 報酬GUIのItemStack生成サービス
     * @param lootService ルートテーブルサービス
     * @param adventureRecordRepository 踏破記録読込リポジトリ
     * @param adventureRecordStateService 踏破差分の完成スナップショット参加サービス
     * @param hubWorldId 生成待機中に参加者を退避するHub World ID
     * @param creationQueue インスタンス作成枠キュー
     * @param challengeParticipationRegistry Dungeon/Boss 共通の挑戦参加予約
     * @param arrivalGuard Hub到着直後の離脱入力抑止
     */
    public DungeonService(
            @NotNull AstralRecord plugin,
            @NotNull DungeonDefinitionRepository repository,
            @NotNull WorldService worldService,
            @NotNull PartyService partyService,
            @NotNull MobService mobService,
            @NotNull PlayerMessageService messageService,
            @NotNull ParticleDisplayService particleDisplayService,
            @NotNull DisplayTextService displayTextService,
            @NotNull ReceptionModelView receptionModelView,
            @NotNull PlayerDeathService playerDeathService,
            @NotNull MobDropService mobDropService,
            @NotNull InventoryService inventoryService,
            @NotNull ItemService itemService,
            @NotNull ItemStackFactory itemStackFactory,
            @NotNull LootService lootService,
            @NotNull AdventureRecordRepository adventureRecordRepository,
            @NotNull AdventureRecordStateService adventureRecordStateService,
            @NotNull String hubWorldId,
            @NotNull InstanceCreationQueue creationQueue,
            @NotNull ChallengeParticipationRegistry challengeParticipationRegistry,
            @NotNull ChallengeWaitingHubArrivalGuard arrivalGuard
    ) {
        this.plugin = plugin;
        this.repository = repository;
        this.validator = new DungeonDefinitionValidator();
        this.layoutPlanner = new DungeonLayoutPlanner();
        this.blockPlanner = new DungeonBlockPlanner();
        this.encounterPlanner = new DungeonEncounterPlanner();
        this.instanceWorldService = new DungeonInstanceWorldService(plugin, worldService);
        this.worldService = worldService;
        this.partyService = partyService;
        this.mobService = mobService;
        this.messageService = messageService;
        this.particleDisplayService = particleDisplayService;
        this.gateReleaseService = new DungeonGateReleaseService(particleDisplayService);
        this.displayTextService = displayTextService;
        this.receptionModelView = receptionModelView;
        this.playerDeathService = playerDeathService;
        this.mobDropService = mobDropService;
        this.inventoryService = inventoryService;
        this.itemService = itemService;
        this.lootService = lootService;
        this.adventureRecordRepository = adventureRecordRepository;
        this.adventureRecordStateService = adventureRecordStateService;
        this.cartographDurabilityService = new CartographDurabilityService(inventoryService, itemService);
        this.cartographHeldMap = new CartographHeldMap(plugin);
        this.cancelGui = new DungeonCancelGui();
        this.rewardGui = new DungeonRewardGui(itemService, itemStackFactory);
        this.mapGui = new DungeonMapGui();
        this.emergencyTeleportGui = new DungeonEmergencyTeleportGui();
        this.archiveGui = new DungeonArchiveGui(itemService, itemStackFactory);
        this.creationQueue = creationQueue;
        this.challengeParticipationRegistry = challengeParticipationRegistry;
        this.arrivalGuard = arrivalGuard;
        this.levelConfirmation = plugin.getChallengeLevelConfirmation();
        this.hubWorldId = hubWorldId;
    }

    /**
     * 既定の作成枠キューを使うDungeonサービスを構成します。
     * 共通予約を呼び出し側で共有する必要がある場合は、末尾にレジストリを指定する構成子を使用します。
     *
     * @param plugin Plugin 本体
     * @param repository ダンジョン定義リポジトリ
     * @param worldService World 管理サービス
     * @param partyService パーティー管理サービス
     * @param mobService Mob 管理サービス
     * @param messageService プレイヤーメッセージサービス
     * @param particleDisplayService パーティクル表示サービス
     * @param displayTextService TextDisplay 管理サービス
     * @param receptionModelView 受付モデルの描画サービス
     * @param playerDeathService 死亡・復帰サービス
     * @param mobDropService クリア報酬抽選サービス
     * @param inventoryService 報酬付与先インベントリ
     * @param itemService アイテム定義サービス
     * @param itemStackFactory 報酬GUIのItemStack生成サービス
     * @param lootService ルートテーブルサービス
     * @param adventureRecordRepository 踏破記録読込リポジトリ
     * @param adventureRecordStateService 踏破差分の完成スナップショット参加サービス
     * @param hubWorldId 生成待機中に参加者を退避するHUB World ID
     * @param creationQueue インスタンス作成枠キュー
     */
    public DungeonService(
            @NotNull AstralRecord plugin,
            @NotNull DungeonDefinitionRepository repository,
            @NotNull WorldService worldService,
            @NotNull PartyService partyService,
            @NotNull MobService mobService,
            @NotNull PlayerMessageService messageService,
            @NotNull ParticleDisplayService particleDisplayService,
            @NotNull DisplayTextService displayTextService,
            @NotNull ReceptionModelView receptionModelView,
            @NotNull PlayerDeathService playerDeathService,
            @NotNull MobDropService mobDropService,
            @NotNull InventoryService inventoryService,
            @NotNull ItemService itemService,
            @NotNull ItemStackFactory itemStackFactory,
            @NotNull LootService lootService,
            @NotNull AdventureRecordRepository adventureRecordRepository,
            @NotNull AdventureRecordStateService adventureRecordStateService,
            @NotNull String hubWorldId,
            @NotNull InstanceCreationQueue creationQueue
    ) {
        this(
                plugin,
                repository,
                worldService,
                partyService,
                mobService,
                messageService,
                particleDisplayService,
                displayTextService,
            receptionModelView,
                playerDeathService,
                mobDropService,
                inventoryService,
                itemService,
                itemStackFactory,
                lootService,
                adventureRecordRepository,
                adventureRecordStateService,
                hubWorldId,
                creationQueue,
                new ChallengeParticipationRegistry()
        );
    }

    /**
     * AFK状態中のクリア報酬を抑止するサービスを設定します。
     *
     * @param afkService AFK状態サービス
     */
    public void setAfkService(@NotNull AfkService afkService) {
        this.afkService = afkService;
    }

    /**
     * ダンジョン部屋入室時のプレイヤー無敵を黄色発光へ同期するサービスを設定します。
     *
     * @param service 無敵表示サービス
     */
    public void setInvulnerabilityVisualService(@NotNull InvulnerabilityVisualService service) {
        this.invulnerabilityVisualService = service;
    }

    /**
     * 挑戦開始時のリセット対象バフを解除するステータスサービスを設定します。
     *
     * @param statusService バフを解除しステータスを再計算するサービス
     */
    public void setStatusService(@NotNull StatusService statusService) {
        this.statusService = statusService;
    }

    /**
     * 生成図を表示できる接続を判定するサービスを起動時に設定します。
     *
     * @param resourcePackService リソースパックの適用状態を保持するサービス
     */
    public void setResourcePackService(@NotNull ResourcePackService resourcePackService) {
        this.resourcePackService = resourcePackService;
    }

    /**
     * ボス部屋攻略によるダンジョンクリア確定後の通知先を設定します。
     *
     * @param listener クリア参加者とダンジョン ID を受け取る通知先
     */
    public void setClearListener(@NotNull BiConsumer<AstPlayer, String> listener) {
        this.clearListener = listener;
    }

    /**
     * カルトグラフによる攻略済み部屋への実テレポート成功後の通知先を設定します。
     *
     * @param listener テレポート成功者とダンジョン ID を受け取る通知先
     */
    public void setCartographTeleportListener(@NotNull BiConsumer<AstPlayer, String> listener) {
        this.cartographTeleportListener = listener;
    }

    /**
     * 管理画面用のダンジョン踏破履歴送信先を設定します。未設定でも攻略処理には影響しません。
     *
     * @param historyService ダンジョン踏破履歴の送信先。履歴送信を無効にする場合は {@code null}
     */
    public void setHistoryService(@Nullable PlayerActivityHistoryService historyService) {
        this.historyService = historyService;
    }

    /** 現在ロード済みの Mob/World を参照して初回ロードします。 */
    public int loadAll() {
        Map<String, MobTemplate> mobs = new LinkedHashMap<>();
        for (String mobId : mobService.getLoadedMobIds()) {
            MobTemplate mob = mobService.findTemplate(mobId);
            if (mob != null) {
                mobs.put(mobId, mob);
            }
        }
        Map<String, WorldMasterData> worlds = new LinkedHashMap<>();
        for (WorldMasterData world : worldService.getAll()) {
            worlds.put(world.id(), world);
        }
        DefinitionSnapshot snapshot = loadDefinitionSnapshot(mobs, worlds);
        replaceDefinitionSnapshot(snapshot);
        return snapshot.loadedById().size();
    }

    /**
     * reload 時に同時公開予定の Mob/World を使って検証済みスナップショットを構築します。
     *
     * @param mobsById Mob スナップショット
     * @param worldsById World スナップショット
     * @return ダンジョンスナップショット
     */
    public @NotNull DefinitionSnapshot loadDefinitionSnapshot(
            @NotNull Map<String, MobTemplate> mobsById,
            @NotNull Map<String, WorldMasterData> worldsById
    ) {
        List<DungeonDefinition> definitions = repository.findAll().stream()
                .sorted(Comparator.comparing(DungeonDefinition::id))
                .toList();
        validator.validateAll(definitions, mobsById, worldsById);

        Map<String, LoadedDefinition> loaded = new LinkedHashMap<>();
        for (DungeonDefinition definition : definitions) {
            List<LoadedMob> normalMobs = definition.encounter().normalMobPool().stream()
                    .map(entry -> new LoadedMob(
                            mobsById.get(entry.mobId()).resolveLevel(entry.level()), entry.weight()
                    ))
                    .toList();
            loaded.put(definition.id(), new LoadedDefinition(
                    definition,
                    worldsById.get(definition.entry().worldId()),
                    createInstanceWorldData(definition),
                    normalMobs,
                    mobsById.get(definition.encounter().bossMobId())
                            .resolveLevel(definition.encounter().bossMobLevel())
            ));
        }
        return new DefinitionSnapshot(Collections.unmodifiableMap(loaded));
    }

    /** 新しい定義を参照交換で公開します。既存セッションは保持中の旧定義を使い続けます。 */
    public void replaceDefinitionSnapshot(@NotNull DefinitionSnapshot snapshot) {
        loadedDefinitions = snapshot.loadedById();
        Logger.log(LogId.I_7000, loadedDefinitions.size());
    }

    /** 起動時の残存インスタンス回収を開始します。 */
    public void start() {
        requireMainThread();
        stopping = false;
        mobPositionTick = 0L;
        nextMobReturnSearchTick.clear();
        Collection<WorldMasterData> worlds = loadedDefinitions.values().stream()
                .map(LoadedDefinition::instanceWorldData)
                .distinct()
                .toList();
        instanceWorldService.cleanupStaleInstances(worlds);
        if (entryVisualTask != null) {
            entryVisualTask.cancel();
        }
        clearEntryPromptDisplays();
        receptionModelView.retain(ReceptionModelView.Kind.DUNGEON, Set.of());
        entryVisualTask = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::tickEntryVisuals,
                1L,
                ENTRY_VISUAL_PERIOD_TICKS
        );
        if (dungeonMobPositionTask != null) {
            dungeonMobPositionTask.cancel();
        }
        dungeonMobPositionTask = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::tickDungeonMobPositions,
                1L,
                DUNGEON_MOB_POSITION_CHECK_PERIOD_TICKS
        );
        if (cartographMapTask != null) {
            cartographMapTask.cancel();
        }
        cartographMapTask = Bukkit.getScheduler().runTaskTimer(
                plugin, this::tickHeldCartographMaps, 1L, CARTOGRAPH_MAP_UPDATE_PERIOD_TICKS);
    }

    private void tickHeldCartographMaps() {
        for (UUID viewerId : cartographHeldMap.viewers()) {
            if (!sessionIdByParticipant.containsKey(viewerId)) {
                cartographHeldMap.clear(viewerId);
            }
        }
        for (Map.Entry<UUID, UUID> participant : sessionIdByParticipant.entrySet()) {
            UUID playerId = participant.getKey();
            Session session = sessionsById.get(participant.getValue());
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline() || player.isDead()
                    || session == null || session.ending || session.layout == null || session.instanceWorld == null
                    || !session.participants.contains(playerId) || session.departingParticipants.contains(playerId)
                    || !player.getWorld().getUID().equals(session.instanceWorld.world().getUID())
                    || player.getOpenInventory().getType() != InventoryType.CRAFTING) {
                cartographHeldMap.clear(playerId);
                continue;
            }
            ItemReference reference = findCartographReference(AstPlayerCache.get(player));
            if (reference == null || !cartographBindings.isBound(reference.equipmentInstanceId(), playerId, session.id)
                    || !cartographDurabilityService.hasRemainingDurability(reference)) {
                cartographHeldMap.clear(playerId);
                continue;
            }
            Location location = player.getLocation();
            cartographHeldMap.update(player, reference.equipmentInstanceId(), session.layout, session.roomStates,
                    currentRoomId(session, location), location);
        }
    }

    /**
     * ACTIVEな部屋のDungeon Mobが部屋の水平範囲外またはブロック内にいないか確認します。
     *
     * <p>ブロックとの重なりは実体の当たり判定とブロックの衝突形状で判定します。
     * Y座標だけでは部屋外と判定しません。5tickごとに部屋バーのHPと表示対象も同期します。
     * メインスレッド上で実行します。</p>
     */
    private void tickDungeonMobPositions() {
        if (stopping) {
            return;
        }
        mobPositionTick++;
        if (mobPositionTick % ROOM_BOSS_BAR_UPDATE_PERIOD_TICKS == 0L) {
            for (Session session : sessionsById.values()) {
                refreshRoomBossBars(session);
            }
        }
        for (Map.Entry<UUID, MobBinding> entry : List.copyOf(mobBindings.entrySet())) {
            MobBinding binding = entry.getValue();
            Session session = sessionsById.get(binding.sessionId());
            if (!isActiveDungeonMobRoom(session, binding)) {
                continue;
            }
            DungeonLayout.Room room = room(session, binding.roomId());
            MobInstance mob = mobService.getInstance(entry.getKey());
            if (mob != null && mob.state() != MobState.DEAD) {
                recoverDungeonMobPosition(session, room, mob);
            }
        }
    }

    /**
     * 生存ボスの実効HPと、実際の入室位置に対応する参加者の表示を同期します。
     * テレポートや停止したプレイヤーにも対応し、死亡中・別World・終了中には表示しません。
     *
     * @param session 表示を同期するセッション
     */
    private void refreshRoomBossBars(@NotNull Session session) {
        if (session.ending || session.cleared || !session.combatStarted || session.instanceWorld == null) {
            session.roomBossBars.clear();
            return;
        }
        for (Map.Entry<Integer, Set<UUID>> entry : session.liveMobsByRoom.entrySet()) {
            if (session.roomStates.get(entry.getKey()) != DungeonMapRoomState.ACTIVE
                    || room(session, entry.getKey()).role() != DungeonLayout.RoomRole.BOSS) {
                continue;
            }
            MobInstance boss = entry.getValue().stream()
                    .map(mobService::getInstance)
                    .filter(mob -> mob != null && mob.state() != MobState.DEAD)
                    .findFirst()
                    .orElse(null);
            if (boss == null) {
                session.roomBossBars.removeRoom(entry.getKey());
            } else {
                session.roomBossBars.updateBossRoom(entry.getKey(), boss);
            }
        }
        for (UUID participantId : session.participants) {
            Player player = Bukkit.getPlayer(participantId);
            if (player == null || !player.isOnline()) {
                session.roomBossBars.removePlayer(participantId);
                continue;
            }
            showRoomBossBar(session, player, player.getLocation());
        }
    }

    /**
     * 本人が現在のDungeon World内の攻略中部屋にいる場合だけ部屋バーを表示します。
     *
     * @param session 本人が参加するセッション
     * @param player 表示対象の参加者
     * @param location 入室判定位置。移動イベントでは移動先を渡す
     */
    private void showRoomBossBar(
            @NotNull Session session,
            @NotNull Player player,
            @NotNull Location location
    ) {
        Integer roomId = null;
        if (!session.ending && !session.cleared && session.combatStarted
                && session.participants.contains(player.getUniqueId())
                && !session.dungeonDeathParticipants.contains(player.getUniqueId())
                && session.instanceWorld != null && location.getWorld() != null
                && location.getWorld().getUID().equals(session.instanceWorld.world().getUID())) {
            Integer candidate = currentRoomId(session, location);
            if (candidate != null && session.roomStates.get(candidate) == DungeonMapRoomState.ACTIVE) {
                roomId = candidate;
            }
        }
        session.roomBossBars.showRoom(player, roomId);
    }

    /**
     * Dungeon Mobの位置を同期し、部屋外またはブロック内なら安全な位置へ戻します。
     *
     * @param session 対象Mobが属するセッション
     * @param room 対象Mobが属する部屋
     * @param mob 位置を確認するMob
     */
    private void recoverDungeonMobPosition(
            @NotNull Session session,
            @NotNull DungeonLayout.Room room,
            @NotNull MobInstance mob
    ) {
        if (!mobService.syncLocation(mob)) {
            return;
        }
        Location current = mob.currentLocation();
        if (current.getWorld() == null
                || session.instanceWorld == null
                || !current.getWorld().getUID().equals(session.instanceWorld.world().getUID())) {
            return;
        }
        Entity entity = mobService.entityController().getEntity(mob);
        if (entity == null) {
            return;
        }
        BoundingBox body = entity.getBoundingBox();
        if (contains(room, current.getBlockX(), current.getBlockZ())
                && isMobBodyClear(current.getWorld(), body)) {
            nextMobReturnSearchTick.remove(mob.instanceId());
            return;
        }
        Long nextSearch = nextMobReturnSearchTick.get(mob.instanceId());
        if (nextSearch != null && mobPositionTick < nextSearch) {
            return;
        }
        Location destination = findSafeMobReturnLocation(session, room, mob, current, body);
        if (destination == null) {
            nextMobReturnSearchTick.put(mob.instanceId(), mobPositionTick + MOB_RETURN_SEARCH_RETRY_TICKS);
            return;
        }
        nextMobReturnSearchTick.remove(mob.instanceId());
        if (!destination.equals(mob.spawnLocation())) {
            mob.relocateSpawnAnchor(destination);
        }
        mobService.resetPosition(mob, destination);
    }

    /**
     * 元のスポーン地点を優先し、塞がれている場合は同じ部屋の安全な地点を探します。
     *
     * @param session 対象Mobが属するセッション
     * @param room 対象Mobが属する部屋
     * @param mob 戻すMob
     * @param current 実体の現在位置
     * @param body 実体の現在の当たり判定
     * @return 衝突せず床のある帰還先。見つからなければ {@code null}
     */
    private @Nullable Location findSafeMobReturnLocation(
            @NotNull Session session,
            @NotNull DungeonLayout.Room room,
            @NotNull MobInstance mob,
            @NotNull Location current,
            @NotNull BoundingBox body
    ) {
        World world = session.instanceWorld.world();
        Location spawn = mob.spawnLocation();
        if (isSafeMobReturnLocation(world, room, spawn, current, body)) {
            return spawn;
        }
        for (DungeonBlockPlan.Position position : session.blockPlan.spawnPointsByRoom()
                .getOrDefault(room.id(), List.of())) {
            Location candidate = new Location(world,
                    position.x() + 0.5D, spawn.getY(), position.z() + 0.5D,
                    spawn.getYaw(), spawn.getPitch());
            if (isSafeMobReturnLocation(world, room, candidate, current, body)) {
                return candidate;
            }
        }
        for (int x = room.bounds().minX() + 1; x < room.bounds().maxX(); x++) {
            for (int z = room.bounds().minZ() + 1; z < room.bounds().maxZ(); z++) {
                Location candidate = new Location(world, x + 0.5D, spawn.getY(), z + 0.5D,
                        spawn.getYaw(), spawn.getPitch());
                if (isSafeMobReturnLocation(world, room, candidate, current, body)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    /**
     * Mobの足元に床があり、移動後の実体全体がブロックに重ならないか判定します。
     *
     * @param world 判定するワールド
     * @param room 帰還先の部屋
     * @param candidate 帰還先候補
     * @param current 実体の現在位置
     * @param body 実体の現在の当たり判定
     * @return 安全な候補なら {@code true}
     */
    private boolean isSafeMobReturnLocation(
            @NotNull World world,
            @NotNull DungeonLayout.Room room,
            @NotNull Location candidate,
            @NotNull Location current,
            @NotNull BoundingBox body
    ) {
        if (candidate.getWorld() != world
                || !contains(room, candidate.getBlockX(), candidate.getBlockZ())
                || !world.isChunkLoaded(candidate.getBlockX() >> 4, candidate.getBlockZ() >> 4)
                || world.getBlockAt(candidate).getRelative(BlockFace.DOWN).isPassable()) {
            return false;
        }
        BoundingBox destinationBody = body.clone().shift(
                candidate.getX() - current.getX(),
                candidate.getY() - current.getY(),
                candidate.getZ() - current.getZ());
        return isMobBodyClear(world, destinationBody);
    }

    /**
     * 実体の当たり判定と、交差する全ブロックの衝突形状を照合します。
     *
     * @param world 判定するワールド
     * @param body ワールド座標の実体当たり判定
     * @return 読み込み済み領域内で衝突がなければ {@code true}
     */
    private boolean isMobBodyClear(@NotNull World world, @NotNull BoundingBox body) {
        int minX = (int) Math.floor(body.getMinX());
        int maxX = (int) Math.floor(Math.nextDown(body.getMaxX()));
        int minY = (int) Math.floor(body.getMinY());
        int maxY = (int) Math.floor(Math.nextDown(body.getMaxY()));
        int minZ = (int) Math.floor(body.getMinZ());
        int maxZ = (int) Math.floor(Math.nextDown(body.getMaxZ()));
        if (minY < world.getMinHeight() || maxY >= world.getMaxHeight()) {
            return false;
        }
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    return false;
                }
                for (int y = minY; y <= maxY; y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.getCollisionShape().overlaps(body.clone().shift(-x, -y, -z))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * プレイヤーまたはオンラインパーティーの新しいダンジョンを要求します。
     *
     * @param leader 実行者
     * @param dungeonId ダンジョン ID
     * @return 即時受付結果
     */
    public @NotNull StartRequestResult requestStart(
            @NotNull Player leader,
            @NotNull String dungeonId
    ) {
        return requestStart(leader, dungeonId, OptionalLong.empty());
    }

    /**
     * @param leader 受付操作をしたプレイヤー
     * @param dungeonId 開始するダンジョンID
     * @param onDeferredResult 確認後に確定した受付結果の受取先
     * @return 確認待ちを含む即時受付結果
     */
    public @NotNull StartRequestResult requestStart(
            @NotNull Player leader,
            @NotNull String dungeonId,
            @NotNull Consumer<StartRequestResult> onDeferredResult
    ) {
        return requestStart(leader, dungeonId, OptionalLong.empty(), false, onDeferredResult);
    }

    /**
     * プレイヤーを含む最寄り受付ゲートを副作用なしで返します。
     *
     * @param player 判定対象
     * @return 最寄り受付。範囲外なら {@code null}
     */
    public @Nullable DungeonEntryHit findNearestEntry(@NotNull Player player) {
        DungeonEntryHit nearest = null;
        for (LoadedDefinition loaded : loadedDefinitions.values()) {
            if (!isInsideEntry(player, loaded)) continue;
            Location center = entryLocation(loaded.definition().entry(), player.getWorld());
            DungeonEntryHit hit = new DungeonEntryHit(
                    loaded.definition().id(), Math.sqrt(player.getLocation().distanceSquared(center)));
            if (nearest == null || hit.hitDistance() < nearest.hitDistance()
                    || (Double.compare(hit.hitDistance(), nearest.hitDistance()) == 0
                    && hit.dungeonId().compareTo(nearest.dungeonId()) < 0)) nearest = hit;
        }
        return nearest;
    }

    /**
     * 受付ゲートのスニーク操作から開始／同一インスタンス再参加を要求します。
     *
     * @param player 受付操作プレイヤー
     * @param dungeonId 受付対象ダンジョン ID
     * @return 開始または再参加の即時結果
     */
    public @NotNull StartRequestResult requestEntry(@NotNull Player player, @NotNull String dungeonId) {
        return requestEntry(player, dungeonId, ignored -> {});
    }

    /**
     * @param player 受付ゲートを操作したプレイヤー
     * @param dungeonId 受付対象ダンジョンID
     * @param onDeferredResult 確認後に確定した受付結果の受取先
     * @return 確認待ちを含む即時受付結果
     */
    public @NotNull StartRequestResult requestEntry(
            @NotNull Player player,
            @NotNull String dungeonId,
            @NotNull Consumer<StartRequestResult> onDeferredResult
    ) {
        requireMainThread();
        Party party = partyService.findParty(player.getUniqueId());
        String partyKey = partyKey(player.getUniqueId(), party);
        UUID activeSessionId = sessionIdByPartyKey.get(partyKey);
        Session active = activeSessionId == null ? null : sessionsById.get(activeSessionId);
        if (active == null) {
            return requestStart(player, dungeonId, onDeferredResult);
        }
        if (isWaitingForPartyMembers(active)) {
            if (!active.loaded.definition().id().equals(dungeonId)
                    || !isInsideEntry(player, active.loaded)) {
                return StartRequestResult.alreadyInProgress(active.loaded.definition().displayName());
            }
            return acceptWaitingParticipant(active, player, onDeferredResult);
        }
        if (!active.loaded.definition().id().equals(dungeonId)
                || !canRejoinParticipant(
                        active.originalParticipants,
                        active.gateReturnEligible,
                        player.getUniqueId()
                )) {
            return StartRequestResult.alreadyInProgress(active.loaded.definition().displayName());
        }
        return requestRejoin(active, player);
    }

    /** テスト・再現調査向けに seed を明示できる開始 API です。 */
    public @NotNull StartRequestResult requestStart(
            @NotNull Player leader,
            @NotNull String dungeonId,
            @NotNull OptionalLong requestedSeed
    ) {
        return requestStart(leader, dungeonId, requestedSeed, false, ignored -> {});
    }

    /** 受付条件を検証し、対象が未確認の場合はセッション作成を保留します。 */
    private @NotNull StartRequestResult requestStart(
            @NotNull Player leader,
            @NotNull String dungeonId,
            @NotNull OptionalLong requestedSeed,
            boolean levelConfirmed,
            @NotNull Consumer<StartRequestResult> onDeferredResult
    ) {
        requireMainThread();
        if (stopping) {
            return StartRequestResult.of(StartStatus.UNAVAILABLE);
        }
        LoadedDefinition loaded = loadedDefinitions.get(dungeonId);
        if (loaded == null) {
            return StartRequestResult.of(StartStatus.NOT_FOUND);
        }
        AstPlayer leaderAstPlayer = AstPlayerCache.get(leader);
        if (!AccountModeGuard.isGameplayPlayer(leaderAstPlayer)) {
            return StartRequestResult.of(StartStatus.NOT_GAMEPLAY);
        }
        if (!isInsideEntry(leader, loaded)) {
            return StartRequestResult.of(StartStatus.NOT_AT_ENTRY);
        }

        WorldMasterData hubData = worldService.getById(hubWorldId);
        if (hubData == null) {
            return StartRequestResult.of(StartStatus.HUB_UNAVAILABLE);
        }

        Party party = partyService.findParty(leader.getUniqueId());
        List<UUID> participantIds = currentPartyParticipantIds(leader, party);
        List<Player> participants = onlinePlayers(participantIds);
        String partyKey = partyKey(leader.getUniqueId(), party);
        if (sessionIdByPartyKey.containsKey(partyKey)) {
            Session active = sessionsById.get(sessionIdByPartyKey.get(partyKey));
            return StartRequestResult.alreadyInProgress(
                    active == null ? null : active.loaded.definition().displayName());
        }
        if (participants.stream().anyMatch(player ->
                !AccountModeGuard.isGameplayPlayer(AstPlayerCache.get(player)))) {
            return StartRequestResult.of(StartStatus.NOT_GAMEPLAY);
        }
        int participantCount = participantIds.size();
        DungeonDefinition.IntRange allowed = loaded.definition().partySize();
        if (participantCount < allowed.min() || participantCount > allowed.max()) {
            return new StartRequestResult(
                    StartStatus.PARTY_SIZE, allowed.min(), allowed.max(), participantCount, null);
        }
        if (participantIds.stream().anyMatch(sessionIdByBusyParticipant::containsKey)) {
            return StartRequestResult.participantBusy(activeDungeonName(participantIds));
        }
        if (!levelConfirmed && levelConfirmation.deferIfNeeded(
                leaderAstPlayer, null, loaded.definition().displayName(), loaded.definition().recommendedLevel(),
                () -> {
                    Party current = partyService.findParty(leader.getUniqueId());
                    if (loadedDefinitions.get(dungeonId) == loaded
                            && partyKey.equals(partyKey(leader.getUniqueId(), current))) {
                        onDeferredResult.accept(requestStart(leader, dungeonId, requestedSeed, true, onDeferredResult));
                    }
                },
                () -> {})) {
            return StartRequestResult.of(StartStatus.CONFIRMATION_PENDING);
        }

        UUID sessionId = UUID.randomUUID();
        ChallengeParticipationRegistry.ReservationResult reservation = challengeParticipationRegistry.reserve(
                sessionId,
                partyKey,
                participantIds,
                loaded.definition().displayName()
        );
        if (!reservation.acquired()) {
            return StartRequestResult.participantBusy(reservation.conflictingDisplayName());
        }
        boolean hubIntroSent;
        boolean readyForSession = false;
        try {
            hubIntroSent = worldService.resolveLoadedWorld(hubData) == null;
            if (hubIntroSent) {
                showHubTransferIntro(leader, sessionId, dungeonId);
                if (worldService.resolveOrLoadWorld(hubData) == null) {
                    return StartRequestResult.of(StartStatus.HUB_UNAVAILABLE);
                }
                // ワールドのロード中に処理された離脱やパーティー変更を、そのまま受付へ進めないようにします。
                Party current = partyService.findParty(leader.getUniqueId());
                if (stopping || !leader.isOnline() || !partyKey.equals(partyKey(leader.getUniqueId(), current))
                        || !participantIds.equals(currentPartyParticipantIds(leader, current))) {
                    return StartRequestResult.of(StartStatus.UNAVAILABLE);
                }
                if (!isInsideEntry(leader, loaded)) {
                    return StartRequestResult.of(StartStatus.NOT_AT_ENTRY);
                }
                if (onlinePlayers(participantIds).stream().anyMatch(player ->
                        !AccountModeGuard.isGameplayPlayer(AstPlayerCache.get(player)))) {
                    return StartRequestResult.of(StartStatus.NOT_GAMEPLAY);
                }
            }
            readyForSession = true;
        } finally {
            if (!readyForSession) {
                challengeParticipationRegistry.release(sessionId);
            }
        }
        long seed = requestedSeed.isPresent()
                ? requestedSeed.getAsLong()
                : ThreadLocalRandom.current().nextLong();
        Map<UUID, Location> returnLocations = new LinkedHashMap<>();
        Map<UUID, ActivityPlayerSnapshot> participantHistory = new LinkedHashMap<>();
        LinkedHashSet<UUID> participantIdSet = new LinkedHashSet<>(participantIds);
        for (UUID participantId : participantIds) {
            Player participant = Bukkit.getPlayer(participantId);
            if (participant != null && participant.isOnline()) {
                returnLocations.put(participantId, participant.getLocation().clone());
                AstPlayer astPlayer = AstPlayerCache.get(participant);
                if (astPlayer != null) participantHistory.put(participantId, ActivityPlayerSnapshot.from(astPlayer));
            }
            sessionIdByParticipant.put(participantId, sessionId);
            sessionIdByBusyParticipant.put(participantId, sessionId);
        }

        Session session = new Session(
                sessionId,
                seed,
                loaded,
                partyKey,
                leader.getUniqueId(),
                participantIdSet,
                returnLocations,
                participantHistory
        );
        if (levelConfirmed) {
            session.levelConfirmedParticipants.add(leader.getUniqueId());
        }
        sessionsById.put(sessionId, session);
        sessionIdByPartyKey.put(partyKey, sessionId);
        Logger.log(LogId.I_7001, sessionId.toString(), dungeonId, seed, participantCount);
        message(participants, PlayerMsgId.P_7008, loaded.definition().displayName());
        if (!hubIntroSent) {
            showHubTransferIntro(leader, sessionId, dungeonId);
        }
        transferToHubAndPrepare(session, leader, hubData);
        return StartRequestResult.of(StartStatus.ACCEPTED);
    }

    /**
     * プレイヤーがダンジョンセッションの参加者として扱われているかを返します。
     *
     * @param playerId 判定対象プレイヤーの UUID
     * @return 生成枠待機前後の待機中を除く参加者で、待機ハブ離脱中でなければ {@code true}
     */
    public boolean isPlayerInActiveSession(@NotNull UUID playerId) {
        UUID sessionId = sessionIdByParticipant.get(playerId);
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        return session != null
                && !isWaitingForPartyMembers(session)
                && isSidebarParticipant(session.participants, session.waitingAbsentParticipants, playerId);
    }

    /**
     * 管理者向けに稼働中ダンジョンセッションの表示情報を返します。
     *
     * @return セッション UUID と表示行の一覧
     * @throws IllegalStateException メインスレッド以外から呼び出した場合
     */
    public @NotNull List<AdminSessionInfo> describeActiveForAdmin() {
        requireMainThread();
        List<AdminSessionInfo> entries = new ArrayList<>();
        for (Session session : sessionsById.values()) {
            long elapsed = session.startedAtMs <= 0L
                    ? 0L
                    : Math.max(0L, (System.currentTimeMillis() - session.startedAtMs) / 1000L);
            Long timeLimit = session.loaded.definition().challenge().timeLimitSeconds();
            String remaining = timeLimit == null || session.startedAtMs <= 0L
                    ? timeLimit == null ? "制限なし" : timeLimit + "秒"
                    : Math.max(0L, timeLimit - elapsed) + "秒";
            String worldName = session.instanceWorld == null ? "-" : session.instanceWorld.world().getName();
            String dungeonName = ColorCodeUtil.toPlainText(
                    session.loaded.definition().displayName(),
                    session.loaded.definition().id()
            );
            String description = String.format(
                    Locale.ROOT,
                    "%s | パーティー=%s | ダンジョン=%s | 状態=%s | 参加者=%d | ワールド=%s | 経過=%d秒 | 残り=%s",
                    session.id,
                    session.partyKey,
                    dungeonName,
                    adminStateDisplayName(session),
                    session.participants.size(),
                    worldName,
                    elapsed,
                    remaining
            );
            entries.add(new AdminSessionInfo(session.id, description));
        }
        return entries;
    }

    /**
     * 管理者を指定ダンジョンの現在のパーティーリーダー位置へ転送します。
     *
     * @param admin 転送対象の管理者。呼び出し側で管理者権限を確認済みであること
     * @param sessionId 対象ダンジョンセッション UUID
     * @return リーダーがオンラインでセッションが有効、かつ転送に成功した場合は {@code true}
     * @throws IllegalStateException メインスレッド以外から呼び出した場合
     */
    public boolean teleportAdminToLeader(@NotNull Player admin, @NotNull UUID sessionId) {
        requireMainThread();
        Session session = sessionsById.get(sessionId);
        if (session == null || session.ending) {
            return false;
        }
        UUID leaderId;
        if (session.partyKey.startsWith("solo:")) {
            leaderId = session.initiatorId;
        } else {
            Party party = currentParty(session);
            if (party == null) {
                return false;
            }
            leaderId = party.getLeaderId();
        }
        if (!session.participants.contains(leaderId)) {
            return false;
        }
        Player leader = Bukkit.getPlayer(leaderId);
        if (leader == null || !leader.isOnline()) {
            return false;
        }
        return PlayerTeleportService.teleport(admin, leader.getLocation());
    }

    private @NotNull String adminStateDisplayName(@NotNull Session session) {
        if (session.ending) {
            return "終了処理中";
        }
        if (session.cleared) {
            return "結果待ち";
        }
        return session.combatStarted ? "戦闘中" : "準備中";
    }

    /**
     * 挑戦開始後のパーティー招待・承認をこのプレイヤーへ許可できるか判定します。
     * <p>
     * 待機ハブから離脱したメンバーは再到着までの通常ワールド移動を許可するため、
     * {@code waitingAbsentParticipants} に記録されている間は制限対象から除外します。
     *
     * @param playerId 判定対象プレイヤー UUID
     * @return 挑戦が作成開始後で、パーティー操作を固定すべきなら {@code true}
     */
    public boolean isPartyMutationBlocked(@NotNull UUID playerId) {
        UUID sessionId = sessionIdByParticipant.get(playerId);
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        return session != null
                && isSidebarParticipant(session.participants, session.waitingAbsentParticipants, playerId)
                && !isWaitingForPartyMembers(session);
    }

    private @NotNull String partyKey(@NotNull UUID playerId, @Nullable Party party) {
        return party == null ? "solo:" + playerId : "party:" + party.getPartyId();
    }

    private @Nullable String activeDungeonName(@NotNull Collection<UUID> participantIds) {
        for (UUID participantId : participantIds) {
            UUID sessionId = sessionIdByBusyParticipant.get(participantId);
            Session session = sessionId == null ? null : sessionsById.get(sessionId);
            if (session != null) {
                return session.loaded.definition().displayName();
            }
        }
        return null;
    }

    private @NotNull StartRequestResult requestRejoin(@NotNull Session session, @NotNull Player player) {
        if (session.ending || session.instanceWorld == null || !isInsideEntry(player, session.loaded)
                || !AccountModeGuard.isGameplayPlayer(AstPlayerCache.get(player))) {
            return StartRequestResult.of(StartStatus.UNAVAILABLE);
        }
        UUID playerId = player.getUniqueId();
        if (!session.id.equals(sessionIdByBusyParticipant.get(playerId))) {
            return StartRequestResult.of(StartStatus.UNAVAILABLE);
        }
        session.gateReturnEligible.remove(playerId);
        session.participants.add(playerId);
        sessionIdByParticipant.put(playerId, session.id);
        DungeonBlockPlan.Position spawn = session.blockPlan.playerSpawn();
        Location target = new Location(session.instanceWorld.world(), spawn.x() + 0.5D, spawn.y(), spawn.z() + 0.5D);
        long transferGeneration = session.transferGeneration;
        CompletableFuture<Boolean> transfer = trackEntryTransfer(
                session, playerId, worldService.teleportPlayerAsync(player, target, null));
        transfer.whenComplete((success, failure) -> runMain(() -> {
            if (!isActiveTransferCallback(session, transferGeneration)) return;
            if (!session.participants.contains(playerId)
                    || !session.id.equals(sessionIdByParticipant.get(playerId))
                    || !player.isOnline()) {
                session.gateReturnEligible.remove(playerId);
                return;
            }
            if (failure != null || !Boolean.TRUE.equals(success)) {
                finalizeParticipantRemoval(session, playerId, true);
                return;
            }
            messageService.send(player, PlayerMsgId.P_7025);
        }));
        return StartRequestResult.of(StartStatus.REJOINED);
    }

    /**
     * 導入を提示済みの受付確定者へ待機ハブ転送を要求し、実際の到着または失敗を処理します。
     *
     * @param session 受付済みセッション
     * @param player 受付を確定したプレイヤー
     * @param hubData 転送先 HUB World 定義
     */
    private void transferToHubAndPrepare(
            @NotNull Session session,
            @NotNull Player player,
            @NotNull WorldMasterData hubData
    ) {
        long transferGeneration = session.transferGeneration;
        UUID playerId = player.getUniqueId();
        CompletableFuture<Boolean> request;
        try {
            request = worldService.teleportToSpawnAsync(player, hubData);
        } catch (RuntimeException failure) {
            request = CompletableFuture.failedFuture(failure);
        }
        CompletableFuture<Boolean> transfer = trackEntryTransfer(session, playerId, request);
        transfer.whenComplete((ignored, ignoredFailure) -> runMain(() -> {
            CompletableFuture<Boolean> pending = session.entryTransfers.get(playerId);
            if ((pending != null && pending != transfer)
                    || !isActiveTransferCallback(session, transferGeneration) || !isWaitingForPartyMembers(session)
                    || !session.id.equals(sessionIdByParticipant.get(playerId))) {
                return;
            }
            if (isInHub(player)) {
                arrivalGuard.markArrival(playerId);
                session.waitingAbsentParticipants.remove(playerId);
                notifyWaitingPartyMembers(session, playerId);
                tryEnqueueWaitingSession(session);
                return;
            }
            boolean othersWaiting = !session.partyKey.startsWith("solo:") && session.participants.stream()
                    .anyMatch(id -> !id.equals(playerId) && !session.waitingAbsentParticipants.contains(id) && isInHub(id));
            if (!othersWaiting) {
                completeSession(session, EndReason.HUB_TRANSFER_FAILED, false);
            } else if (player.isOnline()) {
                messageService.send(player, PlayerMsgId.P_7812);
            }
        }));
    }

    /**
     * 全員の Hub 滞在確認後、通常枠が満員のときだけ現在リーダーの優先回数を非同期消費します。
     * 消費結果はメインスレッドで反映し、未開始取消時は同じ操作 ID で返却します。
     * @param session 待機中のセッション
     */
    private void enqueueInstanceCreation(@NotNull Session session) {
        if (session.creationQueueTicketId != null) {
            return;
        }
        Party party = currentParty(session);
        UUID leaderId = party == null ? session.initiatorId : party.getLeaderId();
        Player leader = Bukkit.getPlayer(leaderId);
        AstPlayer payer = leader == null ? null : AstPlayerCache.get(leader);
        UUID operationId = UUID.randomUUID();
        session.creationQueueLeaderId = leaderId;
        session.creationQueueTicketId = session.id;
        InstanceCreationQueue.Ticket ticket = creationQueue.enqueueWithPriority(
                session.id,
                List.copyOf(session.participants),
                session.loaded.definition().displayName(),
                () -> payer == null ? CompletableFuture.completedFuture(false)
                        : plugin.getAccountBenefitsService().consumeInstancePriority(payer, operationId)
                                .whenComplete((consumed, error) -> refreshCreationQueue()),
                () -> plugin.getAccountBenefitsService().refundInstancePriority(payer, operationId),
                granted -> {
                    boolean started = beginQueuedInstanceCreation(session);
                    if (granted.reserved()) {
                        if (started) plugin.getAccountBenefitsService().confirmInstancePriority(operationId);
                        else plugin.getAccountBenefitsService().refundInstancePriority(payer, operationId);
                    }
                }
        );
        renderQueueStatus(session, ticket);
    }

    private @NotNull StartRequestResult acceptWaitingParticipant(
            @NotNull Session session,
            @NotNull Player player,
            @NotNull Consumer<StartRequestResult> onDeferredResult
    ) {
        UUID playerId = player.getUniqueId();
        Party party = currentParty(session);
        if (session.partyKey.startsWith("party:")
                && (party == null || !party.contains(playerId))) {
            return StartRequestResult.alreadyInProgress(session.loaded.definition().displayName());
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) {
            return StartRequestResult.of(StartStatus.NOT_GAMEPLAY);
        }
        DungeonDefinition definition = session.loaded.definition();
        if (!session.levelConfirmedParticipants.contains(playerId) && levelConfirmation.deferIfNeeded(
                astPlayer, session.id, definition.displayName(), definition.recommendedLevel(),
                () -> {
                    Party current = partyService.findParty(playerId);
                    if (isWaitingForPartyMembers(session) && sessionsById.get(session.id) == session
                            && session.partyKey.equals(partyKey(playerId, current))
                            && isInsideEntry(player, session.loaded)) {
                        session.levelConfirmedParticipants.add(playerId);
                        onDeferredResult.accept(acceptWaitingParticipant(session, player, onDeferredResult));
                    }
                },
                () -> {})) {
            return StartRequestResult.of(StartStatus.CONFIRMATION_PENDING);
        }
        LinkedHashSet<UUID> participantIds = new LinkedHashSet<>(session.participants);
        participantIds.add(player.getUniqueId());
        ChallengeParticipationRegistry.ReservationResult reservation = challengeParticipationRegistry.reserve(
                session.id,
                session.partyKey,
                participantIds,
                session.loaded.definition().displayName()
        );
        if (!reservation.acquired()) {
            return StartRequestResult.participantBusy(reservation.conflictingDisplayName());
        }
        if (!session.participants.contains(player.getUniqueId())) {
            addWaitingParticipant(session, player.getUniqueId(), player);
        }
        if (isInHub(player)) {
            session.waitingAbsentParticipants.remove(player.getUniqueId());
            notifyWaitingPartyMembers(session, player.getUniqueId());
            tryEnqueueWaitingSession(session);
            return StartRequestResult.of(StartStatus.ACCEPTED);
        }
        WorldMasterData hubData = worldService.getById(hubWorldId);
        if (hubData == null || worldService.resolveLoadedWorld(hubData) == null) {
            return StartRequestResult.of(StartStatus.HUB_UNAVAILABLE);
        }
        if (!session.entryTransfers.containsKey(playerId)) {
            showHubTransferIntro(player, session.id, session.loaded.definition().id());
            transferToHubAndPrepare(session, player, hubData);
        }
        return StartRequestResult.of(StartStatus.ACCEPTED);
    }

    private void tryEnqueueWaitingSession(@NotNull Session session) {
        if (!isWaitingForPartyMembers(session) || stopping) {
            return;
        }
        synchronizeWaitingParty(session);
        if (!isWaitingForPartyMembers(session)) {
            return;
        }
        if (!isCurrentWaitingPartyMembership(session)) {
            cancelWaitingTicket(session);
            return;
        }
        if (!allParticipantsInHub(session)) {
            return;
        }
        int count = session.participants.size();
        DungeonDefinition.IntRange allowed = session.loaded.definition().partySize();
        if (count < allowed.min() || count > allowed.max()) {
            return;
        }
        if (!confirmWaitingPartyLevels(session)) {
            cancelWaitingTicket(session);
            return;
        }
        enqueueInstanceCreation(session);
    }

    /** Hubに先着した参加者も、生成受付の前に本人から推奨レベル未満の続行を確認します。 */
    private boolean confirmWaitingPartyLevels(@NotNull Session session) {
        DungeonDefinition definition = session.loaded.definition();
        boolean ready = true;
        for (Player player : onlinePlayers(session.participants)) {
            UUID playerId = player.getUniqueId();
            if (session.levelConfirmedParticipants.contains(playerId)) {
                continue;
            }
            if (levelConfirmation.deferIfNeeded(
                    AstPlayerCache.get(player), session.id, definition.displayName(), definition.recommendedLevel(),
                    () -> {
                        if (session.participants.contains(playerId) && isInHub(player)) {
                            session.levelConfirmedParticipants.add(playerId);
                        }
                    },
                    () -> {
                        if (isWaitingForPartyMembers(session) && session.id.equals(sessionIdByParticipant.get(playerId))) {
                            leaveHubWaiting(player);
                        }
                    })) {
                ready = false;
            }
        }
        return ready;
    }

    /** 待機参加条件を再確認して生成を開始し、開始できた場合だけtrueを返します。 */
    private boolean beginQueuedInstanceCreation(@NotNull Session session) {
        if (session.ending || stopping || sessionsById.get(session.id) != session) {
            return false;
        }
        WorldMasterData hubData = worldService.getById(hubWorldId);
        if (hubData == null) {
            completeSession(session, EndReason.PARTICIPANT_REQUIREMENT_NOT_MET, false);
            return false;
        }
        World hubWorld = worldService.resolveLoadedWorld(hubData);
        retainEligiblePreparingParticipants(session, hubWorld);
        if (hubWorld == null || session.participants.size() < session.loaded.definition().partySize().min()) {
            completeSession(session, EndReason.PARTICIPANT_REQUIREMENT_NOT_MET, false);
            return false;
        }
        session.entryPreparation = new DungeonEntryPreparation(DungeonGenerationCutin.FRAME_COUNT);
        session.generationHubId = hubWorld.getUID();
        prepareAsync(session);
        beginGenerationPresentation(session);
        return true;
    }

    private @NotNull List<UUID> currentPartyParticipantIds(
            @NotNull Player leader,
            @Nullable Party party
    ) {
        if (party == null) {
            return List.of(leader.getUniqueId());
        }
        return party.members();
    }

    private @NotNull List<Player> onlinePlayers(@NotNull Collection<UUID> playerIds) {
        List<Player> online = new ArrayList<>();
        for (UUID playerId : playerIds) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline()) {
                online.add(player);
            }
        }
        return List.copyOf(online);
    }

    private void prepareAsync(@NotNull Session session) {
        CompletableFuture<PreparedPlan> preparation = new CompletableFuture<>();
        CompletableFuture<Void> preparationLifecycle = new CompletableFuture<>();
        session.preparationLifecycle = preparationLifecycle;
        boolean canUseJavaCutin = session.generationHubId != null && resourcePackService != null
                && onlinePlayers(session.participants).stream()
                .map(AstPlayerCache::get)
                .anyMatch(player -> player == null || !player.isBedrock());
        long transferGeneration = session.transferGeneration;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                DungeonLayout layout = layoutPlanner.plan(session.loaded.definition(), session.seed);
                if (canUseJavaCutin) {
                    buildGenerationCutinAsync(session, transferGeneration, layout);
                }
                DungeonBlockPlan blocks = blockPlanner.plan(session.loaded.definition(), layout);
                preparation.complete(new PreparedPlan(layout, blocks));
            } catch (Throwable failure) {
                preparation.completeExceptionally(failure);
            }
        });
        preparation.whenComplete((prepared, failure) -> runMain(() -> {
            if (session.ending || stopping || sessionsById.get(session.id) != session) {
                preparationLifecycle.complete(null);
                return;
            }
            if (failure != null) {
                preparationLifecycle.complete(null);
                failPreparation(session, failure);
                return;
            }
            session.layout = prepared.layout();
            session.blockPlan = prepared.blocks();
            initializeRoomStates(session);
            if (canUseJavaCutin && session.generationHubId != null) {
                session.entryBlockProgress = new DungeonInstanceWorldService.BlockApplicationProgress();
            }
            instanceWorldService.create(
                    session.id,
                    session.loaded.definition(),
                    session.loaded.instanceWorldData(),
                    prepared.blocks(),
                    session.entryBlockProgress
            ).whenComplete((instance, worldFailure) -> runMainNowOrSchedule(() -> {
                if (session.ending || stopping || sessionsById.get(session.id) != session) {
                    if (instance != null) {
                        instanceWorldService.destroyAsync(instance)
                                .whenComplete((destroyed, destroyFailure) -> preparationLifecycle.complete(null));
                    } else {
                        preparationLifecycle.complete(null);
                    }
                    return;
                }
                if (worldFailure != null) {
                    preparationLifecycle.complete(null);
                    failPreparation(session, worldFailure);
                    return;
                }
                try {
                    handleWorldReady(session, instance);
                } catch (RuntimeException failureDuringHandoff) {
                    failPreparation(session, failureDuringHandoff);
                } finally {
                    preparationLifecycle.complete(null);
                }
            }));
        }));
    }

    /**
     * 確定した配置から、ブロック計画と別の非同期タスクで共有図を一度だけ作ります。
     *
     * @param session 準備中のセッション
     * @param transferGeneration 図を受け取れるセッション世代
     * @param layout 同じセッションのブロック計画に渡す配置
     */
    private void buildGenerationCutinAsync(
            @NotNull Session session,
            long transferGeneration,
            @NotNull DungeonLayout layout
    ) {
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                DungeonGenerationCutin cutin;
                try {
                    cutin = DungeonGenerationCutin.create(layout);
                } catch (RuntimeException failure) {
                    logGenerationPresentationFailure(session.id, session.loaded.definition().id(), failure);
                    cutin = null;
                }
                DungeonGenerationCutin result = cutin;
                try {
                    runMain(() -> acceptGenerationCutin(session, transferGeneration, result));
                } catch (RuntimeException failure) {
                    logGenerationPresentationFailure(session.id, session.loaded.definition().id(), failure);
                }
            });
        } catch (RuntimeException failure) {
            logGenerationPresentationFailure(session.id, session.loaded.definition().id(), failure);
        }
    }

    /**
     * 同じセッションのハブ演出と開始カウントダウンで共有する生成図を受け取ります。
     *
     * @param session 準備中のセッション
     * @param transferGeneration 図を作り始めたセッション世代
     * @param cutin 共有する生成図。文字へ切り替える場合は {@code null}
     */
    private void acceptGenerationCutin(@NotNull Session session, long transferGeneration,
                                       @Nullable DungeonGenerationCutin cutin) {
        if (session.entryPreparation == null || stopping || !isActiveTransferCallback(session, transferGeneration)) {
            return;
        }
        session.generationCutin = cutin;
        if (session.generationHubId == null) {
            return;
        }
        int frame = session.entryPreparation.layoutReady();
        if (cutin != null) {
            showGenerationPresentationSafely(session, frame, System.nanoTime());
        }
    }

    /**
     * 全室を未開放で初期化し、STARTだけを開始待ち状態にします。
     *
     * @param session 配置計画を保持する準備中セッション
     */
    private void initializeRoomStates(@NotNull Session session) {
        for (DungeonLayout.Room room : session.layout.rooms()) {
            session.roomStates.put(room.id(), DungeonMapRoomState.LOCKED);
            session.liveMobsByRoom.put(room.id(), new LinkedHashSet<>());
        }
        session.roomStates.put(session.layout.startRoomId(), DungeonMapRoomState.AVAILABLE);
    }

    /**
     * 生成済みのワールドを記録し、同じtickで転送条件を検証して転送を要求します。
     *
     * @param session 生成中のセッション
     * @param instance 生成済みの一時ワールド
     */
    private void handleWorldReady(
            @NotNull Session session,
            @NotNull DungeonInstanceWorldService.InstanceWorld instance
    ) {
        session.instanceWorld = instance;
        sessionIdByWorld.put(instance.world().getUID(), session.id);
        transferIntoInstance(session, instance);
    }

    /**
     * 生成表示を終え、離脱中を除いた参加者が最少人数を満たす場合に転送を要求します。
     * 参加者全員の到着と開始地点の準備が済んだら、その場で10秒のカウントダウンを開始します。
     *
     * @param session 初回入場を進めるセッション
     * @param instance 生成済みの一時ワールド
     */
    private void transferIntoInstance(
            @NotNull Session session,
            @NotNull DungeonInstanceWorldService.InstanceWorld instance
    ) {
        dismissGenerationPresentation(session);
        WorldMasterData hubData = worldService.getById(hubWorldId);
        if (hubData == null) {
            completeSession(session, EndReason.PARTICIPANT_REQUIREMENT_NOT_MET, false);
            return;
        }
        retainEligiblePreparingParticipants(session, worldService.resolveLoadedWorld(hubData));
        List<Player> transferring = onlinePlayers(session.participants).stream()
                .filter(player -> !session.departingParticipants.contains(player.getUniqueId())).toList();
        if (transferring.size() < session.loaded.definition().partySize().min()) {
            completeSession(session, EndReason.PARTICIPANT_REQUIREMENT_NOT_MET, false);
            return;
        }
        DungeonBlockPlan.Position spawn = session.blockPlan.playerSpawn();
        Location target = new Location(instance.world(), spawn.x() + 0.5D, spawn.y(), spawn.z() + 0.5D);
        long transferGeneration = session.transferGeneration;
        Map<UUID, CompletableFuture<Boolean>> transfers = new LinkedHashMap<>();
        for (Player player : transferring) {
            UUID playerId = player.getUniqueId();
            CompletableFuture<Boolean> transfer = trackEntryTransfer(
                    session,
                    playerId,
                    worldService.teleportPlayerAsync(player, target.clone(), null,
                            () -> isActiveTransferCallback(session, transferGeneration)
                                    && session.participants.contains(playerId)
                                    && !session.departingParticipants.contains(playerId))
            );
            transfers.put(playerId, transfer);
        }
        CompletableFuture.allOf(transfers.values().toArray(CompletableFuture[]::new))
                .whenComplete((ignored, ignoredFailure) -> runMainNowOrSchedule(() -> {
                    if (!isActiveTransferCallback(session, transferGeneration)) {
                        return;
                    }
                    // 全体の完了結果には離脱済みの失敗も含まれるため、参加者ごとに照合します。
                    Set<UUID> arrived = activePlayersInWorld(session).stream()
                            .map(Player::getUniqueId).collect(Collectors.toSet());
                    if (!DungeonEntryPreparation.allRemainingParticipantsArrived(
                            session.participants, session.departingParticipants, transfers, arrived)) {
                        completeSession(session, EndReason.TRANSFER_FAILED, false);
                        return;
                    }
                    Logger.log(LogId.I_7002, session.id.toString(), instance.world().getName());
                    try {
                        createSessionControls(session, target);
                        session.entryPreparation.completeTransfers();
                        tickEntryStart(session);
                        if (!session.ending && !stopping && session.entryPreparation != null) {
                            session.entryStartTask = Bukkit.getScheduler().runTaskTimer(plugin,
                                    () -> tickEntryStart(session), ENTRY_START_PERIOD_TICKS, ENTRY_START_PERIOD_TICKS);
                        }
                    } catch (RuntimeException ex) {
                        Logger.log(LogId.E_7000, ex, session.id.toString(), session.loaded.definition().id());
                        completeSession(session, EndReason.PREPARATION_FAILED, false);
                    }
                }));
    }

    /** 開始地点の操作物と、各部屋内で攻略状態を示す案内表示を生成します。 */
    private void createSessionControls(@NotNull Session session, @NotNull Location playerSpawn) {
        session.returnGateLocation = playerSpawn.clone();
        session.returnGateDisplay = displayTextService.create(
                DisplayAnchor.fixed(playerSpawn.clone().add(0.0D, 2.4D, 0.0D)),
                DisplayTextOptions.defaults(PlayerMsgResource.getMessage(PlayerMsgId.P_7034.getId()))
                        .withLineWidth(280).withViewRange(48.0F).withShadowed(true)
        );
        createRoomStatusDisplays(session);
        Location controllerLocation = playerSpawn.clone().add(2.5D, 0.0D, 0.0D);
        DungeonCancelController controller = DungeonCancelController.spawn(session.id, controllerLocation, displayTextService);
        cancelControllers.put(session.id, controller);
        sessionIdByCancelInteraction.put(controller.interaction().getUniqueId(), session.id);
    }

    /**
     * 配置済みの全室へ、役割と攻略状態を示す固定TextDisplayを生成します。
     *
     * @param session 生成済みWorld、配置、ブロック計画、部屋状態を保持するセッション
     * @implNote TextDisplayを生成しセッションへ保持するため、メインスレッドから呼び出します。
     */
    private void createRoomStatusDisplays(@NotNull Session session) {
        for (DungeonLayout.Room room : session.layout.rooms()) {
            DungeonMapRoomState state = session.roomStates.get(room.id());
            if (state == null) {
                throw new IllegalStateException("Room state is missing: " + room.id());
            }
            DisplayTextService.ManagedTextDisplay display = displayTextService.create(
                    DisplayAnchor.fixed(roomStatusLocation(session, room)),
                    DisplayTextOptions.defaults(DungeonRoomStatusText.render(
                                    session.layout,
                                    room,
                                    state))
                            .withLineWidth(240)
                            .withViewRange(32.0F)
                            .withShadowed(true)
            );
            session.roomStatusDisplays.put(room.id(), display);
        }
    }

    /**
     * Mob候補座標のうち部屋中心に最も近い位置から、状態表示の固定座標を決定します。
     * 候補がない場合は部屋中心へ退避します。
     *
     * @param session 生成済みWorldとブロック計画を保持するセッション
     * @param room 表示対象の部屋
     * @return 天井内へ収まる状態表示座標
     */
    private @NotNull Location roomStatusLocation(
            @NotNull Session session,
            @NotNull DungeonLayout.Room room
    ) {
        List<DungeonBlockPlan.Position> spawnPoints = session.blockPlan.spawnPointsByRoom()
                .getOrDefault(room.id(), List.of());
        DungeonBlockPlan.Position anchor = spawnPoints.stream()
                .min(Comparator.comparingInt(position ->
                        Math.abs(position.x() - room.bounds().centerX())
                                + Math.abs(position.z() - room.bounds().centerZ())))
                .orElse(null);
        if (anchor == null) {
            return new Location(
                    session.instanceWorld.world(),
                    room.bounds().centerX() + 0.5D,
                    roomStatusY(session),
                    room.bounds().centerZ() + 0.5D
            );
        }
        return new Location(
                session.instanceWorld.world(),
                anchor.x() + 0.5D,
                roomStatusY(session),
                anchor.z() + 0.5D
        );
    }

    /**
     * 最小部屋高でも天井へ埋まらない状態表示Y座標を返します。
     *
     * @param session 部屋基準Yと高さを保持するセッション
     * @return 状態表示のWorld Y座標
     */
    private double roomStatusY(@NotNull Session session) {
        return Math.min(
                session.layout.baseY() + 4.6D,
                session.layout.baseY() + session.layout.roomHeight() - 1.5D
        );
    }

    /**
     * 生成済みの全室表示へ、現在の部屋状態を即時反映します。
     *
     * @param session 部屋状態と生成済み表示を保持するセッション
     */
    private void refreshRoomStatusDisplays(@NotNull Session session) {
        for (Map.Entry<Integer, DisplayTextService.ManagedTextDisplay> entry
                : session.roomStatusDisplays.entrySet()) {
            DungeonMapRoomState state = session.roomStates.get(entry.getKey());
            if (state == null) {
                continue;
            }
            entry.getValue().setText(DungeonRoomStatusText.render(
                    session.layout,
                    room(session, entry.getKey()),
                    state
            ));
        }
    }

    /**
     * 生成枠を取得したらハブで導入を再表示し、転送するまでの生成状況をサンプルします。
     *
     * @param session 生成枠を確保したセッション
     */
    private void beginGenerationPresentation(@NotNull Session session) {
        try {
            session.generationTask = Bukkit.getScheduler().runTaskTimer(plugin,
                    () -> tickGenerationPresentation(session), GENERATION_SAMPLE_PERIOD_TICKS, GENERATION_SAMPLE_PERIOD_TICKS);
        } catch (RuntimeException failure) {
            disableGenerationPresentation(session, failure);
            return;
        }
        showGenerationPresentationSafely(session, DungeonEntryPreparation.INTRO, System.nanoTime());
    }

    /**
     * ハブで配置の既存カウンタを観測し、生成図の表示だけを更新します。
     *
     * @param session 生成中のセッション
     */
    private void tickGenerationPresentation(@NotNull Session session) {
        if (session.generationHubId == null) {
            return;
        }
        if (session.ending || stopping || sessionsById.get(session.id) != session) {
            dismissGenerationPresentation(session);
            return;
        }
        DungeonInstanceWorldService.BlockApplicationProgress progress = session.entryBlockProgress;
        int frame = session.entryPreparation.sampleGeneration(progress == null ? 0 : progress.appliedPlacements(),
                progress == null ? 0 : progress.totalPlacements());
        showGenerationPresentationSafely(session, frame, System.nanoTime());
    }

    /**
     * 到着後の最初の表示と毎秒のカウントを進め、終了時に制限時間と戦闘を開始します。
     *
     * @param session 初回転送と開始地点の準備が済んだセッション
     */
    private void tickEntryStart(@NotNull Session session) {
        if (session.ending || stopping || sessionsById.get(session.id) != session) {
            stopEntryStart(session);
            return;
        }
        try {
            List<Player> players = activePlayersInWorld(session).stream()
                    .filter(player -> !session.departingParticipants.contains(player.getUniqueId())).toList();
            if (players.isEmpty()) {
                completeSession(session, EndReason.PARTICIPANT_REQUIREMENT_NOT_MET, false);
                return;
            }
            ChallengeStartCountdown.Tick tick = session.entryPreparation.advanceCountdown();
            if (tick == null) {
                return;
            }
            if (tick.phase() == ChallengeStartCountdown.Phase.COUNTDOWN) {
                showDungeonCountdown(session, players, tick.remainingSeconds());
                return;
            }
            stopEntryStart(session);
            session.startedParticipantCount = players.size();
            session.combatStarted = true;
            markMovementObservationStarted(session);
            resetChallengeBuffs(players);
            showDungeonCountdown(session, players, 0);
            session.startedAtMs = System.currentTimeMillis();
            startChallengeTimeLimit(session);
            completeSafeStartRoom(session);
        } catch (RuntimeException failure) {
            Logger.log(LogId.E_7000, failure, session.id.toString(), session.loaded.definition().id());
            completeSession(session, EndReason.SPAWN_FAILED, false);
        }
    }

    /**
     * 確定した本人へハブ転送を要求する前の導入を一度だけ出します。
     *
     * @param player 受付確定者
     * @param sessionId 受付セッションの ID
     * @param dungeonId ダンジョン定義の ID
     */
    private void showHubTransferIntro(@NotNull Player player, @NotNull UUID sessionId, @NotNull String dungeonId) {
        try {
            boolean usesGraphic = canViewGenerationGraphic(player.getUniqueId());
            Component intro = usesGraphic ? DungeonGenerationCutin.intro()
                    : PlayerMsgResource.getComponent(PlayerMsgId.P_7007.getId());
            Title.Times times = usesGraphic ? HUB_TRANSFER_INTRO_TIMES : HUB_TRANSFER_TEXT_TIMES;
            player.showTitle(Title.title(intro, Component.empty(), times));
        } catch (RuntimeException failure) {
            logGenerationPresentationFailure(sessionId, dungeonId, failure);
        }
    }

    /**
     * 生成演出の表示を試み、失敗した場合は演出側の周期タスクだけを終了します。
     * @param session 表示元のセッション
     * @param frame 共通フレーム番号または導入
     * @param nowNanos 再送判定に使う単調時計
     */
    private void showGenerationPresentationSafely(@NotNull Session session, int frame, long nowNanos) {
        try {
            showGenerationPresentation(session, frame, nowNanos);
        } catch (RuntimeException failure) {
            disableGenerationPresentation(session, failure);
        }
    }

    /**
     * 生成演出の障害を記録して表示を止めます。
     * @param session 表示元のセッション
     * @param failure 生成演出で起きた例外
     */
    private void disableGenerationPresentation(@NotNull Session session, @NotNull RuntimeException failure) {
        dismissGenerationPresentation(session);
        logGenerationPresentationFailure(session.id, session.loaded.definition().id(), failure);
    }

    /**
     * 生成演出の準備または表示で起きた例外を記録します。
     * @param sessionId 受付セッションの ID
     * @param dungeonId ダンジョン定義の ID
     * @param failure 生成演出で起きた例外
     */
    private void logGenerationPresentationFailure(@NotNull UUID sessionId, @NotNull String dungeonId,
                                                  @NotNull RuntimeException failure) {
        Logger.log(LogId.W_7000, failure, sessionId.toString(), dungeonId);
    }

    /**
     * 同じ生成フレームをハブに残る対応 Java 版へ送ります。ほかの接続には日本語を表示します。
     *
     * @param session 表示元のセッション
     * @param frame 共通フレーム番号または導入
     * @param nowNanos 再送判定に使う単調時計
     */
    private void showGenerationPresentation(@NotNull Session session, int frame, long nowNanos) {
        if (session.generationHubId == null || frame == DungeonEntryPreparation.HIDDEN) {
            return;
        }
        Component graphic = frame == DungeonEntryPreparation.INTRO ? DungeonGenerationCutin.intro()
                : session.generationCutin == null ? null : session.generationCutin.frame(frame);
        Title graphicTitle = graphic == null ? null : Title.title(graphic, Component.empty(), GENERATION_TITLE_TIMES);
        Title generating = Title.title(PlayerMsgResource.getComponent(PlayerMsgId.P_7230.getId()),
                Component.empty(), GENERATION_TITLE_TIMES);
        for (UUID playerId : session.participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline() || session.departingParticipants.contains(playerId)
                    || !session.id.equals(sessionIdByParticipant.get(playerId))
                    || !session.generationHubId.equals(player.getWorld().getUID())) {
                continue;
            }
            DungeonEntryPreparation.SentTitle update = DungeonEntryPreparation.SentTitle.next(
                    session.generationTitles.get(playerId), frame,
                    graphicTitle != null && canViewGenerationGraphic(playerId), nowNanos);
            if (update == null) {
                continue;
            }
            player.showTitle(update.usesGraphic() ? graphicTitle : generating);
            session.generationTitles.put(playerId, update);
        }
    }

    /** @param playerId 確認する接続 @return 描画用パックを適用済みの Java 版なら {@code true} */
    private boolean canViewGenerationGraphic(@NotNull UUID playerId) {
        return resourcePackService != null && resourcePackService.hasJavaDungeonGeneration(playerId);
    }

    /**
     * 生成図の再送を終了し、同じハブに残る参加者の表示を転送前に回収します。
     *
     * @param session 生成演出を終了するセッション
     */
    private void dismissGenerationPresentation(@NotNull Session session) {
        UUID hubId = session.generationHubId;
        if (session.entryPreparation != null) {
            session.entryPreparation.hideGeneration();
        }
        session.generationHubId = null;
        session.entryBlockProgress = null;
        Map<UUID, DungeonEntryPreparation.SentTitle> sentTitles = Map.copyOf(session.generationTitles);
        session.generationTitles.clear();
        if (session.generationTask != null) {
            BukkitTask task = session.generationTask;
            session.generationTask = null;
            cleanupSafely(session, "generation_task", task::cancel);
        }
        sentTitles.forEach((playerId, sentTitle) -> clearGenerationTitle(session, hubId, playerId, sentTitle));
    }

    /**
     * 離脱者の送信記録を一度だけ消費して、ハブにいる間に生成タイトルを回収します。
     * @param session 表示元のセッション
     * @param playerId 離脱する参加者の ID
     */
    private void clearParticipantGenerationTitle(@NotNull Session session, @NotNull UUID playerId) {
        DungeonEntryPreparation.SentTitle sentTitle = session.generationTitles.remove(playerId);
        clearGenerationTitle(session, session.generationHubId, playerId, sentTitle);
    }

    /**
     * 表示期限内かつ同じハブとセッションにいる場合だけ、消費済みの生成タイトルを消去します。
     * @param session 表示元のセッション
     * @param hubId 表示したハブの ID
     * @param playerId 表示した参加者の ID
     * @param sentTitle 消費した送信記録
     */
    private void clearGenerationTitle(@NotNull Session session, @Nullable UUID hubId, @NotNull UUID playerId,
                                      @Nullable DungeonEntryPreparation.SentTitle sentTitle) {
        if (hubId == null || sentTitle == null
                || !sentTitle.mayStillBeVisible(System.nanoTime(), GENERATION_TITLE_LIFETIME_NANOS)
                || !session.id.equals(sessionIdByParticipant.get(playerId))) {
            return;
        }
        try {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline() && hubId.equals(player.getWorld().getUID())) {
                player.clearTitle();
            }
        } catch (RuntimeException failure) {
            logGenerationPresentationFailure(session.id, session.loaded.definition().id(), failure);
        }
    }

    /** @param session 進行中の周期タスクを止めるセッション */
    private void cancelEntryStartTask(@NotNull Session session) {
        if (session.entryStartTask != null) {
            session.entryStartTask.cancel();
            session.entryStartTask = null;
        }
    }

    /** @param session 開始待機を終了するセッション */
    private void stopEntryStart(@NotNull Session session) {
        session.entryPreparation = null;
        session.generationCutin = null;
        cancelEntryStartTask(session);
    }

    /**
     * 生成時に用意した共通の図を添えて秒 tick と同期した開始演出を表示します。
     * @param session 今回の生成図を共有するセッション
     * @param players インスタンスに到着している参加者
     * @param seconds 残秒。0は開始演出
     */
    private void showDungeonCountdown(@NotNull Session session, @NotNull List<Player> players, int seconds) {
        String name = session.loaded.definition().displayName();
        Component mapFrame = session.generationCutin == null ? null : session.generationCutin.countdownFrame(seconds);
        for (Player player : players) {
            try {
                ChallengeCountdownPresentation.showDungeon(player, name, seconds, mapFrame);
            } catch (RuntimeException failure) {
                logGenerationPresentationFailure(session.id, session.loaded.definition().id(), failure);
            }
        }
    }

    /**
     * 実際に開始した挑戦の参加者からリセット対象バフを解除します。
     *
     * @param participants 同一ダンジョン World にいる実参加者
     */
    private void resetChallengeBuffs(@NotNull Collection<Player> participants) {
        if (statusService == null) {
            return;
        }
        for (Player participant : participants) {
            AstPlayer astPlayer = AstPlayerCache.get(participant);
            if (astPlayer != null) {
                statusService.removeChallengeResettableBuffs(astPlayer);
            }
        }
    }

    /**
     * ダンジョンクリアを通知し、対応パックへ専用音、非対応の接続へ標準音を一度送ります。
     * Bedrock 接続プレイヤーには報酬再表示用の {@code /drop} を表示します。
     *
     * @param players クリア時点でダンジョン World にいる参加者
     * @param name ダンジョン表示名
     */
    private void showDungeonClear(@NotNull List<Player> players, @NotNull String name) {
        for (Player player : players) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            PlayerMsgId subtitleId = astPlayer != null && astPlayer.isBedrock()
                    ? PlayerMsgId.P_7107
                    : PlayerMsgId.P_7106;
            player.showTitle(Title.title(
                    PlayerMsgResource.formatComponent(PlayerMsgId.P_7105.getId(), name),
                    PlayerMsgResource.getComponent(subtitleId.getId()),
                    COUNTDOWN_TITLE_TIMES
            ));
            if (!GameplaySound.tryPlayDungeonClear(player)) {
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.9F, 1.0F);
            }
        }
    }

    /** 制限時間が設定されたダンジョンの終了監視を開始します。 */
    private void startChallengeTimeLimit(@NotNull Session session) {
        Long timeLimitSeconds = session.loaded.definition().challenge().timeLimitSeconds();
        if (timeLimitSeconds == null) {
            return;
        }
        BukkitTask[] taskRef = new BukkitTask[1];
        taskRef[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (session.ending || sessionsById.get(session.id) != session || !session.combatStarted) {
                taskRef[0].cancel();
                session.challengeTimeLimitTask = null;
                return;
            }
            long elapsedSeconds = Math.max(0L, (System.currentTimeMillis() - session.startedAtMs) / 1_000L);
            if (elapsedSeconds >= timeLimitSeconds) {
                taskRef[0].cancel();
                session.challengeTimeLimitTask = null;
                message(session.participants, PlayerMsgId.P_7103,
                        session.loaded.definition().displayName());
                completeSession(session, EndReason.TIME_LIMIT, false);
            }
        }, 20L, 20L);
        session.challengeTimeLimitTask = taskRef[0];
    }

    private @NotNull List<Player> activePlayersInWorld(@NotNull Session session) {
        if (session.instanceWorld == null) return List.of();
        UUID worldId = session.instanceWorld.world().getUID();
        List<Player> result = new ArrayList<>();
        for (UUID participantId : session.participants) {
            Player player = Bukkit.getPlayer(participantId);
            if (player != null && player.isOnline() && player.getWorld().getUID().equals(worldId)) result.add(player);
        }
        return result;
    }

    /**
     * プレイヤー移動からACTIVE入口の後続入室、現在部屋、戦闘開始と部屋バー表示を処理します。
     *
     * @param player 移動する参加者
     * @param destination 移動先座標
     */
    public void handleMove(@NotNull Player player, @NotNull Location destination) {
        UUID sessionId = sessionIdByParticipant.get(player.getUniqueId());
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session == null || session.ending || session.instanceWorld == null || !session.combatStarted
                || destination.getWorld() == null
                || !destination.getWorld().getUID().equals(session.instanceWorld.world().getUID())) {
            return;
        }
        int x = destination.getBlockX();
        int y = destination.getBlockY();
        int z = destination.getBlockZ();
        if (tryEnterActiveRoomFromCorridor(session, player, x, y, z)) {
            return;
        }
        Integer currentRoomId = session.layout.rooms().stream()
                .filter(room -> contains(room, x, z))
                .map(DungeonLayout.Room::id)
                .findFirst()
                .orElse(null);
        Integer previousRoomId = session.currentRoomByParticipant.get(player.getUniqueId());
        if (currentRoomId == null) {
            session.currentRoomByParticipant.remove(player.getUniqueId());
        } else {
            session.currentRoomByParticipant.put(player.getUniqueId(), currentRoomId);
        }
        if (!java.util.Objects.equals(previousRoomId, currentRoomId)) {
            if (currentRoomId != null) {
                grantRoomEntryInvulnerability(player);
            }
            refreshOpenMaps(session);
        }
        for (DungeonLayout.Room room : session.layout.rooms()) {
            if (session.roomStates.get(room.id()) == DungeonMapRoomState.AVAILABLE && contains(room, x, z)) {
                activateRoom(session, room.id());
                showRoomBossBar(session, player, destination);
                return;
            }
        }
        showRoomBossBar(session, player, destination);
    }

    /**
     * ダンジョン攻略中の通常移動を概算距離として集計します。
     * テレポートイベントは呼び出し元で除外し、異常に長い1区間も記録しません。
     */
    public void recordMovement(@NotNull Player player, @NotNull Location from, @NotNull Location destination) {
        UUID sessionId = sessionIdByParticipant.get(player.getUniqueId());
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session == null || session.ending || !session.combatStarted || session.instanceWorld == null
                || from.getWorld() == null || destination.getWorld() == null
                || !from.getWorld().getUID().equals(session.instanceWorld.world().getUID())
                || !destination.getWorld().getUID().equals(session.instanceWorld.world().getUID())) return;
        double segment = from.distance(destination);
        if (!Double.isFinite(segment) || segment > PlayerActivityHistoryService.maxMovementSegmentMeters()) return;
        DungeonMovement movement = session.movementByParticipant.get(player.getUniqueId());
        if (movement == null) return;
        movement.distanceMeters += Math.max(0.0D, segment);
        movement.sampleCount++;
    }

    private void markMovementObservationStarted(@NotNull Session session) {
        for (DungeonMovement movement : session.movementByParticipant.values()) {
            movement.sampleCount = Math.max(1, movement.sampleCount);
        }
    }

    private void grantRoomEntryInvulnerability(@NotNull Player player) {
        if (invulnerabilityVisualService != null) {
            invulnerabilityVisualService.grantTemporary(
                    player,
                    PLAYER_ROOM_ENTRY_INVULNERABILITY_TICKS
            );
            return;
        }
        boolean wasInvulnerable = player.isInvulnerable();
        player.setInvulnerable(true);
        if (!wasInvulnerable) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    player.setInvulnerable(false);
                }
            }, PLAYER_ROOM_ENTRY_INVULNERABILITY_TICKS);
        }
    }

    /**
     * 進入可能なNORMAL／BOSS部屋を攻略中へ遷移させ、対応する遭遇戦を開始します。
     *
     * @param session 稼働セッション
     * @param roomId 進入した部屋ID
     */
    private void activateRoom(@NotNull Session session, int roomId) {
        if (session.roomStates.get(roomId) != DungeonMapRoomState.AVAILABLE || session.ending) {
            return;
        }
        session.roomStates.put(roomId, DungeonMapRoomState.ACTIVE);
        try {
            closeActiveRoomEntrance(session, roomId);
            refreshRoomStatusDisplays(session);
            refreshOpenMaps(session);
            activateRoomContent(session, roomId);
        } catch (RuntimeException failure) {
            Logger.log(LogId.E_7000, failure, session.id.toString(), session.loaded.definition().id());
            completeSession(session, EndReason.SPAWN_FAILED, false);
        }
    }

    /**
     * 部屋役割に応じたMobを生成します。STARTは防御的に遭遇戦を拒否して安全完了します。
     * ダンジョン Mob は視認距離外でも維持し、セッション終了時の明示的な回収対象とします。
     *
     * @param session 稼働セッション
     * @param roomId 攻略開始対象の部屋ID
     */
    private void activateRoomContent(@NotNull Session session, int roomId) {
        DungeonLayout.Room room = room(session, roomId);
        if (!DungeonRoomEncounterPolicy.hasEncounter(room)) {
            completeSafeStartRoom(session);
            return;
        }
        boolean bossRoom = room.role() == DungeonLayout.RoomRole.BOSS;
        List<MobTemplate> encounters;
        if (bossRoom) {
            encounters = List.of(session.loaded.bossMob());
        } else {
            List<DungeonEncounterPlanner.WeightedTemplate> pool = session.loaded.normalMobs().stream()
                    .map(entry -> new DungeonEncounterPlanner.WeightedTemplate(entry.template(), entry.weight()))
                    .toList();
            encounters = encounterPlanner.planNormalRoom(
                    session.loaded.definition(),
                    pool,
                    DungeonRoomEncounterPolicy.isFirstCombatRoom(room),
                    session.seed,
                    roomId
            );
        }

        List<DungeonBlockPlan.Position> spawnPoints = session.blockPlan.spawnPointsByRoom().get(roomId);
        SplittableRandom random = encounterRandom(session, roomId);
        if (!bossRoom) {
            spawnPoints = new ArrayList<>(spawnPoints);
            Collections.shuffle(spawnPoints, random.split());
        }
        World world = session.instanceWorld.world();
        List<NormalMobSpawn> placedSpawns = new ArrayList<>();
        Set<UUID> liveMobs = session.liveMobsByRoom.get(roomId);
        for (MobTemplate selected : encounters) {
            float yaw = (float) random.nextDouble(360.0D);
            Location location;
            NormalMobSpawn normalSpawn = null;
            if (bossRoom) {
                location = mobSpawnLocation(world, spawnPoints.getFirst(), yaw);
            } else {
                normalSpawn = findNormalMobSpawn(world, room, spawnPoints, selected, yaw, placedSpawns);
                if (normalSpawn == null) {
                    continue;
                }
                location = normalSpawn.location();
            }
            MobInstance mob = mobService.spawn(selected, location);
            if (mob != null) {
                BossMobScalingService.apply(mob, session.originalParticipants.size());
                mob.keepWhenUnobserved(true);
                liveMobs.add(mob.instanceId());
                mobBindings.put(mob.instanceId(), new MobBinding(session.id, roomId));
                recoverDungeonMobPosition(session, room, mob);
                if (normalSpawn != null) {
                    placedSpawns.add(normalSpawn);
                }
            }
        }
        message(session.participants, PlayerMsgId.P_7010, room.distanceFromStart() + 1);
        if (!liveMobs.isEmpty()) {
            if (bossRoom) {
                MobInstance boss = mobService.getInstance(liveMobs.iterator().next());
                if (boss != null) {
                    session.roomBossBars.updateBossRoom(roomId, boss);
                }
            } else {
                session.roomBossBars.startNormalRoom(roomId, liveMobs.size());
            }
            refreshRoomBossBars(session);
        }
        if (liveMobs.isEmpty()) {
            if (bossRoom) {
                completeSession(session, EndReason.SPAWN_FAILED, false);
            } else {
                clearRoom(session, roomId);
            }
        }
    }

    /**
     * シャッフル済みの候補から、部屋の中に収まり衝突せずに立てる位置を選びます。
     * 先に配置した Mob との重なりが少ない候補を優先し、同数なら同じ座標への集中を避けます。
     */
    private @Nullable NormalMobSpawn findNormalMobSpawn(
            @NotNull World world,
            @NotNull DungeonLayout.Room room,
            @NotNull List<DungeonBlockPlan.Position> spawnPoints,
            @NotNull MobTemplate template,
            float yaw,
            @NotNull List<NormalMobSpawn> placedSpawns
    ) {
        BoundingBox relativeBody = mobService.entityController()
                .getSpawnBounds(template, mobSpawnLocation(world, spawnPoints.getFirst(), yaw));
        if (relativeBody == null) {
            return null;
        }
        NormalMobSpawn fallback = null;
        int fewestOverlaps = Integer.MAX_VALUE;
        int fewestSamePosition = Integer.MAX_VALUE;
        for (DungeonBlockPlan.Position point : spawnPoints) {
            if (!world.isChunkLoaded(point.x() >> 4, point.z() >> 4)
                    || world.getBlockAt(point.x(), point.y() - 1, point.z()).isPassable()) {
                continue;
            }
            Location candidate = mobSpawnLocation(world, point, yaw);
            BoundingBox body = relativeBody.clone().shift(candidate.getX(), candidate.getY(), candidate.getZ());
            int minX = (int) Math.floor(body.getMinX());
            int maxX = (int) Math.floor(Math.nextDown(body.getMaxX()));
            int minZ = (int) Math.floor(body.getMinZ());
            int maxZ = (int) Math.floor(Math.nextDown(body.getMaxZ()));
            if (!contains(room, minX, minZ) || !contains(room, minX, maxZ)
                    || !contains(room, maxX, minZ) || !contains(room, maxX, maxZ)
                    || world.hasCollisionsIn(body)) {
                continue;
            }
            int overlapCount = 0;
            int samePositionCount = 0;
            for (NormalMobSpawn placed : placedSpawns) {
                if (body.overlaps(placed.body())) {
                    overlapCount++;
                }
                if (candidate.distanceSquared(placed.location()) == 0.0D) {
                    samePositionCount++;
                }
            }
            if (overlapCount == 0 && samePositionCount == 0) {
                return new NormalMobSpawn(candidate, body);
            }
            if (overlapCount < fewestOverlaps
                    || (overlapCount == fewestOverlaps && samePositionCount < fewestSamePosition)) {
                fallback = new NormalMobSpawn(candidate, body);
                fewestOverlaps = overlapCount;
                fewestSamePosition = samePositionCount;
            }
        }
        return fallback;
    }

    private @NotNull Location mobSpawnLocation(
            @NotNull World world, @NotNull DungeonBlockPlan.Position point, float yaw
    ) {
        return new Location(world, point.x() + 0.5D, point.y(), point.z() + 0.5D, yaw, 0.0F);
    }

    private record NormalMobSpawn(@NotNull Location location, @NotNull BoundingBox body) {}

    /**
     * DamageService の死亡確定後フックから呼ばれ、対象部屋の全滅を判定します。
     *
     * @param mobInstanceId 死亡確定した Mob instance UUID
     * @param deathLocation 破棄前に保存した死亡位置。最終Mobの位置へクリア戦績を表示します
     * @implNote Bukkit のブロック更新とセッション状態を変更するため、メインスレッドから呼び出す必要があります。
     */
    public void handleMobDefeated(@NotNull UUID mobInstanceId, @NotNull Location deathLocation) {
        requireMainThread();
        MobBinding binding = mobBindings.remove(mobInstanceId);
        nextMobReturnSearchTick.remove(mobInstanceId);
        if (binding == null) {
            return;
        }
        Session session = sessionsById.get(binding.sessionId());
        if (session == null || session.ending) {
            return;
        }
        Set<UUID> live = session.liveMobsByRoom.get(binding.roomId());
        if (live == null) {
            return;
        }
        live.remove(mobInstanceId);
        session.roomBossBars.updateNormalRoom(binding.roomId(), live.size());
        if (live.isEmpty() && session.roomStates.get(binding.roomId()) == DungeonMapRoomState.ACTIVE) {
            session.lastMobDeathLocation = deathLocation.clone();
            clearRoom(session, binding.roomId());
        }
    }

    /**
     * 戦闘部屋を攻略済みにし、通常子部屋または最終BOSS部屋のゲートを条件付きで解放します。
     *
     * @param session 稼働セッション
     * @param roomId 生存Mobが0になった部屋ID
     */
    private void clearRoom(@NotNull Session session, int roomId) {
        session.roomBossBars.removeRoom(roomId);
        session.roomStates.put(roomId, DungeonMapRoomState.CLEARED);
        openActiveRoomEntrance(session, roomId);
        DungeonLayout.Room cleared = room(session, roomId);
        Logger.log(LogId.I_7003, session.id.toString(), roomId, cleared.role().name());
        if (cleared.role() == DungeonLayout.RoomRole.BOSS) {
            refreshRoomStatusDisplays(session);
            refreshOpenMaps(session);
            message(session.participants, PlayerMsgId.P_7012, session.loaded.definition().displayName());
            beginClearedWait(session, cleared);
            return;
        }

        message(session.participants, PlayerMsgId.P_7011, cleared.distanceFromStart() + 1);
        unlockRoomsAfterClear(session, roomId);
        refreshRoomStatusDisplays(session);
        refreshOpenMaps(session);
    }

    /**
     * STARTを戦闘なしで攻略済みにし、最初の攻略先の状態とゲートだけを解放します。
     *
     * @param session 開始カウントを完了した稼働セッション
     */
    private void completeSafeStartRoom(@NotNull Session session) {
        int startRoomId = session.layout.startRoomId();
        DungeonStartRoomProgression.Transition transition =
                DungeonStartRoomProgression.complete(session.layout, session.roomStates);
        if (!transition.completed()) {
            return;
        }
        Logger.log(LogId.I_7003, session.id.toString(), startRoomId, DungeonLayout.RoomRole.START.name());
        for (DungeonLayout.Connection connection : transition.connectionsToOpen()) {
            openGate(session, connection.id());
        }
        refreshRoomStatusDisplays(session);
        refreshOpenMaps(session);
    }

    /**
     * 戦闘部屋のクリア条件から解放対象接続を求め、ゲート除去と子部屋状態更新を行います。
     *
     * @param session 稼働セッション
     * @param roomId 今回攻略済みになった部屋ID
     */
    private void unlockRoomsAfterClear(@NotNull Session session, int roomId) {
        for (DungeonLayout.Connection connection : DungeonBossGatePolicy.connectionsToUnlockAfterClear(
                session.layout,
                roomId,
                candidateRoomId -> session.roomStates.get(candidateRoomId) == DungeonMapRoomState.CLEARED
        )) {
            openGate(session, connection.id());
            if (session.roomStates.get(connection.toRoomId()) == DungeonMapRoomState.LOCKED) {
                session.roomStates.put(connection.toRoomId(), DungeonMapRoomState.AVAILABLE);
            }
        }
    }

    private void openGate(@NotNull Session session, int connectionId) {
        if (session.instanceWorld == null) {
            return;
        }
        List<DungeonBlockPlan.Position> visualBlocks = session.blockPlan.gateBlocksByConnection().get(connectionId);
        List<DungeonBlockPlan.Position> barrierBlocks = session.blockPlan.gateBarrierBlocksByConnection().get(connectionId);
        if (visualBlocks == null || barrierBlocks == null) {
            return;
        }
        gateReleaseService.release(session.instanceWorld.world(), visualBlocks, barrierBlocks);
    }

    /** ACTIVE へ遷移した子部屋の入口面へガラスを配置します。 */
    private void closeActiveRoomEntrance(@NotNull Session session, int roomId) {
        if (session.instanceWorld == null) {
            throw new IllegalStateException("Dungeon world is unavailable");
        }
        DungeonBlockPlan.RoomEntrance entrance = session.blockPlan.roomEntrancesByRoom().get(roomId);
        if (entrance == null) {
            throw new IllegalStateException("Room entrance is missing: " + roomId);
        }
        World world = session.instanceWorld.world();
        for (DungeonBlockPlan.Position position : entrance.gateBlocks()) {
            world.getBlockAt(position.x(), position.y(), position.z())
                    .setType(ACTIVE_ROOM_GATE_MATERIAL, false);
        }
        session.closedActiveRoomEntrances.add(roomId);
    }

    /** CLEARED へ遷移した部屋の一時ガラスを除去し、通常移動へ戻します。 */
    private void openActiveRoomEntrance(@NotNull Session session, int roomId) {
        if (session.instanceWorld == null || !session.closedActiveRoomEntrances.remove(roomId)) {
            return;
        }
        DungeonBlockPlan.RoomEntrance entrance = session.blockPlan.roomEntrancesByRoom().get(roomId);
        if (entrance == null) {
            return;
        }
        World world = session.instanceWorld.world();
        for (DungeonBlockPlan.Position position : entrance.gateBlocks()) {
            world.getBlockAt(position.x(), position.y(), position.z()).setType(Material.AIR, false);
        }
    }

    /**
     * ACTIVE 入口の通路側へ来た同セッション参加者を、部屋側へ一度だけ非同期転送します。
     *
     * @return 入口転送を開始済み、または同プレイヤーの転送が保留中なら {@code true}
     */
    private boolean tryEnterActiveRoomFromCorridor(
            @NotNull Session session,
            @NotNull Player player,
            int x,
            int y,
            int z
    ) {
        UUID playerId = player.getUniqueId();
        if (session.pendingRoomEntryByParticipant.containsKey(playerId)) {
            return true;
        }
        for (Map.Entry<Integer, DungeonBlockPlan.RoomEntrance> entry
                : session.blockPlan.roomEntrancesByRoom().entrySet()) {
            int roomId = entry.getKey();
            if (session.roomStates.get(roomId) != DungeonMapRoomState.ACTIVE
                    || !entry.getValue().corridorApproachBlocks().contains(
                    new DungeonBlockPlan.Position(x, y, z))) {
                continue;
            }
            if (!canRunActiveRoomEntry(session, player, roomId)) {
                return false;
            }
            session.pendingRoomEntryByParticipant.put(playerId, roomId);
            DungeonBlockPlan.Position destination = entry.getValue().roomDestination();
            Location target = new Location(
                    session.instanceWorld.world(),
                    destination.x() + 0.5D,
                    destination.y(),
                    destination.z() + 0.5D
            );
            CompletableFuture<Boolean> transfer;
            try {
                if (!canRunActiveRoomEntry(session, player, roomId)) {
                    session.pendingRoomEntryByParticipant.remove(playerId, roomId);
                    return false;
                }
                transfer = trackEntryTransfer(
                        session,
                        playerId,
                        PlayerTeleportService.teleportAsync(player, target)
                );
            } catch (RuntimeException failure) {
                session.pendingRoomEntryByParticipant.remove(playerId, roomId);
                throw failure;
            }
            transfer.whenComplete((success, failure) -> runMain(() -> {
                session.pendingRoomEntryByParticipant.remove(playerId, roomId);
                if (failure == null && Boolean.TRUE.equals(success)
                        && canRunActiveRoomEntry(session, player, roomId)) {
                    session.currentRoomByParticipant.put(playerId, roomId);
                    showRoomBossBar(session, player, player.getLocation());
                    grantRoomEntryInvulnerability(player);
                    refreshOpenMaps(session);
                }
            }));
            return true;
        }
        return false;
    }

    /** @return ACTIVE 入口転送の session・参加者・world・部屋状態がすべて現在も有効なら {@code true} */
    private boolean canRunActiveRoomEntry(
            @NotNull Session session,
            @NotNull Player player,
            int roomId
    ) {
        return !session.ending
                && sessionsById.get(session.id) == session
                && session.id.equals(sessionIdByParticipant.get(player.getUniqueId()))
                && session.participants.contains(player.getUniqueId())
                && player.isOnline()
                && session.instanceWorld != null
                && player.getWorld().getUID().equals(session.instanceWorld.world().getUID())
                && session.roomStates.get(roomId) == DungeonMapRoomState.ACTIVE
                && session.closedActiveRoomEntrances.contains(roomId);
    }

    /** コマンドによる自主離脱です。 */
    public @NotNull LeaveResult leave(@NotNull Player player) {
        requireMainThread();
        UUID sessionId = sessionIdByParticipant.get(player.getUniqueId());
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session == null || session.ending) {
            return LeaveResult.NO_SESSION;
        }
        requestParticipantLeave(session, player, false);
        return LeaveResult.LEFT;
    }

    /** @return 3.5 block以内にある中止装置のセッション ID。対象外なら {@code null} */
    public @Nullable UUID findNearbyCancelController(@NotNull Player player) {
        return cancelControllers.values().stream()
                .filter(controller -> controller.isNear(player))
                .map(DungeonCancelController::sessionId)
                .findFirst()
                .orElse(null);
    }

    /** @return Interaction に対応するセッション ID。対象外なら {@code null} */
    public @Nullable UUID resolveCancelInteraction(@NotNull org.bukkit.entity.Entity entity) {
        return sessionIdByCancelInteraction.get(entity.getUniqueId());
    }

    /**
     * 現在のパーティーリーダー、またはソロ開始者かを判定します。
     *
     * @param playerId 操作プレイヤー UUID
     * @param sessionId セッション ID
     * @return 中止またはクリア後の終了権限があれば {@code true}
     */
    public boolean isSessionLeader(@NotNull UUID playerId, @NotNull UUID sessionId) {
        Session session = sessionsById.get(sessionId);
        if (session == null || session.ending) return false;
        if (session.partyKey.startsWith("solo:")) return session.initiatorId.equals(playerId);
        Party party = partyService.findParty(playerId);
        return party != null && session.partyKey.equals("party:" + party.getPartyId()) && party.isLeader(playerId);
    }

    /**
     * クリア後の報酬待機中かを返し、操作GUIの終了表示に使います。
     * @param sessionId 対象セッションID
     * @return クリア済みかつ終了処理前なら {@code true}。未登録の場合は {@code false}
     */
    public boolean isClearedWaiting(@NotNull UUID sessionId) {
        Session session = sessionsById.get(sessionId);
        return session != null && session.cleared && !session.ending;
    }

    /**
     * リーダーによる全員強制帰還付き中止、またはクリア後の即時終了を実行します。
     * @param playerId 操作プレイヤーUUID
     * @param sessionId 対象セッションID
     * @return クリア後は FINISHED、クリア前は CANCELLED。権限・セッションが失効した場合は対応する拒否結果
     */
    public @NotNull CancelResult cancelForLeader(@NotNull UUID playerId, @NotNull UUID sessionId) {
        Session session = sessionsById.get(sessionId);
        if (session == null || session.ending) return CancelResult.NO_SESSION;
        if (!isSessionLeader(playerId, sessionId)) return CancelResult.NOT_LEADER;
        if (session.cleared) {
            completeSession(session, EndReason.CLEARED, true);
            return CancelResult.FINISHED;
        }
        completeSession(session, EndReason.CANCELLED, false);
        return CancelResult.CANCELLED;
    }

    /** ボス部屋クリア時の戦績・受取人・報酬を固定し、最終Mob位置へ結果を表示して30秒の受取猶予を開始します。 */
    private void beginClearedWait(@NotNull Session session, @NotNull DungeonLayout.Room bossRoom) {
        if (session.cleared || session.ending || session.instanceWorld == null) return;
        session.cleared = true;
        DungeonCancelController controller = cancelControllers.get(session.id);
        if (controller != null) controller.showFinishPrompt();
        session.roomBossBars.clear();
        List<Player> eligiblePlayers = activePlayersInWorld(session);
        showDungeonClear(eligiblePlayers, session.loaded.definition().displayName());
        try {
            for (Player player : eligiblePlayers) {
                AstPlayer astPlayer = AstPlayerCache.get(player);
                if (astPlayer == null) continue;
                List<DungeonRewardEntry> rewards = rollClearRewards(astPlayer, session.loaded.definition());
                session.rewardsByPlayer.put(player.getUniqueId(), new ArrayList<>(rewards));
                openRewardGui(session, player, 0);
                recordDungeonClear(astPlayer, session.loaded.definition());
                clearListener.accept(astPlayer, session.loaded.definition().id());
            }
            recordDungeonClearHistory(session);
        Location chestLocation = findRewardChestLocation(session, bossRoom);
        Block chest = chestLocation.getBlock();
        session.rewardChestLocation = chest.getLocation();
        if (!chest.getRelative(BlockFace.DOWN).getType().isSolid()) {
            chest.getRelative(BlockFace.DOWN).setType(
                    session.loaded.definition().theme().floor().getFirst().material(), false);
        }
        chest.getRelative(BlockFace.UP).setType(Material.AIR, false);
        chest.setType(Material.CHEST, false);
        if (chest.getBlockData() instanceof org.bukkit.block.data.type.Chest chestData) {
            chestData.setFacing(BlockFace.SOUTH);
            chest.setBlockData(chestData, false);
        }
        session.rewardDisplay = displayTextService.create(
                DisplayAnchor.fixed(chest.getLocation().clone().add(0.5D, 1.8D, 0.5D)),
                DisplayTextOptions.defaults(PlayerMsgResource.format(
                                PlayerMsgId.P_7033.getId(), session.loaded.definition().displayName()))
                        .withLineWidth(300).withViewRange(48.0F).withShadowed(true)
        );
        session.clearReturnEndsAtMs = System.currentTimeMillis() + CLEAR_RETURN_DELAY_TICKS * 50L;
        showCombatResult(session);
        session.clearReturnTask = Bukkit.getScheduler().runTaskLater(
                plugin,
                () -> completeSession(session, EndReason.CLEARED, true),
                CLEAR_RETURN_DELAY_TICKS
        );
        } catch (RuntimeException ex) {
            Logger.log(LogId.E_7000, ex, session.id.toString(), session.loaded.definition().id());
            completeSession(session, EndReason.SPAWN_FAILED, false);
        }
    }

    /**
     * ダンジョン全体の戦績を確定し、各自のボス報酬とクリア報酬を統合して個人表示します。
     * @param session クリア済みセッション
     * @implNote 同じ確定戦績をチャットへ送信し、統合表示は帰還時とPlugin停止時に回収します。
     */
    private void showCombatResult(@NotNull Session session) {
        long clearElapsedSeconds = Math.max(0L, (System.currentTimeMillis() - session.startedAtMs) / 1000L);
        String ranking = EncounterResultFormatter.format(session.combatStatistics, session.originalParticipants,
                session.deathsByPlayer, this::playerName);
        for (Player participant : activePlayersInWorld(session)) {
            messageService.send(participant, PlayerMsgId.P_6556, clearElapsedSeconds);
            for (String line : ranking.split("\n")) {
                if (!line.isBlank()) messageService.sendRaw(participant, line);
            }
        }
        if (session.lastMobDeathLocation == null) return;
        Location origin = session.lastMobDeathLocation.clone().add(0.0D, 2.4D, 0.0D);
        String heading = PlayerMsgResource.format(PlayerMsgId.P_6555.getId(), session.loaded.definition().displayName());
        String elapsed = PlayerMsgResource.format(PlayerMsgId.P_6556.getId(), clearElapsedSeconds);
        Supplier<String> countdown = () -> EncounterResultFormatter.formatCountdown(session.clearReturnEndsAtMs);
        for (Player participant : activePlayersInWorld(session)) {
            UUID viewerId = participant.getUniqueId();
            RewardResult rewards = session.bossDropResults.get(viewerId);
            Supplier<String> fallback = () -> EncounterResultFormatter.formatFallback(
                    heading, elapsed, countdown.get(), ranking, rewards);
            DisplayTextService.ManagedTextDisplay display = displayTextService.createEncounterRewardPlaque(
                    origin, fallback.get(), participant, CLEAR_RETURN_DELAY_TICKS,
                    widthMode -> EncounterResultFormatter.formatPlaque(heading, elapsed, countdown, ranking, rewards,
                            formatClearRewardRows(session.rewardsByPlayer.getOrDefault(viewerId, List.of())), widthMode));
            display.setDynamicText(fallback);
            session.resultDisplays.add(display);
        }
    }

    /**
     * 受取GUIと同じ確定済みクリア報酬をプレートの行にします。
     * @param rewards 閲覧者の抽選済み報酬
     * @return クリア報酬の見出しと各アイテム行。報酬がない場合は空
     */
    private List<CombatRewardPlaque.Row> formatClearRewardRows(List<DungeonRewardEntry> rewards) {
        if (rewards.isEmpty()) return List.of();
        List<CombatRewardPlaque.Row> rows = new ArrayList<>(rewards.size() + 1);
        rows.add(CombatRewardPlaque.Row.text(PlayerMsgResource.getMessage(PlayerMsgId.P_8088.getId())));
        for (DungeonRewardEntry reward : rewards) {
            ItemModel model = itemService.findLoadedById(reward.itemId());
            rows.add(MobDropPresentationService.formatRewardItem(model, reward.amount(), reward.configuredRate(), false));
        }
        return rows;
    }

    private void recordDungeonClearHistory(@NotNull Session session) {
        try {
            PlayerActivityHistoryService history = historyService;
            if (history == null || session.startedAtMs <= 0L || session.participantHistory.isEmpty()) return;
            List<PlayerActivityHistoryService.DungeonParticipant> participants = new ArrayList<>();
            for (UUID participantId : session.originalParticipants) {
                ActivityPlayerSnapshot player = session.participantHistory.get(participantId);
                if (player == null) continue;
                DungeonMovement movement = session.movementByParticipant.get(participantId);
                Double distance = movement == null || movement.sampleCount == 0 ? null : movement.distanceMeters;
                participants.add(new PlayerActivityHistoryService.DungeonParticipant(
                    player, distance, movement == null ? 0 : movement.sampleCount
                ));
            }
            history.recordDungeonClear(new PlayerActivityHistoryService.DungeonClearEvent(
                session.id,
                session.loaded.definition().id(),
                session.loaded.definition().displayName(),
                Instant.ofEpochMilli(session.startedAtMs),
                Instant.now(),
                participants
            ));
        } catch (RuntimeException ignored) {
            // 管理用履歴の生成失敗は、踏破済みセッションの報酬・帰還処理へ影響させない。
        }
    }

    /** 踏破記録をキャッシュとローカル差分へ反映し、完成スナップショット保存を予約します。 */
    private void recordDungeonClear(
            @NotNull AstPlayer astPlayer,
            @NotNull DungeonDefinition definition
    ) {
        UUID accountId = astPlayer.getAccount().getUuid();
        DungeonArchiveGui.ArchiveDungeon previous = archiveByAccount
                .getOrDefault(accountId, List.of()).stream()
                .filter(entry -> entry.dungeonId().equals(definition.id()))
                .findFirst()
                .orElse(null);
        long optimisticCount = previous == null ? 1L : previous.clearCount() + 1L;
        DungeonArchiveGui.ArchiveDungeon optimistic = archiveDungeon(
                definition, optimisticCount, Instant.now());
        archiveByAccount.put(accountId, mergeArchive(
                List.of(optimistic), archiveByAccount.getOrDefault(accountId, List.of())));
        adventureRecordStateService.recordDungeonClear(accountId, definition.id());
    }

    private @NotNull Location findRewardChestLocation(
            @NotNull Session session,
            @NotNull DungeonLayout.Room room
    ) {
        int centerX = (room.bounds().minX() + room.bounds().maxX()) / 2;
        int centerZ = (room.bounds().minZ() + room.bounds().maxZ()) / 2;
        int y = session.loaded.definition().generation().baseY() + 1;
        World world = session.instanceWorld.world();
        int maxRadius = Math.max(room.bounds().width(), room.bounds().depth());
        for (int radius = 0; radius <= maxRadius; radius++) {
            for (int x = centerX - radius; x <= centerX + radius; x++) {
                for (int z = centerZ - radius; z <= centerZ + radius; z++) {
                    if (Math.max(Math.abs(x - centerX), Math.abs(z - centerZ)) != radius) continue;
                    if (!contains(room, x, z)) continue;
                    Block candidate = world.getBlockAt(x, y, z);
                    if (candidate.getType().isAir() && candidate.getRelative(BlockFace.UP).getType().isAir()
                            && candidate.getRelative(BlockFace.DOWN).getType().isSolid()) {
                        return candidate.getLocation();
                    }
                }
            }
        }
        return new Location(world, centerX, y, centerZ);
    }

    /** 操作可能な報酬 CHEST と所有セッションです。 */
    public record DungeonRewardChestTarget(@NotNull UUID sessionId, @NotNull Block block) {
    }

    /**
     * 操作プレイヤーが受取対象である、同一ワールド内の報酬 CHEST を返します。
     *
     * @param player 操作プレイヤー
     * @return 操作可能な報酬 CHEST。参加中でない、受取対象でない、または回収終了後なら {@code null}
     */
    public @Nullable DungeonRewardChestTarget findRewardChestTarget(@NotNull Player player) {
        Session session = rewardSession(player, true);
        if (session == null) {
            return null;
        }
        Block block = session.rewardChestLocation.getBlock();
        return new DungeonRewardChestTarget(session.id, block);
    }

    /**
     * 共通 interaction gateway が選択した実チェストから個人 GUI を開きます。
     *
     * @param player 操作プレイヤー
     * @param block 視線候補として選択された報酬 CHEST
     * @return 報酬チェストとして処理した場合 {@code true}
     */
    public boolean openRewardChest(@NotNull Player player, @NotNull Block block) {
        Session session = rewardSession(player, true);
        if (session == null || block.getType() != Material.CHEST
                || !sameBlock(session.rewardChestLocation, block.getLocation())) return false;
        openRewardGui(session, player, 0);
        return true;
    }

    /**
     * クリア待機中に残っている未受取報酬の GUI を再表示します。
     * <p>
     * 報酬チェストへアクセスできない場合の再表示専用経路です。クリア待機中でない、
     * ダンジョン World 外、現在参加者でない、または未受取報酬が残っていない場合は開きません。
     *
     * @param player 操作プレイヤー
     * @return 報酬 GUI を開いた場合は {@code true}
     */
    public boolean openRewardDrop(@NotNull Player player) {
        Session session = rewardSession(player, false);
        if (session == null) {
            return false;
        }
        List<DungeonRewardEntry> rewards = session.rewardsByPlayer.get(player.getUniqueId());
        if (rewards == null || rewards.isEmpty()) {
            return false;
        }
        openRewardGui(session, player, 0);
        return true;
    }

    /**
     * プレイヤーが報酬を操作できるセッションを検証します。
     *
     * @param player 操作プレイヤー
     * @param requireRewardChest チェストの存在と Material も検証する場合は {@code true}
     * @return 条件を満たすセッション。対象外なら {@code null}
     */
    private @Nullable Session rewardSession(@NotNull Player player, boolean requireRewardChest) {
        UUID sessionId = sessionIdByParticipant.get(player.getUniqueId());
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session == null || session.ending || !session.cleared || session.instanceWorld == null
                || !session.participants.contains(player.getUniqueId())
                || !session.rewardsByPlayer.containsKey(player.getUniqueId())
                || !session.instanceWorld.world().getUID().equals(player.getWorld().getUID())) {
            return null;
        }
        if (!requireRewardChest) {
            return session;
        }
        if (session.rewardChestLocation == null) {
            return null;
        }
        World rewardWorld = session.rewardChestLocation.getWorld();
        if (rewardWorld == null) {
            return null;
        }
        Block rewardBlock = session.rewardChestLocation.getBlock();
        if (!DungeonRewardChestPolicy.canAccess(
                session.cleared,
                session.ending,
                session.participants,
                session.rewardsByPlayer,
                player.getUniqueId(),
                rewardWorld.getUID(),
                player.getWorld().getUID(),
                rewardBlock.getType()
        )) {
            return null;
        }
        return session;
    }

    private boolean sameBlock(@NotNull Location first, @NotNull Location second) {
        return first.getWorld() != null && second.getWorld() != null
                && first.getWorld().getUID().equals(second.getWorld().getUID())
                && first.getBlockX() == second.getBlockX()
                && first.getBlockY() == second.getBlockY()
                && first.getBlockZ() == second.getBlockZ();
    }

    private void openRewardGui(@NotNull Session session, @NotNull Player player, int page) {
        List<DungeonRewardEntry> rewards = session.rewardsByPlayer.get(player.getUniqueId());
        if (rewards == null) {
            messageService.send(player, PlayerMsgId.P_7032);
            return;
        }
        rewardGui.open(player, session.id, session.loaded.definition().displayName(), rewards, page);
    }

    /** @return 報酬 GUI view */
    public @NotNull DungeonRewardGui rewardGui() { return rewardGui; }

    /** @return 中止 GUI view */
    public @NotNull DungeonCancelGui cancelGui() { return cancelGui; }

    /** @return カルトグラフ現在地図 GUI view */
    public @NotNull DungeonMapGui mapGui() { return mapGui; }

    /** @return 本人向けカルトグラフ地図表示 */
    public @NotNull CartographHeldMap cartographHeldMap() { return cartographHeldMap; }

    /** @return 緊急時の未踏査区画選択 GUI view */
    public @NotNull DungeonEmergencyTeleportGui emergencyTeleportGui() { return emergencyTeleportGui; }

    /** @return カルトグラフ踏破記録 GUI view */
    public @NotNull DungeonArchiveGui archiveGui() { return archiveGui; }

    /**
     * 通常プレイモードでメインハンドが利用可能なカルトグラフ装備個体なら入力候補を返します。
     * 候補生成時には耐久消費や GUI 表示を行いません。
     *
     * @param player 操作プレイヤー
     * @return カルトグラフ候補。対象外なら {@code null}
     */
    public @Nullable CartographTarget findCartographTarget(@NotNull Player player) {
        ItemReference reference = findCartographReference(AstPlayerCache.get(player));
        return reference == null ? null : new CartographTarget(reference.equipmentInstanceId());
    }

    private @Nullable ItemReference findCartographReference(@Nullable AstPlayer astPlayer) {
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) {
            return null;
        }
        ItemReference reference = inventoryService.getItemReferenceInHand(
                astPlayer, org.bukkit.inventory.EquipmentSlot.HAND);
        if (reference == null || !reference.hasEquipmentInstanceId()) {
            return null;
        }
        ItemModel model = itemService.findLoadedById(reference.itemId());
        if (model == null || model.getEquipment() == null
                || model.getEquipment().getSlot() != ItemEquipmentSlot.TOOL
                || !MasterTagIds.Equipment.CARTOGRAPH.equals(model.getEquipment().getTag())) {
            return null;
        }
        return reference;
    }

    /** @return 指定装備個体が現在もメインハンドのカルトグラフなら {@code true} */
    public boolean isCurrentCartographTarget(
            @NotNull Player player,
            @NotNull String equipmentInstanceId
    ) {
        CartographTarget current = findCartographTarget(player);
        return current != null && current.equipmentInstanceId().equals(equipmentInstanceId);
    }

    /**
     * カルトグラフ右クリックを処理します。ダンジョン内では現在地図、外では踏破記録を開きます。
     *
     * @param player 操作プレイヤー
     */
    public void handleCartographRightClick(@NotNull Player player) {
        requireMainThread();
        AstPlayer astPlayer = AstPlayerCache.get(player);
        ItemReference reference = findCartographReference(astPlayer);
        if (astPlayer == null || reference == null) {
            messageService.send(player, PlayerMsgId.P_7063);
            return;
        }
        if (!cartographDurabilityService.hasRemainingDurability(reference)) {
            messageService.send(player, PlayerMsgId.P_7104);
            return;
        }
        UUID sessionId = sessionIdByParticipant.get(player.getUniqueId());
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session == null || session.ending || session.layout == null
                || session.instanceWorld == null
                || !player.getWorld().getUID().equals(session.instanceWorld.world().getUID())) {
            openArchiveAsync(astPlayer);
            return;
        }

        if (!cartographBindings.isBound(
                reference.equipmentInstanceId(), player.getUniqueId(), session.id)) {
            CartographDurabilityService.Result consumed =
                    cartographDurabilityService.consumeForNewRegistration(astPlayer, reference);
            if (consumed == CartographDurabilityService.Result.INSUFFICIENT) {
                messageService.send(player, PlayerMsgId.P_7062);
                return;
            }
            if (consumed != CartographDurabilityService.Result.CONSUMED) {
                messageService.send(player, PlayerMsgId.P_7063);
                return;
            }
            cartographBindings.bind(
                    reference.equipmentInstanceId(), player.getUniqueId(), session.id);
            messageService.send(player, PlayerMsgId.P_7064);
        }
        openMapPage(player, session.id, 0);
    }

    /** 指定セッションの現在地図を再検証して開きます。 */
    public void openMapPage(@NotNull Player player, @NotNull UUID sessionId, int page) {
        MapSnapshot snapshot = mapSnapshot(player, sessionId);
        if (snapshot == null) {
            messageService.send(player, PlayerMsgId.P_7075);
            player.closeInventory();
            return;
        }
        mapGui.open(player, snapshot, page);
    }

    /**
     * 緊急移動ボタンを処理します。
     * 未踏査区画が一つなら直ちに移動し、複数なら選択 GUI を開きます。
     *
     * @param player 操作プレイヤー
     * @param sessionId 緊急移動対象のセッション ID
     * @return 受理結果
     */
    public @NotNull EmergencyTeleportResult handleEmergencyTeleportButton(
            @NotNull Player player,
            @NotNull UUID sessionId
    ) {
        Session session = sessionsById.get(sessionId);
        if (session == null || session.ending || session.layout == null || session.instanceWorld == null
                || !session.id.equals(sessionIdByParticipant.get(player.getUniqueId()))
                || !session.participants.contains(player.getUniqueId())
                || !player.getWorld().getUID().equals(session.instanceWorld.world().getUID())) {
            return EmergencyTeleportResult.INVALID;
        }
        if (isEmergencyTeleportCoolingDown(session)) {
            return EmergencyTeleportResult.COOLDOWN;
        }
        List<DungeonEmergencyTeleportGui.RoomOption> options = emergencyRoomOptions(session);
        if (options.isEmpty()) {
            return EmergencyTeleportResult.NO_TARGET;
        }
        if (options.size() > 1) {
            emergencyTeleportGui.open(player, session.id, options, 0);
            return EmergencyTeleportResult.SELECTION_OPENED;
        }
        return startEmergencyTeleport(session, player, options.getFirst().roomId())
                ? EmergencyTeleportResult.TELEPORTING
                : EmergencyTeleportResult.INVALID;
    }

    /**
     * 指定ダンジョンの緊急転送クールダウン残秒を返します。
     *
     * @param sessionId 対象セッション ID
     * @return 残り秒数。不明なセッションなら {@code 0}
     */
    public long emergencyCooldownRemainingSeconds(@NotNull UUID sessionId) {
        Session session = sessionsById.get(sessionId);
        if (session == null) return 0L;
        return Math.max(0L, (session.emergencyCooldownEndsAtMs - System.currentTimeMillis() + 999L) / 1_000L);
    }

    /** 緊急未踏査区画の選択 GUI を指定ページで再表示します。 */
    public void openEmergencyTeleportSelectionPage(
            @NotNull Player player,
            @NotNull UUID sessionId,
            int page
    ) {
        Session session = sessionsById.get(sessionId);
        if (session == null || mapSnapshot(player, sessionId) == null || isEmergencyTeleportCoolingDown(session)) {
            messageService.send(player, PlayerMsgId.P_7102);
            player.closeInventory();
            return;
        }
        emergencyTeleportGui.open(player, sessionId, emergencyRoomOptions(session), page);
    }

    /**
     * 緊急区画選択 GUI で指定された未踏査区画への移動を開始します。
     *
     * @param player 操作プレイヤー
     * @param sessionId セッション ID
     * @param roomId 移動先部屋 ID
     * @return 移動開始の可否
     */
    public boolean selectEmergencyTeleportRoom(
            @NotNull Player player,
            @NotNull UUID sessionId,
            int roomId
    ) {
        Session session = sessionsById.get(sessionId);
        return session != null && !session.ending
                && session.participants.contains(player.getUniqueId())
                && !isEmergencyTeleportCoolingDown(session)
                && isEmergencyRoom(session, roomId)
                && startEmergencyTeleport(session, player, roomId);
    }

    /**
     * 緊急移動通知のクリック操作を処理します。
     * 操作元と同じダンジョンの参加者だけを、現在有効な同一移動先へ転送します。
     *
     * @param player 通知をクリックした参加者
     * @param sessionId セッション ID
     * @param roomId 通知に固定した移動先部屋 ID
     * @return 転送を開始した場合は {@code true}
     */
    public boolean joinEmergencyTeleport(
            @NotNull Player player,
            @NotNull UUID sessionId,
            int roomId
    ) {
        Session session = sessionsById.get(sessionId);
        if (session == null || session.ending
                || !session.participants.contains(player.getUniqueId())
                || session.emergencyTargetRoomId == null
                || session.emergencyTargetRoomId != roomId
                || !isEmergencyRoom(session, roomId)) {
            return false;
        }
        return teleportToEmergencyRoom(session, player, roomId, false);
    }

    private boolean startEmergencyTeleport(
            @NotNull Session session,
            @NotNull Player initiator,
            int roomId
    ) {
        if (session.emergencyTeleportInProgress || !isEmergencyRoom(session, roomId)) {
            return false;
        }
        session.emergencyTeleportInProgress = true;
        session.emergencyTargetRoomId = roomId;
        boolean started = teleportToEmergencyRoom(session, initiator, roomId, true);
        if (!started) {
            session.emergencyTeleportInProgress = false;
            session.emergencyTargetRoomId = null;
            return false;
        }
        for (UUID participantId : session.participants) {
            if (participantId.equals(initiator.getUniqueId())) {
                continue;
            }
            Player participant = Bukkit.getPlayer(participantId);
            if (participant != null && participant.isOnline()) {
                messageService.sendClickable(
                        participant,
                        PlayerMsgId.P_7101,
                        "/dungeon emergency join " + session.id + " " + roomId,
                        initiator.getName()
                );
            }
        }
        return true;
    }

    private boolean teleportToEmergencyRoom(
            @NotNull Session session,
            @NotNull Player player,
            int roomId,
            boolean initiator
    ) {
        DungeonLayout.Room room = session.layout == null ? null : session.layout.rooms().stream()
                .filter(candidate -> candidate.id() == roomId)
                .findFirst()
                .orElse(null);
        if (room == null || session.blockPlan == null || session.instanceWorld == null) {
            return false;
        }
        long transferGeneration = session.transferGeneration;
        trackEntryTransfer(session, player.getUniqueId(),
                worldService.teleportPlayerAsync(player, roomTeleportLocation(session, room), null))
                .whenComplete((success, failure) -> runMain(() -> {
                    if (!isActiveTransferCallback(session, transferGeneration)) {
                        return;
                    }
                    if (failure != null || !Boolean.TRUE.equals(success)) {
                        if (player.isOnline()) {
                            messageService.send(player, PlayerMsgId.P_7102);
                        }
                        if (initiator && session.emergencyTargetRoomId != null
                                && session.emergencyTargetRoomId == roomId) {
                            session.emergencyTeleportInProgress = false;
                            session.emergencyTargetRoomId = null;
                        }
                        return;
                    }
                    if (initiator && sessionsById.get(session.id) == session && !session.ending) {
                        session.emergencyTeleportInProgress = false;
                        session.emergencyCooldownEndsAtMs = System.currentTimeMillis()
                                + emergencyCooldownSeconds(session) * 1_000L;
                        Logger.log(LogId.I_7005, session.id.toString(),
                                session.loaded.definition().id(), player.getName(), roomId);
                        refreshOpenMaps(session);
                    }
                }));
        return true;
    }

    private @NotNull List<DungeonEmergencyTeleportGui.RoomOption> emergencyRoomOptions(
            @NotNull Session session
    ) {
        if (session.layout == null) {
            return List.of();
        }
        List<DungeonEmergencyTeleportGui.RoomOption> options = new ArrayList<>();
        for (int index = 0; index < session.layout.rooms().size(); index++) {
            DungeonLayout.Room room = session.layout.rooms().get(index);
            DungeonMapRoomState state = session.roomStates.get(room.id());
            if (state == DungeonMapRoomState.AVAILABLE || state == DungeonMapRoomState.ACTIVE) {
                options.add(new DungeonEmergencyTeleportGui.RoomOption(room.id(), index + 1, state));
            }
        }
        return List.copyOf(options);
    }

    private boolean isEmergencyRoom(@NotNull Session session, int roomId) {
        DungeonMapRoomState state = session.roomStates.get(roomId);
        return state == DungeonMapRoomState.AVAILABLE || state == DungeonMapRoomState.ACTIVE;
    }

    private boolean isEmergencyTeleportCoolingDown(@NotNull Session session) {
        return System.currentTimeMillis() < session.emergencyCooldownEndsAtMs;
    }

    private long emergencyCooldownSeconds(@NotNull Session session) {
        int roomCount = session.layout == null ? 1 : Math.max(1, session.layout.rooms().size());
        Long configuredLimit = session.loaded.definition().challenge().timeLimitSeconds();
        long baseSeconds = configuredLimit == null ? DEFAULT_CHALLENGE_TIME_LIMIT_SECONDS : configuredLimit;
        return Math.max(1L, baseSeconds / roomCount);
    }

    /**
     * 通常プレイモードの場合だけ、指定アカウントのキャッシュ済み踏破記録一覧を開きます。
     * @param player 表示対象プレイヤー
     * @param accountId 現在のプレイヤーアカウントと一致する表示対象アカウント
     * @param page 表示ページ
     */
    public void openArchiveListPage(
            @NotNull Player player,
            @NotNull UUID accountId,
            int page
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (!AccountModeGuard.isGameplayPlayer(astPlayer) || !astPlayer.getAccount().getUuid().equals(accountId)
                || !loadedArchiveAccounts.contains(accountId)) {
            return;
        }
        archiveGui.openList(player, accountId, archiveByAccount.getOrDefault(accountId, List.of()), page);
    }

    /**
     * 通常プレイモードの場合だけ、指定ダンジョンのキャッシュ済み報酬詳細を開きます。
     * @param player 表示対象プレイヤー
     * @param accountId 現在のプレイヤーアカウントと一致する表示対象アカウント
     * @param dungeonId 表示対象ダンジョン
     * @param listPage 戻り先の一覧ページ
     * @param detailPage 表示する詳細ページ
     */
    public void openArchiveDetails(
            @NotNull Player player,
            @NotNull UUID accountId,
            @NotNull String dungeonId,
            int listPage,
            int detailPage
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (!AccountModeGuard.isGameplayPlayer(astPlayer) || !astPlayer.getAccount().getUuid().equals(accountId)) {
            return;
        }
        DungeonArchiveGui.ArchiveDungeon dungeon = archiveByAccount
                .getOrDefault(accountId, List.of()).stream()
                .filter(entry -> entry.dungeonId().equals(dungeonId))
                .findFirst()
                .orElse(null);
        if (dungeon != null) {
            archiveGui.openDetails(player, accountId, dungeon, listPage, detailPage);
        }
    }

    private void openArchiveAsync(@NotNull AstPlayer astPlayer) {
        UUID accountId = astPlayer.getAccount().getUuid();
        if (loadedArchiveAccounts.contains(accountId)) {
            archiveGui.openList(
                    astPlayer.getBukkit(), accountId,
                    archiveByAccount.getOrDefault(accountId, List.of()), 0);
            return;
        }
        if (!loadingArchiveAccounts.add(accountId)) {
            messageService.send(astPlayer, PlayerMsgId.P_7065);
            return;
        }
        UUID playerId = astPlayer.getBukkit().getUniqueId();
        messageService.send(astPlayer, PlayerMsgId.P_7065);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                List<AdventureDungeonRecord> records = adventureRecordRepository.findDungeonRecords(accountId);
                runMain(() -> {
                    loadingArchiveAccounts.remove(accountId);
                    List<DungeonArchiveGui.ArchiveDungeon> loaded = buildArchive(records);
                    List<DungeonArchiveGui.ArchiveDungeon> merged = mergeArchive(
                            loaded, archiveByAccount.getOrDefault(accountId, List.of()));
                    archiveByAccount.put(accountId, merged);
                    loadedArchiveAccounts.add(accountId);
                    Player player = Bukkit.getPlayer(playerId);
                    AstPlayer current = player == null ? null : AstPlayerCache.get(player);
                    if (player != null && player.isOnline() && AccountModeGuard.isGameplayPlayer(current)
                            && current.getAccount().getUuid().equals(accountId)) {
                        archiveGui.openList(player, accountId, merged, 0);
                    }
                });
            } catch (RuntimeException failure) {
                Logger.log(LogId.E_7005, failure, accountId);
                runMain(() -> {
                    loadingArchiveAccounts.remove(accountId);
                    Player player = Bukkit.getPlayer(playerId);
                    if (player != null && player.isOnline()) {
                        messageService.send(player, PlayerMsgId.P_7066);
                    }
                });
            }
        });
    }

    private @NotNull List<DungeonArchiveGui.ArchiveDungeon> buildArchive(
            @NotNull List<AdventureDungeonRecord> records
    ) {
        return records.stream()
                .filter(record -> record.clearCount() > 0L)
                .map(this::toArchiveDungeon)
                .filter(java.util.Objects::nonNull)
                .sorted(Comparator
                        .comparing(DungeonArchiveGui.ArchiveDungeon::lastClearedAt)
                        .reversed()
                        .thenComparing(DungeonArchiveGui.ArchiveDungeon::displayName))
                .toList();
    }

    private @Nullable DungeonArchiveGui.ArchiveDungeon toArchiveDungeon(
            @NotNull AdventureDungeonRecord record
    ) {
        LoadedDefinition loaded = loadedDefinitions.get(record.dungeonId());
        if (loaded == null) {
            return null;
        }
        return archiveDungeon(
                loaded.definition(), record.clearCount(), record.lastClearedAt());
    }

    private @NotNull DungeonArchiveGui.ArchiveDungeon archiveDungeon(
            @NotNull DungeonDefinition definition,
            long clearCount,
            @NotNull Instant lastClearedAt
    ) {
        List<DungeonArchiveGui.ArchiveReward> rewards = new ArrayList<>();
        definition.clearRewards().items().stream()
                .filter(item -> !item.hidden())
                .forEach(item -> rewards.add(new DungeonArchiveGui.ArchiveReward(
                        item.itemId(), item.amount(), item.rate())));
        String lootTableId = definition.clearRewards().lootTable();
        if (lootTableId != null && !lootTableId.isBlank()) {
            LootModel loot = lootService.getLoaded(lootTableId);
            if (loot != null) {
                loot.flattenedEntries().forEach(entry -> rewards.add(
                        new DungeonArchiveGui.ArchiveReward(
                                entry.getItemId(),
                                entry.getMinAmount() == entry.getMaxAmount()
                                        ? Integer.toString(entry.getMinAmount())
                                        : entry.getMinAmount() + "~" + entry.getMaxAmount(),
                                entry.getWeight()
                        )
                ));
            }
        }
        return new DungeonArchiveGui.ArchiveDungeon(
                definition.id(), definition.displayName(), clearCount, lastClearedAt, rewards);
    }

    static @NotNull List<DungeonArchiveGui.ArchiveDungeon> mergeArchive(
            @NotNull List<DungeonArchiveGui.ArchiveDungeon> loaded,
            @NotNull List<DungeonArchiveGui.ArchiveDungeon> optimistic
    ) {
        Map<String, DungeonArchiveGui.ArchiveDungeon> merged = new LinkedHashMap<>();
        loaded.forEach(entry -> merged.put(entry.dungeonId(), entry));
        optimistic.forEach(entry -> merged.merge(entry.dungeonId(), entry, (first, second) ->
                second.clearCount() > first.clearCount()
                        || second.lastClearedAt().isAfter(first.lastClearedAt()) ? second : first));
        return merged.values().stream()
                .sorted(Comparator
                        .comparing(DungeonArchiveGui.ArchiveDungeon::lastClearedAt)
                        .reversed()
                        .thenComparing(DungeonArchiveGui.ArchiveDungeon::displayName))
                .toList();
    }

    /** 通常プレイモードで、現在の参加者所有権とカルトグラフbindingを満たす地図だけを返します。 */
    private @Nullable MapSnapshot mapSnapshot(
            @NotNull Player player,
            @NotNull UUID expectedSessionId
    ) {
        if (!AccountModeGuard.isGameplayPlayer(player)) {
            return null;
        }
        UUID indexedSessionId = sessionIdByParticipant.get(player.getUniqueId());
        Session session = sessionsById.get(expectedSessionId);
        if (!expectedSessionId.equals(indexedSessionId) || session == null || session.ending
                || session.layout == null || session.instanceWorld == null
                || !session.participants.contains(player.getUniqueId())
                || !player.getWorld().getUID().equals(session.instanceWorld.world().getUID())) {
            return null;
        }
        boolean ownsBinding = cartographBindings.findForPlayerSession(
                player.getUniqueId(), session.id) != null;
        if (!ownsBinding) {
            return null;
        }
        Map<Integer, DungeonMapRoomState> states = new LinkedHashMap<>();
        states.putAll(session.roomStates);
        return new MapSnapshot(
                session.id,
                session.loaded.definition().id(),
                session.loaded.definition().displayName(),
                session.layout,
                states,
                currentRoomId(session, player.getLocation()),
                player.getLocation().getYaw(),
                Math.max(0L, (session.emergencyCooldownEndsAtMs - System.currentTimeMillis() + 999L) / 1_000L)
        );
    }

    private @Nullable Integer currentRoomId(@NotNull Session session, @NotNull Location location) {
        int x = location.getBlockX();
        int z = location.getBlockZ();
        return session.layout.rooms().stream()
                .filter(room -> contains(room, x, z))
                .map(DungeonLayout.Room::id)
                .findFirst()
                .orElse(null);
    }

    /**
     * カルトグラフから指定された攻略済み部屋へプレイヤーを移動します。
     * 現在のセッション、参加者、地図 binding、現在地、部屋状態を再検証し、
     * 操作本人が ACTIVE 部屋内にいる場合は転送しません。
     *
     * @param player 操作プレイヤー
     * @param sessionId 地図を開いているセッション ID
     * @param roomId 移動先部屋 ID
     * @return 転送を開始した場合は {@code true}、対象が失効している場合は {@code false}
     */
    public boolean teleportToClearedRoom(
            @NotNull Player player,
            @NotNull UUID sessionId,
            int roomId
    ) {
        MapSnapshot snapshot = mapSnapshot(player, sessionId);
        if (snapshot == null
                || (snapshot.currentRoomId() != null
                && snapshot.roomStates().getOrDefault(
                snapshot.currentRoomId(), DungeonMapRoomState.LOCKED) == DungeonMapRoomState.ACTIVE)
                || snapshot.roomStates().getOrDefault(roomId, DungeonMapRoomState.LOCKED)
                != DungeonMapRoomState.CLEARED) {
            return false;
        }
        Session session = sessionsById.get(sessionId);
        if (session == null || session.blockPlan == null || session.instanceWorld == null) {
            return false;
        }
        UUID playerId = player.getUniqueId();
        String equipmentInstanceId = cartographBindings.findForPlayerSession(playerId, sessionId);
        long transferGeneration = session.transferGeneration;
        if (equipmentInstanceId == null
                || session.cartographTransfers.containsKey(playerId)
                || !canRunCartographTeleport(
                session, player, equipmentInstanceId, roomId, transferGeneration)) {
            return false;
        }
        DungeonLayout.Room room = session.layout.rooms().stream()
                .filter(candidate -> candidate.id() == roomId)
                .findFirst()
                .orElse(null);
        if (room == null) {
            return false;
        }
        Location target = roomTeleportLocation(session, room);
        trackCartographTransfer(
                session,
                playerId,
                worldService.teleportPlayerAsync(
                        player,
                        target,
                        () -> notifyCartographTeleportSuccess(session, player, transferGeneration),
                        () -> canRunCartographTeleport(
                                session, player, equipmentInstanceId, roomId, transferGeneration)
                ))
                .whenComplete((success, failure) -> {
                    if (failure != null || !Boolean.TRUE.equals(success)) {
                        runMain(() -> {
                            if (player.isOnline()
                                    && isActiveTransferCallback(session, transferGeneration)
                                    && isCurrentParticipant(session, playerId)) {
                                messageService.send(player, PlayerMsgId.P_7091);
                            }
                        });
                    }
                });
        return true;
    }

    private void notifyCartographTeleportSuccess(
            @NotNull Session session,
            @NotNull Player player,
            long transferGeneration
    ) {
        if (!isActiveTransferCallback(session, transferGeneration)
                || !isCurrentParticipant(session, player.getUniqueId())
                || !player.isOnline()) {
            return;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer != null) {
            cartographTeleportListener.accept(astPlayer, session.loaded.definition().id());
        }
    }

    /** 実転送直前にも、通常プレイモード・カルトグラフ転送の全所有権・部屋状態を検証します。 */
    private boolean canRunCartographTeleport(
            @NotNull Session session,
            @NotNull Player player,
            @NotNull String equipmentInstanceId,
            int targetRoomId,
            long transferGeneration
    ) {
        UUID playerId = player.getUniqueId();
        if (!AccountModeGuard.isGameplayPlayer(player)
                || !isActiveTransferCallback(session, transferGeneration)
                || !session.id.equals(sessionIdByParticipant.get(playerId))
                || !session.participants.contains(playerId)
                || !player.isOnline()
                || session.instanceWorld == null
                || !player.getWorld().getUID().equals(session.instanceWorld.world().getUID())
                || !cartographBindings.isBound(equipmentInstanceId, playerId, session.id)
                || session.roomStates.getOrDefault(
                targetRoomId, DungeonMapRoomState.LOCKED) != DungeonMapRoomState.CLEARED) {
            return false;
        }
        Integer currentRoomId = currentRoomId(session, player.getLocation());
        return currentRoomId == null
                || session.roomStates.getOrDefault(
                currentRoomId, DungeonMapRoomState.LOCKED) != DungeonMapRoomState.ACTIVE;
    }

    private @NotNull Location roomTeleportLocation(
            @NotNull Session session,
            @NotNull DungeonLayout.Room room
    ) {
        World world = session.instanceWorld.world();
        List<DungeonBlockPlan.Position> spawnPoints = session.blockPlan.spawnPointsByRoom()
                .getOrDefault(room.id(), List.of());
        DungeonBlockPlan.Position position = spawnPoints.stream()
                .filter(candidate -> isSafeTeleportPosition(world, candidate))
                .findFirst()
                .orElseGet(() -> findSafeRoomPosition(world, session.layout.baseY() + 1, room)
                        .orElseGet(() -> spawnPoints.isEmpty()
                                ? new DungeonBlockPlan.Position(
                                        room.bounds().centerX(), session.layout.baseY() + 1,
                                        room.bounds().centerZ())
                                : spawnPoints.getFirst()));
        return new Location(
                world,
                position.x() + 0.5D,
                position.y(),
                position.z() + 0.5D
        );
    }

    private boolean isSafeTeleportPosition(
            @NotNull World world,
            @NotNull DungeonBlockPlan.Position position
    ) {
        Block feet = world.getBlockAt(position.x(), position.y(), position.z());
        Block head = feet.getRelative(BlockFace.UP);
        Block floor = feet.getRelative(BlockFace.DOWN);
        return feet.isPassable() && head.isPassable() && !floor.isPassable();
    }

    private @NotNull Optional<DungeonBlockPlan.Position> findSafeRoomPosition(
            @NotNull World world,
            int y,
            @NotNull DungeonLayout.Room room
    ) {
        int centerX = room.bounds().centerX();
        int centerZ = room.bounds().centerZ();
        List<DungeonBlockPlan.Position> candidates = new ArrayList<>();
        for (int x = room.bounds().minX() + 1; x < room.bounds().maxX(); x++) {
            for (int z = room.bounds().minZ() + 1; z < room.bounds().maxZ(); z++) {
                candidates.add(new DungeonBlockPlan.Position(x, y, z));
            }
        }
        candidates.sort(Comparator
                .comparingInt((DungeonBlockPlan.Position candidate) ->
                        Math.abs(candidate.x() - centerX) + Math.abs(candidate.z() - centerZ))
                .thenComparingInt(DungeonBlockPlan.Position::x)
                .thenComparingInt(DungeonBlockPlan.Position::z));
        return candidates.stream().filter(candidate -> isSafeTeleportPosition(world, candidate)).findFirst();
    }

    /**
     * 現在地図を開いているプレイヤーの向きだけを再描画します。
     * 地図を開いていない、またはセッション・参加資格が失効している場合は何もしません。
     *
     * @param player 向きを再描画するプレイヤー
     */
    public void refreshOpenMap(@NotNull Player player) {
        UUID sessionId = sessionIdByParticipant.get(player.getUniqueId());
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session == null || session.ending || session.instanceWorld == null) {
            return;
        }
        DungeonMapGui.Holder holder = mapGui.holder(player.getOpenInventory().getTopInventory());
        if (holder == null || !holder.sessionId().equals(session.id)
                || !holder.playerId().equals(player.getUniqueId())) {
            return;
        }
        MapSnapshot snapshot = mapSnapshot(player, session.id);
        if (snapshot != null) {
            mapGui.open(player, snapshot, holder.pageIndex());
        }
    }

    private void refreshOpenMaps(@NotNull Session session) {
        for (UUID playerId : session.participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline()) {
                continue;
            }
            DungeonMapGui.Holder holder = mapGui.holder(player.getOpenInventory().getTopInventory());
            if (holder != null && holder.sessionId().equals(session.id)
                    && holder.playerId().equals(playerId)) {
                MapSnapshot snapshot = mapSnapshot(player, session.id);
                if (snapshot != null) {
                    mapGui.open(player, snapshot, holder.pageIndex());
                }
            }
        }
    }

    /** カルトグラフ入力候補の装備個体 ID です。 */
    public record CartographTarget(@NotNull String equipmentInstanceId) {
    }

    /** GUI 公開用の不変ダンジョン地図スナップショットです。 */
    public record MapSnapshot(
            @NotNull UUID sessionId,
            @NotNull String dungeonId,
            @NotNull String displayName,
            @NotNull DungeonLayout layout,
            @NotNull Map<Integer, DungeonMapRoomState> roomStates,
            @Nullable Integer currentRoomId,
            float playerYaw,
            long emergencyCooldownRemainingSeconds
    ) {
        public MapSnapshot(
                @NotNull UUID sessionId,
                @NotNull String dungeonId,
                @NotNull String displayName,
                @NotNull DungeonLayout layout,
                @NotNull Map<Integer, DungeonMapRoomState> roomStates,
                @Nullable Integer currentRoomId
        ) {
            this(sessionId, dungeonId, displayName, layout, roomStates, currentRoomId, 0.0F, 0L);
        }

        public MapSnapshot(
                @NotNull UUID sessionId,
                @NotNull String dungeonId,
                @NotNull String displayName,
                @NotNull DungeonLayout layout,
                @NotNull Map<Integer, DungeonMapRoomState> roomStates,
                @Nullable Integer currentRoomId,
                float playerYaw
        ) {
            this(sessionId, dungeonId, displayName, layout, roomStates, currentRoomId, playerYaw, 0L);
        }

        public MapSnapshot { roomStates = Map.copyOf(roomStates); }
    }

    /**
     * 報酬 GUI のクリックを処理します。
     *
     * @param player 操作プレイヤー
     * @param sessionId セッション ID
     * @param page 0始まりページ
     * @param slot GUI raw slot
     * @param expectedClaimId GUI 描画時に slot へ固定した claim ID
     */
    public void handleRewardClick(
            @NotNull Player player,
            @NotNull UUID sessionId,
            int page,
            int slot,
            @Nullable UUID expectedClaimId
    ) {
        Session session = sessionsById.get(sessionId);
        if (session == null || session.ending || !session.cleared
                || !session.participants.contains(player.getUniqueId())) {
            messageService.send(player, PlayerMsgId.P_7032);
            player.closeInventory();
            return;
        }
        List<DungeonRewardEntry> rewards = session.rewardsByPlayer.get(player.getUniqueId());
        if (rewards == null) {
            messageService.send(player, PlayerMsgId.P_7032);
            player.closeInventory();
            return;
        }
        if (slot == DungeonRewardGui.CLAIM_ALL_SLOT) {
            handleAllRewards(player, session, page, rewards);
            return;
        }
        if (slot == DungeonRewardGui.PREVIOUS_SLOT) {
            openRewardGui(session, player, Math.max(0, page - 1));
            return;
        }
        if (slot == DungeonRewardGui.NEXT_SLOT) {
            openRewardGui(session, player, page + 1);
            return;
        }
        if (slot < 0 || slot >= DungeonRewardGui.CONTENT_SIZE) return;
        if (expectedClaimId == null) return;
        int index = findRewardIndex(rewards, expectedClaimId);
        if (index < 0) return;
        DungeonRewardEntry reward = rewards.get(index);
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null || (afkService != null && afkService.isAfk(astPlayer))) {
            return;
        }
        ItemModel model = itemService.findLoadedById(reward.itemId());
        if (model == null) model = itemService.loadItem(reward.itemId());
        if (model == null) {
            messageService.send(player, PlayerMsgId.P_7032);
            return;
        }
        int granted = inventoryService.addItemToNormalInventory(astPlayer, model, reward.amount(), REWARD_SOURCE);
        if (granted <= 0) {
            messageService.send(player, PlayerMsgId.P_7031);
            return;
        }
        GuiSound.ITEM_RECEIVE.play(player);
        if (granted >= reward.amount()) rewards.remove(index);
        else rewards.set(index, reward.withAmount(reward.amount() - granted));
        openRewardGui(session, player, page);
    }

    /**
     * 未受取報酬を一つのインベントリ変更として全件付与します。
     * 容量不足または準備失敗時は一件も claim せず、生成済み装備個体も操作前へ戻します。
     *
     * @param player 操作プレイヤー
     * @param session クリア待機中セッション
     * @param page 再描画する0始まりページ
     * @param rewards 操作プレイヤーの未受取報酬
     */
    private void handleAllRewards(
            @NotNull Player player,
            @NotNull Session session,
            int page,
            @NotNull List<DungeonRewardEntry> rewards
    ) {
        if (rewards.isEmpty()) {
            messageService.send(player, PlayerMsgId.P_7032);
            return;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null || (afkService != null && afkService.isAfk(astPlayer))) {
            return;
        }

        List<ItemModel> models = resolveRewardModels(rewards);
        if (models == null) {
            messageService.send(player, PlayerMsgId.P_7032);
            return;
        }
        try {
            List<InventoryService.NormalInventoryReward> inventoryRewards = new ArrayList<>(rewards.size());
            for (int index = 0; index < rewards.size(); index++) {
                inventoryRewards.add(new InventoryService.NormalInventoryReward(
                        models.get(index), rewards.get(index).amount()));
            }
            InventoryService.InventoryGrantReceipt receipt = inventoryService
                    .addRewardsToNormalInventoryAtomically(astPlayer, inventoryRewards, REWARD_SOURCE);
            if (receipt == null) {
                messageService.send(player, PlayerMsgId.P_7031);
                return;
            }
        } catch (RuntimeException failure) {
            Logger.log(LogId.E_7001, failure, player.getName(), "reward_claim_all");
            messageService.send(player, PlayerMsgId.P_7001);
            return;
        }

        rewards.clear();
        GuiSound.ITEM_RECEIVE.play(player);
        openRewardGui(session, player, page);
    }

    /**
     * 未受取報酬のアイテム定義を現在のロード済み状態から解決します。
     *
     * @param rewards 未受取報酬
     * @return 報酬順のアイテム定義。1件でも未解決なら {@code null}
     */
    private @Nullable List<ItemModel> resolveRewardModels(@NotNull List<DungeonRewardEntry> rewards) {
        List<ItemModel> models = new ArrayList<>(rewards.size());
        for (DungeonRewardEntry reward : rewards) {
            ItemModel model = itemService.findLoadedById(reward.itemId());
            if (model == null) model = itemService.loadItem(reward.itemId());
            if (model == null) return null;
            models.add(model);
        }
        return models;
    }

    static boolean canRejoinParticipant(
            @NotNull Collection<UUID> originalParticipants,
            @NotNull Collection<UUID> gateReturnEligible,
            @NotNull UUID playerId
    ) {
        return originalParticipants.contains(playerId) && gateReturnEligible.contains(playerId);
    }

    /**
     * 待機ハブ離脱中の参加者を Dungeon Sidebar の対象から除外します。
     *
     * @param participantIds 現在セッションの参加者
     * @param waitingAbsentParticipantIds 待機ハブから離脱した参加者
     * @param playerId Sidebar 判定対象
     * @return Sidebar 対象なら {@code true}
     */
    static boolean isSidebarParticipant(
            @NotNull Collection<UUID> participantIds,
            @NotNull Collection<UUID> waitingAbsentParticipantIds,
            @NotNull UUID playerId
    ) {
        return participantIds.contains(playerId) && !waitingAbsentParticipantIds.contains(playerId);
    }

    static @NotNull List<DungeonRewardEntry> createRewardEntries(
            @NotNull Collection<MobDropResultItem> rolledItems
    ) {
        return rolledItems.stream()
                .sorted(Comparator.comparingDouble(MobDropResultItem::dropRate))
                .map(item -> new DungeonRewardEntry(
                        UUID.randomUUID(), item.itemId(), item.amount(), item.dropRate()))
                .toList();
    }

    /**
     * AFK中でなければダンジョンクリア報酬を抽選して受取用エントリへ変換します。
     *
     * @param recipient 報酬受取候補者
     * @param definition クリア済みダンジョン定義
     * @return AFK中なら空、それ以外は抽選済み報酬エントリ
     */
    @NotNull List<DungeonRewardEntry> rollClearRewards(
            @NotNull AstPlayer recipient,
            @NotNull DungeonDefinition definition
    ) {
        if (afkService != null && afkService.isAfk(recipient)) {
            return List.of();
        }
        MobDropResult result = mobDropService.roll(definition.clearRewards(), recipient);
        return createRewardEntries(result.items());
    }

    static int findRewardIndex(
            @NotNull List<DungeonRewardEntry> rewards,
            @NotNull UUID expectedClaimId
    ) {
        for (int index = 0; index < rewards.size(); index++) {
            if (rewards.get(index).claimId().equals(expectedClaimId)) return index;
        }
        return -1;
    }

    /** @return 指定 Mob が進行中ダンジョンに紐付く場合 {@code true} */
    public boolean isDungeonMob(@NotNull UUID mobInstanceId) {
        return mobBindings.containsKey(mobInstanceId);
    }

    /**
     * Mob個体に紐付くダンジョンの開始時参加人数を、メインスレッドで返します。
     *
     * @param mobInstanceId ダンジョンMobの個体ID
     * @return 開始時の参加人数。セッションに紐付かない場合は0
     */
    public int participantCountForMob(@NotNull UUID mobInstanceId) {
        MobBinding binding = mobBindings.get(mobInstanceId);
        Session session = binding == null ? null : sessionsById.get(binding.sessionId());
        return session == null ? 0 : session.startedParticipantCount;
    }

    /**
     * ダンジョン Mob が関与するダメージを、その Mob の攻略中の部屋内にいる参加者だけへ制限します。
     * <p>
     * 通常攻撃、スキル、投射物、状態異常を問わず {@code DamageService} から呼び出します。
     * ダンジョン Mob が関与しないダメージは許可し、ダンジョン Mob 同士のダメージは同一の攻略中部屋内に限ります。
     * </p>
     *
     * @param attacker 攻撃元。環境ダメージの場合は {@code null}
     * @param victim 被ダメージ対象
     * @return ダメージを適用できる場合は {@code true}
     */
    public boolean canApplyCombatDamage(@Nullable AstEntity attacker, @NotNull AstEntity victim) {
        MobBinding attackerBinding = dungeonMobBinding(attacker);
        MobBinding victimBinding = dungeonMobBinding(victim);
        if (attackerBinding == null && victimBinding == null) {
            return true;
        }
        if (attackerBinding != null && victimBinding != null) {
            return attackerBinding.sessionId().equals(victimBinding.sessionId())
                    && attackerBinding.roomId() == victimBinding.roomId()
                    && isActiveDungeonMobRoom(attackerBinding);
        }

        MobBinding dungeonMobBinding = attackerBinding == null ? victimBinding : attackerBinding;
        AstEntity playerEntity = attackerBinding == null ? attacker : victim;
        if (dungeonMobBinding == null
                || playerEntity == null
                || !playerEntity.isPlayer()
                || playerEntity.player() == null) {
            return false;
        }

        Session session = sessionsById.get(dungeonMobBinding.sessionId());
        if (!isActiveDungeonMobRoom(session, dungeonMobBinding)
                || !session.participants.contains(playerEntity.id())
                || !dungeonMobBinding.sessionId().equals(sessionIdByParticipant.get(playerEntity.id()))) {
            return false;
        }
        Location playerLocation = playerEntity.location();
        Integer playerRoomId = currentRoomId(session, playerLocation);
        return playerLocation.getWorld() != null
                && session.instanceWorld.world().getUID().equals(playerLocation.getWorld().getUID())
                && playerRoomId != null
                && dungeonMobBinding.roomId() == playerRoomId;
    }

    /**
     * Mob 死亡確定時に同一インスタンス内へいる現在参加者だけを固定受取人として返します。
     *
     * @param mobInstanceId ダンジョン Mob UUID
     * @return 固定報酬受取人
     */
    public @NotNull List<AstPlayer> resolveMobRewardRecipients(@NotNull UUID mobInstanceId) {
        MobBinding binding = mobBindings.get(mobInstanceId);
        Session session = binding == null ? null : sessionsById.get(binding.sessionId());
        if (session == null || session.ending) return List.of();
        List<AstPlayer> result = new ArrayList<>();
        for (Player player : activePlayersInWorld(session)) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null) result.add(astPlayer);
        }
        return List.copyOf(result);
    }

    /**
     * BOSS部屋のボスが死亡確定した時点で、個人報酬をクリア戦績との統合用に保持します。
     * @param mobInstanceId 死亡確定したダンジョンMob
     * @param playerId 報酬受取人
     * @param rewards 解決済みの個人報酬
     * @return ボス報酬を保存して通常の別表示を省略する場合はtrue。通常部屋はfalse
     * @implNote メインスレッドから、handleMobDefeatedが対応表を削除する前に呼び出します。
     */
    public boolean captureBossDropResult(@NotNull UUID mobInstanceId, @NotNull UUID playerId,
                                         @NotNull RewardResult rewards) {
        requireMainThread();
        MobBinding binding = mobBindings.get(mobInstanceId);
        Session session = binding == null ? null : sessionsById.get(binding.sessionId());
        if (session == null || session.ending || session.cleared || !session.participants.contains(playerId)
                || room(session, binding.roomId()).role() != DungeonLayout.RoomRole.BOSS) return false;
        session.bossDropResults.put(playerId, rewards);
        return true;
    }

    /**
     * 攻略中のダンジョンMobへの実ダメージを参加者へ加算します。
     * @param mobInstanceId 被弾したダンジョンMob
     * @param playerId 攻撃者またはペットの主人
     * @param amount 実HP・シールドダメージ
     */
    public void recordMobDamage(@NotNull UUID mobInstanceId, @NotNull UUID playerId, double amount) {
        MobBinding binding = mobBindings.get(mobInstanceId);
        Session session = binding == null ? null : sessionsById.get(binding.sessionId());
        if (session != null && session.combatStarted && !session.cleared && !session.ending
                && session.participants.contains(playerId)
                && binding.sessionId().equals(sessionIdByParticipant.get(playerId))) {
            session.combatStatistics.addDamageDealt(playerId, amount);
        }
    }

    /**
     * 攻略中の参加者の実被ダメージを記録します。
     * @param player 被弾した参加者
     * @param amount 過剰分を除く実HP・シールド被害
     */
    public void recordParticipantDamageTaken(@NotNull AstPlayer player, double amount) {
        Session session = activeCombatSession(player);
        if (session != null) session.combatStatistics.addDamageTaken(player.getBukkit().getUniqueId(), amount);
    }

    /**
     * 同じ攻略中セッション内の味方・自分への実回復量を回復者へ加算します。
     * @param healer 回復者
     * @param target 回復対象
     * @param amount 上限適用後の実HP回復量
     */
    public void recordParticipantHealing(@NotNull AstPlayer healer, @NotNull AstPlayer target, double amount) {
        Session session = activeCombatSession(healer);
        if (session != null && session == activeCombatSession(target)) {
            session.combatStatistics.addHealing(healer.getBukkit().getUniqueId(), amount);
        }
    }

    /** 同じインスタンスWorld内で攻略中のゲームプレイヤーに対応するセッションを返します。 */
    private @Nullable Session activeCombatSession(@NotNull AstPlayer player) {
        if (!AccountModeGuard.isGameplayPlayer(player)) return null;
        UUID playerId = player.getBukkit().getUniqueId();
        UUID sessionId = sessionIdByParticipant.get(playerId);
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        return session != null && session.combatStarted && !session.cleared && !session.ending
                && session.participants.contains(playerId) && session.instanceWorld != null
                && session.instanceWorld.world().getUID().equals(player.getBukkit().getWorld().getUID()) ? session : null;
    }

    /**
     * ダンジョン参加者の死亡を共有回数へ記録し、許容回数内なら開始地点へ復帰させます。
     *
     * @param astPlayer 死亡プレイヤー
     * @param deathLocation 死亡地点
     * @return ダンジョン死亡として処理した場合 {@code true}
     */
    public boolean handleParticipantDeath(@NotNull AstPlayer astPlayer, @NotNull Location deathLocation) {
        return handleParticipantDeath(astPlayer, deathLocation, false);
    }

    /**
     * 奈落による参加者死亡を処理します。同じセッションへの死亡復帰転送中は重複開始しません。
     * @param astPlayer 奈落ダメージを受けた参加者
     * @param deathLocation 奈落ダメージの発生地点
     * @return ダンジョンの死亡として受理した場合は true
     */
    public boolean handleParticipantVoidDeath(@NotNull AstPlayer astPlayer, @NotNull Location deathLocation) {
        return handleParticipantDeath(astPlayer, deathLocation, true);
    }

    /**
     * 参加者・ワールドを検証して死亡を開始し、奈落の場合だけ復帰転送中の重複を抑止します。
     * @param astPlayer 死亡した参加者
     * @param deathLocation 死亡地点
     * @param fromVoid 奈落ダメージによる死亡の場合は true
     * @return ダンジョンの死亡として受理した場合は true
     */
    private boolean handleParticipantDeath(
            @NotNull AstPlayer astPlayer, @NotNull Location deathLocation, boolean fromVoid
    ) {
        UUID playerId = astPlayer.getBukkit().getUniqueId();
        UUID sessionId = sessionIdByParticipant.get(playerId);
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session == null || session.ending || session.instanceWorld == null
                || deathLocation.getWorld() == null
                || !deathLocation.getWorld().getUID().equals(session.instanceWorld.world().getUID())) return false;
        if (playerDeathService.isDead(playerId)
                || (fromVoid && session.id.equals(recoverySessionByParticipant.get(playerId)))) return true;
        if (session.cleared) {
            boolean started = playerDeathService.startDeath(
                    astPlayer,
                    deathLocation,
                    session.loaded.definition().challenge().reviveDelaySeconds() * 1_000L,
                    false,
                    () -> reviveParticipant(session.id, playerId)
            );
            if (started) registerDungeonDeath(session, playerId);
            return true;
        }
        boolean started = playerDeathService.startDeath(
                astPlayer,
                deathLocation,
                session.loaded.definition().challenge().reviveDelaySeconds() * 1_000L,
                false,
                () -> finishParticipantDeath(session.id, playerId)
        );
        if (!started) return true;
        session.deathCount++;
        session.deathsByPlayer.merge(playerId, 1, Integer::sum);
        session.pendingCountedDeaths.add(playerId);
        registerDungeonDeath(session, playerId);
        int limit = session.loaded.definition().challenge().deathLimit();
        messageService.send(astPlayer, PlayerMsgId.P_7026,
                session.loaded.definition().challenge().reviveDelaySeconds(), session.deathCount, limit);
        return true;
    }

    /**
     * 魔法陣の復活で、現セッションに属する今回の死亡回数と復帰待ち記録を取り消します。
     * @param playerId 復活した参加者
     * @return 対象セッションの復帰待ち記録を取り消した場合は true
     */
    public boolean waivePendingDeathForRevival(@NotNull UUID playerId) {
        UUID sessionId = dungeonDeathSessionByParticipant.get(playerId);
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session == null || session.ending || !session.dungeonDeathParticipants.remove(playerId)) {
            return false;
        }
        dungeonDeathSessionByParticipant.remove(playerId, session.id);
        if (session.pendingCountedDeaths.remove(playerId)) {
            session.deathCount--;
            session.deathsByPlayer.computeIfPresent(playerId,
                    (ignored, count) -> count <= 1 ? null : count - 1);
        }
        return true;
    }

    /**
     * 通常復帰で死亡を確定し、確定済みの回数が上限を超えた場合だけセッションを終了します。
     * @param sessionId 死亡を受けたセッション
     * @param playerId 復帰対象の参加者
     */
    private void finishParticipantDeath(@NotNull UUID sessionId, @NotNull UUID playerId) {
        Session session = sessionsById.get(sessionId);
        if (session == null || !session.pendingCountedDeaths.remove(playerId) || session.ending) {
            return;
        }
        int limit = session.loaded.definition().challenge().deathLimit();
        if (ChallengeDeathPolicy.isExceeded(session.deathCount - session.pendingCountedDeaths.size(), limit)) {
            message(session.participants, PlayerMsgId.P_7027, session.deathCount, limit);
            completeSession(session, EndReason.DEATH_LIMIT, false);
            return;
        }
        reviveParticipant(sessionId, playerId);
    }

    /**
     * Dungeon死亡復帰callbackを再検証し、同じ稼働セッションの現在参加者をSTART地点へ戻します。
     * 転送完了までは同じセッションで奈落死亡を再受理しません。
     *
     * @param sessionId 死亡を受理したDungeonセッションID
     * @param playerId 復帰対象プレイヤーUUID
     */
    private void reviveParticipant(@NotNull UUID sessionId, @NotNull UUID playerId) {
        Session session = sessionsById.get(sessionId);
        if (session != null) session.dungeonDeathParticipants.remove(playerId);
        dungeonDeathSessionByParticipant.remove(playerId, sessionId);
        Player player = Bukkit.getPlayer(playerId);
        if (session == null || session.instanceWorld == null
                || !canRunDungeonRecoveryCallback(
                        sessionId,
                        sessionsById.get(sessionId) == session ? session.id : null,
                        session.ending,
                        session.participants,
                        playerId
                )
                || player == null || !player.isOnline()) return;
        DungeonBlockPlan.Position spawn = session.blockPlan.playerSpawn();
        Location target = new Location(session.instanceWorld.world(), spawn.x() + 0.5D, spawn.y(), spawn.z() + 0.5D);
        long transferGeneration = session.transferGeneration;
        CompletableFuture<Boolean> transfer = trackEntryTransfer(
                session, playerId, worldService.teleportPlayerAsync(player, target, null));
        recoverySessionByParticipant.put(playerId, sessionId);
        transfer.whenComplete((success, failure) -> runMain(() -> {
            recoverySessionByParticipant.remove(playerId, sessionId);
            if (isActiveTransferCallback(session, transferGeneration)
                    && (failure != null || !Boolean.TRUE.equals(success))) {
                completeSession(session, EndReason.TRANSFER_FAILED, false);
            }
        }));
    }

    /** @return 現在のダンジョン Sidebar 情報。参加中でなければ {@code null} */
    public @Nullable DungeonSidebarInfo findSidebarInfo(@NotNull UUID playerId) {
        UUID sessionId = sessionIdByParticipant.get(playerId);
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session == null || session.ending
                || !isSidebarParticipant(session.participants, session.waitingAbsentParticipants, playerId)) {
            return null;
        }
        ChallengeWaitingStatus waitingStatus = waitingStatus(session);
        if (session.layout == null && !waitingStatus.isVisible()) return null;
        int clearedRooms = (int) session.roomStates.values().stream()
                .filter(state -> state == DungeonMapRoomState.CLEARED)
                .count();
        List<UUID> sidebarParticipantIds = waitingStatus.isVisible()
                ? List.copyOf(session.participants)
                : activePlayersInWorld(session).stream().map(Player::getUniqueId).toList();
        List<String> names = sidebarParticipantIds.stream().map(this::playerName).toList();
        long remaining = session.cleared
                ? Math.max(0L, (session.clearReturnEndsAtMs - System.currentTimeMillis() + 999L) / 1_000L)
                : -1L;
        long elapsed = session.startedAtMs == 0L
                ? 0L
                : Math.max(0L, (System.currentTimeMillis() - session.startedAtMs) / 1_000L);
        return new DungeonSidebarInfo(
                session.loaded.definition().displayName(), session.deathCount,
                session.loaded.definition().challenge().deathLimit(), clearedRooms,
                session.layout == null ? 0 : session.layout.rooms().size(), elapsed,
                session.loaded.definition().challenge().timeLimitSeconds(), names, remaining,
                waitingStatus,
                waitingParticipantNames(sidebarParticipantIds, waitingStatus)
        );
    }

    /**
     * 帰還ゲート内のスニークを処理し、受付へ戻した上で再参加権を付与します。
     *
     * @param player 操作プレイヤー
     * @return 帰還処理を受理した場合 {@code true}
     */
    public boolean handleReturnGateSneak(@NotNull Player player) {
        UUID sessionId = sessionIdByParticipant.get(player.getUniqueId());
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session == null || session.ending || session.returnGateLocation == null
                || !player.getWorld().getUID().equals(session.returnGateLocation.getWorld().getUID())
                || player.getLocation().distanceSquared(session.returnGateLocation) > RETURN_GATE_RADIUS_SQUARED) {
            return false;
        }
        requestParticipantLeave(session, player, true);
        return true;
    }

    /** @return 帰還ゲート内にいる参加者のセッション ID。対象外なら {@code null} */
    public @Nullable UUID findReturnGate(@NotNull Player player) {
        UUID sessionId = sessionIdByParticipant.get(player.getUniqueId());
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        return session != null && !session.ending && session.returnGateLocation != null
                && player.getWorld().getUID().equals(session.returnGateLocation.getWorld().getUID())
                && player.getLocation().distanceSquared(session.returnGateLocation) <= RETURN_GATE_RADIUS_SQUARED
                ? session.id : null;
    }

    /** ログアウトした参加者をセッションから外します。 */
    public void handleQuit(@NotNull UUID playerId) {
        arrivalGuard.clear(playerId);
        UUID sessionId = sessionIdByParticipant.get(playerId);
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        if (session != null && !session.ending) {
            if (isWaitingForPartyMembers(session) && session.partyKey.startsWith("solo:")) {
                completeSession(session, EndReason.PARTICIPANT_REQUIREMENT_NOT_MET, false);
                return;
            }
            if (isWaitingForPartyMembers(session)) {
                synchronizeWaitingParty(session);
                return;
            }
            finalizeParticipantRemoval(session, playerId, false);
        }
        for (Session active : sessionsById.values()) {
            if (active.gateReturnEligible.remove(playerId)) {
                recoverDungeonDeath(active, playerId);
                releaseBusyParticipantWhenTransfersSettle(active, playerId);
            }
        }
    }

    /**
     * パーティー構成変更を待機中のダンジョンへ反映します。
     *
     * @param partyId 構成が変化したパーティー ID
     */
    public void handlePartyMembershipChanged(@NotNull UUID partyId) {
        Runnable action = () -> {
            UUID sessionId = sessionIdByPartyKey.get("party:" + partyId);
            Session session = sessionId == null ? null : sessionsById.get(sessionId);
            if (session == null || !isWaitingForPartyMembers(session)) {
                return;
            }
            synchronizeWaitingParty(session);
            if (!session.ending) {
                tryEnqueueWaitingSession(session);
            }
        };
        if (Bukkit.isPrimaryThread()) {
            action.run();
        } else {
            runMain(action);
        }
    }

    /**
     * ハブ初期スポーンから挑戦待機離脱できるプレイヤーか判定します。
     *
     * @param player 判定対象プレイヤー
     * @return 待機離脱操作の対象なら {@code true}
     */
    public boolean isHubWaitingParticipant(@NotNull Player player) {
        return findHubWaitingSession(player) != null;
    }

    /**
     * ハブ初期スポーン離脱時に列の並び直し確認が必要か判定します。
     *
     * @param player 判定対象プレイヤー
     * @return 現在順番待ち列にいる場合は {@code true}
     */
    public boolean requiresHubWaitingLeaveConfirmation(@NotNull Player player) {
        Session session = findHubWaitingSession(player);
        return session != null
                && session.partyKey.startsWith("party:")
                && waitingTicket(session) != null;
    }

    /**
     * ハブ初期スポーンから挑戦待機を離脱し、受付開始位置へ戻します。
     *
     * @param player 離脱プレイヤー
     * @return 挑戦待機から離脱処理を開始した場合は {@code true}
     */
    public boolean leaveHubWaiting(@NotNull Player player) {
        Session session = findHubWaitingSession(player);
        if (session == null) {
            return false;
        }
        InstanceCreationQueue.Ticket ticket = waitingTicket(session);
        if (ticket != null) {
            creationQueue.cancelWaiting(ticket.id());
            session.creationQueueTicketId = null;
            clearQueueTitles(ticket.participantIds());
        }
        if (session.partyKey.startsWith("solo:")) {
            completeSession(session, EndReason.PARTICIPANT_REQUIREMENT_NOT_MET, false);
            return true;
        }
        session.waitingAbsentParticipants.add(player.getUniqueId());
        teleportPreparingParticipantToEntry(session, player);
        return true;
    }

    private void requestParticipantLeave(
            @NotNull Session session,
            @NotNull Player player,
            boolean rejoinEligible
    ) {
        UUID playerId = player.getUniqueId();
        if (!session.departingParticipants.add(playerId)) {
            return;
        }
        clearParticipantGenerationTitle(session, playerId);
        CompletableFuture<Boolean> entryTransfer = session.entryTransfers.get(playerId);
        CompletableFuture<Boolean> cartographTransfer = session.cartographTransfers.get(playerId);
        if (entryTransfer == null && cartographTransfer == null) {
            beginParticipantDeparture(session, player, rejoinEligible);
            return;
        }
        CompletableFuture.allOf(
                        entryTransfer == null ? CompletableFuture.completedFuture(null) : entryTransfer,
                        cartographTransfer == null ? CompletableFuture.completedFuture(null) : cartographTransfer)
                .whenComplete((ignored, failure) -> runMain(() ->
                beginParticipantDeparture(session, player, rejoinEligible)));
    }

    private void beginParticipantDeparture(
            @NotNull Session session,
            @NotNull Player player,
            boolean rejoinEligible
    ) {
        UUID playerId = player.getUniqueId();
        if (!isCurrentParticipant(session, playerId)) {
            return;
        }
        World instance = session.instanceWorld == null ? null : session.instanceWorld.world();
        if (!player.isOnline()) {
            finalizeParticipantRemoval(session, playerId, false);
            return;
        }

        World entryWorld = worldService.resolveLoadedWorld(session.loaded.entryWorldData());
        Location target = entryWorld == null
                ? resolveReturnLocation(session.returnLocations.get(playerId), instance)
                : entryLocation(session.loaded.definition().entry(), entryWorld);
        if (target == null) {
            session.departingParticipants.remove(playerId);
            messageService.send(player, PlayerMsgId.P_7017);
            return;
        }

        long transferGeneration = session.transferGeneration;
        CompletableFuture<Boolean> returnTransfer = trackReturnTransfer(
                session,
                playerId,
                worldService.teleportPlayerAsync(player, target, null)
        );
        returnTransfer
                .whenComplete((success, failure) -> runMain(() -> {
                    if (!isActiveTransferCallback(session, transferGeneration)
                            || !isCurrentParticipant(session, playerId)) {
                        return;
                    }
                    boolean reachedReturnWorld = player.isOnline()
                            && target.getWorld() != null
                            && player.getWorld().getUID().equals(target.getWorld().getUID());
                    if ((failure == null && Boolean.TRUE.equals(success)) || reachedReturnWorld) {
                        finalizeParticipantRemoval(session, playerId, rejoinEligible);
                        if (player.isOnline()) {
                            messageService.send(player, PlayerMsgId.P_7015);
                        }
                        return;
                    }
                    session.departingParticipants.remove(playerId);
                    messageService.send(player, PlayerMsgId.P_7017);
                }));
    }

    private boolean isCurrentParticipant(@NotNull Session session, @NotNull UUID playerId) {
        return !session.ending
                && sessionsById.get(session.id) == session
                && session.participants.contains(playerId);
    }

    private void finalizeParticipantRemoval(
            @NotNull Session session,
            @NotNull UUID playerId,
            boolean rejoinEligible
    ) {
        if (!session.participants.remove(playerId)) {
            return;
        }
        clearParticipantGenerationTitle(session, playerId);
        session.departingParticipants.remove(playerId);
        sessionIdByParticipant.remove(playerId, session.id);
        cartographBindings.removeParticipant(playerId, session.id);
        cartographHeldMap.clear(playerId);
        session.currentRoomByParticipant.remove(playerId);
        session.roomBossBars.removePlayer(playerId);
        Player departingPlayer = Bukkit.getPlayer(playerId);
        if (departingPlayer != null) {
            DungeonMapGui.Holder holder = mapGui.holder(
                    departingPlayer.getOpenInventory().getTopInventory());
            if (holder != null && holder.sessionId().equals(session.id)) {
                departingPlayer.closeInventory();
            }
        }
        recoverDungeonDeath(session, playerId);
        if (rejoinEligible && !session.ending) {
            session.gateReturnEligible.add(playerId);
        } else {
            session.gateReturnEligible.remove(playerId);
        }
        if (session.participants.isEmpty()) {
            completeSession(session, EndReason.EMPTY, false);
        } else if (!rejoinEligible) {
            releaseBusyParticipantWhenTransfersSettle(session, playerId);
        }
    }

    private @NotNull CompletableFuture<Boolean> trackEntryTransfer(
            @NotNull Session session,
            @NotNull UUID playerId,
            @NotNull CompletableFuture<Boolean> transfer
    ) {
        session.entryTransfers.put(playerId, transfer);
        transfer.whenComplete((ignored, failure) -> runMain(() ->
                session.entryTransfers.remove(playerId, transfer)));
        return transfer;
    }

    private @NotNull CompletableFuture<Boolean> trackReturnTransfer(
            @NotNull Session session,
            @NotNull UUID playerId,
            @NotNull CompletableFuture<Boolean> transfer
    ) {
        session.returnTransfers.put(playerId, transfer);
        transfer.whenComplete((ignored, failure) -> runMain(() ->
                session.returnTransfers.remove(playerId, transfer)));
        return transfer;
    }

    private @NotNull CompletableFuture<Boolean> trackCartographTransfer(
            @NotNull Session session,
            @NotNull UUID playerId,
            @NotNull CompletableFuture<Boolean> transfer
    ) {
        session.cartographTransfers.put(playerId, transfer);
        transfer.whenComplete((ignored, failure) -> runMain(() ->
                session.cartographTransfers.remove(playerId, transfer)));
        return transfer;
    }

    private boolean isActiveTransferCallback(@NotNull Session session, long transferGeneration) {
        Session indexed = sessionsById.get(session.id);
        return isTransferCallbackCurrent(
                session.id,
                indexed == session ? session.id : null,
                transferGeneration,
                session.transferGeneration,
                session.ending,
                false
        );
    }

    private boolean isEndingTransferCallback(@NotNull Session session, long transferGeneration) {
        Session indexed = sessionsById.get(session.id);
        return isTransferCallbackCurrent(
                session.id,
                indexed == session ? session.id : null,
                transferGeneration,
                session.transferGeneration,
                session.ending,
                true
        );
    }

    static boolean isTransferCallbackCurrent(
            @NotNull UUID expectedSessionId,
            @Nullable UUID indexedSessionId,
            long expectedGeneration,
            long currentGeneration,
            boolean ending,
            boolean endingCallback
    ) {
        return expectedSessionId.equals(indexedSessionId)
                && expectedGeneration == currentGeneration
                && ending == endingCallback;
    }

    private void releaseBusyParticipantWhenTransfersSettle(
            @NotNull Session session,
            @NotNull UUID playerId
    ) {
        List<CompletableFuture<Boolean>> transfers = new ArrayList<>(3);
        CompletableFuture<Boolean> entryTransfer = session.entryTransfers.get(playerId);
        if (entryTransfer != null) transfers.add(entryTransfer);
        CompletableFuture<Boolean> returnTransfer = session.returnTransfers.get(playerId);
        if (returnTransfer != null) transfers.add(returnTransfer);
        CompletableFuture<Boolean> cartographTransfer = session.cartographTransfers.get(playerId);
        if (cartographTransfer != null) transfers.add(cartographTransfer);
        CompletableFuture.allOf(transfers.toArray(CompletableFuture[]::new))
                .whenComplete((ignored, failure) -> runMain(() -> {
                    if (!session.ending
                            && !session.participants.contains(playerId)
                            && !session.gateReturnEligible.contains(playerId)) {
                        sessionIdByBusyParticipant.remove(playerId, session.id);
                        challengeParticipationRegistry.removeParticipant(session.id, playerId);
                    }
                }));
    }

    private void registerDungeonDeath(@NotNull Session session, @NotNull UUID playerId) {
        session.roomBossBars.removePlayer(playerId);
        session.dungeonDeathParticipants.add(playerId);
        dungeonDeathSessionByParticipant.put(playerId, session.id);
    }

    private void recoverDungeonDeath(@NotNull Session session, @NotNull UUID playerId) {
        session.dungeonDeathParticipants.remove(playerId);
        recoverOwnedDungeonDeath(
                dungeonDeathSessionByParticipant,
                session.id,
                playerId,
                ignored -> playerDeathService.recoverNow(playerId)
        );
    }

    static boolean recoverOwnedDungeonDeath(
            @NotNull Map<UUID, UUID> ownershipByPlayer,
            @NotNull UUID sessionId,
            @NotNull UUID playerId,
            @NotNull Consumer<UUID> recovery
    ) {
        if (!ownershipByPlayer.remove(playerId, sessionId)) return false;
        recovery.accept(playerId);
        return true;
    }

    /**
     * @return 同じ稼働セッションの現在参加者に対する死亡復帰callbackなら{@code true}
     */
    static boolean canRunDungeonRecoveryCallback(
            @NotNull UUID expectedSessionId,
            @Nullable UUID indexedSessionId,
            boolean ending,
            @NotNull Set<UUID> participants,
            @NotNull UUID playerId
    ) {
        return expectedSessionId.equals(indexedSessionId)
                && !ending
                && participants.contains(playerId);
    }

    /**
     * 生成準備中の終了処理で、対象プレイヤーを受付位置へ戻すべきか判定します。
     *
     * @param instancePresent Dungeonインスタンスが生成済みか
     * @param inHub 待機HUBにいるか
     * @return インスタンス参加者、または待機HUB内の参加者なら {@code true}
     */
    static boolean shouldReturnPreparingParticipant(boolean instancePresent, boolean inHub) {
        return instancePresent || inHub;
    }

    private void failPreparation(@NotNull Session session, @NotNull Throwable failure) {
        Logger.log(LogId.E_7000, failure, session.id.toString(), session.loaded.definition().id());
        message(session.participants, PlayerMsgId.P_7009, session.loaded.definition().displayName());
        completeSession(session, EndReason.PREPARATION_FAILED, false);
    }

    private void completeSession(@NotNull Session session, @NotNull EndReason reason, boolean success) {
        if (session.ending) {
            return;
        }
        InstanceCreationQueue.Ticket ticket = waitingTicket(session);
        if (ticket != null) {
            creationQueue.cancelWaiting(ticket.id());
            clearQueueTitles(ticket.participantIds());
        }
        session.ending = true;
        levelConfirmation.dismiss(session.id);
        recoverySessionByParticipant.values().removeIf(session.id::equals);
        session.roomBossBars.clear();
        cartographBindings.removeSession(session.id);
        long endingGeneration = ++session.transferGeneration;
        closeSessionGuis(session);
        cancelSessionTasks(session);
        destroySessionControls(session);
        for (UUID participant : List.copyOf(session.dungeonDeathParticipants)) {
            recoverDungeonDeath(session, participant);
        }
        for (Set<UUID> roomMobs : session.liveMobsByRoom.values()) {
            for (UUID mobId : List.copyOf(roomMobs)) {
                mobBindings.remove(mobId);
                nextMobReturnSearchTick.remove(mobId);
                cleanupSafely(session, "mob:" + mobId, () -> mobService.destroy(mobId));
            }
            roomMobs.clear();
        }
        Logger.log(LogId.I_7004, session.id.toString(), session.loaded.definition().id(), reason.name());
        if (!success && reason == EndReason.HUB_TRANSFER_FAILED) {
            message(session.participants, PlayerMsgId.P_7812);
        } else if (!success && reason != EndReason.PREPARATION_FAILED
                && reason != EndReason.DEATH_LIMIT && reason != EndReason.TIME_LIMIT) {
            message(session.participants, PlayerMsgId.P_7013, session.loaded.definition().displayName());
        }

        List<CompletableFuture<?>> pendingTransfers = new ArrayList<>();
        pendingTransfers.addAll(session.entryTransfers.values());
        pendingTransfers.addAll(session.returnTransfers.values());
        pendingTransfers.addAll(session.cartographTransfers.values());
        pendingTransfers.add(session.preparationLifecycle);
        CompletableFuture.allOf(pendingTransfers.toArray(CompletableFuture[]::new))
                .whenComplete((ignored, failure) -> runMain(() -> {
                    if (!isEndingTransferCallback(session, endingGeneration)) return;
                    returnParticipantsAndDestroy(session, endingGeneration);
                }));
    }

    /** 保留転送失効後に現在参加者を退避し、一時 World の破棄完了まで索引を保持します。 */
    private void returnParticipantsAndDestroy(@NotNull Session session, long endingGeneration) {
        World instance = session.instanceWorld == null ? null : session.instanceWorld.world();
        List<CompletableFuture<Boolean>> transfers = new ArrayList<>();
        for (UUID participantId : session.participants) {
            Player participant = Bukkit.getPlayer(participantId);
            if (participant == null || !participant.isOnline()) {
                continue;
            }
            if (!shouldReturnPreparingParticipant(instance != null, isInHub(participant))) {
                continue;
            }
            Location target = resolveForcedReturnLocation(session, participantId, instance);
            CompletableFuture<Boolean> transfer = target == null
                    ? CompletableFuture.completedFuture(false)
                    : worldService.teleportPlayerAsync(participant, target, null);
            transfers.add(trackReturnTransfer(session, participantId, transfer));
        }
        CompletableFuture.allOf(transfers.toArray(CompletableFuture[]::new))
                .whenComplete((ignored, failure) -> runMain(() -> {
                    if (!isEndingTransferCallback(session, endingGeneration)) return;
                    if (failure != null || !allTransfersSucceeded(transfers)) {
                        scheduleReturnParticipantsAndDestroyRetry(session, endingGeneration);
                        return;
                    }
                    if (instance == null || session.instanceWorld == null) {
                        finishSessionCleanup(session, endingGeneration);
                        return;
                    }
                    if (!evacuateRemainingPlayers(instance, resolvePreparingEntryLocation(session))) {
                        scheduleReturnParticipantsAndDestroyRetry(session, endingGeneration);
                        return;
                    }
                    instanceWorldService.destroyAsync(session.instanceWorld)
                            .whenComplete((destroyed, destroyFailure) -> runMain(() -> {
                                if (isEndingTransferCallback(session, endingGeneration)
                                        && destroyFailure == null && Boolean.TRUE.equals(destroyed)) {
                                    finishSessionCleanup(session, endingGeneration);
                                }
                            }));
                }));
    }

    private boolean allTransfersSucceeded(@NotNull List<CompletableFuture<Boolean>> transfers) {
        return transfers.stream().allMatch(transfer -> Boolean.TRUE.equals(transfer.getNow(false)));
    }

    private void scheduleReturnParticipantsAndDestroyRetry(
            @NotNull Session session,
            long endingGeneration
    ) {
        if (!plugin.isEnabled()) return;
        Bukkit.getScheduler().runTaskLater(
                plugin,
                () -> {
                    if (isEndingTransferCallback(session, endingGeneration)) {
                        returnParticipantsAndDestroy(session, endingGeneration);
                    }
                },
                END_RETRY_DELAY_TICKS
        );
    }

    private @Nullable Location resolvePreparingEntryLocation(@NotNull Session session) {
        World entryWorld = worldService.resolveLoadedWorld(session.loaded.entryWorldData());
        return entryWorld == null
                ? null
                : entryLocation(session.loaded.definition().entry(), entryWorld);
    }

    /**
     * インスタンス破棄時のプレイヤー帰還先を受付開始位置優先で解決します。
     *
     * @param session 対象セッション
     * @param participantId 対象プレイヤー
     * @param instance 破棄対象のインスタンス World
     * @return 受付開始位置、または受付 World が利用できない場合の安全な帰還先
     */
    private @Nullable Location resolveForcedReturnLocation(
            @NotNull Session session,
            @NotNull UUID participantId,
            @Nullable World instance
    ) {
        Location entryLocation = resolvePreparingEntryLocation(session);
        return entryLocation != null
                ? entryLocation
                : resolveReturnLocation(session.returnLocations.get(participantId), instance);
    }

    /** 帰還と一時 World 破棄が完了したセッションの reverse index を最後に解放します。 */
    private void finishSessionCleanup(@NotNull Session session, long endingGeneration) {
        if (!isEndingTransferCallback(session, endingGeneration)) return;
        session.transferGeneration++;
        if (session.creationQueueTicketId != null) {
            creationQueue.release(session.creationQueueTicketId);
            session.creationQueueTicketId = null;
        }
        sessionsById.remove(session.id, session);
        sessionIdByPartyKey.remove(session.partyKey, session.id);
        if (session.instanceWorld != null) {
            sessionIdByWorld.remove(session.instanceWorld.world().getUID(), session.id);
        }
        for (UUID participant : session.originalParticipants) {
            sessionIdByParticipant.remove(participant, session.id);
            sessionIdByBusyParticipant.remove(participant, session.id);
            dungeonDeathSessionByParticipant.remove(participant, session.id);
        }
        challengeParticipationRegistry.release(session.id);
        session.entryTransfers.clear();
        session.returnTransfers.clear();
        session.cartographTransfers.clear();
        session.pendingRoomEntryByParticipant.clear();
        session.closedActiveRoomEntrances.clear();
    }

    private void cancelSessionTasks(@NotNull Session session) {
        dismissGenerationPresentation(session);
        if (session.entryPreparation != null) {
            boolean countdownStarted = session.entryPreparation.countdownStarted();
            cleanupSafely(session, "entry_start_task", () -> stopEntryStart(session));
            if (countdownStarted) {
                for (UUID playerId : session.participants) {
                    cleanupSafely(session, "entry_countdown_title", () -> ChallengeCountdownPresentation.clear(playerId));
                }
            }
        }
        if (session.clearReturnTask != null) {
            BukkitTask task = session.clearReturnTask;
            session.clearReturnTask = null;
            cleanupSafely(session, "clear_return_task", task::cancel);
        }
        if (session.challengeTimeLimitTask != null) {
            BukkitTask task = session.challengeTimeLimitTask;
            session.challengeTimeLimitTask = null;
            cleanupSafely(session, "challenge_time_limit_task", task::cancel);
        }
    }

    /**
     * セッションに属する操作物、全室状態表示、報酬表示とチェストを安全に破棄します。
     *
     * @param session 終了またはPlugin停止で回収するセッション
     */
    private void destroySessionControls(@NotNull Session session) {
        DungeonCancelController controller = cancelControllers.remove(session.id);
        if (controller != null) {
            sessionIdByCancelInteraction.remove(controller.interaction().getUniqueId());
            cleanupSafely(session, "cancel_controller", controller::destroy);
        }
        if (session.returnGateDisplay != null) {
            DisplayTextService.ManagedTextDisplay display = session.returnGateDisplay;
            session.returnGateDisplay = null;
            cleanupSafely(session, "return_gate_display", display::destroy);
        }
        for (Map.Entry<Integer, DisplayTextService.ManagedTextDisplay> entry
                : List.copyOf(session.roomStatusDisplays.entrySet())) {
            cleanupSafely(session, "room_status_display:" + entry.getKey(), entry.getValue()::destroy);
        }
        session.roomStatusDisplays.clear();
        for (DisplayTextService.ManagedTextDisplay display : List.copyOf(session.resultDisplays)) {
            cleanupSafely(session, "combat_result_display", display::destroy);
        }
        session.resultDisplays.clear();
        session.bossDropResults.clear();
        if (session.rewardDisplay != null) {
            DisplayTextService.ManagedTextDisplay display = session.rewardDisplay;
            session.rewardDisplay = null;
            cleanupSafely(session, "reward_display", display::destroy);
        }
        if (session.rewardChestLocation != null && session.rewardChestLocation.getWorld() != null) {
            Location chestLocation = session.rewardChestLocation;
            session.rewardChestLocation = null;
            cleanupSafely(session, "reward_chest", () -> chestLocation.getBlock().setType(Material.AIR, false));
        }
        session.rewardsByPlayer.clear();
    }

    private void closeSessionGuis(@NotNull Session session) {
        for (UUID playerId : session.originalParticipants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline()) continue;
            org.bukkit.inventory.Inventory top = player.getOpenInventory().getTopInventory();
            UUID cancelSessionId = cancelGui.sessionId(top);
            DungeonRewardGui.Holder rewardHolder = rewardGui.holder(top);
            DungeonMapGui.Holder mapHolder = mapGui.holder(top);
            if (session.id.equals(cancelSessionId)
                    || (rewardHolder != null && session.id.equals(rewardHolder.sessionId()))
                    || (mapHolder != null && session.id.equals(mapHolder.sessionId()))) {
                player.closeInventory();
            }
        }
    }

    private void cleanupSafely(
            @NotNull Session session,
            @NotNull String element,
            @NotNull Runnable cleanup
    ) {
        try {
            cleanup.run();
        } catch (RuntimeException failure) {
            Logger.log(LogId.E_7004, failure, session.id.toString(), element);
        }
    }

    private @Nullable Location resolveReturnLocation(@Nullable Location requested, @Nullable World instance) {
        if (requested != null && requested.getWorld() != null
                && Bukkit.getWorld(requested.getWorld().getUID()) != null
                && (instance == null || !requested.getWorld().getUID().equals(instance.getUID()))) {
            return requested.clone();
        }
        return Bukkit.getWorlds().stream()
                .filter(world -> instance == null || !world.getUID().equals(instance.getUID()))
                .filter(world -> worldService.resolveWorldType(world) != WorldType.DUNGEON)
                .findFirst()
                .map(World::getSpawnLocation)
                .orElse(null);
    }

    private boolean evacuateRemainingPlayers(@NotNull World instance) {
        return evacuateRemainingPlayers(instance, null);
    }

    private boolean evacuateRemainingPlayers(@NotNull World instance, @Nullable Location preferredLocation) {
        List<Player> players = List.copyOf(instance.getPlayers());
        if (players.stream().noneMatch(Player::isOnline)) {
            return true;
        }
        Location fallback = preferredLocation == null
                ? resolveReturnLocation(null, instance)
                : preferredLocation.clone();
        if (fallback == null) {
            return false;
        }
        boolean success = true;
        for (Player player : players) {
            if (!player.isOnline()) {
                continue;
            }
            try {
                success &= PlayerTeleportService.teleport(player, fallback);
            } catch (RuntimeException failure) {
                success = false;
            }
        }
        return success;
    }

    private boolean returnParticipantsAndEvacuateNow(
            @NotNull Session session,
            @NotNull World instance
    ) {
        boolean success = true;
        for (UUID participantId : session.participants) {
            Player player = Bukkit.getPlayer(participantId);
            if (player == null || !player.isOnline()) {
                continue;
            }
            Location target = resolveForcedReturnLocation(session, participantId, instance);
            if (target == null) {
                success = false;
                continue;
            }
            try {
                success &= PlayerTeleportService.teleport(player, target);
            } catch (RuntimeException failure) {
                success = false;
            }
        }
        return success && evacuateRemainingPlayers(instance, resolvePreparingEntryLocation(session));
    }

    /** プラグイン停止時に全セッションを同期回収します。 */
    public void stop() {
        requireMainThread();
        stopping = true;
        if (entryVisualTask != null) {
            entryVisualTask.cancel();
            entryVisualTask = null;
        }
        if (dungeonMobPositionTask != null) {
            dungeonMobPositionTask.cancel();
            dungeonMobPositionTask = null;
        }
        if (cartographMapTask != null) {
            cartographMapTask.cancel();
            cartographMapTask = null;
        }
        cartographHeldMap.stop();
        clearEntryPromptDisplays();
        receptionModelView.retain(ReceptionModelView.Kind.DUNGEON, Set.of());
        for (InstanceCreationQueue.Ticket ticket : creationQueue.waitingTickets()) {
            clearQueueTitles(ticket.participantIds());
        }
        creationQueue.clear();
        for (Session session : List.copyOf(sessionsById.values())) {
            session.ending = true;
            recoverySessionByParticipant.values().removeIf(session.id::equals);
            session.roomBossBars.clear();
            session.transferGeneration++;
            session.cartographTransfers.clear();
            session.pendingRoomEntryByParticipant.clear();
            session.closedActiveRoomEntrances.clear();
            closeSessionGuis(session);
            cancelSessionTasks(session);
            destroySessionControls(session);
            for (Set<UUID> roomMobs : session.liveMobsByRoom.values()) {
                for (UUID mobId : roomMobs) {
                    mobBindings.remove(mobId);
                    nextMobReturnSearchTick.remove(mobId);
                    cleanupSafely(session, "mob:" + mobId, () -> mobService.destroy(mobId));
                }
                roomMobs.clear();
            }
            if (session.instanceWorld != null) {
                World instance = session.instanceWorld.world();
                if (returnParticipantsAndEvacuateNow(session, instance)) {
                    instanceWorldService.destroyNow(session.instanceWorld);
                }
            } else {
                for (UUID participantId : session.participants) {
                    Player player = Bukkit.getPlayer(participantId);
                    Location target = resolveForcedReturnLocation(session, participantId, null);
                    if (player != null && player.isOnline() && isInHub(player) && target != null) {
                        PlayerTeleportService.teleport(player, target);
                    }
                }
            }
            challengeParticipationRegistry.release(session.id);
            for (UUID participantId : List.copyOf(session.dungeonDeathParticipants)) {
                recoverDungeonDeath(session, participantId);
            }
        }
        for (DungeonInstanceWorldService.InstanceWorld instance : instanceWorldService.activeInstances()) {
            UUID sessionId = sessionIdByWorld.get(instance.world().getUID());
            Session session = sessionId == null ? null : sessionsById.get(sessionId);
            boolean evacuated = session == null
                    ? evacuateRemainingPlayers(instance.world())
                    : returnParticipantsAndEvacuateNow(session, instance.world());
            if (evacuated) {
                instanceWorldService.destroyNow(instance);
            }
        }
        sessionsById.clear();
        sessionIdByParticipant.clear();
        sessionIdByBusyParticipant.clear();
        sessionIdByWorld.clear();
        sessionIdByPartyKey.clear();
        dungeonDeathSessionByParticipant.clear();
        recoverySessionByParticipant.clear();
        mobBindings.clear();
        nextMobReturnSearchTick.clear();
        cancelControllers.clear();
        sessionIdByCancelInteraction.clear();
        cartographBindings.clear();
        archiveByAccount.clear();
        loadedArchiveAccounts.clear();
        loadingArchiveAccounts.clear();
    }

    /** 指定ワールドが稼働中または実行時登録済みの DUNGEON ワールドかを返します。 */
    public boolean isDungeonWorld(@NotNull World world) {
        return sessionIdByWorld.containsKey(world.getUID())
                || worldService.resolveWorldType(world) == WorldType.DUNGEON;
    }

    /** ロード済みダンジョン ID 一覧です。 */
    public @NotNull List<String> getDungeonIds() {
        return loadedDefinitions.keySet().stream().sorted().toList();
    }

    /**
     * 現在公開中の検証済みダンジョン定義を取得します。filebase の再読込は行いません。
     * 受付 World とレベル解決済み Mob は同じ読込スナップショットの組として返します。
     * @return ダンジョン ID 順の変更不能な定義一覧
     */
    public @NotNull List<LoadedDefinition> getLoadedDefinitions() {
        return loadedDefinitions.values().stream()
                .sorted(Comparator.comparing(loaded -> loaded.definition().id())).toList();
    }

    /**
     * 個別 World マスタを要求せず、安全な共通設定から一時 DUNGEON World 定義を作成します。
     *
     * @param definition ダンジョン定義
     * @return セッション生成に使用する実行時 World 定義
     */
    private @NotNull WorldMasterData createInstanceWorldData(@NotNull DungeonDefinition definition) {
        return new WorldMasterData(
                1,
                "dungeon_" + definition.id(),
                definition.displayName(),
                WorldType.DUNGEON,
                "",
                INSTANCE_ROOT_PATH,
                false,
                true,
                definition.partySize().max(),
                false,
                false,
                false,
                false,
                WorldSpawnLocation.defaultLocation(),
                "Procedurally generated dungeon instance",
                null,
                null,
                null
        );
    }

    /**
     * プレイヤーが定義された挑戦受付範囲内にいるか判定します。
     *
     * @param player 判定対象
     * @param loaded 受付 World を含むロード済み定義
     * @return 同一 World かつ受付半径内なら {@code true}
     */
    private boolean isInsideEntry(@NotNull Player player, @NotNull LoadedDefinition loaded) {
        WorldMasterData currentWorld = worldService.findByBukkitWorld(player.getWorld());
        DungeonDefinition.Entry entry = loaded.definition().entry();
        if (currentWorld == null || !currentWorld.id().equals(entry.worldId())) {
            return false;
        }
        Location center = entryLocation(entry, player.getWorld());
        return player.getLocation().distanceSquared(center) <= entry.radius() * entry.radius();
    }

    private boolean isWaitingForPartyMembers(@NotNull Session session) {
        UUID ticketId = session.creationQueueTicketId;
        return !session.ending
                && session.instanceWorld == null
                && session.preparationLifecycle.isDone()
                && (ticketId == null || !creationQueue.isActive(ticketId));
    }

    private @Nullable Party currentParty(@NotNull Session session) {
        if (!session.partyKey.startsWith("party:")) {
            return null;
        }
        try {
            return partyService.findPartyById(UUID.fromString(session.partyKey.substring("party:".length())));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private boolean isCurrentWaitingPartyMembership(@NotNull Session session) {
        if (!challengeParticipationRegistry.contains(session.id)) {
            return false;
        }
        if (!session.partyKey.startsWith("party:")) {
            return true;
        }
        Party party = currentParty(session);
        return party != null
                && new HashSet<>(party.members()).equals(session.participants);
    }

    /**
     * 待機中のパーティーセッションを現在のパーティー構成と Hub 滞在状態へ同期します。
     * <p>
     * 現在のパーティーメンバーが全員 Hub 外の場合は、参加条件未達として既存の
     * セッション終了処理へ委譲します。パーティー待機中でないセッションは変更しません。
     *
     * @param session 同期対象の Dungeon セッション
     */
    /** 現在の参加者を待機登録へ同期し、リーダー交代時は消費を返却して再登録可能にします。 */
    private void synchronizeWaitingParty(@NotNull Session session) {
        if (!session.partyKey.startsWith("party:") || !isWaitingForPartyMembers(session)) {
            return;
        }
        Party party = currentParty(session);
        if (party == null || party.members().isEmpty()) {
            for (UUID participantId : List.copyOf(session.participants)) {
                Player participant = Bukkit.getPlayer(participantId);
                if (participant == null || !participant.isOnline() || !isInHub(participant)) {
                    removeWaitingParticipant(session, participantId);
                }
            }
            completeSession(session, EndReason.PARTICIPANT_REQUIREMENT_NOT_MET, false);
            return;
        }
        if (session.creationQueueTicketId != null
                && !party.getLeaderId().equals(session.creationQueueLeaderId)) {
            cancelWaitingTicket(session);
        }
        List<UUID> previous = List.copyOf(session.participants);
        List<UUID> current = party.members();
        if (current.stream().noneMatch(this::isInHub)) {
            completeSession(session, EndReason.PARTICIPANT_REQUIREMENT_NOT_MET, false);
            return;
        }
        ChallengeParticipationRegistry.ReservationResult reservation = challengeParticipationRegistry.reserve(
                session.id,
                session.partyKey,
                current,
                session.loaded.definition().displayName()
        );
        if (!reservation.acquired()) {
            return;
        }
        if (!previous.equals(current)) {
            Set<UUID> previousSet = new HashSet<>(previous);
            Set<UUID> currentSet = new HashSet<>(current);
            List<UUID> removed = previous.stream().filter(id -> !currentSet.contains(id)).toList();
            boolean added = current.stream().anyMatch(id -> !previousSet.contains(id));
            InstanceCreationQueue.Ticket waitingTicket = waitingTicket(session);
            if (waitingTicket != null && (added || !allParticipantsInHub(session, current))) {
                creationQueue.cancelWaiting(waitingTicket.id());
                session.creationQueueTicketId = null;
                clearQueueTitles(waitingTicket.participantIds());
            }
            for (UUID participantId : removed) {
                removeWaitingParticipant(session, participantId);
            }
            for (UUID participantId : current) {
                if (!previousSet.contains(participantId)) {
                    addWaitingParticipant(session, participantId, Bukkit.getPlayer(participantId));
                }
            }
            session.waitingAbsentParticipants.retainAll(currentSet);
            if (waitingTicket != null) {
                clearQueueTitles(removed);
            }
            if (waitingTicket != null && !added && session.creationQueueTicketId != null
                    && allParticipantsInHub(session, current)) {
                InstanceCreationQueue.Ticket updated = creationQueue.updateWaiting(
                        waitingTicket.id(), current, waitingTicket.reserved());
                if (updated != null) {
                    renderQueueStatus(session, updated);
                }
            }
            return;
        }
    }

    private @Nullable InstanceCreationQueue.Ticket waitingTicket(@NotNull Session session) {
        UUID ticketId = session.creationQueueTicketId;
        if (ticketId == null || creationQueue.isActive(ticketId)) {
            return null;
        }
        return creationQueue.waitingTickets().stream()
                .filter(ticket -> ticket.id().equals(ticketId))
                .findFirst()
                .orElse(null);
    }

    private void addWaitingParticipant(
            @NotNull Session session,
            @NotNull UUID participantId,
            @Nullable Player player
    ) {
        if (!session.participants.add(participantId)) {
            return;
        }
        session.originalParticipants.add(participantId);
        if (player != null && player.isOnline()) {
            session.returnLocations.putIfAbsent(participantId, player.getLocation().clone());
        }
        sessionIdByParticipant.put(participantId, session.id);
        sessionIdByBusyParticipant.put(participantId, session.id);
    }

    private void removeWaitingParticipant(@NotNull Session session, @NotNull UUID participantId) {
        if (!session.participants.remove(participantId)) {
            return;
        }
        challengeParticipationRegistry.removeParticipant(session.id, participantId);
        sessionIdByParticipant.remove(participantId, session.id);
        sessionIdByBusyParticipant.remove(participantId, session.id);
        session.waitingAbsentParticipants.remove(participantId);
        session.levelConfirmedParticipants.remove(participantId);
        levelConfirmation.dismiss(session.id, participantId);
        Player player = Bukkit.getPlayer(participantId);
        if (player != null && player.isOnline() && isInHub(player)) {
            World entryWorld = worldService.resolveLoadedWorld(session.loaded.entryWorldData());
            Location target = entryWorld == null
                    ? null
                    : entryLocation(session.loaded.definition().entry(), entryWorld);
            if (target != null) {
                worldService.teleportPlayerAsync(player, target, null);
            }
        }
        releaseBusyParticipantWhenTransfersSettle(session, participantId);
    }

    private void cancelWaitingTicket(@NotNull Session session) {
        InstanceCreationQueue.Ticket ticket = waitingTicket(session);
        if (ticket == null) {
            return;
        }
        creationQueue.cancelWaiting(ticket.id());
        session.creationQueueTicketId = null;
        clearQueueTitles(ticket.participantIds());
    }

    private boolean allParticipantsInHub(@NotNull Session session) {
        return allParticipantsInHub(session, List.copyOf(session.participants));
    }

    private boolean allParticipantsInHub(
            @NotNull Session session,
            @NotNull Collection<UUID> participantIds
    ) {
        if (participantIds.isEmpty()) {
            return false;
        }
        WorldMasterData hubData = worldService.getById(hubWorldId);
        World hubWorld = hubData == null ? null : worldService.resolveLoadedWorld(hubData);
        if (hubWorld == null) {
            return false;
        }
        for (UUID participantId : participantIds) {
            Player player = Bukkit.getPlayer(participantId);
            if (player == null || !player.isOnline()
                    || !AccountModeGuard.isGameplayPlayer(AstPlayerCache.get(player))
                    || session.waitingAbsentParticipants.contains(participantId)
                    || !player.getWorld().getUID().equals(hubWorld.getUID())) {
                return false;
            }
        }
        return true;
    }

    private boolean isInHub(@NotNull Player player) {
        WorldMasterData hubData = worldService.getById(hubWorldId);
        World hubWorld = hubData == null ? null : worldService.resolveLoadedWorld(hubData);
        return hubWorld != null && player.isOnline()
                && player.getWorld().getUID().equals(hubWorld.getUID());
    }

    private boolean isInHub(@NotNull UUID playerId) {
        Player player = Bukkit.getPlayer(playerId);
        return player != null && isInHub(player);
    }

    private @NotNull ChallengeWaitingStatus waitingStatus(@NotNull Session session) {
        if (waitingTicket(session) != null) {
            return ChallengeWaitingStatus.QUEUE_WAITING;
        }
        return isWaitingForPartyMembers(session) && session.partyKey.startsWith("party:")
                ? ChallengeWaitingStatus.PARTY_MEMBERS_WAITING
                : ChallengeWaitingStatus.NONE;
    }

    private @NotNull Set<String> waitingParticipantNames(
            @NotNull Collection<UUID> participantIds,
            @NotNull ChallengeWaitingStatus waitingStatus
    ) {
        if (!waitingStatus.isVisible()) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (UUID participantId : participantIds) {
            if (!isInHub(participantId)) {
                names.add(playerName(participantId));
            }
        }
        return Set.copyOf(names);
    }

    private @Nullable Session findHubWaitingSession(@NotNull Player player) {
        UUID sessionId = sessionIdByParticipant.get(player.getUniqueId());
        Session session = sessionId == null ? null : sessionsById.get(sessionId);
        return session != null
                && isWaitingForPartyMembers(session)
                && isInHub(player)
                ? session : null;
    }

    private void teleportPreparingParticipantToEntry(
            @NotNull Session session,
            @NotNull Player player
    ) {
        World entryWorld = worldService.resolveLoadedWorld(session.loaded.entryWorldData());
        Location target = entryWorld == null
                ? null
                : entryLocation(session.loaded.definition().entry(), entryWorld);
        if (target != null) {
            worldService.teleportPlayerAsync(player, target, null);
        }
    }

    /**
     * 生成待機中の固定参加者から、オンライン・通常プレイ・ハブ滞在条件を満たさない者を除外します。
     * 除外した参加者がハブ内に残っている場合だけ受付前 Location への非同期転送を試みます。
     *
     * @param session 準備中セッション
     * @param hubWorld 待機ハブ。ロード済みのワールドがない場合は {@code null}
     */
    private void retainEligiblePreparingParticipants(
            @NotNull Session session,
            @Nullable World hubWorld
    ) {
        for (UUID participantId : List.copyOf(session.participants)) {
            Player player = Bukkit.getPlayer(participantId);
            AstPlayer astPlayer = player == null ? null : AstPlayerCache.get(player);
            boolean eligible = player != null
                    && player.isOnline()
                    && hubWorld != null
                    && player.getWorld().getUID().equals(hubWorld.getUID())
                    && AccountModeGuard.isGameplayPlayer(astPlayer)
                    && (session.levelConfirmedParticipants.contains(participantId)
                        || !ChallengeLevelConfirmation.requiresConfirmation(
                                astPlayer, session.loaded.definition().recommendedLevel()));
            if (eligible) {
                continue;
            }
            removeWaitingParticipant(session, participantId);
        }
    }

    /** ロード済み受付地点のうち、近隣プレイヤーがいる地点へダンジョン専用演出を表示します。 */
    private void tickEntryVisuals() {
        refreshWaitingSessions();
        refreshCreationQueue();
        Set<String> activePromptIds = new HashSet<>();
        for (LoadedDefinition loaded : loadedDefinitions.values()) {
            World world = worldService.resolveLoadedWorld(loaded.entryWorldData());
            if (world == null) {
                continue;
            }
            DungeonDefinition.Entry entry = loaded.definition().entry();
            Location center = entryLocation(entry, world);
            List<Player> nearby = world.getPlayers().stream()
                    .filter(player -> player.getLocation().distanceSquared(center) <= ENTRY_VIEW_DISTANCE_SQUARED)
                    .toList();
            if (nearby.isEmpty()) {
                continue;
            }
            receptionModelView.sync(ReceptionModelView.Kind.DUNGEON, loaded.definition().id(), center, nearby);
            updateEntryPrompt(loaded, center);
            activePromptIds.add(loaded.definition().id());
        }
        receptionModelView.retain(ReceptionModelView.Kind.DUNGEON, activePromptIds);
        for (String id : List.copyOf(entryPromptDisplays.keySet())) {
            if (!activePromptIds.contains(id)) {
                entryPromptDisplays.remove(id).display().destroy();
            }
        }
        for (Session session : sessionsById.values()) {
            if (session.ending || session.returnGateLocation == null || session.instanceWorld == null
                    || session.instanceWorld.world().getPlayers().isEmpty()) continue;
            particleDisplayService.spawnForNearbyViewers(
                    session.returnGateLocation.clone().add(0.0D, 1.0D, 0.0D),
                    SharedParticleDefinitions.DUNGEON_ENTRY_PORTAL
            );
        }
    }

    /** 待機中DungeonのHub滞在を確認し、順番表示を更新します。 */
    private void refreshWaitingSessions() {
        for (Session session : List.copyOf(sessionsById.values())) {
            if (!isWaitingForPartyMembers(session)) {
                continue;
            }
            synchronizeWaitingParty(session);
            if (!session.ending) {
                tryEnqueueWaitingSession(session);
            }
        }
    }

    private void refreshCreationQueue() {
        for (InstanceCreationQueue.Ticket ticket : creationQueue.waitingTickets()) {
            Session session = sessionsById.get(ticket.id());
            if (session == null || session.ending) {
                creationQueue.cancelWaiting(ticket.id());
                continue;
            }
            synchronizeWaitingParty(session);
            if (!isCurrentWaitingPartyMembership(session)) {
                cancelWaitingTicket(session);
                continue;
            }
            if (session.creationQueueTicketId == null
                    || !session.creationQueueTicketId.equals(ticket.id())
                    || !isWaitingForPartyMembers(session)) {
                continue;
            }
            if (!isQueuedParticipantPresent(session, ticket)) {
                creationQueue.cancelWaiting(ticket.id());
                session.creationQueueTicketId = null;
                clearQueueTitles(ticket.participantIds());
                continue;
            }
            renderQueueStatus(session, ticket);
        }
    }

    private boolean isQueuedParticipantPresent(
            @NotNull Session session,
            @NotNull InstanceCreationQueue.Ticket ticket
    ) {
        WorldMasterData hubData = worldService.getById(hubWorldId);
        World hubWorld = hubData == null ? null : worldService.resolveLoadedWorld(hubData);
        if (hubWorld == null) {
            return false;
        }
        for (UUID participantId : ticket.participantIds()) {
            Player player = Bukkit.getPlayer(participantId);
            if (player == null || !player.isOnline()
                    || !session.participants.contains(participantId)
                    || !AccountModeGuard.isGameplayPlayer(AstPlayerCache.get(player))
                    || !player.getWorld().getUID().equals(hubWorld.getUID())
                    || session.waitingAbsentParticipants.contains(participantId)) {
                return false;
            }
        }
        return !ticket.participantIds().isEmpty();
    }

    private void renderQueueStatus(
            @NotNull Session session,
            @NotNull InstanceCreationQueue.Ticket ticket
    ) {
        InstanceCreationQueue.QueuePosition position = creationQueue.position(ticket.id());
        if (position == null) {
            return;
        }
        for (UUID participantId : ticket.participantIds()) {
            Player player = Bukkit.getPlayer(participantId);
            if (player != null && player.isOnline()) {
                InstanceQueueTitleRenderer.show(player, PlayerMsgId.P_7093, position);
            }
        }
    }

    private void clearQueueTitles(@NotNull Collection<UUID> playerIds) {
        for (UUID playerId : playerIds) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline()) {
                player.clearTitle();
            }
        }
    }

    /**
     * 受付案内を作成し、定義の座標または本文が更新された場合は表示へ反映します。
     * @param loaded 受付の読込済み定義
     * @param center 受付中心
     */
    private void updateEntryPrompt(@NotNull LoadedDefinition loaded, @NotNull Location center) {
        String id = loaded.definition().id();
        String text = DungeonEntryText.render(loaded.definition());
        Location location = center.clone().add(0.0D, ENTRY_PROMPT_Y_OFFSET, 0.0D);
        EntryPromptDisplay previous = entryPromptDisplays.get(id);
        if (previous != null) {
            if (previous.location().equals(location) && previous.text().equals(text)) return;
            previous.display().destroy();
        }
        var display = displayTextService.create(
                DisplayAnchor.fixed(location),
                DisplayTextOptions.defaults(text).withLineWidth(300).withViewRange(48.0F).withShadowed(true)
        );
        entryPromptDisplays.put(id, new EntryPromptDisplay(location, text, display));
    }

    private void clearEntryPromptDisplays() {
        for (EntryPromptDisplay prompt : entryPromptDisplays.values()) prompt.display().destroy();
        entryPromptDisplays.clear();
    }

    private record EntryPromptDisplay(Location location, String text, DisplayTextService.ManagedTextDisplay display) { }

    /**
     * マスタの受付座標を指定 Bukkit World 上の Location へ変換します。
     *
     * @param entry 受付座標定義
     * @param world 解決済み受付 World
     * @return 受付 Location
     */
    private @NotNull Location entryLocation(
            @NotNull DungeonDefinition.Entry entry,
            @NotNull World world
    ) {
        return new Location(world, entry.x(), entry.y(), entry.z(), entry.yaw(), entry.pitch());
    }

    private @NotNull DungeonLayout.Room room(@NotNull Session session, int roomId) {
        return session.layout.rooms().stream()
                .filter(room -> room.id() == roomId)
                .findFirst()
                .orElseThrow();
    }

    private @Nullable MobBinding dungeonMobBinding(@Nullable AstEntity entity) {
        if (entity == null || !entity.isMob() || entity.mob() == null) {
            return null;
        }
        return mobBindings.get(entity.mob().instanceId());
    }

    private boolean isActiveDungeonMobRoom(@NotNull MobBinding binding) {
        return isActiveDungeonMobRoom(sessionsById.get(binding.sessionId()), binding);
    }

    private boolean isActiveDungeonMobRoom(@Nullable Session session, @NotNull MobBinding binding) {
        return session != null
                && !session.ending
                && session.combatStarted
                && session.layout != null
                && session.instanceWorld != null
                && session.roomStates.get(binding.roomId()) == DungeonMapRoomState.ACTIVE;
    }

    private boolean contains(@NotNull DungeonLayout.Room room, int x, int z) {
        DungeonLayout.Rect bounds = room.bounds();
        if (!bounds.contains(x, z)) {
            return false;
        }
        if (room.shape() == DungeonRoomShape.RECTANGLE) {
            return true;
        }
        double radiusX = Math.max(1.0D, (bounds.width() - 1) / 2.0D);
        double radiusZ = Math.max(1.0D, (bounds.depth() - 1) / 2.0D);
        double normalizedX = (x - (bounds.minX() + bounds.maxX()) / 2.0D) / radiusX;
        double normalizedZ = (z - (bounds.minZ() + bounds.maxZ()) / 2.0D) / radiusZ;
        return normalizedX * normalizedX + normalizedZ * normalizedZ <= 1.0D;
    }

    private @NotNull SplittableRandom encounterRandom(@NotNull Session session, int roomId) {
        return new SplittableRandom(session.seed ^ (0xA54FF53A5F1D36F1L * (roomId + 1L)));
    }

    private void message(@NotNull Collection<UUID> recipients, @NotNull PlayerMsgId id, Object... args) {
        for (UUID recipient : recipients) {
            Player player = Bukkit.getPlayer(recipient);
            if (player != null && player.isOnline()) {
                messageService.send(player, id, args);
            }
        }
    }

    private void message(@NotNull List<Player> recipients, @NotNull PlayerMsgId id, Object... args) {
        for (Player player : recipients) {
            messageService.send(player, id, args);
        }
    }

    private void notifyWaitingPartyMembers(
            @NotNull Session session,
            @NotNull UUID waitingMemberId
    ) {
        Player waitingMember = Bukkit.getPlayer(waitingMemberId);
        AstPlayer waitingAccount = waitingMember == null ? null : AstPlayerCache.get(waitingMember);
        String waitingMemberName = waitingAccount == null ? playerName(waitingMemberId)
                : AccountDisplayNameFormatter.toMessageLegacy(waitingAccount.getAccount());
        for (UUID participantId : session.participants) {
            if (participantId.equals(waitingMemberId) || isInHub(participantId)) {
                continue;
            }
            Player player = Bukkit.getPlayer(participantId);
            if (player != null && player.isOnline()) {
                messageService.send(
                        player,
                        PlayerMsgId.P_7094,
                        waitingMemberName,
                        session.loaded.definition().displayName()
                );
                GuiSound.CONFIRM.play(player);
            }
        }
    }

    private @NotNull String playerName(@NotNull UUID playerId) {
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            return astPlayer == null
                    ? player.getName()
                    : AccountDisplayNameFormatter.toLegacy(astPlayer.getAccount());
        }
        String offlineName = Bukkit.getOfflinePlayer(playerId).getName();
        if (offlineName != null && !offlineName.isBlank()) {
            return offlineName;
        }
        return playerId.toString().substring(0, 8);
    }

    private void runMain(@NotNull Runnable action) {
        if (!plugin.isEnabled()) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, action);
    }

    /**
     * ワールド生成や初回転送がメインスレッドで完了した場合は同じtickで引き渡します。
     * @param action ワールドとセッションの引き渡し処理
     */
    private void runMainNowOrSchedule(@NotNull Runnable action) {
        if (Bukkit.isPrimaryThread() && plugin.isEnabled()) {
            action.run();
        } else {
            runMain(action);
        }
    }

    private void requireMainThread() {
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("Dungeon session mutation must run on the main thread");
        }
    }

    /** reload 単位で原子的に公開する定義です。 */
    public record DefinitionSnapshot(@NotNull Map<String, LoadedDefinition> loadedById) {
        public DefinitionSnapshot {
            loadedById = Map.copyOf(loadedById);
        }
    }

    /** ダンジョン定義と、同時点の参照先マスタを束ねたスナップショットです。 */
    public record LoadedDefinition(
            @NotNull DungeonDefinition definition,
            @NotNull WorldMasterData entryWorldData,
            @NotNull WorldMasterData instanceWorldData,
            @NotNull List<LoadedMob> normalMobs,
            @NotNull MobTemplate bossMob
    ) {
        public LoadedDefinition {
            normalMobs = List.copyOf(normalMobs);
        }
    }

    /** 重み付き Mob テンプレートのスナップショットです。 */
    public record LoadedMob(@NotNull MobTemplate template, int weight) {
    }

    /** 開始受付の状態です。 */
    public enum StartStatus {
        ACCEPTED,
        CONFIRMATION_PENDING,
        REJOINED,
        ALREADY_IN_PROGRESS,
        UNAVAILABLE,
        NOT_FOUND,
        PARTY_SIZE,
        PARTICIPANT_BUSY,
        NOT_GAMEPLAY,
        NOT_AT_ENTRY,
        HUB_UNAVAILABLE
    }

    /** 開始受付結果です。人数エラー時だけ min/max/current、競合時だけ挑戦名が設定されます。 */
    public record StartRequestResult(
            @NotNull StartStatus status,
            int min,
            int max,
            int current,
            @Nullable String activeChallengeName
    ) {
        private static @NotNull StartRequestResult of(@NotNull StartStatus status) {
            return new StartRequestResult(status, 0, 0, 0, null);
        }

        private static @NotNull StartRequestResult alreadyInProgress(@Nullable String displayName) {
            return new StartRequestResult(StartStatus.ALREADY_IN_PROGRESS, 0, 0, 0, displayName);
        }

        private static @NotNull StartRequestResult participantBusy(@Nullable String displayName) {
            return new StartRequestResult(StartStatus.PARTICIPANT_BUSY, 0, 0, 0, displayName);
        }
    }

    /** 離脱結果です。 */
    public enum LeaveResult {
        LEFT,
        NO_SESSION
    }

    /** 中止・クリア後の終了 GUI の確定結果です。 */
    public enum CancelResult {
        CANCELLED,
        FINISHED,
        NO_SESSION,
        NOT_LEADER
    }

    /** カルトグラフの緊急転送操作の結果です。 */
    public enum EmergencyTeleportResult {
        TELEPORTING,
        SELECTION_OPENED,
        COOLDOWN,
        NO_TARGET,
        INVALID
    }

    private enum EndReason {
        CLEARED,
        EMPTY,
        DEATH_LIMIT,
        CANCELLED,
        TIME_LIMIT,
        PREPARATION_FAILED,
        PARTICIPANT_REQUIREMENT_NOT_MET,
        HUB_TRANSFER_FAILED,
        TRANSFER_FAILED,
        SPAWN_FAILED
    }

    private static final class Session {
        private final UUID id;
        private final long seed;
        private final LoadedDefinition loaded;
        private final String partyKey;
        private final UUID initiatorId;
        private final LinkedHashSet<UUID> originalParticipants;
        private final LinkedHashSet<UUID> participants;
        private final Set<UUID> gateReturnEligible = new LinkedHashSet<>();
        private final Set<UUID> waitingAbsentParticipants = new LinkedHashSet<>();
        private final Set<UUID> levelConfirmedParticipants = new HashSet<>();
        private final Map<UUID, Location> returnLocations;
        private final Map<UUID, ActivityPlayerSnapshot> participantHistory;
        private final Map<UUID, DungeonMovement> movementByParticipant = new HashMap<>();
        private final EncounterCombatStatistics combatStatistics = new EncounterCombatStatistics();
        private final Map<UUID, CompletableFuture<Boolean>> entryTransfers = new HashMap<>();
        private final Map<UUID, CompletableFuture<Boolean>> returnTransfers = new HashMap<>();
        private final Map<UUID, CompletableFuture<Boolean>> cartographTransfers = new HashMap<>();
        private CompletableFuture<Void> preparationLifecycle = CompletableFuture.completedFuture(null);
        private final Set<UUID> departingParticipants = new LinkedHashSet<>();
        private final Map<Integer, DungeonMapRoomState> roomStates = new LinkedHashMap<>();
        private final Map<Integer, Set<UUID>> liveMobsByRoom = new LinkedHashMap<>();
        private final DungeonRoomBossBarService roomBossBars = new DungeonRoomBossBarService();
        private final Map<Integer, DisplayTextService.ManagedTextDisplay> roomStatusDisplays = new LinkedHashMap<>();
        private final Map<UUID, Integer> currentRoomByParticipant = new HashMap<>();
        private final Map<UUID, Integer> pendingRoomEntryByParticipant = new HashMap<>();
        private final Set<Integer> closedActiveRoomEntrances = new LinkedHashSet<>();
        private DungeonLayout layout;
        private DungeonBlockPlan blockPlan;
        private DungeonInstanceWorldService.InstanceWorld instanceWorld;
        private Location returnGateLocation;
        private Location rewardChestLocation;
        private DisplayTextService.ManagedTextDisplay returnGateDisplay;
        private DisplayTextService.ManagedTextDisplay rewardDisplay;
        private final List<DisplayTextService.ManagedTextDisplay> resultDisplays = new ArrayList<>();
        private final Map<UUID, RewardResult> bossDropResults = new HashMap<>();
        private Location lastMobDeathLocation;
        private UUID generationHubId;
        private DungeonGenerationCutin generationCutin;
        private final Map<UUID, DungeonEntryPreparation.SentTitle> generationTitles = new HashMap<>();
        private DungeonInstanceWorldService.BlockApplicationProgress entryBlockProgress;
        private DungeonEntryPreparation entryPreparation;
        private BukkitTask generationTask;
        private BukkitTask entryStartTask;
        private BukkitTask clearReturnTask;
        private BukkitTask challengeTimeLimitTask;
        private long clearReturnEndsAtMs;
        private long startedAtMs;
        private long emergencyCooldownEndsAtMs;
        private Integer emergencyTargetRoomId;
        private boolean emergencyTeleportInProgress;
        private final Map<UUID, Integer> deathsByPlayer = new HashMap<>();
        private final Set<UUID> dungeonDeathParticipants = new LinkedHashSet<>();
        private final Set<UUID> pendingCountedDeaths = new LinkedHashSet<>();
        private final Map<UUID, List<DungeonRewardEntry>> rewardsByPlayer = new HashMap<>();
        private int deathCount;
        private int startedParticipantCount;
        private boolean combatStarted;
        private boolean cleared;
        private boolean ending;
        private UUID creationQueueLeaderId;
        private UUID creationQueueTicketId;
        private long transferGeneration = 1L;

        private Session(
                @NotNull UUID id,
                long seed,
                @NotNull LoadedDefinition loaded,
                @NotNull String partyKey,
                @NotNull UUID initiatorId,
                @NotNull LinkedHashSet<UUID> participants,
                @NotNull Map<UUID, Location> returnLocations,
                @NotNull Map<UUID, ActivityPlayerSnapshot> participantHistory
        ) {
            this.id = id;
            this.seed = seed;
            this.loaded = loaded;
            this.partyKey = partyKey;
            this.initiatorId = initiatorId;
            this.originalParticipants = new LinkedHashSet<>(participants);
            this.participants = participants;
            this.returnLocations = returnLocations;
            this.participantHistory = Map.copyOf(participantHistory);
            for (UUID participantId : this.originalParticipants) {
                this.movementByParticipant.put(participantId, new DungeonMovement());
            }
        }
    }

    private static final class DungeonMovement {
        private double distanceMeters;
        private int sampleCount;
    }

    private record PreparedPlan(@NotNull DungeonLayout layout, @NotNull DungeonBlockPlan blocks) {
    }

    private record MobBinding(@NotNull UUID sessionId, int roomId) {
    }
}
