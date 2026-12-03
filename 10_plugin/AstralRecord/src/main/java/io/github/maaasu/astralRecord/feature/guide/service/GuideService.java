package io.github.maaasu.astralRecord.feature.guide.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.adventurerecord.service.AdventureRecordService;
import io.github.maaasu.astralRecord.feature.guide.model.GuideCondition;
import io.github.maaasu.astralRecord.feature.guide.model.GuideConditionType;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.guide.model.GuideRewards;
import io.github.maaasu.astralRecord.feature.guide.model.GuideStep;
import io.github.maaasu.astralRecord.feature.guide.model.GuideStepKey;
import io.github.maaasu.astralRecord.feature.guide.repository.GuideProgressRepository;
import io.github.maaasu.astralRecord.feature.guide.repository.GuideRepository;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.OrbService.EquipmentOrbUse;
import io.github.maaasu.astralRecord.feature.item.view.ItemLoreReference;
import io.github.maaasu.astralRecord.feature.mutation.model.PlayerStateSection;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.playerclass.PlayerClassService;
import io.github.maaasu.astralRecord.feature.quest.service.QuestService;
import io.github.maaasu.astralRecord.feature.skill.executor.MeditationSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.adventurer.AdventurerAstralEdgeExecutor;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindPreset;
import io.github.maaasu.astralRecord.feature.skill.service.LearnedSkillService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillBindPresetService;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeNodeDefinition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePointType;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeUnlockedNode;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService.UnlockedNode;
import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.shared.gui.sound.GuiSound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.inventory.EquipmentSlot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class GuideService {
    private static final String PROGRESS_SECTION_NAME = "guideProgress";
    private static final Pattern REFERENCE_PATTERN = Pattern.compile("\\{([a-zA-Z_]+):([^}]+)}");

    /** 初参加者へ案内する導入ガイドの ID。 */
    public static final String INITIAL_GUIDE_ID = GuideEntry.FIRST_CHAPTER_ID;
    /** 第2章で案内するグラスボア討伐依頼の ID。 */
    public static final String GRASSBOAR_QUEST_ID = "arneria_grassboar_hunt";
    /** 第2章で案内するナイトボーン討伐依頼の ID。 */
    public static final String NIGHTBONE_QUEST_ID = "arneria_nightbone_hunt";
    static final String GRASSBOAR_MOB_ID = "midgard_grassboar";
    static final String NIGHTBONE_MOB_ID = "arneria_nightbone";
    static final String HUNT_STEP_ID = "defeat_grassboar";
    /** 導入ガイドを初めて開いたことを記録する step ID。 */
    public static final String INITIAL_GUIDE_OPEN_STEP_ID = "open_guide";
    private static final GuideStepKey GUIDE_OPENED_KEY = new GuideStepKey(INITIAL_GUIDE_ID, INITIAL_GUIDE_OPEN_STEP_ID);
    private static final GuideStepKey COMPLETION_NOTICE_DUE = new GuideStepKey(INITIAL_GUIDE_ID, "notice_completion_due");
    private static final String COMPLETE_NOTICE = "chapter_complete";
    private static final GuideStepKey COMPLETION_TITLE_SENT = new GuideStepKey(INITIAL_GUIDE_ID, "notice_title_" + COMPLETE_NOTICE);
    private static final GuideStepKey START_CHAT_SENT = new GuideStepKey(INITIAL_GUIDE_ID, "notice_chat_open_menu");
    private static final GuideStepKey START_TITLE_SENT = new GuideStepKey(INITIAL_GUIDE_ID, "notice_title_open_menu");
    private static final String TUTORIAL_MENU_STEP_ID = "open_menu";
    private static final String TUTORIAL_MAIL_STEP_ID = "receive_welcome_mail";
    private static final String TUTORIAL_BUNDLE_STEP_ID = "open_initial_bundle";
    private static final String TUTORIAL_WEAPON_STEP_ID = "equip_starter_weapon";
    private static final String TUTORIAL_WEAPON_ID = "20a00001";
    private static final List<TutorialRequirement> TUTORIAL_REQUIREMENTS = List.of(
        new TutorialRequirement(TUTORIAL_MENU_STEP_ID, GuideConditionType.MAIN_MENU_OPENED),
        new TutorialRequirement(TUTORIAL_MAIL_STEP_ID, GuideConditionType.MAIL_RECEIVED, "welcome_mail"),
        new TutorialRequirement(TUTORIAL_BUNDLE_STEP_ID, GuideConditionType.BUNDLE_OPENED, "50a00001"),
        new TutorialRequirement("buy_starter_weapon", GuideConditionType.SHOP_PURCHASED, "nox_weapon"),
        new TutorialRequirement(TUTORIAL_WEAPON_STEP_ID, GuideConditionType.ITEM_EQUIPPED, TUTORIAL_WEAPON_ID),
        new TutorialRequirement(HUNT_STEP_ID, GuideConditionType.MOB_DEFEATED, GRASSBOAR_MOB_ID, NIGHTBONE_MOB_ID)
    );

    /** 旧導入ガイドの全手順。達成順に関係なく、全 ID の保存済み進行を確認します。 */
    private static final Set<String> LEGACY_INITIAL_STEP_IDS = Set.of(
        "login",
        "open_guide",
        "claim_login_bonus",
        TUTORIAL_MAIL_STEP_ID,
        TUTORIAL_BUNDLE_STEP_ID,
        "buy_starter_weapon",
        "buy_starter_armor_helmet",
        "buy_starter_armor_chest",
        "buy_starter_armor_legs",
        "buy_starter_armor_boots",
        "unlock_free_node",
        "learn_astral_edge",
        "learn_smash",
        "enhance_skill",
        "bind_skill_to_action_ring",
        "cast_astral_edge",
        HUNT_STEP_ID,
        "buy_hoe",
        "accept_gathering_quest",
        "report_gathering_quest",
        "freely_explore_and_change_class"
    );

    private static final String REPAIR_GUIDE_ID = "first_equipment_repair";
    private static final String REPAIR_NOTICE_STEP_ID = "notice_broken_equipment";
    private static final String REPAIR_USE_STEP_ID = "repair_with_sindri";

    private static final String HUNT_ACCEPT_STEP_ID = "accept_hunt_quest";
    private static final String HUNT_REPORT_STEP_ID = "report_hunt_quest";
    private static final String SECOND_CHAPTER_LEARN_STEP_ID = "learn_astral_edge";
    private static final String SECOND_CHAPTER_BIND_STEP_ID = "bind_astral_edge";
    private static final String SECOND_CHAPTER_CAST_STEP_ID = "cast_astral_edge";
    private static final String SECOND_CHAPTER_SKILL_ID = AdventurerAstralEdgeExecutor.ID;
    private static final String LEGACY_ASTRAL_EDGE_GUIDE_ID = "beginner_astral_edge";
    private static final GuideStepKey HUNT_ACCEPT_KEY = new GuideStepKey(GuideEntry.SECOND_CHAPTER_ID, HUNT_ACCEPT_STEP_ID);
    private static final GuideStepKey HUNT_REPORT_KEY = new GuideStepKey(GuideEntry.SECOND_CHAPTER_ID, HUNT_REPORT_STEP_ID);
    private static final GuideStepKey ASTRAL_EDGE_BOUND_KEY =
        new GuideStepKey(GuideEntry.SECOND_CHAPTER_ID, SECOND_CHAPTER_BIND_STEP_ID);
    private static final List<TutorialRequirement> SECOND_CHAPTER_REQUIREMENTS = List.of(
        new TutorialRequirement(HUNT_ACCEPT_STEP_ID, GuideConditionType.QUEST_ACCEPTED, GRASSBOAR_QUEST_ID, NIGHTBONE_QUEST_ID),
        new TutorialRequirement(SECOND_CHAPTER_LEARN_STEP_ID, GuideConditionType.SKILL_LEARNED, SECOND_CHAPTER_SKILL_ID),
        new TutorialRequirement(SECOND_CHAPTER_BIND_STEP_ID, GuideConditionType.SKILL_BOUND, SECOND_CHAPTER_SKILL_ID),
        new TutorialRequirement(SECOND_CHAPTER_CAST_STEP_ID, GuideConditionType.SKILL_CAST, SECOND_CHAPTER_SKILL_ID),
        new TutorialRequirement(HUNT_REPORT_STEP_ID, GuideConditionType.QUEST_COMPLETED, GRASSBOAR_QUEST_ID, NIGHTBONE_QUEST_ID)
    );

    private static final String THIRD_CHAPTER_ENHANCE_STEP_ID = "enhance_simple_weapon";
    private static final String TYR_ORB_ID = "40a00003";
    private static final String SINDRI_ORB_ID = "40a00011";
    private static final List<TutorialRequirement> THIRD_CHAPTER_REQUIREMENTS = List.of(
        new TutorialRequirement(THIRD_CHAPTER_ENHANCE_STEP_ID, GuideConditionType.ORB_USED, TYR_ORB_ID),
        new TutorialRequirement("defeat_moss_shell", GuideConditionType.MOB_DEFEATED, "midgard_moss_shell"),
        new TutorialRequirement("repair_weapon", GuideConditionType.ORB_USED, SINDRI_ORB_ID)
    );
    private static final String MEDITATION_NODE_ID = "1047";
    private static final String ADVENTURER_CLASS_ID = "adventurer";
    private static final String MEDITATION_NODE_STEP_ID = "unlock_meditation_node";
    private static final String PP_NODE_STEP_ID = "unlock_pp_node";
    private static final String ADVENTURER_CP_NODE_STEP_ID = "unlock_adventurer_cp_node";
    private static final String BIND_MEDITATION_STEP_ID = "bind_meditation";
    private static final List<TutorialRequirement> FOURTH_CHAPTER_REQUIREMENTS = List.of(
        new TutorialRequirement(MEDITATION_NODE_STEP_ID, GuideConditionType.SKILLTREE_NODE_UNLOCKED, MEDITATION_NODE_ID),
        new TutorialRequirement(PP_NODE_STEP_ID, GuideConditionType.SKILLTREE_PP_NODE_UNLOCKED),
        new TutorialRequirement(ADVENTURER_CP_NODE_STEP_ID, GuideConditionType.SKILLTREE_CP_NODE_UNLOCKED),
        new TutorialRequirement(BIND_MEDITATION_STEP_ID, GuideConditionType.SKILL_BOUND, MeditationSkillExecutor.ID)
    );

    private static final String ARNERIA_HUNT_QUEST_ID = "arneria_orb_hunt";
    private static final String ARNERIA_HUNT_ACCEPT_STEP_ID = "accept_arneria_hunt";
    private static final String ARNERIA_HUNT_REPORT_STEP_ID = "report_arneria_hunt";
    private static final String CRAFTED_WEAPON_STEP_ID = "obtain_crafted_weapon";
    private static final Set<String> CRAFTED_WEAPON_IDS = Set.of(
        "20a00002", "20a00003", "20a00004", "20a00466", "20a00467", "20a00468",
        "20a00469", "20a00470", "20a00471", "20a00472", "20a00473"
    );
    private static final List<TutorialRequirement> FIFTH_CHAPTER_REQUIREMENTS = List.of(
        new TutorialRequirement(ARNERIA_HUNT_ACCEPT_STEP_ID, GuideConditionType.QUEST_ACCEPTED, ARNERIA_HUNT_QUEST_ID),
        new TutorialRequirement(CRAFTED_WEAPON_STEP_ID, GuideConditionType.SHOP_PURCHASED, CRAFTED_WEAPON_IDS),
        new TutorialRequirement(ARNERIA_HUNT_REPORT_STEP_ID, GuideConditionType.QUEST_COMPLETED, ARNERIA_HUNT_QUEST_ID)
    );

    private static final Set<String> FIRST_SPECIALIZATION_CLASS_IDS = Set.of("swordsman", "hunter", "mage");
    private static final List<TutorialRequirement> SIXTH_CHAPTER_REQUIREMENTS = List.of(
        new TutorialRequirement("change_class", GuideConditionType.CLASS_CHANGED, FIRST_SPECIALIZATION_CLASS_IDS)
    );

    private static final String MOSS_TOMB_DUNGEON_ID = "middle_earth_ruins";
    private static final String MOSS_TOMB_CLEAR_STEP_ID = "clear_moss_tomb_ruins";
    private static final List<TutorialRequirement> SEVENTH_CHAPTER_REQUIREMENTS = List.of(
        new TutorialRequirement(MOSS_TOMB_CLEAR_STEP_ID, GuideConditionType.DUNGEON_CLEARED, MOSS_TOMB_DUNGEON_ID)
    );

    private final AstralRecord plugin;
    private final GuideRepository repository;
    private final GuideProgressRepository progressRepository;
    private final PlayerMessageService playerMessageService;
    private final ItemService itemService;
    private final PlayerClassService playerClassService;
    private final WorldService worldService;
    private final InventoryService inventoryService;
    private LearnedSkillService learnedSkillService;
    private SkillBindPresetService skillBindPresetService;
    private SkillTreeService skillTreeService;
    private QuestService questService;
    private AdventureRecordService adventureRecordService;
    private InventorySaveCoordinator inventorySaveCoordinator;
    private final Map<String, GuideEntry> loadedGuides = new LinkedHashMap<>();
    private final Map<UUID, ProgressState> progressByAccount = new ConcurrentHashMap<>();
    private final Map<UUID, Long> progressGenerations = new ConcurrentHashMap<>();
    private final Map<UUID, CompletableFuture<Boolean>> progressLoadFutures = new ConcurrentHashMap<>();
    /** 進行キャッシュの公開・解放とロード前イベントの登録を同じロックで扱います。 */
    private final Map<UUID, List<GuideConditionEvent>> pendingConditionsByAccount = new ConcurrentHashMap<>();
    private final Set<UUID> initialGuideOpenedAccounts = ConcurrentHashMap.newKeySet();
    private volatile Consumer<AstPlayer> guideRewardListener = ignored -> { };
    private volatile Consumer<AstPlayer> tutorialCompletedListener = ignored -> { };
    private Consumer<AstPlayer> tutorialStepChangedListener = ignored -> { };
    private Consumer<AstPlayer> seventhChapterReconciledListener = ignored -> { };
    private Predicate<AstPlayer> guideDisplayEnabled = player -> true;
    private Predicate<AstPlayer> javaGuideHud = player -> false;
    private Consumer<AstPlayer> stepSoundPlayer = player -> GuiSound.GUIDE_STEP.play(player.getBukkit());
    private Consumer<AstPlayer> guideSoundPlayer = player -> GuiSound.GUIDE_COMPLETE.play(player.getBukkit());

    /**
     * ガイドマスターとアカウント進行を扱うサービスを生成します。
     *
     * @param plugin 非同期API通信のschedulerに使用するPlugin
     * @param repository ガイドマスターrepository
     * @param progressRepository ガイド進行repository
     * @param itemService item参照解決サービス
     * @param playerClassService class参照解決サービス
     * @param worldService world参照解決サービス
     * @param playerMessageService 達成通知サービス
     * @param inventoryService プレイヤー完成状態の集約保存サービス
     */
    public GuideService(
        @NotNull AstralRecord plugin,
        @NotNull GuideRepository repository,
        @NotNull GuideProgressRepository progressRepository,
        @NotNull ItemService itemService,
        @NotNull PlayerClassService playerClassService,
        @NotNull WorldService worldService,
        @NotNull PlayerMessageService playerMessageService,
        @NotNull InventoryService inventoryService
    ) {
        this.plugin = plugin;
        this.repository = repository;
        this.progressRepository = progressRepository;
        this.itemService = itemService;
        this.playerClassService = playerClassService;
        this.worldService = worldService;
        this.playerMessageService = playerMessageService;
        this.inventoryService = inventoryService;
    }

    public synchronized int loadAll() {
        List<GuideEntry> snapshot = loadEntrySnapshot();
        replaceEntrySnapshot(snapshot);
        return loadedGuides.size();
    }

    /**
     * ガイド定義を読み込み、公開前のスナップショットを作成します。
     *
     * @return ガイド定義スナップショット
     */
    public @NotNull List<GuideEntry> loadEntrySnapshot() {
        try {
            return repository.findAll().stream()
                .filter(guide -> isProductionTutorial(guide)
                    || matchesChapter(guide, GuideEntry.SECOND_CHAPTER_ID, SECOND_CHAPTER_REQUIREMENTS)
                    || matchesChapter(guide, GuideEntry.THIRD_CHAPTER_ID, THIRD_CHAPTER_REQUIREMENTS)
                    || matchesChapter(guide, GuideEntry.FOURTH_CHAPTER_ID, FOURTH_CHAPTER_REQUIREMENTS)
                    || matchesChapter(guide, GuideEntry.FIFTH_CHAPTER_ID, FIFTH_CHAPTER_REQUIREMENTS)
                    || matchesChapter(guide, GuideEntry.SIXTH_CHAPTER_ID, SIXTH_CHAPTER_REQUIREMENTS)
                    || matchesSeventhChapter(guide))
                .sorted(Comparator
                    .comparingInt((GuideEntry guide) -> categoryOrder(guide.category()))
                    .thenComparingInt(GuideEntry::displayOrder)
                    .thenComparing(GuideEntry::id))
                .toList();
        } catch (RuntimeException e) {
            Logger.log(LogId.E_5181, e, failureReason(e));
            synchronized (this) {
                return List.copyOf(loadedGuides.values());
            }
        }
    }

    /**
     * 準備済みガイド定義を実行時キャッシュへ一括反映します。
     *
     * @param snapshot ガイド定義スナップショット
     */
    public synchronized void replaceEntrySnapshot(@NotNull List<GuideEntry> snapshot) {
        loadedGuides.clear();
        for (GuideEntry guide : snapshot) {
            loadedGuides.put(guide.id(), guide);
        }
    }

    public synchronized @NotNull List<GuideEntry> getAll() {
        return loadedGuides.values().stream()
            .sorted(Comparator
                .comparingInt((GuideEntry guide) -> categoryOrder(guide.category()))
                .thenComparingInt(GuideEntry::displayOrder)
                .thenComparing(GuideEntry::id))
            .toList();
    }

    public synchronized @Nullable GuideEntry getById(@NotNull String guideId) {
        return loadedGuides.get(guideId);
    }

    /**
     * プリセットのガイド ID を、公開済みの同じマスター定義から解決します。
     * @param guideIds 達成するガイド ID
     * @return ガイドの一覧。未定義の ID または手順のないガイドを含む場合は null
     */
    public synchronized @Nullable List<GuideEntry> resolveProgressionPresetGuides(@NotNull List<String> guideIds) {
        List<GuideEntry> guides = new ArrayList<>(guideIds.size());
        for (String guideId : guideIds) {
            GuideEntry guide = loadedGuides.get(guideId);
            if (guide == null || guide.steps().isEmpty()) return null;
            guides.add(guide);
        }
        return List.copyOf(guides);
    }

    /**
     * プリセットで指定したガイドの手順を既存の進行へ加え、共通保存の対象にします。
     * @param accountId 対象アカウント ID。呼び出し元はアカウントの保存ロックを保持します
     * @param guides 公開済みのマスターから解決したガイド
     * @return 反映できた場合、または指定が空の場合は true
     */
    public boolean completeProgressionPresetGuides(@NotNull UUID accountId, @NotNull List<GuideEntry> guides) {
        if (guides.isEmpty()) return true;
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) return false;
        synchronized (state) {
            if (state.released || progressByAccount.get(accountId) != state) return false;
            List<GuideStepKey> missing = guides.stream()
                .flatMap(guide -> guide.steps().stream().map(step -> new GuideStepKey(guide.id(), step.id())))
                .filter(key -> !state.completed.contains(key))
                .toList();
            if (!missing.isEmpty()) {
                markProgressDirty(state);
                state.completed.addAll(missing);
            }
            return true;
        }
    }

    /**
     * プリセットを反映した後、主スレッドでガイド表示・解放後の手順・報酬配信を更新します。
     * @param player 対象のオンラインプレイヤー
     * @param guides 今回のプリセットで追加達成するガイド
     * @param unlockedNodes プリセットのローカル確定時に適用した解放行
     */
    public void refreshProgressionPresetGuides(
        @NotNull AstPlayer player, @NotNull List<GuideEntry> guides, @NotNull List<SkillTreeUnlockedNode> unlockedNodes
    ) {
        if (!guides.isEmpty()) {
            UUID accountId = player.getAccount().getUuid();
            if (guides.stream().anyMatch(GuideService::isProductionTutorial)) {
                tutorialCompletedListener.accept(player);
            }
            reconcileSecondChapterSkillProgress(player, false);
            reconcileThirdChapterEquipmentProgress(player);
            if (hasCompletedRewardGuide(accountId)) {
                guideRewardListener.accept(player);
            }
        }
        reconcileFourthChapterSkillProgress(player, false, unlockedNodes);
        reconcileFifthChapterProgress(player);
        reconcileSixthChapterProgress(player);
        reconcileSeventhChapterProgress(player);
    }

    /**
     * アカウントのガイド進行を非同期で読み込みます。読み込み済みの場合は即時完了したFutureを返します。
     *
     * @param accountId アカウント ID
     * @return 進行を正常に取得して現世代へ反映できた場合にtrueで完了するFuture。
     *         読み込み失敗または古い世代の結果になった場合はfalse
     */
    public @NotNull CompletableFuture<Boolean> loadProgressAsync(@NotNull UUID accountId) {
        synchronized (pendingConditionsByAccount) {
            ProgressState cached = progressByAccount.get(accountId);
            if (cached != null) {
                boolean resumed;
                synchronized (cached) {
                    resumed = cached.released;
                    cached.released = false;
                }
                boolean hasRestoredReward = resumed && hasCompletedRewardGuide(accountId);
                if (resumed && (hasRestoredReward || isFirstChapterCompleted(accountId))) {
                    long generation = progressGenerations.getOrDefault(accountId, 0L);
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (progressGenerations.getOrDefault(accountId, 0L) == generation
                            && progressByAccount.get(accountId) == cached) {
                            reconcileRestoredProgress(accountId, hasRestoredReward);
                        }
                    });
                }
                return CompletableFuture.completedFuture(true);
            }
            CompletableFuture<Boolean> existing = progressLoadFutures.get(accountId);
            if (existing != null) {
                return existing;
            }

            CompletableFuture<Boolean> future = new CompletableFuture<>();
            existing = progressLoadFutures.putIfAbsent(accountId, future);
            if (existing != null) {
                return existing;
            }
            long generation = progressGenerations.getOrDefault(accountId, 0L);
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    Set<GuideStepKey> loaded = new LinkedHashSet<>(progressRepository.findByAccountId(accountId));
                    boolean migratedTutorial = migrateLegacyTutorial(loaded);
                    boolean migratedHunt = migrateLegacyHuntAndSkillSteps(loaded);
                    if (migratedTutorial || migratedHunt) {
                        plugin.getServer().getScheduler().runTask(plugin,
                            () -> publishLoadedProgress(accountId, generation, future, loaded, true));
                    } else {
                        publishLoadedProgress(accountId, generation, future, loaded, false);
                    }
                } catch (RuntimeException e) {
                    Logger.log(LogId.E_5182, e, "load", accountId, failureReason(e));
                    completeProgressLoad(accountId, future, false);
                }
            });
            return future;
        }
    }

    /** 旧導入ガイドの全手順を達成済みの場合に、新設された二つの手順を補います。 */
    private static boolean migrateLegacyTutorial(@NotNull Set<GuideStepKey> loaded) {
        if (!LEGACY_INITIAL_STEP_IDS.stream()
            .allMatch(stepId -> loaded.contains(new GuideStepKey(INITIAL_GUIDE_ID, stepId)))) {
            return false;
        }
        boolean menuAdded = loaded.add(new GuideStepKey(INITIAL_GUIDE_ID, TUTORIAL_MENU_STEP_ID));
        boolean weaponAdded = loaded.add(new GuideStepKey(INITIAL_GUIDE_ID, TUTORIAL_WEAPON_STEP_ID));
        return menuAdded || weaponAdded;
    }

    /** 旧章の達成履歴を保持し、選択式の討伐手順と統合されたスキル手順を補います。 */
    private static boolean migrateLegacyHuntAndSkillSteps(@NotNull Set<GuideStepKey> completed) {
        String huntGuideId = GuideEntry.SECOND_CHAPTER_ID;
        boolean reported = completed.contains(new GuideStepKey(huntGuideId, "report_grassboar_quest"))
            || completed.contains(new GuideStepKey(huntGuideId, "report_nightbone_quest"));
        boolean accepted = reported
            || completed.contains(new GuideStepKey(huntGuideId, "accept_grassboar_quest"))
            || completed.contains(new GuideStepKey(huntGuideId, "accept_nightbone_quest"));
        boolean migrated = accepted && completed.add(HUNT_ACCEPT_KEY);
        if (reported) {
            migrated |= completed.add(HUNT_REPORT_KEY);
        }
        for (String stepId : List.of(SECOND_CHAPTER_LEARN_STEP_ID, SECOND_CHAPTER_BIND_STEP_ID, SECOND_CHAPTER_CAST_STEP_ID)) {
            if (completed.contains(new GuideStepKey(LEGACY_ASTRAL_EDGE_GUIDE_ID, stepId))) {
                migrated |= completed.add(new GuideStepKey(huntGuideId, stepId));
            }
        }
        return migrated;
    }

    /** 読み込んだ進行を公開し、移行による補完はロード成功後に通常の保存へ渡します。 */
    private void publishLoadedProgress(
        @NotNull UUID accountId,
        long generation,
        @NotNull CompletableFuture<Boolean> future,
        @NotNull Set<GuideStepKey> loaded,
        boolean migrated
    ) {
        ProgressState state = new ProgressState(loaded);
        state.migrationPending = migrated;
        List<GuideConditionEvent> pending;
        boolean published;
        synchronized (pendingConditionsByAccount) {
            published = progressGenerations.getOrDefault(accountId, 0L) == generation;
            if (published) {
                progressByAccount.put(accountId, state);
                pending = pendingConditionsByAccount.remove(accountId);
            } else {
                pending = null;
            }
        }
        if (!published) {
            completeProgressLoad(accountId, future, false);
            return;
        }

        boolean hasRestoredReward = hasCompletedRewardGuide(accountId);
        if ((pending != null && !pending.isEmpty()) || hasRestoredReward || isFirstChapterCompleted(accountId)) {
            // ロード完了の通知で画面の再描画が予約される前に、保留イベントと状態補完を予約する。
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (progressGenerations.getOrDefault(accountId, 0L) != generation
                    || progressByAccount.get(accountId) != state) {
                    return;
                }
                if (pending != null) {
                    for (GuideConditionEvent event : pending) {
                        if (event.player().getBukkit().isOnline() && accountId.equals(event.player().getAccount().getUuid())
                            && AstPlayerCache.get(event.player().getBukkit()) == event.player()) {
                            recordLoadedCondition(event.player(), state, event.type(), event.targetId(),
                                event.targetLevel(), event.notifyPlayer(), false,
                                event.qualifiesAsWeaponCare(), event.qualifiesForFourthChapter());
                        }
                    }
                }
                reconcileRestoredProgress(accountId, hasRestoredReward);
            });
        }
        completeProgressLoad(accountId, future, true);

        if (migrated) {
            boolean saveMigration;
            synchronized (state) {
                state.migrationPending = false;
                saveMigration = progressByAccount.get(accountId) == state;
                if (saveMigration) {
                    markProgressDirty(state);
                }
            }
            if (saveMigration) {
                inventoryService.queueLocalPlayerSave(accountId);
            }
        }
    }

    private boolean hasCompletedRewardGuide(UUID accountId) {
        return getAll().stream().anyMatch(guide -> isRewardGuideComplete(accountId, guide));
    }

    /**
     * 達成報酬が設定されている公開済みガイドの配信条件を確認します。
     * @param accountId 対象アカウント ID
     * @param guide 報酬を確認するガイド
     * @return 報酬設定があり、章の解放・達成条件を満たす場合は true
     */
    public boolean isRewardGuideComplete(UUID accountId, GuideEntry guide) {
        return guide.rewards().configured() && isGuideCompleted(accountId, guide)
            && (!GuideEntry.THIRD_CHAPTER_ID.equals(guide.id()) || isThirdChapterUnlocked(accountId))
            && (!GuideEntry.FOURTH_CHAPTER_ID.equals(guide.id()) || isFourthChapterUnlocked(accountId))
            && (!GuideEntry.FIFTH_CHAPTER_ID.equals(guide.id()) || isFifthChapterUnlocked(accountId))
            && (!GuideEntry.SIXTH_CHAPTER_ID.equals(guide.id()) || isSixthChapterUnlocked(accountId));
    }

    /** ガイド進行のロードまたはキャッシュ復帰後、メインスレッドで現在のセッションを補完します。 */
    private void reconcileRestoredProgress(UUID accountId, boolean hasRestoredReward) {
        AstPlayer current = AstPlayerCache.getByAccount(accountId);
        if (current != null && current.getBukkit().isOnline() && isProgressLoaded(accountId)) {
            reconcileSecondChapterSkillProgress(current, false);
            reconcileThirdChapterEquipmentProgress(current);
            reconcileFourthChapterSkillProgress(current, false);
            reconcileFifthChapterProgress(current);
            reconcileSixthChapterProgress(current);
            reconcileSeventhChapterProgress(current);
            if (hasRestoredReward) {
                guideRewardListener.accept(current);
            }
        }
    }

    private void completeProgressLoad(
        @NotNull UUID accountId,
        @NotNull CompletableFuture<Boolean> future,
        boolean succeeded
    ) {
        progressLoadFutures.remove(accountId, future);
        future.complete(succeeded);
    }

    /** 進行のロックを保持した状態で、ローカル保存対象にします。 */
    private static void markProgressDirty(@NotNull ProgressState state) {
        state.revision = Math.addExact(state.revision, 1L);
        state.dirty = true;
    }

    /**
     * ログアウトしたアカウントの進行キャッシュを破棄します。
     *
     * @param accountId アカウント ID
     */
    public void releaseProgress(@NotNull UUID accountId) {
        synchronized (pendingConditionsByAccount) {
            progressGenerations.merge(accountId, 1L, Long::sum);
            ProgressState state = progressByAccount.get(accountId);
            if (state != null) {
                synchronized (state) {
                    state.released = true;
                    state.mossTombHistoryLookupPending = false;
                    state.mossTombHistoryChecked = false;
                    if (!state.dirty && !state.migrationPending) {
                        progressByAccount.remove(accountId, state);
                    }
                }
            }
            progressLoadFutures.remove(accountId);
            pendingConditionsByAccount.remove(accountId);
            initialGuideOpenedAccounts.remove(accountId);
        }
    }

    /**
     * 保存不能の復旧時に、指定 account の未保存ガイド進行を保存せず破棄します。
     *
     * @param accountId 破棄対象 account ID
     */
    public void discardAccountState(@NotNull UUID accountId) {
        synchronized (pendingConditionsByAccount) {
            progressGenerations.merge(accountId, 1L, Long::sum);
            progressByAccount.remove(accountId);
            progressLoadFutures.remove(accountId);
            pendingConditionsByAccount.remove(accountId);
            initialGuideOpenedAccounts.remove(accountId);
        }
    }

    /**
     * ガイドが達成済みか判定します。
     *
     * @param accountId アカウント ID。未ロード時は null 可
     * @param guide 対象ガイド
     * @return 全手順が達成済みの場合は true
     */
    public boolean isGuideCompleted(@Nullable UUID accountId, @NotNull GuideEntry guide) {
        return !guide.steps().isEmpty()
            && guide.steps().stream().allMatch(step -> isStepCompleted(accountId, guide.id(), step.id()));
    }

    /**
     * 進行が読み込まれ、未完了のガイドが残っている場合だけ true を返します。
     * 後から追加されたガイドも現在のマスターに照らして判定します。
     * @param accountId 対象アカウント ID
     * @return 読み込み済みで未完了のガイドがあれば true
     */
    public boolean hasIncompleteGuide(@NotNull UUID accountId) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            if (state.released) {
                return false;
            }
            return getAll().stream().anyMatch(guide -> firstIncompleteStep(guide, state.completed) != null
                && (!GuideEntry.SEVENTH_CHAPTER_ID.equals(guide.id()) || hasSeventhChapterAccess(state)));
        }
    }

    /** 第1章の保存済み手順数。マスターまたは進行を利用できない場合は -1 を返します。 */
    public int tutorialCompletedStepCount(@Nullable UUID accountId) {
        GuideEntry chapter = getById(INITIAL_GUIDE_ID);
        return isProductionTutorial(chapter) ? completedStepCount(accountId, chapter) : -1;
    }

    /**
     * 指定した章の保存済み手順数を取得します。
     * @param accountId 対象アカウント ID。未ロード時は null 可
     * @param chapter 対象の章
     * @return 達成手順数。進行を利用できない場合は -1
     */
    public int completedStepCount(@Nullable UUID accountId, @NotNull GuideEntry chapter) {
        ProgressState state = accountId == null ? null : progressByAccount.get(accountId);
        if (state == null) {
            return -1;
        }
        synchronized (state) {
            if (state.released) {
                return -1;
            }
            return (int) chapter.steps().stream()
                .filter(step -> state.completed.contains(new GuideStepKey(chapter.id(), step.id())))
                .count();
        }
    }

    /**
     * 現行の第1章が完了したかを確認します。第2章の進行にかかわらず報酬の判定に利用します。
     * @param accountId 対象アカウント ID
     * @return 第1章の全手順が達成済みであれば true
     */
    public boolean isFirstChapterCompleted(@NotNull UUID accountId) {
        return tutorialCompletedStepCount(accountId) == TUTORIAL_REQUIREMENTS.size();
    }

    /**
     * 現行の第2章の全手順を達成したプレイヤーに第3章を公開します。
     * @param accountId 対象アカウント ID
     * @return 第3章が存在し、第2章の全手順が完了していれば true
     */
    public boolean isThirdChapterUnlocked(@NotNull UUID accountId) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) return false;
        synchronized (state) {
            return !state.released && hasThirdChapterAccess(state);
        }
    }

    /**
     * 進行のロック内で、第3章の解放条件を確認します。
     * @param state 読み込み済みのガイド進行
     * @return 第3章が存在し、第2章の全手順を達成済みの場合は true
     */
    private boolean hasThirdChapterAccess(ProgressState state) {
        GuideEntry second = getById(GuideEntry.SECOND_CHAPTER_ID);
        return getById(GuideEntry.THIRD_CHAPTER_ID) != null && second != null && !second.steps().isEmpty()
            && firstIncompleteStep(second, state.completed) == null;
    }

    /**
     * 第3章までを達成したプレイヤーに第4章を公開します。
     * @param accountId 対象アカウント ID
     * @return 第4章が存在し、進行上の解放条件を満たしていれば true
     */
    public boolean isFourthChapterUnlocked(@NotNull UUID accountId) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) return false;
        synchronized (state) {
            return !state.released && hasFourthChapterAccess(state);
        }
    }

    /** 進行のロック内で、第3章の解放と全手順の達成を照合します。 */
    private boolean hasFourthChapterAccess(ProgressState state) {
        if (getById(GuideEntry.FOURTH_CHAPTER_ID) == null || !hasThirdChapterAccess(state)) return false;
        GuideEntry third = getById(GuideEntry.THIRD_CHAPTER_ID);
        return third != null && !third.steps().isEmpty() && firstIncompleteStep(third, state.completed) == null;
    }

    /**
     * 第4章までを達成したプレイヤーに第5章を公開します。
     * @param accountId 対象アカウント ID
     * @return 第5章が存在し、第4章の全手順が達成済みなら true
     */
    public boolean isFifthChapterUnlocked(@NotNull UUID accountId) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) return false;
        synchronized (state) {
            return !state.released && hasFifthChapterAccess(state);
        }
    }

    /** 進行のロック内で、第4章の解放と全手順の達成を照合します。 */
    private boolean hasFifthChapterAccess(ProgressState state) {
        if (getById(GuideEntry.FIFTH_CHAPTER_ID) == null || !hasFourthChapterAccess(state)) return false;
        GuideEntry fourth = getById(GuideEntry.FOURTH_CHAPTER_ID);
        return fourth != null && !fourth.steps().isEmpty() && firstIncompleteStep(fourth, state.completed) == null;
    }

    /**
     * 第5章の全手順を達成したアカウントに、第6章が解放されているかを確認します。
     * @param accountId 対象アカウントID
     * @return 第6章が存在し、第5章まで達成済みなら true
     */
    public boolean isSixthChapterUnlocked(@NotNull UUID accountId) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) return false;
        synchronized (state) {
            return !state.released && hasSixthChapterAccess(state);
        }
    }

    /** 進行のロック内で、第5章の解放状態と全手順の達成を照合します。 */
    private boolean hasSixthChapterAccess(ProgressState state) {
        if (getById(GuideEntry.SIXTH_CHAPTER_ID) == null || !hasFifthChapterAccess(state)) return false;
        GuideEntry fifth = getById(GuideEntry.FIFTH_CHAPTER_ID);
        return fifth != null && !fifth.steps().isEmpty() && firstIncompleteStep(fifth, state.completed) == null;
    }

    /**
     * 第6章の全手順を達成したアカウントに、第7章が解放されているかを確認します。
     * @param accountId 対象アカウントID
     * @return 第7章が存在し、第6章まで達成済みなら true
     */
    public boolean isSeventhChapterUnlocked(@NotNull UUID accountId) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) return false;
        synchronized (state) {
            return !state.released && hasSeventhChapterAccess(state);
        }
    }

    /** 進行のロック内で、第6章の解放状態と全手順の達成を照合します。 */
    private boolean hasSeventhChapterAccess(ProgressState state) {
        if (getById(GuideEntry.SEVENTH_CHAPTER_ID) == null || !hasSixthChapterAccess(state)) return false;
        GuideEntry sixth = getById(GuideEntry.SIXTH_CHAPTER_ID);
        return sixth != null && !sixth.steps().isEmpty() && firstIncompleteStep(sixth, state.completed) == null;
    }

    /**
     * 指定した章の次に案内する未達成手順を返します。
     * @param accountId 対象アカウント ID
     * @param chapter 対象の章
     * @return 最初の未達成手順。達成済みまたは進行未ロードの場合は null
     */
    public @Nullable GuideStep nextIncompleteStep(@NotNull UUID accountId, @NotNull GuideEntry chapter) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) {
            return null;
        }
        synchronized (state) {
            return state.released ? null : firstIncompleteStep(chapter, state.completed);
        }
    }

    /**
     * 導入ガイドの最初の未達成手順を返します。
     *
     * @param accountId 対象アカウント ID
     * @return 導入の未達成手順 ID。進行の未ロード・解放済み、導入ガイドなし、または導入完了の場合は null
     */
    public @Nullable String tutorialStep(@Nullable UUID accountId) {
        ProgressState state = accountId == null ? null : progressByAccount.get(accountId);
        if (state == null) {
            return null;
        }
        synchronized (state) {
            GuideEntry tutorial = getById(INITIAL_GUIDE_ID);
            if (state.released || !isProductionTutorial(tutorial)) {
                return null;
            }
            GuideStep next = firstIncompleteStep(tutorial, state.completed);
            return next == null ? null : next.id();
        }
    }

    /**
     * ガイド進行が現在のセッションに読み込まれているか確認します。
     *
     * @param accountId 対象アカウント ID
     * @return 読み込み済みで、解放されていなければ true
     */
    public boolean isProgressLoaded(@NotNull UUID accountId) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            return !state.released;
        }
    }

    /**
     * ログイン時に読み込んだ装備、ペット、スキルの状態から、保存前ログアウトで失われたガイドイベントを補います。
     * 呼び出し元はガイド進行とプレイヤー状態の読み込み完了後、現在のセッションを確認してください。
     * 既に達成した手順は再通知しません。
     *
     * @param player 現在ログイン中のプレイヤー
     * @param hasHatchedPet 読み込んだペットに孵化済みの個体がいる場合 true
     */
    public void reconcileLoadedAccount(@NotNull AstPlayer player, boolean hasHatchedPet) {
        UUID accountId = player.getAccount().getUuid();
        ProgressState state = progressByAccount.get(accountId);
        if (state == null || !isProgressLoaded(accountId)) {
            return;
        }
        if (hasTutorialDefinition() && AccountModeGuard.isGameplayPlayer(player)
            && !isStepCompleted(accountId, INITIAL_GUIDE_ID, TUTORIAL_WEAPON_STEP_ID)) {
            var heldItem = inventoryService.getItemReferenceInHand(player, EquipmentSlot.HAND);
            if (heldItem != null && TUTORIAL_WEAPON_ID.equals(heldItem.itemId())) {
                recordLoadedCondition(player, state, GuideConditionType.ITEM_EQUIPPED, TUTORIAL_WEAPON_ID, null, false, false, false, false);
            }
        }
        if (itemService.hasLoadedBrokenEquipment(accountId)
            && !isStepCompleted(accountId, REPAIR_GUIDE_ID, REPAIR_NOTICE_STEP_ID)) {
            recordLoadedCondition(player, state, GuideConditionType.EQUIPMENT_BROKEN, null, null, true, false, false, false);
        }
        if (hasHatchedPet) {
            recordLoadedCondition(player, state, GuideConditionType.PET_HATCHED, null, null, true, false, false, false);
        }
        reconcileSecondChapterSkillProgress(player, false);
        reconcileThirdChapterEquipmentProgress(player);
        reconcileFourthChapterSkillProgress(player, false);
        reconcileFifthChapterProgress(player);
        reconcileSeventhChapterProgress(player);
    }

    /**
     * 第2章と第4章の補完に使うスキル状態の読み取り先を起動時に登録します。
     * @param learnedSkills アカウントごとの習得個体を保持するサービス
     * @param skillBindPresets 選択中のプリセットを保持するサービス
     */
    public void setSecondChapterSkillServices(
        @NotNull LearnedSkillService learnedSkills, @NotNull SkillBindPresetService skillBindPresets
    ) {
        learnedSkillService = learnedSkills;
        skillBindPresetService = skillBindPresets;
    }

    /**
     * 第4章の補完に使用するスキルツリー状態の読み取り先を起動時に登録します。
     * @param skillTree 解放済みノードを保持するサービス
     */
    public void setSkillTreeService(@NotNull SkillTreeService skillTree) {
        skillTreeService = skillTree;
    }

    /**
     * スキルマネージャーで選択または習得状態が変わった後、スキル関連の章を照合します。
     * @param player 現在のプレイヤー。主スレッドから呼び出してください
     */
    public void reconcileSkillManagerProgress(@NotNull AstPlayer player) {
        reconcileSecondChapterSkillProgress(player, true);
        reconcileFourthChapterSkillProgress(player, true);
    }

    /**
     * 第2章の習得・登録手順を、読み込み済みの習得個体と選択中のアクションリングから補います。
     * プレイヤー状態の読み込みまたは変更の反映後に、現在のセッションから主スレッドで呼び出してください。
     * @param player 現在のプレイヤー
     * @param notifyPlayer 新しく達成した手順を通知する場合は true
     */
    public void reconcileSecondChapterSkillProgress(@NotNull AstPlayer player, boolean notifyPlayer) {
        UUID accountId = player.getAccount().getUuid();
        ProgressState state = progressByAccount.get(accountId);
        GuideEntry chapter = getById(GuideEntry.SECOND_CHAPTER_ID);
        if (state == null || chapter == null || learnedSkillService == null || skillBindPresetService == null
            || !AccountModeGuard.isGameplayPlayer(player) || !isFirstChapterCompleted(accountId)
            || !learnedSkillService.hasLoadedSkills(accountId)) {
            return;
        }
        boolean learned = learnedSkillService.getLearnedSkills(accountId).stream()
            .anyMatch(skill -> SECOND_CHAPTER_SKILL_ID.equals(skill.getSkillId()));
        if (!learned) return;
        boolean bound = hasAstralEdgeInSelectedRing(accountId);
        List<CompletedStep> newlyCompleted = new ArrayList<>(2);
        boolean thirdChapterWasUnlocked;
        boolean fourthChapterWasUnlocked;
        synchronized (state) {
            if (state.released || progressByAccount.get(accountId) != state
                || !isFirstChapterCompleted(accountId)) {
                return;
            }
            thirdChapterWasUnlocked = hasThirdChapterAccess(state);
            fourthChapterWasUnlocked = hasFourthChapterAccess(state);
            for (GuideStep step : chapter.steps()) {
                if ((SECOND_CHAPTER_LEARN_STEP_ID.equals(step.id()) || (bound && SECOND_CHAPTER_BIND_STEP_ID.equals(step.id())))
                    && state.completed.add(new GuideStepKey(chapter.id(), step.id()))) {
                    newlyCompleted.add(new CompletedStep(chapter, step));
                }
            }
            if (newlyCompleted.isEmpty()) return;
            markProgressDirty(state);
        }
        inventoryService.queueLocalPlayerSave(accountId);
        if (chapter.rewards().configured() && isGuideCompleted(accountId, chapter)) {
            guideRewardListener.accept(player);
        }
        boolean thirdChapterUnlockedNow = !thirdChapterWasUnlocked && isThirdChapterUnlocked(accountId);
        if (thirdChapterUnlockedNow) {
            reconcileThirdChapterEquipmentProgress(player);
        }
        boolean fourthChapterUnlockedNow = !fourthChapterWasUnlocked && isFourthChapterUnlocked(accountId);
        if (notifyPlayer) {
            notifyCompletedSteps(player, newlyCompleted, thirdChapterUnlockedNow || fourthChapterUnlockedNow);
            if (thirdChapterUnlockedNow) {
                announceNextChapter(player, accountId, GuideEntry.THIRD_CHAPTER_ID, PlayerMsgId.P_5190);
            }
        }
        if (fourthChapterUnlockedNow) {
            onFourthChapterUnlocked(player, notifyPlayer);
        }
        if (thirdChapterUnlockedNow && isCompletedThirdChapterReward(accountId)) {
            guideRewardListener.accept(player);
        }
    }

    /**
     * 第3章の解放時にロード済みの武器を照合し、先に強化したプレイヤーの手順を補完します。
     * @param player 現在のセッションのプレイヤー
     */
    public void reconcileThirdChapterEquipmentProgress(@NotNull AstPlayer player) {
        UUID accountId = player.getAccount().getUuid();
        ProgressState state = progressByAccount.get(accountId);
        GuideEntry chapter = getById(GuideEntry.THIRD_CHAPTER_ID);
        if (state == null || chapter == null || !AccountModeGuard.isGameplayPlayer(player)
            || !isThirdChapterUnlocked(accountId)
            || isStepCompleted(accountId, chapter.id(), THIRD_CHAPTER_ENHANCE_STEP_ID)
            || !itemService.hasLoadedEnhancedEquipment(accountId, TUTORIAL_WEAPON_ID, 1)) {
            return;
        }
        synchronized (state) {
            if (state.released || progressByAccount.get(accountId) != state
                || !state.completed.add(new GuideStepKey(chapter.id(), THIRD_CHAPTER_ENHANCE_STEP_ID))) {
                return;
            }
            markProgressDirty(state);
        }
        inventoryService.queueLocalPlayerSave(accountId);
        if (chapter.rewards().configured() && isGuideCompleted(accountId, chapter)) {
            guideRewardListener.accept(player);
        }
    }

    /** 解放時点で第3章の報酬条件も成立したか確認します。 */
    private boolean isCompletedThirdChapterReward(UUID accountId) {
        GuideEntry third = getById(GuideEntry.THIRD_CHAPTER_ID);
        return third != null && isRewardGuideComplete(accountId, third);
    }

    /**
     * 第4章の解放済みノードと選択中のパッシブ枠を現在状態から照合し、未記録の達成を保存します。
     * @param player 現在のプレイヤー。主スレッドから呼び出してください
     * @param notifyPlayer 新しく達成した手順を通知する場合は true
     */
    public void reconcileFourthChapterSkillProgress(@NotNull AstPlayer player, boolean notifyPlayer) {
        reconcileFourthChapterSkillProgress(player, notifyPlayer, null);
    }

    /** プリセット適用直後は、その操作でローカル確定した解放行を直接照合します。 */
    private void reconcileFourthChapterSkillProgress(
        @NotNull AstPlayer player, boolean notifyPlayer, @Nullable List<SkillTreeUnlockedNode> appliedPresetNodes
    ) {
        UUID accountId = player.getAccount().getUuid();
        ProgressState state = progressByAccount.get(accountId);
        GuideEntry chapter = getById(GuideEntry.FOURTH_CHAPTER_ID);
        if (state == null || chapter == null || !AccountModeGuard.isGameplayPlayer(player)
            || !isFourthChapterUnlocked(accountId) || isGuideCompleted(accountId, chapter)) {
            return;
        }
        List<UnlockedNode> nodes = List.of();
        if (skillTreeService != null) {
            nodes = appliedPresetNodes == null
                ? skillTreeService.committedUnlockedNodes(player) : skillTreeService.resolveUnlockedNodes(appliedPresetNodes);
        }
        boolean meditationUnlocked = nodes.stream().anyMatch(node -> MEDITATION_NODE_ID.equals(node.definition().nodeId()));
        boolean ppUnlocked = nodes.stream().map(UnlockedNode::definition).anyMatch(GuideService::isPaidPassiveNode);
        boolean adventurerCpUnlocked = nodes.stream().anyMatch(GuideService::isPaidAdventurerNode);
        boolean meditationBound = hasMeditationInSelectedPassiveSlots(accountId);
        List<CompletedStep> newlyCompleted = new ArrayList<>(chapter.steps().size());
        boolean fifthChapterUnlockedNow;
        synchronized (state) {
            if (state.released || progressByAccount.get(accountId) != state || !hasFourthChapterAccess(state)) return;
            for (GuideStep step : chapter.steps()) {
                boolean satisfied = switch (step.id()) {
                    case MEDITATION_NODE_STEP_ID -> meditationUnlocked;
                    case PP_NODE_STEP_ID -> ppUnlocked;
                    case ADVENTURER_CP_NODE_STEP_ID -> adventurerCpUnlocked;
                    case BIND_MEDITATION_STEP_ID -> meditationBound;
                    default -> false;
                };
                if (satisfied && state.completed.add(new GuideStepKey(chapter.id(), step.id()))) {
                    newlyCompleted.add(new CompletedStep(chapter, step));
                }
            }
            if (newlyCompleted.isEmpty()) return;
            markProgressDirty(state);
            fifthChapterUnlockedNow = hasFifthChapterAccess(state);
        }
        inventoryService.queueLocalPlayerSave(accountId);
        if (notifyPlayer) {
            notifyCompletedSteps(player, newlyCompleted, fifthChapterUnlockedNow);
        }
        if (fifthChapterUnlockedNow) {
            onFifthChapterUnlocked(player, notifyPlayer);
        }
    }

    /**
     * 第5章の補完に使うクエストサービスと保存境界を登録します。
     * @param quests 読み込み済みの受注・報告状態を参照するサービス
     * @param saves 購入・受注・報告の保存境界を管理するコーディネーター
     */
    public void setFifthChapterServices(@NotNull QuestService quests, @NotNull InventorySaveCoordinator saves) {
        this.questService = quests;
        this.inventorySaveCoordinator = saves;
    }

    /**
     * 第5章の受注・報告、および対象武器の所持を通知なしで補完します。
     * @param player 現在のセッションのプレイヤー。主スレッドから呼び出してください
     */
    public void reconcileFifthChapterProgress(@NotNull AstPlayer player) {
        UUID accountId = player.getAccount().getUuid();
        GuideEntry chapter = getById(GuideEntry.FIFTH_CHAPTER_ID);
        if (chapter == null || !isFifthChapterUnlocked(accountId) || isGuideCompleted(accountId, chapter)
            || !AccountModeGuard.isGameplayPlayer(player) || inventorySaveCoordinator == null
            || inventorySaveCoordinator.hasUnresolvedExternalOperation(accountId)
            || inventoryService.getPersistence().isPlayerStateBlocked(accountId)) return;

        boolean missingAcceptance = !isStepCompleted(accountId, chapter.id(), ARNERIA_HUNT_ACCEPT_STEP_ID);
        boolean missingReport = !isStepCompleted(accountId, chapter.id(), ARNERIA_HUNT_REPORT_STEP_ID);
        if ((missingAcceptance || missingReport) && questService.hasReportedQuest(player, ARNERIA_HUNT_QUEST_ID)) {
            recordConditionSilently(player, GuideConditionType.QUEST_COMPLETED, ARNERIA_HUNT_QUEST_ID);
        } else if (missingAcceptance && questService.progress(player, ARNERIA_HUNT_QUEST_ID) != null) {
            recordConditionSilently(player, GuideConditionType.QUEST_ACCEPTED, ARNERIA_HUNT_QUEST_ID);
        }
        if (!isStepCompleted(accountId, chapter.id(), CRAFTED_WEAPON_STEP_ID)) {
            String weaponId = inventoryService.findHeldEquipmentItemId(accountId, CRAFTED_WEAPON_IDS);
            if (weaponId != null) {
                recordConditionSilently(player, GuideConditionType.SHOP_PURCHASED, weaponId);
            }
        }
    }

    /**
     * 第6章の解放後、現在の職業が対象なら通知なしで転職手順の達成を保存対象にします。
     * @param player 現在のプレイヤーセッション。主スレッドで呼び出します
     */
    public void reconcileSixthChapterProgress(@NotNull AstPlayer player) {
        UUID accountId = player.getAccount().getUuid();
        GuideEntry chapter = getById(GuideEntry.SIXTH_CHAPTER_ID);
        String classId = player.getClassId();
        if (chapter != null && classId != null && FIRST_SPECIALIZATION_CLASS_IDS.contains(classId)
            && AccountModeGuard.isGameplayPlayer(player) && isSixthChapterUnlocked(accountId)
            && !isGuideCompleted(accountId, chapter)) {
            recordConditionSilently(player, GuideConditionType.CLASS_CHANGED, classId);
        }
    }

    /**
     * 第7章の補完に使う永続踏破記録の取得先を登録します。
     * @param service 冒険記録サービス
     */
    public void setAdventureRecordService(@NotNull AdventureRecordService service) {
        adventureRecordService = service;
    }

    /**
     * 第7章を踏破記録で補完したときに、メインスレッドで表示を更新する処理を登録します。
     * @param listener 現在のプレイヤーを受け取る表示更新処理
     */
    public void setSeventhChapterReconciledListener(@NotNull Consumer<AstPlayer> listener) {
        seventhChapterReconciledListener = listener;
    }

    /**
     * 第7章を解放済みの場合、まだガイドに反映していない踏破を補完します。
     * @param player 現在のプレイヤーセッション。主スレッドで呼び出します
     */
    public void reconcileSeventhChapterProgress(@NotNull AstPlayer player) {
        UUID accountId = player.getAccount().getUuid();
        ProgressState state = progressByAccount.get(accountId);
        GuideEntry chapter = getById(GuideEntry.SEVENTH_CHAPTER_ID);
        if (state == null || chapter == null || !AccountModeGuard.isGameplayPlayer(player)
            || !isSeventhChapterUnlocked(accountId) || isGuideCompleted(accountId, chapter)) return;

        AdventureRecordService records = adventureRecordService;
        boolean clearedLocally;
        synchronized (state) {
            if (state.released || progressByAccount.get(accountId) != state) return;
            clearedLocally = state.mossTombClearObserved;
            if (!clearedLocally) {
                if (records == null || state.mossTombHistoryLookupPending || state.mossTombHistoryChecked) return;
                state.mossTombHistoryLookupPending = true;
            }
        }
        if (clearedLocally) {
            recordConditionSilently(player, GuideConditionType.DUNGEON_CLEARED, MOSS_TOMB_DUNGEON_ID);
            return;
        }

        long generation = progressGenerations.getOrDefault(accountId, 0L);
        var scheduler = plugin.getServer().getScheduler();
        scheduler.runTaskAsynchronously(plugin, () -> {
            boolean checked = false;
            boolean cleared = false;
            try {
                cleared = records.findDungeonRecords(accountId).stream()
                    .anyMatch(record -> accountId.equals(record.accountId()) && record.clearCount() > 0L
                        && MOSS_TOMB_DUNGEON_ID.equalsIgnoreCase(record.dungeonId()));
                checked = true;
            } catch (RuntimeException failure) {
                Logger.log(LogId.E_7005, failure, accountId);
            }
            boolean lookupSucceeded = checked;
            boolean persistedClear = cleared;
            scheduler.runTask(plugin, () -> finishMossTombHistoryLookup(player, state, generation, lookupSucceeded, persistedClear));
        });
    }

    /** 現在のセッションだけに照会結果を取り込み、確認できた踏破を進行へ反映します。 */
    private void finishMossTombHistoryLookup(AstPlayer player, ProgressState state, long generation,
                                            boolean checked, boolean cleared) {
        UUID accountId = player.getAccount().getUuid();
        if (!player.getBukkit().isOnline() || AstPlayerCache.getByAccount(accountId) != player) return;
        synchronized (state) {
            if (state.released || progressByAccount.get(accountId) != state
                || progressGenerations.getOrDefault(accountId, 0L) != generation) return;
            state.mossTombHistoryLookupPending = false;
            state.mossTombHistoryChecked = checked;
            state.mossTombClearObserved |= cleared;
        }
        if (cleared && AccountModeGuard.isGameplayPlayer(player) && isSeventhChapterUnlocked(accountId)
            && !isStepCompleted(accountId, GuideEntry.SEVENTH_CHAPTER_ID, MOSS_TOMB_CLEAR_STEP_ID)) {
            recordConditionSilently(player, GuideConditionType.DUNGEON_CLEARED, MOSS_TOMB_DUNGEON_ID);
            seventhChapterReconciledListener.accept(player);
        }
    }

    /** PPを1以上消費するノードかを判定します。 */
    private static boolean isPaidPassiveNode(@NotNull SkillTreeNodeDefinition node) {
        return node.pointType() == SkillTreePointType.PASSIVE_POINT && node.pointCost() > 0;
    }

    /** 解放時に冒険者クラスのCPを1以上消費したかを判定します。 */
    private static boolean isPaidAdventurerNode(@NotNull UnlockedNode node) {
        return node.definition().pointType() == SkillTreePointType.CLASS_POINT
            && node.definition().pointCost() > 0 && ADVENTURER_CLASS_ID.equals(node.consumedClassId());
    }

    /** 選択中のプリセットのパッシブ枠に、習得済みのメディテーション個体があるかを判定します。 */
    private boolean hasMeditationInSelectedPassiveSlots(UUID accountId) {
        if (learnedSkillService == null || skillBindPresetService == null
            || !learnedSkillService.hasLoadedSkills(accountId) || !skillBindPresetService.hasLoadedPresets(accountId)) {
            return false;
        }
        int selected = skillBindPresetService.selectedPresetIndex(accountId);
        return skillBindPresetService.getPresets(accountId).stream()
            .filter(preset -> preset.isUnlocked() && preset.getPresetIndex() == selected)
            .flatMap(preset -> preset.getPassiveSkillSlots().stream())
            .filter(Objects::nonNull)
            .map(binding -> learnedSkillService.findInstance(accountId, binding))
            .filter(Objects::nonNull)
            .anyMatch(skill -> MeditationSkillExecutor.ID.equals(skill.getSkillId()));
    }

    /** 選択中のプリセットで、実際のリング枠にアストラルエッジの個体があるか確認します。 */
    private boolean hasAstralEdgeInSelectedRing(UUID accountId) {
        if (!skillBindPresetService.hasLoadedPresets(accountId)) return false;
        int selected = skillBindPresetService.selectedPresetIndex(accountId);
        return skillBindPresetService.getPresets(accountId).stream()
            .filter(preset -> preset.isUnlocked() && preset.getPresetIndex() == selected)
            .flatMap(preset -> preset.getActiveSkillSlots().stream().limit(SkillBindPreset.ACTION_RING_SLOT_COUNT))
            .filter(Objects::nonNull)
            .map(binding -> learnedSkillService.findInstance(accountId, binding))
            .filter(Objects::nonNull)
            .anyMatch(skill -> SECOND_CHAPTER_SKILL_ID.equals(skill.getSkillId()));
    }

    /**
     * 現在のガイドマスターの全手順が完了したか確認します。
     *
     * @param accountId 対象アカウント ID
     * @return 進行読み込み済み、ガイドが存在し全手順完了なら true
     */
    public boolean areAllGuidesCompleted(@NotNull UUID accountId) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            List<GuideEntry> guides = getAll();
            return !state.released && !guides.isEmpty()
                && guides.stream().allMatch(guide -> !guide.steps().isEmpty()
                    && firstIncompleteStep(guide, state.completed) == null);
        }
    }

    /**
     * 章を達成した時と保存済み進行を復元した時に呼ぶ報酬配信処理を登録します。
     *
     * @param listener 完了したプレイヤーを受け取るリスナー
     */
    public void setGuideRewardListener(@NotNull Consumer<AstPlayer> listener) {
        guideRewardListener = Objects.requireNonNull(listener);
    }

    /**
     * 導入ガイドの全手順を新たに達成したときのリスナーを登録します。
     *
     * @param listener 達成したプレイヤーを受け取るリスナー
     */
    public void setTutorialCompletedListener(@NotNull Consumer<AstPlayer> listener) {
        tutorialCompletedListener = Objects.requireNonNull(listener);
    }

    public void setTutorialStepChangedListener(@NotNull Consumer<AstPlayer> listener) {
        tutorialStepChangedListener = Objects.requireNonNull(listener);
    }

    /** 通知履歴はアカウントの通常保存に含め、実際の6手順とは別のIDを使います。 */
    @Nullable ChapterNotice claimChapterNotice(AstPlayer player, @Nullable String expectedStep, boolean titleAvailable) {
        UUID account = player.getAccount().getUuid();
        ProgressState state = progressByAccount.get(account);
        GuideEntry chapter = getById(INITIAL_GUIDE_ID);
        if (state == null || !isProductionTutorial(chapter) || !isGuideDisplayEnabled(player)) return null;
        ChapterNotice notice;
        synchronized (state) {
            if (state.released || state != progressByAccount.get(account)) return null;
            GuideStep next = firstIncompleteStep(chapter, state.completed);
            if (next == null ? expectedStep != null || !state.completed.contains(COMPLETION_NOTICE_DUE)
                : !next.id().equals(expectedStep)) return null;
            String noticeId = next == null ? COMPLETE_NOTICE : next.id();
            boolean startChat = next != null && !state.completed.contains(START_CHAT_SENT);
            boolean startTitle = next != null && titleAvailable && !state.completed.contains(START_TITLE_SENT);
            boolean chat = state.completed.add(new GuideStepKey(INITIAL_GUIDE_ID, "notice_chat_" + noticeId));
            boolean title = titleAvailable && state.completed.add(new GuideStepKey(INITIAL_GUIDE_ID, "notice_title_" + noticeId));
            if (startChat) state.completed.add(START_CHAT_SENT);
            if (startTitle) state.completed.add(START_TITLE_SENT);
            if (!chat && !title && !startChat && !startTitle) return null;
            markProgressDirty(state);
            int number = next == null ? 0 : chapter.steps().indexOf(next) + 1;
            notice = new ChapterNotice(number, chapter.steps().size(), chapter.title(),
                next == null ? "" : resolveText(next.text()), chat || startChat, title || startTitle,
                startChat, startTitle, !state.completed.contains(GUIDE_OPENED_KEY));
        }
        inventoryService.queueLocalPlayerSave(account);
        return notice;
    }

    boolean hasPendingChapterCompletion(UUID accountId) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) return false;
        synchronized (state) {
            return !state.released && state.completed.contains(COMPLETION_NOTICE_DUE)
                && !state.completed.contains(COMPLETION_TITLE_SENT);
        }
    }

    /** Bukkit を起動しない単体テストで効果音だけを差し替えます。 */
    void setSoundPlayers(@NotNull Consumer<AstPlayer> step, @NotNull Consumer<AstPlayer> guide) {
        stepSoundPlayer = Objects.requireNonNull(step);
        guideSoundPlayer = Objects.requireNonNull(guide);
    }

    /**
     * ガイド手順が達成済みか判定します。
     *
     * @param accountId アカウント ID。未ロード時は null 可
     * @param guideId ガイド ID
     * @param stepId 手順 ID
     * @return 達成済みの場合は true
     */
    public boolean isStepCompleted(@Nullable UUID accountId, @NotNull String guideId, @NotNull String stepId) {
        ProgressState state = accountId == null ? null : progressByAccount.get(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            return state.completed.contains(new GuideStepKey(guideId, stepId));
        }
    }

    /**
     * 導入ガイドを開いたことが確認済みか判定します。
     * <p>
     * 進行ロード中に開いた場合は pending event も確認するため、ロード完了前に title が再表示されません。
     *
     * @param accountId アカウント ID
     * @return 導入ガイド開封済みなら true
     */
    public boolean isInitialGuideOpened(@Nullable UUID accountId) {
        if (accountId == null) {
            return false;
        }
        if (initialGuideOpenedAccounts.contains(accountId)) {
            return true;
        }
        if (isStepCompleted(accountId, INITIAL_GUIDE_ID, INITIAL_GUIDE_OPEN_STEP_ID)) {
            return true;
        }
        List<GuideConditionEvent> pending = pendingConditionsByAccount.get(accountId);
        return pending != null && pending.stream()
            .anyMatch(event -> event.type() == GuideConditionType.GUIDE_OPENED);
    }

    /**
     * メインメニューを開いたことをガイドへ記録します。
     *
     * @param player メニューを開いたプレイヤー
     */
    public void recordTutorialMenuOpened(@NotNull AstPlayer player) {
        recordCondition(player, GuideConditionType.MAIN_MENU_OPENED, null);
    }

    /**
     * ゲームプレイ中に選んだホットバースロットから、所有する導入用武器を確認して記録します。
     *
     * @param player スロットを選んだプレイヤー
     * @param bukkitSlot Bukkit のホットバースロット番号
     */
    public void recordTutorialHeldWeapon(@NotNull AstPlayer player, int bukkitSlot) {
        if (bukkitSlot < 0 || bukkitSlot > 8 || !AccountModeGuard.isGameplayPlayer(player)
            || isStepCompleted(player.getAccount().getUuid(), INITIAL_GUIDE_ID, TUTORIAL_WEAPON_STEP_ID)) {
            return;
        }
        ItemModel model = inventoryService.getOwnedItemModelAtBukkitSlot(player, bukkitSlot);
        if (model != null && TUTORIAL_WEAPON_ID.equals(model.getId())) {
            recordCondition(player, GuideConditionType.ITEM_EQUIPPED, TUTORIAL_WEAPON_ID);
        }
    }

    /**
     * ゲーム内イベントをガイド条件として評価し、条件に一致する未達成手順を更新します。
     *
     * @param player イベントを実行したプレイヤー
     * @param eventType イベント種別
     * @param targetId 対象 ID。対象を持たないイベントでは null
     */
    public void recordCondition(
        @NotNull AstPlayer player,
        @NotNull GuideConditionType eventType,
        @Nullable String targetId
    ) {
        recordCondition(player, eventType, targetId, null);
    }

    /** Mob などレベルを持つイベントをガイド条件として評価します。 */
    public void recordCondition(
        @NotNull AstPlayer player,
        @NotNull GuideConditionType eventType,
        @Nullable String targetId,
        @Nullable Integer targetLevel
    ) {
        recordCondition(player, eventType, targetId, targetLevel, true);
    }

    /** 現在のプレイヤーセッションの状態変更を、効果音・チャット通知なしでガイドへ記録します。 */
    public void recordConditionSilently(
        @NotNull AstPlayer player,
        @NotNull GuideConditionType eventType,
        @Nullable String targetId
    ) {
        recordCondition(player, eventType, targetId, null, false);
    }

    /**
     * 所有装備へのオーブ操作を記録し、第3章の対象となる装備と加工結果を照合します。
     * @param player オーブを使用したプレイヤー
     * @param use 装備に確定したオーブの操作結果
     */
    public void recordEquipmentOrbUse(@NotNull AstPlayer player, @NotNull EquipmentOrbUse use) {
        boolean qualifies = switch (use.orbId()) {
            case TYR_ORB_ID -> TUTORIAL_WEAPON_ID.equals(use.equipmentId()) && Integer.valueOf(1).equals(use.newEnhanceLevel());
            case SINDRI_ORB_ID -> use.repairedAmount() > 0 && use.slot() == ItemEquipmentSlot.WEAPON;
            default -> false;
        };
        recordCondition(player, GuideConditionType.ORB_USED, use.orbId(), null, true, qualifies, false);
    }

    /**
     * 保存が確定したスキルツリー解放を、CPの実際の消費元と合わせて記録します。
     * @param player ノードを解放したプレイヤー
     * @param unlocked 解放されたノードと、その操作で使ったCPの消費元
     */
    public void recordSkillTreeNodeUnlock(@NotNull AstPlayer player, @NotNull UnlockedNode unlocked) {
        SkillTreeNodeDefinition node = unlocked.definition();
        String nodeId = node.nodeId();
        recordCondition(player, GuideConditionType.SKILLTREE_NODE_UNLOCKED, nodeId, null,
            true, false, MEDITATION_NODE_ID.equals(nodeId));
        if (isPaidPassiveNode(node)) {
            recordCondition(player, GuideConditionType.SKILLTREE_PP_NODE_UNLOCKED, nodeId, null, true, false, true);
        } else if (node.pointType() == SkillTreePointType.CLASS_POINT && node.pointCost() > 0) {
            recordCondition(player, GuideConditionType.SKILLTREE_CP_NODE_UNLOCKED, nodeId, null,
                true, false, isPaidAdventurerNode(unlocked));
        }
        if (!node.skillEffects().isEmpty()) {
            recordCondition(player, GuideConditionType.SKILLTREE_SKILL_NODE_UNLOCKED, nodeId);
        }
        reconcileFourthChapterSkillProgress(player, true);
    }

    /** 章別の確定操作の条件を含まないイベントを記録します。 */
    private void recordCondition(
        @NotNull AstPlayer player,
        @NotNull GuideConditionType eventType,
        @Nullable String targetId,
        @Nullable Integer targetLevel,
        boolean notifyPlayer
    ) {
        recordCondition(player, eventType, targetId, targetLevel, notifyPlayer, false, false);
    }

    /** 進行のロード前に受け取った場合も、確定操作の判定を保留イベントへ保持します。 */
    private void recordCondition(
        @NotNull AstPlayer player,
        @NotNull GuideConditionType eventType,
        @Nullable String targetId,
        @Nullable Integer targetLevel,
        boolean notifyPlayer,
        boolean qualifiesAsWeaponCare,
        boolean qualifiesForFourthChapter
    ) {
        UUID accountId = player.getAccount().getUuid();
        ProgressState state;
        synchronized (pendingConditionsByAccount) {
            if (eventType == GuideConditionType.GUIDE_OPENED) {
                initialGuideOpenedAccounts.add(accountId);
            }
            state = progressByAccount.get(accountId);
            if (state == null) {
                pendingConditionsByAccount.computeIfAbsent(accountId, ignored -> new CopyOnWriteArrayList<>())
                    .add(new GuideConditionEvent(player, eventType, targetId, targetLevel, notifyPlayer,
                        qualifiesAsWeaponCare, qualifiesForFourthChapter));
                loadProgressAsync(accountId);
                return;
            }
        }
        if (eventType == GuideConditionType.SKILL_CAST && SECOND_CHAPTER_SKILL_ID.equals(targetId)
            && !isStepCompleted(accountId, GuideEntry.SECOND_CHAPTER_ID, SECOND_CHAPTER_BIND_STEP_ID)) {
            reconcileSecondChapterSkillProgress(player, false);
        }
        recordLoadedCondition(player, state, eventType, targetId, targetLevel, notifyPlayer, true,
            qualifiesAsWeaponCare, qualifiesForFourthChapter);
    }

    /** 現在の進行へイベントを記録します。ロード前のイベントは第2章の発動確認に使いません。 */
    private void recordLoadedCondition(
        @NotNull AstPlayer player,
        @NotNull ProgressState state,
        @NotNull GuideConditionType eventType,
        @Nullable String targetId,
        @Nullable Integer targetLevel,
        boolean notifyPlayer,
        boolean liveEvent,
        boolean qualifiesAsWeaponCare,
        boolean qualifiesForFourthChapter
    ) {
        UUID accountId = player.getAccount().getUuid();
        List<CompletedStep> newlyCompleted = new ArrayList<>();
        boolean tutorialCompleted = false;
        boolean tutorialAdvanced = false;
        boolean thirdChapterUnlockedNow;
        boolean fourthChapterWasUnlocked;
        boolean fifthChapterUnlockedNow;
        boolean sixthChapterUnlockedNow;
        boolean seventhChapterUnlockedNow;
        boolean opened;
        synchronized (state) {
            if (state.released || progressByAccount.get(accountId) != state) {
                return;
            }
            boolean questEvent = eventType == GuideConditionType.QUEST_ACCEPTED || eventType == GuideConditionType.QUEST_COMPLETED;
            boolean eligibleSecondChapterCast = liveEvent && eventType == GuideConditionType.SKILL_CAST
                && SECOND_CHAPTER_SKILL_ID.equals(targetId) && state.completed.contains(ASTRAL_EDGE_BOUND_KEY)
                && isFirstChapterCompleted(accountId);
            boolean secondChapterEvent = questEvent || eligibleSecondChapterCast;
            boolean thirdChapterWasUnlocked = secondChapterEvent && hasThirdChapterAccess(state);
            fourthChapterWasUnlocked = hasFourthChapterAccess(state);
            boolean fifthChapterWasUnlocked = hasFifthChapterAccess(state);
            boolean sixthChapterWasUnlocked = hasSixthChapterAccess(state);
            boolean seventhChapterWasUnlocked = hasSeventhChapterAccess(state);
            if (eventType == GuideConditionType.DUNGEON_CLEARED && MOSS_TOMB_DUNGEON_ID.equalsIgnoreCase(targetId)
                && AccountModeGuard.isGameplayPlayer(player)) {
                state.mossTombClearObserved = true;
            }
            for (GuideEntry guide : getAll()) {
                // 習得と登録は現在状態から照合し、発動だけを解放後の成功イベントから判定する。
                boolean huntChapter = GuideEntry.SECOND_CHAPTER_ID.equals(guide.id());
                if (huntChapter && !secondChapterEvent) {
                    continue;
                }
                if (GuideEntry.THIRD_CHAPTER_ID.equals(guide.id()) && eventType == GuideConditionType.ORB_USED
                    && !qualifiesAsWeaponCare) {
                    continue;
                }
                // 第4章のパッシブ設定は、汎用バインドイベントではなく選択中の枠を照合する。
                if (GuideEntry.FOURTH_CHAPTER_ID.equals(guide.id())
                    && (!fourthChapterWasUnlocked || !qualifiesForFourthChapter || !AccountModeGuard.isGameplayPlayer(player))) {
                    continue;
                }
                boolean craftingChapter = GuideEntry.FIFTH_CHAPTER_ID.equals(guide.id());
                if (craftingChapter && (!fifthChapterWasUnlocked || !AccountModeGuard.isGameplayPlayer(player))) {
                    continue;
                }
                // 転職と踏破は、それぞれの章の解放前に達成した分も保存します。
                if ((GuideEntry.SIXTH_CHAPTER_ID.equals(guide.id()) || GuideEntry.SEVENTH_CHAPTER_ID.equals(guide.id()))
                    && !AccountModeGuard.isGameplayPlayer(player)) {
                    continue;
                }
                if ((huntChapter || craftingChapter) && eventType == GuideConditionType.QUEST_COMPLETED) {
                    // 報告が済んだ依頼は、保存された受注の記録が欠けていても受注済みと分かる。
                    for (GuideStep accepted : GuideProgressEvaluator.evaluate(
                        guide, state.completed, GuideConditionType.QUEST_ACCEPTED, targetId
                    )) {
                        state.completed.add(new GuideStepKey(guide.id(), accepted.id()));
                        newlyCompleted.add(new CompletedStep(guide, accepted));
                    }
                }
                int completedBeforeGuide = newlyCompleted.size();
                GuideStep previous = isProductionTutorial(guide) ? firstIncompleteStep(guide, state.completed) : null;
                for (GuideStep step : GuideProgressEvaluator.evaluate(
                    guide, state.completed, eventType, targetId, targetLevel
                )) {
                    // 修理ガイドは破損を見てからのシンドリ使用だけを手順として認める。
                    if (REPAIR_GUIDE_ID.equals(guide.id()) && REPAIR_USE_STEP_ID.equals(step.id())
                        && !state.completed.contains(new GuideStepKey(REPAIR_GUIDE_ID, REPAIR_NOTICE_STEP_ID))) {
                        continue;
                    }
                    GuideStepKey key = new GuideStepKey(guide.id(), step.id());
                    if (state.completed.add(key)) {
                        newlyCompleted.add(new CompletedStep(guide, step));
                    }
                }
                if (newlyCompleted.size() > completedBeforeGuide && previous != null) {
                    GuideStep next = firstIncompleteStep(guide, state.completed);
                    tutorialAdvanced = !previous.equals(next);
                    tutorialCompleted = next == null;
                    if (tutorialCompleted && notifyPlayer && isGuideDisplayEnabled(player)) {
                        state.completed.add(COMPLETION_NOTICE_DUE);
                    }
                }
            }
            opened = eventType == GuideConditionType.GUIDE_OPENED && state.completed.add(GUIDE_OPENED_KEY);
            if (opened || !newlyCompleted.isEmpty()) {
                markProgressDirty(state);
            }
            thirdChapterUnlockedNow = secondChapterEvent && !thirdChapterWasUnlocked && hasThirdChapterAccess(state);
            fifthChapterUnlockedNow = !fifthChapterWasUnlocked && hasFifthChapterAccess(state);
            sixthChapterUnlockedNow = !sixthChapterWasUnlocked && hasSixthChapterAccess(state);
            seventhChapterUnlockedNow = !seventhChapterWasUnlocked && hasSeventhChapterAccess(state);
        }
        if (tutorialCompleted) {
            reconcileSecondChapterSkillProgress(player, false);
        }
        if (thirdChapterUnlockedNow) {
            reconcileThirdChapterEquipmentProgress(player);
        }
        boolean fourthChapterUnlockedNow = !fourthChapterWasUnlocked && isFourthChapterUnlocked(accountId);
        if (notifyPlayer && !newlyCompleted.isEmpty()) {
            notifyCompletedSteps(player, newlyCompleted,
                tutorialCompleted || thirdChapterUnlockedNow || fourthChapterUnlockedNow
                    || fifthChapterUnlockedNow || sixthChapterUnlockedNow || seventhChapterUnlockedNow);
        }
        if (notifyPlayer && thirdChapterUnlockedNow) {
            announceNextChapter(player, accountId, GuideEntry.THIRD_CHAPTER_ID, PlayerMsgId.P_5190);
        }
        if (fourthChapterUnlockedNow) {
            onFourthChapterUnlocked(player, notifyPlayer);
        } else if (fifthChapterUnlockedNow) {
            onFifthChapterUnlocked(player, notifyPlayer);
        } else if (sixthChapterUnlockedNow) {
            onSixthChapterUnlocked(player, notifyPlayer);
        } else if (seventhChapterUnlockedNow) {
            onSeventhChapterUnlocked(player, notifyPlayer);
        }
        if (opened || !newlyCompleted.isEmpty()) inventoryService.queueLocalPlayerSave(accountId);
        if (!newlyCompleted.isEmpty()) {
            if (tutorialCompleted || newlyCompleted.stream().map(CompletedStep::guide).distinct()
                .anyMatch(guide -> isRewardGuideComplete(accountId, guide))
                || (thirdChapterUnlockedNow && isCompletedThirdChapterReward(accountId))) {
                guideRewardListener.accept(player);
            }
            if (tutorialCompleted) {
                if (notifyPlayer) {
                    tutorialCompletedListener.accept(player);
                    announceNextChapter(player, accountId, GuideEntry.SECOND_CHAPTER_ID, PlayerMsgId.P_5188);
                }
            } else if (notifyPlayer && tutorialAdvanced) {
                tutorialStepChangedListener.accept(player);
            }
        }
    }

    /** 表示設定と、ガイド用の字形を実際に適用したJava接続の判定を登録します。 */
    public void setGuideDisplayPolicy(Predicate<AstPlayer> enabled, Predicate<AstPlayer> hasHud) {
        guideDisplayEnabled = Objects.requireNonNull(enabled);
        javaGuideHud = Objects.requireNonNull(hasHud);
    }

    public boolean isGuideDisplayEnabled(@NotNull AstPlayer player) {
        return guideDisplayEnabled.test(player);
    }

    boolean usesJavaGuideHud(@NotNull AstPlayer player) {
        return javaGuideHud.test(player);
    }

    boolean shouldSendGuideReminder(@NotNull AstPlayer player) {
        return isGuideDisplayEnabled(player) && !isInitialGuideOpened(player.getAccount().getUuid());
    }

    private void notifyCompletedSteps(
        @NotNull AstPlayer player,
        @NotNull List<CompletedStep> completedSteps,
        boolean suppressNextStepHint
    ) {
        if (!isGuideDisplayEnabled(player)) return;
        UUID accountId = player.getAccount().getUuid();
        Set<String> completedGuideIds = new LinkedHashSet<>();
        GuideEntry lastNotifiedGuide = null;
        for (CompletedStep completed : completedSteps) {
            if ((GuideEntry.SECOND_CHAPTER_ID.equals(completed.guide().id()) && !isFirstChapterCompleted(accountId))
                || (GuideEntry.THIRD_CHAPTER_ID.equals(completed.guide().id()) && !isThirdChapterUnlocked(accountId))
                || (GuideEntry.FOURTH_CHAPTER_ID.equals(completed.guide().id()) && !isFourthChapterUnlocked(accountId))
                || (GuideEntry.FIFTH_CHAPTER_ID.equals(completed.guide().id()) && !isFifthChapterUnlocked(accountId))
                || (GuideEntry.SIXTH_CHAPTER_ID.equals(completed.guide().id()) && !isSixthChapterUnlocked(accountId))
                || (GuideEntry.SEVENTH_CHAPTER_ID.equals(completed.guide().id()) && !isSeventhChapterUnlocked(accountId))) {
                continue;
            }
            playerMessageService.send(player, PlayerMsgId.P_5180, resolveText(completed.step().text()));
            stepSoundPlayer.accept(player);
            lastNotifiedGuide = completed.guide();
            completedGuideIds.add(lastNotifiedGuide.id());
        }
        for (String guideId : completedGuideIds) {
            GuideEntry guide = getById(guideId);
            if (guide != null && isGuideCompleted(accountId, guide)) {
                notifyGuideCompletion(player, guide);
            }
        }

        if (!suppressNextStepHint && lastNotifiedGuide != null && !isProductionTutorial(lastNotifiedGuide)) {
            sendNextStepHint(player, lastNotifiedGuide);
        }
    }

    /** チャプター完了を通知します。導入ガイドの案内本文は専用処理で表示します。 */
    private void notifyGuideCompletion(@NotNull AstPlayer player, @NotNull GuideEntry guide) {
        if (!isProductionTutorial(guide)) {
            playerMessageService.send(player, PlayerMsgId.P_5181, resolveText(guide.title()));
        }
        guideSoundPlayer.accept(player);
    }

    /** 第4章を補完し、残っている最初の手順かチャプター完了を通知します。 */
    private void onFourthChapterUnlocked(@NotNull AstPlayer player, boolean notifyPlayer) {
        reconcileFourthChapterSkillProgress(player, false);
        UUID accountId = player.getAccount().getUuid();
        GuideEntry chapter = getById(GuideEntry.FOURTH_CHAPTER_ID);
        if (chapter == null) return;
        boolean announce = notifyPlayer && isGuideDisplayEnabled(player);
        if (isGuideCompleted(accountId, chapter)) {
            if (announce) {
                notifyGuideCompletion(player, chapter);
            }
            if (isFifthChapterUnlocked(accountId)) {
                onFifthChapterUnlocked(player, announce);
            }
        } else if (announce) {
            announceNextChapter(player, accountId, chapter.id(), PlayerMsgId.P_5179);
        }
    }

    /** 第5章の保存済み手順を補完し、最初に残っている手順または章完了を案内します。 */
    private void onFifthChapterUnlocked(@NotNull AstPlayer player, boolean notifyPlayer) {
        reconcileFifthChapterProgress(player);
        if (!notifyPlayer || !isGuideDisplayEnabled(player)) return;
        UUID accountId = player.getAccount().getUuid();
        GuideEntry chapter = getById(GuideEntry.FIFTH_CHAPTER_ID);
        if (chapter == null || !isFifthChapterUnlocked(accountId)) return;
        if (isGuideCompleted(accountId, chapter)) {
            notifyGuideCompletion(player, chapter);
            if (isSixthChapterUnlocked(accountId)) {
                onSixthChapterUnlocked(player, true);
            }
        } else {
            announceNextChapter(player, accountId, chapter.id(), PlayerMsgId.P_5178);
        }
    }

    /** 第6章を補完し、プレイヤーの表示設定に従って次の手順か章完了を案内します。 */
    private void onSixthChapterUnlocked(@NotNull AstPlayer player, boolean notifyPlayer) {
        reconcileSixthChapterProgress(player);
        UUID accountId = player.getAccount().getUuid();
        GuideEntry chapter = getById(GuideEntry.SIXTH_CHAPTER_ID);
        if (chapter == null || !isSixthChapterUnlocked(accountId)) return;
        boolean announce = notifyPlayer && isGuideDisplayEnabled(player);
        if (isGuideCompleted(accountId, chapter)) {
            if (announce) {
                notifyGuideCompletion(player, chapter);
            }
            if (isSeventhChapterUnlocked(accountId)) {
                onSeventhChapterUnlocked(player, announce);
            }
        } else if (announce) {
            announceNextChapter(player, accountId, chapter.id(), PlayerMsgId.P_5177);
        }
    }

    /** 第7章が解放されたときの案内と、保存済み踏破の照合を行います。 */
    private void onSeventhChapterUnlocked(@NotNull AstPlayer player, boolean notifyPlayer) {
        reconcileSeventhChapterProgress(player);
        if (!notifyPlayer || !isGuideDisplayEnabled(player)) return;
        UUID accountId = player.getAccount().getUuid();
        GuideEntry chapter = getById(GuideEntry.SEVENTH_CHAPTER_ID);
        if (chapter == null || !isSeventhChapterUnlocked(accountId)) return;
        if (isGuideCompleted(accountId, chapter)) {
            notifyGuideCompletion(player, chapter);
        } else {
            announceNextChapter(player, accountId, chapter.id(), PlayerMsgId.P_5176);
        }
    }

    /** 新たに解放した章の最初の未達成手順をチャットから案内します。 */
    private void announceNextChapter(AstPlayer player, UUID accountId, String chapterId, PlayerMsgId message) {
        if (!isGuideDisplayEnabled(player)) return;
        GuideEntry chapter = getById(chapterId);
        if (chapter == null) return;
        GuideStep next = nextIncompleteStep(accountId, chapter);
        if (next == null) return;
        playerMessageService.sendClickable(player.getBukkit(), message, "/guide",
            resolveText(chapter.title()), resolveText(next.text()));
    }

    /**
     * 表示順で最初の案内可能な未完了ガイドと、その未完了手順を1件通知します。
     * 進行未読込・解放済み、または候補がない場合は通知しません。主スレッドから呼び出してください。
     *
     * @param player 案内を受け取るオンラインプレイヤー
     */
    public void sendNextStepHint(@NotNull AstPlayer player) {
        sendNextStepHint(player, null);
    }

    /**
     * 達成直後は同じガイドの残りを優先し、なければ表示順で次の手順を通知します。
     *
     * @param player 案内を受け取るプレイヤー
     * @param preferredGuide 優先するガイド。定期案内ではnull
     */
    private void sendNextStepHint(@NotNull AstPlayer player, @Nullable GuideEntry preferredGuide) {
        if (!isGuideDisplayEnabled(player)) return;
        UUID accountId = player.getAccount().getUuid();
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) {
            return;
        }
        Set<GuideStepKey> completed;
        synchronized (state) {
            if (state.released) {
                return;
            }
            completed = Set.copyOf(state.completed);
        }
        boolean firstChapterCompleted = isFirstChapterCompleted(accountId);
        boolean thirdChapterUnlocked = isThirdChapterUnlocked(accountId);
        boolean fourthChapterUnlocked = isFourthChapterUnlocked(accountId);
        boolean fifthChapterUnlocked = isFifthChapterUnlocked(accountId);
        boolean sixthChapterUnlocked = isSixthChapterUnlocked(accountId);
        boolean seventhChapterUnlocked = isSeventhChapterUnlocked(accountId);
        GuideStep nextStep = preferredGuide == null
            || (GuideEntry.SECOND_CHAPTER_ID.equals(preferredGuide.id()) && !firstChapterCompleted)
            || (GuideEntry.THIRD_CHAPTER_ID.equals(preferredGuide.id()) && !thirdChapterUnlocked)
            || (GuideEntry.FOURTH_CHAPTER_ID.equals(preferredGuide.id()) && !fourthChapterUnlocked)
            || (GuideEntry.FIFTH_CHAPTER_ID.equals(preferredGuide.id()) && !fifthChapterUnlocked)
            || (GuideEntry.SIXTH_CHAPTER_ID.equals(preferredGuide.id()) && !sixthChapterUnlocked)
            || (GuideEntry.SEVENTH_CHAPTER_ID.equals(preferredGuide.id()) && !seventhChapterUnlocked)
            ? null : firstIncompleteStep(preferredGuide, completed);
        GuideEntry nextGuide = nextStep == null ? null : preferredGuide;
        if (nextStep == null) {
            for (GuideEntry guide : getAll()) {
                if (GuideEntry.SECOND_CHAPTER_ID.equals(guide.id()) && !firstChapterCompleted) {
                    continue;
                }
                if (GuideEntry.THIRD_CHAPTER_ID.equals(guide.id()) && !thirdChapterUnlocked) {
                    continue;
                }
                if (GuideEntry.FOURTH_CHAPTER_ID.equals(guide.id()) && !fourthChapterUnlocked) {
                    continue;
                }
                if (GuideEntry.FIFTH_CHAPTER_ID.equals(guide.id()) && !fifthChapterUnlocked) {
                    continue;
                }
                if (GuideEntry.SIXTH_CHAPTER_ID.equals(guide.id()) && !sixthChapterUnlocked) {
                    continue;
                }
                if (GuideEntry.SEVENTH_CHAPTER_ID.equals(guide.id()) && !seventhChapterUnlocked) {
                    continue;
                }
                if (REPAIR_GUIDE_ID.equals(guide.id())
                    && !completed.contains(new GuideStepKey(REPAIR_GUIDE_ID, REPAIR_NOTICE_STEP_ID))) {
                    continue;
                }
                nextStep = firstIncompleteStep(guide, completed);
                if (nextStep != null) {
                    nextGuide = guide;
                    break;
                }
            }
        }
        if (nextGuide != null && nextStep != null
            && !((INITIAL_GUIDE_ID.equals(nextGuide.id()) || GuideEntry.SECOND_CHAPTER_ID.equals(nextGuide.id())
                    || GuideEntry.THIRD_CHAPTER_ID.equals(nextGuide.id()) || GuideEntry.FOURTH_CHAPTER_ID.equals(nextGuide.id())
                    || GuideEntry.FIFTH_CHAPTER_ID.equals(nextGuide.id()) || GuideEntry.SIXTH_CHAPTER_ID.equals(nextGuide.id())
                    || GuideEntry.SEVENTH_CHAPTER_ID.equals(nextGuide.id()))
                && usesJavaGuideHud(player))) {
            playerMessageService.send(player, PlayerMsgId.P_5185, resolveText(nextGuide.title()));
            playerMessageService.send(player, PlayerMsgId.P_5186, resolveText(nextStep.text()));
        }
    }

    /** 初回案内に使用する全手順と達成条件が現行マスターに揃っている場合に true を返します。 */
    public boolean hasTutorialDefinition() {
        return isProductionTutorial(getById(INITIAL_GUIDE_ID));
    }

    /** 初回メールまたは初回支給箱の手順が補完の対象になるかを確認します。 */
    public boolean needsWelcomeTutorialReconciliation(@NotNull UUID accountId) {
        return hasTutorialDefinition() && isProgressLoaded(accountId)
            && (!isStepCompleted(accountId, INITIAL_GUIDE_ID, TUTORIAL_MAIL_STEP_ID)
                || !isStepCompleted(accountId, INITIAL_GUIDE_ID, TUTORIAL_BUNDLE_STEP_ID));
    }

    /**
     * 受取済みまたは受取対象外と確認したアカウントの導入手順を補完します。
     * 呼び出し元は主スレッドで現在のセッションとインベントリを確認してください。
     *
     * @param player 補完対象のプレイヤー
     * @param hasBundle 未開封の初回支給箱が手持ちまたは倉庫にある場合は true
     */
    public void reconcileWelcomeTutorialSteps(@NotNull AstPlayer player, boolean hasBundle) {
        UUID accountId = player.getAccount().getUuid();
        GuideStepKey mail = new GuideStepKey(INITIAL_GUIDE_ID, TUTORIAL_MAIL_STEP_ID);
        GuideStepKey bundle = new GuideStepKey(INITIAL_GUIDE_ID, TUTORIAL_BUNDLE_STEP_ID);
        synchronized (pendingConditionsByAccount) {
            ProgressState state = progressByAccount.get(accountId);
            if (state == null) {
                return;
            }
            synchronized (state) {
                if (state.released || !hasTutorialDefinition()
                    || (state.completed.contains(mail) && (hasBundle || state.completed.contains(bundle)))) {
                    return;
                }
                markProgressDirty(state);
                state.completed.add(mail);
                if (!hasBundle) {
                    state.completed.add(bundle);
                }
            }
        }

        inventoryService.queueLocalPlayerSave(accountId);
        if (isFirstChapterCompleted(accountId)) {
            reconcileSecondChapterSkillProgress(player, false);
            guideRewardListener.accept(player);
        }
    }

    private static boolean isProductionTutorial(@Nullable GuideEntry guide) {
        return matchesChapter(guide, INITIAL_GUIDE_ID, TUTORIAL_REQUIREMENTS);
    }

    /** 旧第6章の遺跡マスターを公開せず、現行第7章の表示順・達成条件・章報酬の契約を照合します。 */
    private static boolean matchesSeventhChapter(@NotNull GuideEntry guide) {
        return guide.displayOrder() == 70 && "beginner".equals(guide.category()) && GuideRewards.EMPTY.equals(guide.rewards())
            && matchesChapter(guide, GuideEntry.SEVENTH_CHAPTER_ID, SEVENTH_CHAPTER_REQUIREMENTS);
    }

    /** 章の ID、手順順、条件を現行の定義と照合します。 */
    private static boolean matchesChapter(@Nullable GuideEntry guide, String chapterId, List<TutorialRequirement> requirements) {
        if (guide == null || !chapterId.equals(guide.id()) || guide.steps().size() != requirements.size()) {
            return false;
        }
        for (int index = 0; index < requirements.size(); index++) {
            TutorialRequirement requirement = requirements.get(index);
            GuideStep step = guide.steps().get(index);
            GuideCondition condition = step.condition();
            if (!requirement.stepId().equals(step.id()) || condition == null
                || condition.type() != requirement.type() || condition.targetLevel() != null) {
                return false;
            }
            if (condition.targetId() != null && !condition.targetIds().isEmpty()) {
                return false;
            }
            List<String> targets = condition.targetId() == null ? condition.targetIds() : List.of(condition.targetId());
            // マスターの段階反映中は、第1章の旧討伐条件も継続して公開する。
            boolean legacyHunt = HUNT_STEP_ID.equals(requirement.stepId()) && targets.equals(List.of(GRASSBOAR_MOB_ID));
            if (!legacyHunt && (targets.size() != requirement.targetIds().size()
                || !targets.containsAll(requirement.targetIds()))) {
                return false;
            }
        }
        return true;
    }

    private static @Nullable GuideStep firstIncompleteStep(
        @NotNull GuideEntry guide,
        @NotNull Set<GuideStepKey> completed
    ) {
        return guide.steps().stream()
            .filter(step -> !completed.contains(new GuideStepKey(guide.id(), step.id())))
            .findFirst().orElse(null);
    }

    /** inventory と同じ SQL transaction へ含めるガイド完成状態を捕捉します。 */
    public @Nullable PlayerStateSection snapshotPlayerState(@NotNull UUID accountId) {
        ProgressState state = progressByAccount.get(accountId);
        if (state == null) {
            return null;
        }

        long capturedRevision;
        Set<GuideStepKey> capturedSteps;
        synchronized (state) {
            if (!state.dirty) {
                return null;
            }
            capturedRevision = state.revision;
            capturedSteps = Set.copyOf(state.completed);
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("accountId", accountId.toString());
        payload.addProperty("clientRevision", capturedRevision);
        payload.addProperty("isFullSnapshot", true);
        JsonArray completedSteps = new JsonArray();
        capturedSteps.stream()
            .sorted(Comparator.comparing(GuideStepKey::guideId).thenComparing(GuideStepKey::stepId))
            .forEach(key -> {
                JsonObject row = new JsonObject();
                row.addProperty("guideId", key.guideId());
                row.addProperty("stepId", key.stepId());
                completedSteps.add(row);
            });
        payload.add("completedStepKeys", completedSteps);
        return new PlayerStateSection(PROGRESS_SECTION_NAME, payload,
            acknowledgement -> acknowledgeProgress(accountId, state, capturedRevision, capturedSteps, acknowledgement));
    }

    private void acknowledgeProgress(
        @NotNull UUID accountId,
        @NotNull ProgressState capturedState,
        long capturedRevision,
        @NotNull Set<GuideStepKey> capturedSteps,
        @NotNull JsonElement acknowledgement
    ) {
        if (!acknowledgement.isJsonObject()) {
            throw new IllegalStateException("Guide progress acknowledgement must be an object");
        }
        JsonObject ack = acknowledgement.getAsJsonObject();
        if (!ack.has("clientRevision") || ack.get("clientRevision").getAsLong() != capturedRevision
            || !ack.has("completedStepKeys") || !ack.get("completedStepKeys").isJsonArray()
            || !parseAcknowledgedSteps(ack.getAsJsonArray("completedStepKeys")).equals(capturedSteps)) {
            throw new IllegalStateException("Guide progress acknowledgement mismatch");
        }

        synchronized (capturedState) {
            if (progressByAccount.get(accountId) != capturedState
                || capturedRevision <= capturedState.acknowledgedRevision) {
                return;
            }
            capturedState.acknowledgedRevision = capturedRevision;
            if (capturedState.revision == capturedRevision) {
                capturedState.dirty = false;
            }
            if (capturedState.released && !capturedState.dirty && !capturedState.migrationPending) {
                progressByAccount.remove(accountId, capturedState);
            }
        }
    }

    private @NotNull Set<GuideStepKey> parseAcknowledgedSteps(@NotNull JsonArray rows) {
        Set<GuideStepKey> result = new HashSet<>();
        for (JsonElement element : rows) {
            if (!element.isJsonObject()) {
                throw new IllegalStateException("Guide progress acknowledgement entry must be an object");
            }
            JsonObject row = element.getAsJsonObject();
            if (!row.has("guideId") || !row.has("stepId")
                || !result.add(new GuideStepKey(row.get("guideId").getAsString(), row.get("stepId").getAsString()))) {
                throw new IllegalStateException("Guide progress acknowledgement contains an invalid or duplicate entry");
            }
        }
        return result;
    }

    public @NotNull String resolveText(@NotNull String text) {
        return resolveText(text, false);
    }

    /** GUI の説明ではアイテム参照をクライアントの表示方式に合わせて描画します。 */
    public @NotNull Component resolveGuiText(@NotNull String text, @NotNull NamedTextColor color) {
        return ItemLoreReference.resolveText(ColorCodeUtil.toComponent(resolveText(text, true), "", color),
            itemService::findLoadedById);
    }

    private @NotNull String resolveText(@NotNull String text, boolean preserveItemReferences) {
        Matcher matcher = REFERENCE_PATTERN.matcher(text);
        StringBuilder resolved = new StringBuilder();
        while (matcher.find()) {
            String replacement = preserveItemReferences && "item".equalsIgnoreCase(matcher.group(1))
                ? "{item:" + matcher.group(2).trim() + "}" : resolveReference(matcher.group(1), matcher.group(2));
            matcher.appendReplacement(resolved, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(resolved);
        return resolved.toString();
    }

    private @NotNull String resolveReference(@NotNull String type, @NotNull String id) {
        String normalizedType = type.trim().toLowerCase(Locale.ROOT);
        String normalizedId = id.trim();
        return switch (normalizedType) {
            case "item" -> resolveItem(normalizedId);
            case "class" -> resolveClass(normalizedId);
            case "world" -> resolveWorld(normalizedId);
            case "menu" -> menuName(normalizedId);
            default -> "&f未登録の情報";
        };
    }

    private @NotNull String resolveItem(@NotNull String itemId) {
        ItemModel item = itemService.findLoadedById(itemId);
        return item == null || item.getName() == null || item.getName().isBlank() ? "&f未登録のアイテム" : item.getName();
    }

    private @NotNull String resolveClass(@NotNull String classId) {
        if (playerClassService.getLoadedClass(classId) == null) {
            return "&f未登録のクラス";
        }
        return playerClassService.getDisplayName(classId);
    }

    private @NotNull String resolveWorld(@NotNull String worldId) {
        WorldMasterData world = worldService.getById(worldId);
        return world == null || world.displayName() == null || world.displayName().isBlank()
            ? "&f未登録のワールド"
            : world.displayName();
    }

    private @NotNull String menuName(@NotNull String menuId) {
        return switch (menuId.trim().toLowerCase(Locale.ROOT)) {
            case "equipment" -> "&6装備";
            case "skill_bind" -> "&bスキルマネージャー";
            case "status" -> "&eステータス";
            case "guide" -> "&dガイド";
            case "mail" -> "&dメール";
            default -> "&f未登録のメニュー";
        };
    }

    private static int categoryOrder(@NotNull String category) {
        return switch (category.trim().toLowerCase(Locale.ROOT)) {
            case "beginner" -> 10;
            case "equipment" -> 20;
            case "skill" -> 30;
            case "world" -> 40;
            default -> 100;
        };
    }

    private static @NotNull String failureReason(@NotNull Throwable failure) {
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
    }

    private record TutorialRequirement(String stepId, GuideConditionType type, Set<String> targetIds) {
        /** 必須の手順と、その条件に許可する対象 ID の完全な集合を定義します。 */
        private TutorialRequirement(String stepId, GuideConditionType type, String... targetIds) {
            this(stepId, type, Set.of(targetIds));
        }
    }

    private record GuideConditionEvent(
        @NotNull AstPlayer player,
        @NotNull GuideConditionType type,
        @Nullable String targetId,
        @Nullable Integer targetLevel,
        boolean notifyPlayer,
        boolean qualifiesAsWeaponCare,
        boolean qualifiesForFourthChapter
    ) {
    }

    private record CompletedStep(@NotNull GuideEntry guide, @NotNull GuideStep step) {
    }

    private static final class ProgressState {
        private final Set<GuideStepKey> completed = new LinkedHashSet<>();
        private long revision;
        private long acknowledgedRevision = -1L;
        private boolean dirty;
        /** ロード成功のコールバック中も、移行結果を保存キューに渡すまで保持します。 */
        private boolean migrationPending;
        private boolean released;
        private boolean mossTombClearObserved;
        private boolean mossTombHistoryLookupPending;
        private boolean mossTombHistoryChecked;

        private ProgressState(@NotNull Set<GuideStepKey> completed) {
            this.completed.addAll(completed);
        }
    }
}
