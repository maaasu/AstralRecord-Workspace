package io.github.maaasu.astralRecord.feature.skilltree.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.hud.service.PlayerHudService;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillLore;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.mutation.model.PlayerStateSection;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.playerclass.PlayerClassService;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingService;
import io.github.maaasu.astralRecord.feature.skill.service.PassiveSkillService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillPresentationUtil;
import io.github.maaasu.astralRecord.feature.skill.service.SkillIconCatalog;
import io.github.maaasu.astralRecord.feature.skill.service.SkillService;
import io.github.maaasu.astralRecord.feature.skilltree.config.SkillTreePluginConfig;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeEdge;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeNodeDefinition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeNodeEffect;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePlayerState;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePointType;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePosition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeSkillEffect;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeStatusChoice;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeStatusEffect;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeUnlockedNode;
import io.github.maaasu.astralRecord.feature.status.model.StatusModifierType;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreeNodeRepository;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreePlayerStateRepository;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreeStructureRepository;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreeRuntimeRepository;
import io.github.maaasu.astralRecord.infrastructure.config.ConfigProperties;
import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.model.WorldType;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.infrastructure.util.MaterialNameResolver;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.gui.HeadTextureItemStackSupport;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInteractionRayTrace;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInteractionSnapshot;
import io.github.maaasu.astralRecord.shared.masterdata.tag.MasterTagIds;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Item;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.concurrent.CompletableFuture;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.title.Title;

/**
 * スキルツリーのノード状態管理、表示更新、
 * およびノード由来のスキル・ステータス反映を担当するサービスです。
 */
public class SkillTreeService {
    public static final String SKILL_TREE_WORLD_ID = "skill_tree";
    public static final long RELOCK_GOLD_COST = 100L;
    private static final double TARGET_DISTANCE = 8.0D;
    public static final double NODE_BEACON_TARGET_DISTANCE = 80.0D;
    private static final double TARGET_RADIUS = 0.9D;
    static final String NODE_INTERACTION_TAG = "astralrecord:skilltree:node-interaction";
    private static final long SAVE_INTERVAL_TICKS = 20L;
    private static final long FEEDBACK_INTERVAL_TICKS = 5L;
    private static final int RUNTIME_PLAYER_VIEW_PERIOD_TICKS = 20 * 5;
    private static final long VISUAL_DELAY_MILLIS = 1_500L;
    private static final long SAVE_DEBOUNCE_MILLIS = 5_000L;
    private static final int DEFAULT_VIEW_DISTANCE = 27;
    private static final double DETAILED_LABEL_DISTANCE = 14.0D;
    private static final double COMPACT_LABEL_DISTANCE = 36.0D;
    private static final double LIGHTWEIGHT_LABEL_DISTANCE = 10.0D;

    /**
     * 視線上で命中したスキルツリー位置とhitbox入口距離です。
     *
     * @param position 命中したスキルツリー位置
     * @param hitDistance プレイヤー視点からhitbox入口までの有限な非負距離
     */
    public record SkillTreePositionHit(@NotNull SkillTreePosition position, double hitDistance) {
        /**
         * 命中結果を生成し、距離契約を検証します。
         *
         * @throws NullPointerException スキルツリー位置がnullの場合
         * @throws IllegalArgumentException 距離が非有限または負数の場合
         */
        public SkillTreePositionHit {
            Objects.requireNonNull(position, "position");
            if (!Double.isFinite(hitDistance) || hitDistance < 0.0D) {
                throw new IllegalArgumentException("hitDistance must be finite and zero or greater");
            }
        }
    }

    /** CP 消費元クラス選択 GUI に表示するクラス別残高です。 */
    public record CpSourceOption(
            @NotNull String classId,
            @NotNull String displayName,
            int classLevel,
            boolean maxLevel,
            int availablePoints
    ) {
    }

    /**
     * JSONから準備し、メインスレッドで一括公開するスキルツリーマスタです。
     *
     * @param rootNodeId 構造上のrootノードID
     * @param nodes ノード定義
     * @param positions nodeIdに直接対応する絶対座標
     * @param edges nodeId同士の無向接続
     * @param config 構造の読込と初期ポイントの計算に使う設定
     */
    public record SkillTreeMasterDataSnapshot(
            @NotNull String rootNodeId,
            @NotNull List<SkillTreeNodeDefinition> nodes,
            @NotNull List<SkillTreePosition> positions,
            @NotNull List<SkillTreeEdge> edges,
            @NotNull SkillTreePluginConfig config
    ) {
        public SkillTreeMasterDataSnapshot {
            nodes = List.copyOf(nodes);
            positions = List.copyOf(positions);
            edges = List.copyOf(edges);
        }
    }

    /** APIへ登録する正規化済み定義スナップショットとそのSHA-256世代IDです。 */
    private record DefinitionGeneration(@NotNull String id, @NotNull String canonicalSnapshotJson) {
    }


    /**
     * 非同期のプレイヤー状態ロードで参照する、不変の構造検証スナップショットです。
     *
     * @param ready マスタ公開後なら {@code true}
     * @param rootNodeId 現在構造のrootノードID
     * @param definedNodeIds 現在のノード定義に存在するID
     * @param placedNodeIds 現在の構造へ配置されているID
     * @param adjacentNodeIdsByNodeId 現在構造における無向隣接ノード
     */
    private record PlayerStateValidationSnapshot(
            boolean ready,
            @NotNull String rootNodeId,
            @NotNull Set<String> definedNodeIds,
            @NotNull Set<String> placedNodeIds,
            @NotNull Map<String, Set<String>> adjacentNodeIdsByNodeId
    ) {
        private static @NotNull PlayerStateValidationSnapshot unavailable() {
            return new PlayerStateValidationSnapshot(false, "", Set.of(), Set.of(), Map.of());
        }

        private static @NotNull PlayerStateValidationSnapshot from(
                @NotNull SkillTreeMasterDataSnapshot snapshot
        ) {
            Set<String> definedNodeIds = snapshot.nodes().stream()
                    .map(SkillTreeNodeDefinition::nodeId)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            Set<String> placedNodeIds = snapshot.positions().stream()
                    .map(SkillTreePosition::nodeId)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            Map<String, Set<String>> adjacentNodeIdsByNodeId = new LinkedHashMap<>();
            for (String nodeId : placedNodeIds) {
                adjacentNodeIdsByNodeId.put(nodeId, new LinkedHashSet<>());
            }
            for (SkillTreeEdge edge : snapshot.edges()) {
                adjacentNodeIdsByNodeId.computeIfAbsent(edge.sourceNodeId(), ignored -> new LinkedHashSet<>())
                        .add(edge.targetNodeId());
                adjacentNodeIdsByNodeId.computeIfAbsent(edge.targetNodeId(), ignored -> new LinkedHashSet<>())
                        .add(edge.sourceNodeId());
            }
            Map<String, Set<String>> immutableAdjacency = new LinkedHashMap<>();
            for (Map.Entry<String, Set<String>> entry : adjacentNodeIdsByNodeId.entrySet()) {
                immutableAdjacency.put(entry.getKey(), Set.copyOf(entry.getValue()));
            }
            return new PlayerStateValidationSnapshot(
                    true,
                    snapshot.rootNodeId(),
                    definedNodeIds,
                    placedNodeIds,
                    Map.copyOf(immutableAdjacency)
            );
        }

        private boolean isStructurallyValid(@NotNull SkillTreePlayerState state) {
            if (!ready || state.unlockedNodeIds().isEmpty()) {
                return true;
            }
            Set<String> unlockedNodeIds = state.unlockedNodeIds();
            if (!definedNodeIds.containsAll(unlockedNodeIds)
                    || !placedNodeIds.containsAll(unlockedNodeIds)
                    || !unlockedNodeIds.contains(rootNodeId)) {
                return false;
            }

            Set<String> reachableNodeIds = new LinkedHashSet<>();
            java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>(List.of(rootNodeId));
            while (!queue.isEmpty()) {
                String nodeId = queue.removeFirst();
                if (!unlockedNodeIds.contains(nodeId) || !reachableNodeIds.add(nodeId)) {
                    continue;
                }
                for (String adjacentNodeId : adjacentNodeIdsByNodeId.getOrDefault(nodeId, Set.of())) {
                    if (unlockedNodeIds.contains(adjacentNodeId)) {
                        queue.addLast(adjacentNodeId);
                    }
                }
            }
            return reachableNodeIds.containsAll(unlockedNodeIds);
        }
    }

    private final Plugin plugin;
    private final WorldService worldService;
    private InventoryService inventoryService;
    private @Nullable SkillTreeOperationReceiptService runtimeOperationReceiptService;
    private PlayerHudService playerHudService;
    private @Nullable PlayerSettingService playerSettingService;
    private StatusService statusService;
    private SkillService skillService;
    private ItemService itemService;
    private PassiveSkillService passiveSkillService;
    private PlayerClassService playerClassService;
    private final SkillTreeNodeRepository nodeRepository;
    private final SkillTreeStructureRepository structureRepository;
    private final SkillTreePlayerStateRepository playerStateRepository;
    private final SkillTreeRuntimeRepository runtimeRepository = new SkillTreeRuntimeRepository();
    private final UUID runtimeServerSessionId = UUID.randomUUID();

    /** 管理編集のサーバー退避確認に、既存runtimeと同じ起動session IDを返します。 */
    public @NotNull UUID getRuntimeServerSessionId() {
        return runtimeServerSessionId;
    }
    private final java.time.Instant runtimeServerStartedAtUtc = java.time.Instant.now();
    private final NamespacedKey nodeInteractionKey;
    private final Map<String, SkillTreeNodeDefinition> nodesById = new LinkedHashMap<>();
    private final Map<String, SkillTreePosition> positionsByNodeId = new LinkedHashMap<>();
    private final Map<String, SkillTreeEdge> edgesByKey = new LinkedHashMap<>();
    /** 構造公開時に作る無向隣接表。表示・入力中にedge全件を再走査しません。 */
    private final Map<String, Set<String>> adjacentNodeIdsByNodeId = new LinkedHashMap<>();
    /** 構造公開時に作るnode IDの数値順キー。 */
    private final Map<String, Long> nodeIdSortValues = new LinkedHashMap<>();
    private final Map<String, ItemStack> lockedNodeDisplayItems = new LinkedHashMap<>();
    private final Map<String, ItemStack> unlockedNodeDisplayItems = new LinkedHashMap<>();
    private final Map<String, NodeLabelSet> blockedNodeFieldLabels = new LinkedHashMap<>();
    private final Map<String, NodeLabelSet> conditionBlockedNodeFieldLabels = new LinkedHashMap<>();
    private final Map<String, NodeLabelSet> availableNodeFieldLabels = new LinkedHashMap<>();
    private final Map<String, NodeLabelSet> unlockedNodeFieldLabels = new LinkedHashMap<>();
    private final Map<String, NodeLabelSet> inactiveNodeFieldLabels = new LinkedHashMap<>();
    private final Map<String, NodeLabelSet> inactiveConditionNodeFieldLabels = new LinkedHashMap<>();
    private final Map<UUID, SkillTreePlayerState> playerStates = new HashMap<>();
    private final Map<UUID, DerivedPlayerState> derivedPlayerStates = new HashMap<>();
    private final Set<UUID> dirtyPlayerStates = new LinkedHashSet<>();
    private final Set<UUID> loadingPlayerStates = new LinkedHashSet<>();
    private final Set<UUID> failedPlayerStateLoads = new LinkedHashSet<>();
    private final Map<UUID, Long> dirtyPlayerStateDueAtMillis = new HashMap<>();
    private final Map<UUID, Long> playerStateRevisions = new HashMap<>();
    private final Map<UUID, Integer> persistedPlayerStateVersions = new HashMap<>();
    private final Set<UUID> retainedInitialPlayerStates = new LinkedHashSet<>();
    private final Set<UUID> releasedPlayerStates = new LinkedHashSet<>();
    /** Runtime API の同一 account 操作を重複して claim しないための処理中集合です。 */
    private final Set<UUID> runtimeOperationAccounts = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<UUID, SkillTreeRuntimeRepository.AccountSession> runtimeAccountSessions = new java.util.concurrent.ConcurrentHashMap<>();

    /** 既存の起動・account session にだけ紐付く最終保存の証拠。toString に秘密値を含めない。 */
    public record RuntimeAccountAuthority(String serverId, UUID serverSessionId,
                                          UUID accountSessionId, String accountLeaseToken) {
        public void writeTo(@NotNull JsonObject body) {
            body.addProperty("serverId", serverId);
            body.addProperty("serverSessionId", serverSessionId.toString());
            body.addProperty("accountSessionId", accountSessionId.toString());
            body.addProperty("accountLeaseToken", accountLeaseToken);
        }

        @Override public String toString() {
            return "RuntimeAccountAuthority[serverId=" + serverId + ", serverSessionId="
                + serverSessionId + ", accountSessionId=" + accountSessionId + ", accountLeaseToken=REDACTED]";
        }
    }

    /** 新規sessionを取得せず、現在保持する元の処理権限だけを取り出す。 */
    public @Nullable RuntimeAccountAuthority snapshotRuntimeAccountAuthority(@NotNull UUID accountId) {
        SkillTreeRuntimeRepository.AccountSession session = runtimeAccountSessions.get(accountId);
        if (session == null) return null;
        return new RuntimeAccountAuthority(ConfigProperties.getInstance().getApiServerId(),
            runtimeServerSessionId, session.id(), session.token());
    }
    /** 退出保存ACK後、APIへのsession-close確認に失敗した最終view。 */
    private final Map<UUID, RuntimeLogoutSnapshot> pendingRuntimeLogouts = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, String> runtimeAccountDefinitionGenerations = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, JsonObject> runtimeLastViews = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> runtimeViewSequences = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, SkillTreePlayerState> runtimeInitialLoadStates = new java.util.concurrent.ConcurrentHashMap<>();
    /** 移動・world change・quit ごとに更新し、claim 後に古くなったWeb操作を確定させません。 */
    private final Map<UUID, Long> runtimePlayerContextRevisions = new java.util.concurrent.ConcurrentHashMap<>();
    /** 次の skillTree snapshot にだけ同梱する、claim済みWeb操作の原子確定receiptです。 */
    private final Map<UUID, PendingRuntimeOperationReceipt> pendingRuntimeOperationReceipts = new HashMap<>();
    /** 空のlegacy stateを現在世代へ初回bindしたことを、同じsnapshotでAPIへ明示します。 */
    private final Set<UUID> pendingLegacyDefinitionGenerationMigrations = new LinkedHashSet<>();
    private final Map<UUID, Long> acknowledgedPlayerStateRevisions = new HashMap<>();
    private final Map<UUID, UUID> playerStateEpochs = new HashMap<>();
    private final Map<UUID, SkillTreePlayerState> initialPlayerStatePublications = new HashMap<>();
    private final Map<UUID, Location> returnLocations = new HashMap<>();
    private final Map<UUID, Long> visualReadyAtMillis = new HashMap<>();
    private final Map<UUID, BossBar> loadingBossBars = new HashMap<>();

    private BukkitTask saveTask;
    private BukkitTask feedbackTask;
    private BukkitTask runtimeHeartbeatTask;
    private BukkitTask runtimePlayerViewTask;
    private List<UUID> runtimePlayerViewBatch = List.of();
    private int runtimePlayerViewBatchIndex;
    private int runtimePlayerViewTick;
    private final Set<UUID> runtimeSyncAccounts = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<UUID, RuntimeAcknowledgedView> runtimeAcknowledgedViews = new java.util.concurrent.ConcurrentHashMap<>();
    private final RuntimeHeartbeatBatchBuffer<RuntimeHeartbeatCapture> runtimeHeartbeatQueue = new RuntimeHeartbeatBatchBuffer<>();
    private final RuntimeHeartbeatEpoch runtimeSyncEpoch = new RuntimeHeartbeatEpoch();
    private record RuntimeAcknowledgedView(UUID sessionId, JsonObject view) { }
    private record RuntimeHeartbeatCapture(AstPlayer player, SkillTreeRuntimeRepository.AccountHeartbeat heartbeat, long epoch) { }
    private SkillTreeVisualizer visualizer;
    private @Nullable ParticleDisplayService particleDisplayService;
    private boolean playerStateSaveInProgress;
    private BiConsumer<AstPlayer, UnlockedNode> nodeUnlockListener = (player, node) -> { };
    private volatile PlayerStateValidationSnapshot playerStateValidationSnapshot = PlayerStateValidationSnapshot.unavailable();
    private String rootNodeId = "";
    private volatile SkillTreePluginConfig publishedConfig = SkillTreePluginConfig.DEFAULT;
    /** 現在公開済みの実ロード定義世代。公開に失敗した場合は前回値を維持します。 */
    private volatile String definitionGenerationId = "";
    private volatile String definitionCanonicalSnapshotJson = "";
    private volatile String registeredRuntimeGenerationId = "";
    private volatile long registeredRuntimePublicationRevision;
    /** 初回ロードを1とし、全マスタ再読込の成功後だけ増加します。 */
    private long runtimePublicationRevision = 1L;
    private volatile boolean masterPublicationInProgress;

    public SkillTreeService(
            @NotNull Plugin plugin,
            @NotNull WorldService worldService,
            @Nullable InventoryService inventoryService,
            @NotNull SkillTreeNodeRepository nodeRepository,
            @NotNull SkillTreeStructureRepository structureRepository,
            @NotNull SkillTreePlayerStateRepository playerStateRepository
    ) {
        this.plugin = plugin;
        this.worldService = worldService;
        this.inventoryService = inventoryService;
        this.nodeRepository = nodeRepository;
        this.structureRepository = structureRepository;
        this.playerStateRepository = playerStateRepository;
        this.nodeInteractionKey = new NamespacedKey(plugin, "skilltree_node_id");
    }

    /** 全player-state保存へ同じ参加時点の権限を添付する。I/Oやservice monitor取得は行わない。 */
    private JsonObject captureRuntimeAuthority(UUID accountId) {
        SkillTreeRuntimeRepository.AccountSession session = runtimeAccountSessions.get(accountId);
        String generation = runtimeAccountDefinitionGenerations.get(accountId);
        if (session == null || generation == null) return null;
        JsonObject proof = new JsonObject();
        proof.addProperty("serverId", ConfigProperties.getInstance().getApiServerId());
        proof.addProperty("serverSessionId", runtimeServerSessionId.toString());
        proof.addProperty("accountSessionId", session.id().toString());
        proof.addProperty("accountLeaseToken", session.token());
        proof.addProperty("definitionGenerationId", generation);
        return proof;
    }

    public void setInventoryService(@NotNull InventoryService inventoryService) {
        this.inventoryService = inventoryService;
        inventoryService.getPersistence().setSnapshotAuthorityProvider(this::captureRuntimeAuthority);
        this.runtimeOperationReceiptService = new SkillTreeOperationReceiptService(inventoryService);
    }

    /**
     * スキルツリーのローカル確定と player-state 保存を接続します。
     *
     * @param localStatePersistence account state lock と保存キューを提供するサービス
     */
    public void setLocalStatePersistence(@NotNull InventoryService localStatePersistence) {
        setInventoryService(localStatePersistence);
    }

    /**
     * Bedrock Edition 向けの表示フォールバックに使うパーティクルサービスを設定します。
     */
    public void setParticleDisplayService(@NotNull ParticleDisplayService particleDisplayService) {
        this.particleDisplayService = particleDisplayService;
    }

    /**
     * ノード解放成功時の通知先を設定します。
     *
     * @param nodeUnlockListener 解放者とCP消費元を解決した確定済みノードを受け取る通知先
     */
    public void setNodeUnlockListener(@NotNull BiConsumer<AstPlayer, UnlockedNode> nodeUnlockListener) {
        this.nodeUnlockListener = nodeUnlockListener;
    }

    /**
     * プレイヤー HUD サービスを設定します。
     */
    public void setPlayerHudService(@NotNull PlayerHudService playerHudService) {
        this.playerHudService = playerHudService;
    }

    /**
     * スキルツリーノードのプレイヤー別表示設定を参照するサービスを設定します。
     *
     * @param playerSettingService ユーザー設定の cache 参照サービス
     */
    public void setPlayerSettingService(@NotNull PlayerSettingService playerSettingService) {
        this.playerSettingService = playerSettingService;
    }

    /**
     * ステータスサービスを設定します。
     */
    public void setStatusService(@NotNull StatusService statusService) {
        this.statusService = statusService;
    }

    /**
     * スキルサービスを設定します。
     */
    public void setSkillService(@NotNull SkillService skillService) {
        this.skillService = skillService;
    }

    /**
     * ノード説明で習得素材名を引くマスターを設定します。
     *
     * @param itemService 既存のアイテムサービス
     */
    public void setItemService(@NotNull ItemService itemService) {
        this.itemService = itemService;
    }

    /**
     * パッシブスキルサービスを設定します。
     */
    public void setPassiveSkillService(@NotNull PassiveSkillService passiveSkillService) {
        this.passiveSkillService = passiveSkillService;
    }

    /** クラス条件とクラス別 CP の解決元を設定します。 */
    public void setPlayerClassService(@NotNull PlayerClassService playerClassService) {
        this.playerClassService = playerClassService;
    }

    /**
     * スキルツリーの定義と設定を読み、共有キャッシュを変更せず検証済みスナップショットを構築します。
     *
     * @return 公開前のスキルツリーマスタ
     * @throws IllegalStateException JSONまたはノード参照が不正な場合
     * @throws IllegalArgumentException スキルツリー設定の値が不正な場合
     */
    public @NotNull SkillTreeMasterDataSnapshot loadMasterDataSnapshot() {
        List<SkillTreeNodeDefinition> nodes = nodeRepository.findAll();
        Map<String, SkillTreeNodeDefinition> definitions = new LinkedHashMap<>();
        for (SkillTreeNodeDefinition node : nodes) {
            if (definitions.putIfAbsent(node.nodeId(), node) != null) {
                throw new IllegalStateException("Duplicate skilltree nodeId: " + node.nodeId());
            }
        }
        SkillTreePluginConfig config = SkillTreePluginConfig.loadFile(
                new File(plugin.getDataFolder(), "config.yml")
        );
        var structure = structureRepository.load(config);
        for (SkillTreePosition position : structure.positions()) {
            if (!definitions.containsKey(position.nodeId())) {
                throw new IllegalStateException("Skilltree structure references unknown nodeId: " + position.nodeId());
            }
        }
        if (!definitions.containsKey(structure.rootNodeId())) {
            throw new IllegalStateException("Skilltree rootNodeId has no node definition: " + structure.rootNodeId());
        }
        return new SkillTreeMasterDataSnapshot(
                structure.rootNodeId(),
                nodes,
                structure.positions(),
                structure.edges(),
                config
        );
    }

    /**
     * 検証済みスキルツリーマスタと設定を実行時キャッシュへ一括公開します。
     *
     * @param snapshot 公開するスナップショット
     */
    public void replaceMasterDataSnapshot(@NotNull SkillTreeMasterDataSnapshot snapshot) {
        replaceMasterDataSnapshotLocked(snapshot);
        // status再計算はinventoryを参照するため、サービスのmonitorを解放してから通知する。
        refreshLoadedOnlinePlayerDerivedStates();
    }

    /** マスターと設定を一括交換し、他機能のプレイヤー状態へは触れません。 */
    private synchronized void replaceMasterDataSnapshotLocked(@NotNull SkillTreeMasterDataSnapshot snapshot) {
        if (!pendingRuntimeOperationReceipts.isEmpty()) {
            throw new IllegalStateException("Skill tree operation acknowledgement is pending");
        }
        DefinitionGeneration nextDefinitionGeneration = createDefinitionGeneration(snapshot);
        String nextDefinitionGenerationId = nextDefinitionGeneration.id();
        nodesById.clear();
        lockedNodeDisplayItems.clear();
        unlockedNodeDisplayItems.clear();
        blockedNodeFieldLabels.clear();
        conditionBlockedNodeFieldLabels.clear();
        availableNodeFieldLabels.clear();
        unlockedNodeFieldLabels.clear();
        inactiveNodeFieldLabels.clear();
        inactiveConditionNodeFieldLabels.clear();
        for (SkillTreeNodeDefinition node : snapshot.nodes()) {
            nodesById.put(node.nodeId(), node);
            cacheNodePresentation(node);
        }

        positionsByNodeId.clear();
        edgesByKey.clear();
        adjacentNodeIdsByNodeId.clear();
        nodeIdSortValues.clear();
        for (SkillTreePosition position : snapshot.positions()) {
            positionsByNodeId.put(position.nodeId(), position);
        }
        for (String nodeId : nodesById.keySet()) {
            adjacentNodeIdsByNodeId.put(nodeId, new LinkedHashSet<>());
            nodeIdSortValues.put(nodeId, parseNodeIdSortValue(nodeId));
        }
        for (SkillTreeEdge edge : snapshot.edges()) {
            edgesByKey.put(edge.key(), edge);
            adjacentNodeIdsByNodeId.computeIfAbsent(edge.sourceNodeId(), ignored -> new LinkedHashSet<>())
                    .add(edge.targetNodeId());
            adjacentNodeIdsByNodeId.computeIfAbsent(edge.targetNodeId(), ignored -> new LinkedHashSet<>())
                    .add(edge.sourceNodeId());
        }
        rootNodeId = snapshot.rootNodeId();
        publishedConfig = snapshot.config();
        definitionGenerationId = nextDefinitionGenerationId;
        definitionCanonicalSnapshotJson = nextDefinitionGeneration.canonicalSnapshotJson();
        playerStateValidationSnapshot = PlayerStateValidationSnapshot.from(snapshot);
        derivedPlayerStates.clear();
        if (visualizer != null) {
            visualizer.markDefinitionsDirty();
        }
        Logger.log(LogId.I_9000, nodesById.size(), positionsByNodeId.size(), edgesByKey.size());
    }

    /** 現在公開済みの実ロード定義世代を返します。 */
    public @NotNull String definitionGenerationId() {
        return definitionGenerationId;
    }

    /** APIへ登録する、現在公開済み世代を生成した正規化JSONを返します。 */
    public @NotNull String definitionCanonicalSnapshotJson() {
        return definitionCanonicalSnapshotJson;
    }

    /** 公開中の構造と設定を取得する。関連マスターと同じロックで退避・復元するために使用する。 */
    public synchronized @NotNull SkillTreeMasterDataSnapshot snapshotPublishedMasterData() {
        if (!pendingRuntimeOperationReceipts.isEmpty()) throw new IllegalStateException("Skill tree operation acknowledgement is pending");
        return new SkillTreeMasterDataSnapshot(rootNodeId, List.copyOf(nodesById.values()),
                List.copyOf(positionsByNodeId.values()), List.copyOf(edgesByKey.values()), publishedConfig);
    }

    /**
     * プレイヤー向け案内とポイント計算で使用する設定を返します。
     * @return 現在公開済みのスキルツリー設定
     */
    public @NotNull SkillTreePluginConfig publishedConfig() {
        return publishedConfig;
    }

    /** 関連マスターの一括公開前に新しいローカル変更とRuntime公開を保留する。 */
    public synchronized void beginMasterDataPublication() {
        if (!pendingRuntimeOperationReceipts.isEmpty()) throw new IllegalStateException("Skill tree operation acknowledgement is pending");
        masterPublicationInProgress = true;
        runtimeSyncEpoch.invalidate();
    }

    /** 一括公開または旧スナップショットへの復元が完了した後に保留を解除する。 */
    public synchronized void endMasterDataPublication() { masterPublicationInProgress = false; }

    /**
     * マスターデータ全体の再読込処理が完了したことをruntime登録revisionへ反映します。
     *
     * <p>snapshot差し替え時には呼ばず、全snapshotのpublication後にactivationを試行し終えてから呼び出します。
     * activation例外は警告扱いであり、呼び出し元は再読込完了として処理を継続します。</p>
     */
    public synchronized void recordCompletedMasterDataReload() {
        if (definitionGenerationId.isBlank()) {
            throw new IllegalStateException("Skill tree definitions are not ready for runtime publication");
        }
        runtimePublicationRevision++;
    }

    /** 定義の公開成功後、不一致の旧状態を保持して再参加まで操作を止める。メインスレッド専用。 */
    public void finishMasterDataPublication() {
        List<AstPlayer> incompatible = new ArrayList<>();
        synchronized (this) {
            for (AstPlayer astPlayer : AstPlayerCache.getAll()) {
                SkillTreePlayerState state = playerStates.get(astPlayer.getAccount().getUuid());
                if (state != null && state.definitionGenerationId() != null && !definitionGenerationId.equals(state.definitionGenerationId())) {
                    incompatible.add(astPlayer);
                }
            }
        }
        // kickから同期的に退出保存が呼ばれるため、サービスのmonitor外で実行する。
        incompatible.forEach(astPlayer -> astPlayer.getBukkit().kick(PlayerMsgResource.formatComponent(PlayerMsgId.P_9050.getId())));
    }

    /**
     * スキルツリーの判定へ影響する構造・ノード・効果・解除規則を正規化して世代IDを生成します。
     * ファイル名、配置時刻、Seeder実行IDには依存しません。
     */
    private @NotNull DefinitionGeneration createDefinitionGeneration(@NotNull SkillTreeMasterDataSnapshot snapshot) {
        if (playerClassService == null || playerClassService.snapshotLoadedClasses().isEmpty()) {
            throw new IllegalStateException("Class definitions are not ready for skill tree publication");
        }
        for (SkillTreeNodeDefinition node : snapshot.nodes()) {
            if (node.unlockCondition().classId() != null && playerClassService.getLoadedClass(node.unlockCondition().classId()) == null) {
                throw new IllegalStateException("A referenced class definition is not loaded");
            }
        }
        JsonObject root = new JsonObject();
        root.addProperty("rulesRevision", "skilltree-operation-v1");
        root.addProperty("relockGoldCost", RELOCK_GOLD_COST);
        root.addProperty("rootNodeId", snapshot.rootNodeId());
        JsonArray nodes = new JsonArray();
        snapshot.nodes().stream().sorted(java.util.Comparator.comparing(SkillTreeNodeDefinition::nodeId)).forEach(node -> {
            JsonObject value = new JsonObject();
            value.addProperty("nodeId", node.nodeId());
            value.addProperty("name", ColorCodeUtil.toPlainText(node.name(), node.nodeId()));
            // Webが就職中以外のクラスを閲覧表示するとき、ノードのアイコンにも使う。
            value.addProperty("icon", node.icon().name());
            value.addProperty("pointType", node.pointType().name());
            value.addProperty("pointCost", node.pointCost());
            JsonObject condition = new JsonObject();
            if (node.unlockCondition().classId() == null) condition.add("classId", com.google.gson.JsonNull.INSTANCE);
            else {
                condition.addProperty("classId", node.unlockCondition().classId());
                String classDisplayName = playerClassService == null ? node.unlockCondition().classId()
                        : playerClassService.getDisplayName(node.unlockCondition().classId());
                condition.addProperty("classDisplayName", ColorCodeUtil.toPlainText(
                        classDisplayName, node.unlockCondition().classId()));
            }
            condition.addProperty("playerLevel", node.unlockCondition().playerLevel());
            value.add("unlockCondition", condition);
            JsonArray effects = new JsonArray();
            for (SkillTreeNodeEffect effect : node.effects()) {
                JsonObject effectValue = new JsonObject();
                if (effect instanceof SkillTreeSkillEffect skill) {
                    effectValue.addProperty("type", "skill");
                    effectValue.addProperty("skillId", skill.skillId());
                    var definition = skillService == null ? null : skillService.registry().getDefinition(skill.skillId());
                    effectValue.addProperty("displayName", definition == null ? "未読込スキル"
                            : SkillPresentationUtil.plainName(definition, "未定義スキル"));
                } else if (effect instanceof SkillTreeStatusEffect status) {
                    effectValue.addProperty("type", "status");
                    effectValue.addProperty("status", status.statusType().name());
                    effectValue.addProperty("modifierType", status.modifierType().name());
                    effectValue.addProperty("value", status.value());
                    effectValue.addProperty("displayName", status.statusType().getDisplayName());
                    effectValue.addProperty("suffix", status.statusType().getSuffix());
                    effectValue.addProperty("decimalPlaces", status.statusType().getDecimalPlaces());
                }
                effects.add(effectValue);
            }
            value.add("effects", effects);
            if (node.statusChoice() != null) {
                value.add("statusChoice", statusChoiceView(node.statusChoice()));
            }
            nodes.add(value);
        });
        root.add("nodes", nodes);
        JsonArray positions = new JsonArray();
        snapshot.positions().stream().sorted(java.util.Comparator.comparing(SkillTreePosition::nodeId)).forEach(position -> {
            JsonObject value = new JsonObject();
            value.addProperty("nodeId", position.nodeId());
            value.addProperty("world", position.worldName());
            value.addProperty("x", position.x());
            value.addProperty("y", position.y());
            value.addProperty("z", position.z());
            positions.add(value);
        });
        root.add("positions", positions);
        JsonArray edges = new JsonArray();
        snapshot.edges().stream().map(SkillTreeEdge::key).sorted().forEach(edges::add);
        root.add("edges", edges);
        com.google.gson.Gson serializer = new com.google.gson.Gson();
        root.add("classes", serializer.toJsonTree(playerClassService == null ? Map.of() : playerClassService.snapshotLoadedClasses()));
        JsonObject skillDefinitions = new JsonObject();
        for (SkillTreeNodeDefinition node : snapshot.nodes()) {
            for (SkillTreeSkillEffect effect : node.skillEffects()) {
                var definition = skillService == null ? null : skillService.registry().getDefinition(effect.skillId());
                if (definition == null) throw new IllegalStateException("A referenced skill definition is not loaded");
                skillDefinitions.add(effect.skillId(), serializer.toJsonTree(definition));
            }
        }
        root.add("skills", skillDefinitions);
        try {
            String canonicalSnapshotJson = canonicalJson(root).toString();
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalSnapshotJson.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) result.append(String.format(java.util.Locale.ROOT, "%02x", value));
            return new DefinitionGeneration(result.toString(), canonicalSnapshotJson);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    /** オブジェクトのキー順だけを正規化し、意味を持つ配列順序を維持する。 */
    private static JsonElement canonicalJson(JsonElement value) {
        if (value.isJsonObject()) {
            JsonObject result = new JsonObject();
            value.getAsJsonObject().keySet().stream().sorted().forEach(key -> result.add(key, canonicalJson(value.getAsJsonObject().get(key))));
            return result;
        }
        if (value.isJsonArray()) {
            JsonArray result = new JsonArray();
            value.getAsJsonArray().forEach(item -> result.add(canonicalJson(item)));
            return result;
        }
        return value.deepCopy();
    }

    /**
     * スキルツリーマスタを同期読込して公開します。
     *
     * @return 読み込んだノード件数
     */
    public int loadAll() {
        SkillTreeMasterDataSnapshot snapshot = loadMasterDataSnapshot();
        replaceMasterDataSnapshot(snapshot);
        return nodesById.size();
    }

    /** 表示・保存・runtimeの定期処理を開始し、停止以前の同期captureを再利用しません。 */
    public void start() {
        runtimeSyncEpoch.start();
        purgeSkillTreeVisualEntities();
        WorldMasterData data = worldService.getById(SKILL_TREE_WORLD_ID);
        World resolvedWorld = data == null ? null : worldService.resolveLoadedWorld(data);
        Logger.log(
                LogId.I_9001,
                SKILL_TREE_WORLD_ID,
                resolvedWorld == null ? "null" : resolvedWorld.getName()
        );
        if (visualizer == null) {
            visualizer = new SkillTreeVisualizer(plugin, this, particleDisplayService);
            visualizer.start();
        }
        if (saveTask == null) {
            saveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::saveDirtyAsync, SAVE_INTERVAL_TICKS, SAVE_INTERVAL_TICKS);
        }
        if (feedbackTask == null) {
            feedbackTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickPlayerFeedbacks, 1L, FEEDBACK_INTERVAL_TICKS);
        }
        if (runtimeHeartbeatTask == null && runtimeRepository.isConfigured()) {
            runtimeHeartbeatTask = Bukkit.getScheduler().runTaskTimerAsynchronously(
                    plugin, this::publishRuntimeHeartbeat, 1L, 20L * 10L
            );
        }
        if (runtimePlayerViewTask == null && runtimeRepository.isConfigured()) {
            runtimePlayerViewTask = Bukkit.getScheduler().runTaskTimer(
                    plugin, this::publishOnlineRuntimePlayerViews, 1L, 1L
            );
        }
        refreshAllPlayerVisibility();
        markAllViewerContextsDirty();
    }

    /** 定期処理を終了し、未送信captureと遅延ACKを失効させます。通信中accountは完了時に解除します。 */
    public void stop() {
        runtimeSyncEpoch.stop();
        if (visualizer != null) {
            visualizer.stop();
            visualizer = null;
        }
        if (saveTask != null) {
            saveTask.cancel();
            saveTask = null;
        }
        if (feedbackTask != null) {
            feedbackTask.cancel();
            feedbackTask = null;
        }
        if (runtimeHeartbeatTask != null) {
            runtimeHeartbeatTask.cancel();
            runtimeHeartbeatTask = null;
        }
        if (runtimePlayerViewTask != null) {
            runtimePlayerViewTask.cancel();
            runtimePlayerViewTask = null;
        }
        runtimePlayerViewBatch = List.of();
        runtimePlayerViewBatchIndex = 0;
        runtimePlayerViewTick = 0;
        runtimeHeartbeatQueue.drain().forEach(c -> runtimeSyncAccounts.remove(c.heartbeat().accountId()));
        for (Player player : Bukkit.getOnlinePlayers()) {
            clearPlayerPresentation(player);
        }
        restoreAllPlayerVisibility();
        clearAllLoadingBossBars();
        saveDirty();
    }

    /**
     * APIへ公開済みの実ロード世代を登録またはheartbeatします。
     * 通信失敗は現在のローカル世代を変更せず、次周期で再試行します。
     */
    private void publishRuntimeHeartbeat() {
        final String generation;
        final String canonicalSnapshotJson;
        final long publicationRevision;
        synchronized (this) {
            if (masterPublicationInProgress) return;
            generation = definitionGenerationId;
            canonicalSnapshotJson = definitionCanonicalSnapshotJson;
            publicationRevision = runtimePublicationRevision;
        }
        if (generation.isBlank() || canonicalSnapshotJson.isBlank() || !runtimeRepository.isConfigured()) {
            return;
        }
        String serverId = ConfigProperties.getInstance().getApiServerId();
        try {
            if (generation.equals(registeredRuntimeGenerationId)
                    && publicationRevision == registeredRuntimePublicationRevision) {
                runtimeRepository.heartbeat(serverId, runtimeServerSessionId, generation);
            } else {
                runtimeRepository.register(
                        serverId,
                        runtimeServerSessionId,
                        runtimeServerStartedAtUtc,
                        publicationRevision,
                        plugin.getPluginMeta().getVersion(),
                        "skilltree-operation-v2",
                        generation,
                        canonicalSnapshotJson
                );
                registeredRuntimeGenerationId = generation;
                registeredRuntimePublicationRevision = publicationRevision;
            }
        } catch (RuntimeException ignored) {
            // runtime APIの到達不能時はreadyを主張せず、次周期の再登録までWeb即時適用を停止させる。
        }
    }

    /**
     * 現在sessionのWeb操作取得に使うサーバーIDを返します。
     * Runtimeキー未設定の場合はnullで、Web操作を安全に受け付けません。
     */
    public @Nullable String runtimeServerId() {
        return runtimeRepository.isConfigured() && !definitionGenerationId.isBlank()
                ? ConfigProperties.getInstance().getApiServerId()
                : null;
    }

    /**
     * Web からのスキルツリー編集を現在地で確定できるか判定します。
     *
     * <p>オフライン時の変更は案として保持し、オンライン中は拠点またはスキルツリー
     * ワールドでのみ Plugin が確定します。Bukkit メインスレッドから呼び出します。</p>
     *
     * @param player 判定対象プレイヤー
     * @return 編集を確定できるワールドなら {@code true}
     */
    public boolean isRuntimeEditingAllowed(@NotNull Player player) {
        WorldMasterData current = worldService.findByBukkitWorld(player.getWorld());
        AstPlayer astPlayer = AstPlayerCache.get(player);
        return astPlayer != null && !isAdminMode(astPlayer) && current != null
                && (current.worldType() == WorldType.BASE || SKILL_TREE_WORLD_ID.equals(current.id()));
    }

    /** 保存と同じ順序（inventory state → SkillTree）で、同一accountの状態を扱います。 */
    private <T> T withPlayerStateLocks(UUID accountId, java.util.function.Supplier<T> action) {
        java.util.function.Supplier<T> locked = () -> {
            synchronized (this) {
                return action.get();
            }
        };
        InventoryService persistence = inventoryService;
        return persistence == null ? locked.get() : persistence.withPlayerStateLock(accountId, locked);
    }

    /**
     * Web 表示用に、現在接続中のプレイヤーを Plugin のルールで評価したビューを生成します。
     *
     * <p>この値は raw master の代替ではなく、現在の世代・保存版数・クラス進行・Gold・
     * 現在地を束ねた短命な表示用スナップショットです。Bukkit メインスレッドから呼び出します。</p>
     * <p>保存との逆転を避け、インベントリ、スキルツリーの順でmonitorを取得します。</p>
     *
     * @param astPlayer 評価対象プレイヤー
     * @return API へ公開する評価済みビュー
     */
    public @NotNull JsonObject createRuntimePlayerView(@NotNull AstPlayer astPlayer) {
        return withPlayerStateLocks(astPlayer.getAccount().getUuid(), () -> createRuntimePlayerViewLocked(astPlayer));
    }

    /** インベントリ取得後に呼ぶ、サービス状態の同期処理。 */
    private synchronized @NotNull JsonObject createRuntimePlayerViewLocked(@NotNull AstPlayer astPlayer) {
        Player player = astPlayer.getBukkit();
        JsonObject location = new JsonObject();
        WorldMasterData worldData = worldService.findByBukkitWorld(player.getWorld());
        location.addProperty("worldId", worldData == null ? null : worldData.id());
        location.addProperty("worldDisplayName", worldData == null ? "現在地を確認中" : ColorCodeUtil.toPlainText(worldData.displayName(), "現在地を確認中"));
        location.addProperty("x", player.getLocation().getX());
        location.addProperty("y", player.getLocation().getY());
        location.addProperty("z", player.getLocation().getZ());
        JsonObject view = createRuntimePlayerDataView(astPlayer, location, player.isOnline(), player.isOnline() && isRuntimeEditingAllowed(player));
        runtimeLastViews.put(astPlayer.getAccount().getUuid(), view.deepCopy());
        return view;
    }

    /** 就職中クラスと残高を含む保存境界でも利用可能な評価。Bukkitの位置は取得済みの値だけを使用する。 */
    private synchronized JsonObject createRuntimePlayerDataView(AstPlayer astPlayer, JsonObject location, boolean online, boolean eligible) {
        SkillTreePlayerState state = state(astPlayer);
        NodePresentationSnapshot snapshot = createNodePresentationSnapshot(astPlayer);
        Set<String> inactiveNodeIds = derivedState(astPlayer, state).inactiveUnlockedNodeIds();
        List<CpSourceOption> cpOptions = runtimeCpSourceOptions(astPlayer, snapshot);
        long relockGold = availableRelockGold(astPlayer);
        JsonObject view = new JsonObject();
        view.addProperty("accountId", state.accountId().toString());
        view.addProperty("currentClassId", astPlayer.getClassId());
        view.addProperty("definitionGenerationId", definitionGenerationId);
        view.addProperty("playerStateVersion", state.persistedVersion());
        view.addProperty("playerStateRevision", playerStateRevisions.getOrDefault(state.accountId(), 0L));
        view.addProperty("evaluationFingerprint", createRuntimeEvaluationFingerprint(
                astPlayer, state, cpOptions, snapshot.availablePassivePoints(), relockGold));
        view.addProperty("online", online);
        view.addProperty("editorVersion", 2);
        view.addProperty("channelName", ConfigProperties.getInstance().getNetworkChannelName());
        view.addProperty("editEligible", eligible);
        view.addProperty("relockGoldCost", RELOCK_GOLD_COST);

        view.add("location", location.deepCopy());

        JsonObject points = new JsonObject();
        points.addProperty("pp", snapshot.availablePassivePoints());
        points.addProperty("earnedPp", earnedPassivePoints(astPlayer));
        points.addProperty("spentPp", spentPassivePoints(snapshot.knownUnlockedNodeIds()));
        points.addProperty("gold", relockGold);
        JsonArray classPoints = new JsonArray();
        for (CpSourceOption option : cpOptions) {
            JsonObject value = new JsonObject();
            value.addProperty("classId", option.classId());
            value.addProperty("className", runtimeClassName(option.classId()));
            value.addProperty("availableCp", option.availablePoints());
            value.addProperty("earnedCp", earnedClassPoints(astPlayer, option.classId()));
            value.addProperty("spentCp", snapshot.spentClassPointsByClassId()
                    .getOrDefault(normalizeClassId(option.classId()), 0));
            classPoints.add(value);
        }
        points.add("classes", classPoints);
        view.add("points", points);

        JsonObject tree = new JsonObject();
        tree.addProperty("structureId", "main");
        tree.addProperty("name", "スキルツリー");
        tree.addProperty("rootNodeId", rootNodeId);
        JsonArray treeNodes = new JsonArray();
        Set<String> visibleNodes = new LinkedHashSet<>();
        for (SkillTreeNodeDefinition node : nodesById.values()) {
            SkillTreePosition position = positionsByNodeId.get(node.nodeId());
            if (position == null) continue;
            boolean conditionMet = isNodeUnlockConditionMet(astPlayer, node);
            if (node.pointType() == SkillTreePointType.CLASS_POINT && !conditionMet) continue;
            visibleNodes.add(node.nodeId());
            JsonObject nodeView = new JsonObject();
            nodeView.addProperty("nodeId", node.nodeId());
            nodeView.addProperty("name", ColorCodeUtil.toPlainText(node.name(), "未登録のノード"));
            nodeView.addProperty("icon", node.icon().name());
            nodeView.addProperty("pointType", node.pointType() == SkillTreePointType.CLASS_POINT ? "CP" : "PP");
            nodeView.addProperty("pointCost", node.pointCost());
            nodeView.addProperty("x", position.x());
            nodeView.addProperty("y", position.y());
            nodeView.addProperty("z", position.z());
            boolean unlocked = state.isUnlocked(node.nodeId());
            boolean canUnlock = conditionMet && canUnlockNode(snapshot, node);
            boolean canRelock = unlocked && canRelockNode(state, node, snapshot.knownUnlockedNodeIds(), conditionMet)
                    && relockGold >= RELOCK_GOLD_COST;
            boolean inactive = unlocked && inactiveNodeIds.contains(node.nodeId());
            nodeView.addProperty("isUnlocked", unlocked);
            nodeView.addProperty("isEffectiveUnlocked", snapshot.activeUnlockedNodeIds().contains(node.nodeId()));
            nodeView.addProperty("isConditionMet", conditionMet);
            nodeView.addProperty("stateText", unlocked
                    ? !conditionMet ? "解放済み・条件未達のため無効" : inactive ? "解放済み・ポイント不足のため無効" : "解放済み"
                    : canUnlock ? "解放可能" : !conditionMet ? "未解放・必要条件未達" : "未解放");
            List<String> requirements = new ArrayList<>();
            if (node.unlockCondition().hasPlayerLevelCondition()) requirements.add("必要レベル: " + node.unlockCondition().playerLevel());
            if (node.unlockCondition().hasClassCondition()) requirements.add("必要クラス: " + runtimeClassName(node.unlockCondition().classId()));
            nodeView.addProperty("requirementText", String.join("\n", requirements));
            nodeView.addProperty("canUnlock", canUnlock);
            nodeView.addProperty("canRelock", canRelock);
            nodeView.addProperty("requiresCpSourceSelection", requiresCpSourceSelection(node));
            String fixedCpSourceId = node.pointType() == SkillTreePointType.CLASS_POINT
                    && node.unlockCondition().classId() != null ? normalizeClassId(node.unlockCondition().classId()) : null;
            if (fixedCpSourceId == null) {
                nodeView.add("cpSourceClassId", com.google.gson.JsonNull.INSTANCE);
                nodeView.add("cpSourceClassName", com.google.gson.JsonNull.INSTANCE);
            } else {
                nodeView.addProperty("cpSourceClassId", fixedCpSourceId);
                String fixedCpSourceName = playerClassService == null ? fixedCpSourceId : playerClassService.getDisplayName(fixedCpSourceId);
                nodeView.addProperty("cpSourceClassName", ColorCodeUtil.toPlainText(fixedCpSourceName, fixedCpSourceId));
            }
            nodeView.addProperty("costText", runtimeCostText(node));
            JsonArray displayEffects = new JsonArray();
            for (SkillTreeStatusEffect effect : node.statusEffects()) {
                displayEffects.add(effect.statusType().getDisplayName() + " " + formatNodeStatusModifier(effect));
            }
            List<Component> skillLines = new ArrayList<>();
            appendNodePassiveSkillLines(skillLines, node);
            for (Component line : skillLines) {
                displayEffects.add(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(line));
            }
            SkillTreeUnlockedNode unlockedNode = state.unlockedNode(node.nodeId());
            if (node.statusChoice() != null) {
                SkillTreeStatusChoice.Option selected = node.selectedOption(unlockedNode);
                nodeView.add("statusChoice", statusChoiceView(node.statusChoice()));
                nodeView.addProperty("unselectedIcon", node.icon().name());
                if (selected != null) {
                    nodeView.addProperty("selectedStatus", selected.status().getId());
                    nodeView.addProperty("icon", selected.icon().name());
                }
                displayEffects.add(statusChoiceText(node.statusChoice(), selected));
            }
            nodeView.add("displayEffects", displayEffects);
            String actualSource = unlockedNode != null && node.pointType() == SkillTreePointType.CLASS_POINT
                    ? resolvedConsumedClassId(unlockedNode, node) : null;
            if (actualSource == null) {
                nodeView.add("consumedClassName", com.google.gson.JsonNull.INSTANCE);
            } else {
                String classId = actualSource;
                nodeView.addProperty("consumedClassId", classId);
                nodeView.addProperty("consumedClassName", runtimeClassName(classId));
            }
            JsonArray cpSources = new JsonArray();
            if (node.pointType() == SkillTreePointType.CLASS_POINT) {
                for (CpSourceOption option : cpOptions) {
                    JsonObject source = new JsonObject();
                    source.addProperty("classId", option.classId());
                    source.addProperty("className", runtimeClassName(option.classId()));
                    source.addProperty("availableCp", option.availablePoints());
                    cpSources.add(source);
                }
            }
            nodeView.add("cpSources", cpSources);
            if (canUnlock || canRelock) {
                nodeView.add("blockedReason", com.google.gson.JsonNull.INSTANCE);
            } else {
                nodeView.addProperty("blockedReason", runtimeBlockedReason(
                        node, unlocked, conditionMet, relockGold, snapshot, cpOptions));
            }
            treeNodes.add(nodeView);
        }
        tree.add("nodes", treeNodes);
        JsonArray visibleEdges = new JsonArray();
        for (SkillTreeEdge edge : edgesByKey.values()) {
            if (!visibleNodes.contains(edge.sourceNodeId()) || !visibleNodes.contains(edge.targetNodeId())) continue;
            JsonObject value = new JsonObject();
            value.addProperty("sourceNodeId", edge.sourceNodeId());
            value.addProperty("targetNodeId", edge.targetNodeId());
            visibleEdges.add(value);
        }
        tree.add("edges", visibleEdges);
        view.add("tree", tree);
        return view;
    }

    /** API 到達可能時に、評価済みの接続情報を既存session更新・pending照会とまとめて非同期公開します。 */
    public void publishRuntimePlayerViewAsync(@NotNull AstPlayer astPlayer) {
        RuntimeHeartbeatCapture captured = captureRuntimeHeartbeat(astPlayer);
        if (captured != null) sendRuntimeHeartbeatBatch(List.of(captured));
    }

    /** Bukkitメインスレッドで捕捉する。inflight accountは重複評価・通信しない。 */
    private RuntimeHeartbeatCapture captureRuntimeHeartbeat(AstPlayer astPlayer) {
        UUID accountId = astPlayer.getAccount().getUuid();
        SkillTreeRuntimeRepository.AccountSession session = runtimeAccountSessions.get(accountId);
        if (runtimeServerId() == null || !astPlayer.getBukkit().isOnline() || session == null || !runtimeSyncAccounts.add(accountId)) return null;
        try {
            long epoch = runtimeSyncEpoch.capture();
            JsonObject view = createRuntimePlayerView(astPlayer);
            long sequence = runtimeViewSequences.merge(accountId, 1L, Long::sum);
            final boolean settled;
            synchronized (this) { settled = !dirtyPlayerStates.contains(accountId) && !masterPublicationInProgress; }
            RuntimeAcknowledgedView acknowledged = runtimeAcknowledgedViews.get(accountId);
            boolean unchanged = acknowledged != null && acknowledged.sessionId().equals(session.id()) && acknowledged.view().equals(view);
            return new RuntimeHeartbeatCapture(astPlayer, new SkillTreeRuntimeRepository.AccountHeartbeat(
                    accountId, session, view.get("definitionGenerationId").getAsString(), settled ? view : null, sequence, unchanged), epoch);
        } catch (RuntimeException failure) {
            runtimeSyncAccounts.remove(accountId);
            throw failure;
        }
    }

    /** 5秒ごとの対象を100tickに分散し、10tick窓・最大32件で通信をまとめます。 */
    private void publishOnlineRuntimePlayerViews() {
        if (runtimePlayerViewTick == 0) {
            runtimePlayerViewBatch = Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).toList();
            runtimePlayerViewBatchIndex = 0;
        }
        int targetIndex = (int) (((long) runtimePlayerViewBatch.size() * (runtimePlayerViewTick + 1)
                + RUNTIME_PLAYER_VIEW_PERIOD_TICKS - 1) / RUNTIME_PLAYER_VIEW_PERIOD_TICKS);
        while (runtimePlayerViewBatchIndex < targetIndex) {
            Player player = Bukkit.getPlayer(runtimePlayerViewBatch.get(runtimePlayerViewBatchIndex++));
            if (player == null || !player.isOnline()) continue;
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null && isStateReady(astPlayer)) {
                RuntimeHeartbeatCapture captured = captureRuntimeHeartbeat(astPlayer);
                if (captured != null) {
                    List<RuntimeHeartbeatCapture> batch = runtimeHeartbeatQueue.offer(captured);
                    if (!batch.isEmpty()) sendRuntimeHeartbeatBatch(batch);
                }
            }
        }
        if (runtimePlayerViewTick % 10 == 9) flushRuntimeHeartbeatQueue();
        runtimePlayerViewTick = (runtimePlayerViewTick + 1) % RUNTIME_PLAYER_VIEW_PERIOD_TICKS;
        if (runtimePlayerViewTick == 0) runtimePlayerViewBatch = List.of();
    }

    /** 周期窓に残っている要求を一度だけ排出し、非同期送信へ渡す。 */
    private void flushRuntimeHeartbeatQueue() {
        List<RuntimeHeartbeatCapture> batch = runtimeHeartbeatQueue.drain();
        if (!batch.isEmpty()) sendRuntimeHeartbeatBatch(batch);
    }

    /** HTTP処理は非同期。claim後のBukkit操作は従来どおりメインスレッドへ戻します。 */
    private void sendRuntimeHeartbeatBatch(List<RuntimeHeartbeatCapture> batch) {
        String serverId = runtimeServerId();
        if (serverId == null) {
            batch.forEach(c -> runtimeSyncAccounts.remove(c.heartbeat().accountId()));
            return;
        }
        RuntimeHeartbeatDispatcher.<RuntimeHeartbeatCapture, SkillTreeRuntimeRepository.AccountHeartbeatResult>dispatch(batch,
                action -> Bukkit.getScheduler().runTaskAsynchronously(plugin, action),
                captures -> {
                    List<RuntimeHeartbeatCapture> current = captures.stream()
                            .filter(c -> runtimeSyncEpoch.isCurrent(c.epoch())).toList();
                    if (current.isEmpty()) return Map.of();
                    var results = runtimeRepository.heartbeatAccounts(serverId, runtimeServerSessionId,
                            current.stream().map(RuntimeHeartbeatCapture::heartbeat).toList());
                    Map<RuntimeHeartbeatCapture, SkillTreeRuntimeRepository.AccountHeartbeatResult> accepted = new java.util.HashMap<>();
                    current.forEach(c -> accepted.put(c, results.get(c.heartbeat().accountId())));
                    return accepted;
                },
                capture -> runtimeSyncEpoch.isCurrent(capture.epoch())
                        && capture.heartbeat().session().equals(runtimeAccountSessions.get(capture.heartbeat().accountId()))
                        ? runtimeRepository.heartbeatAccountLegacy(serverId, runtimeServerSessionId, capture.heartbeat()) : null,
                (capture, result) -> processRuntimeHeartbeatResult(serverId, capture, result),
                (capture, failure) -> runtimeAcknowledgedViews.remove(capture.heartbeat().accountId()),
                capture -> runtimeSyncAccounts.remove(capture.heartbeat().accountId()));
    }

    /** 同じepoch・account sessionのACKだけ採用し、そのaccountのclaimを処理する。 */
    private void processRuntimeHeartbeatResult(String serverId, RuntimeHeartbeatCapture capture,
                                              SkillTreeRuntimeRepository.AccountHeartbeatResult result) {
        var item = capture.heartbeat();
        if (!runtimeSyncEpoch.isCurrent(capture.epoch()) || !item.session().equals(runtimeAccountSessions.get(item.accountId()))) return;
        if (result.renewed() && result.viewAccepted() && item.view() != null)
            runtimeAcknowledgedViews.put(item.accountId(), new RuntimeAcknowledgedView(item.session().id(), item.view().deepCopy()));
        else if (item.view() != null) runtimeAcknowledgedViews.remove(item.accountId());
        if (!result.renewed() || result.operations().isEmpty() || !runtimeOperationAccounts.add(item.accountId())) return;
        try {
            var claimed = runtimeRepository.claim(serverId, runtimeServerSessionId, result.operations().getFirst(), item.session());
            if (claimed == null) runtimeOperationAccounts.remove(item.accountId());
            else Bukkit.getScheduler().runTask(plugin, () -> dispatchClaimedRuntimeOperation(serverId, capture.player(), claimed));
        } catch (RuntimeException ignored) { runtimeOperationAccounts.remove(item.accountId()); }
    }

    /** メインスレッドで claim 済みの Web 操作を再検証し、既存の保存 lane へ渡します。 */
    private void dispatchClaimedRuntimeOperation(
            @NotNull String serverId,
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeRuntimeRepository.ClaimedOperation claimed
    ) {
        SkillTreeRuntimeRepository.Operation operation = claimed.operation();
        UUID accountId = operation.accountId();
        Player player = astPlayer.getBukkit();
        if (!accountId.equals(astPlayer.getAccount().getUuid())
                || !player.isOnline()
                || !isRuntimeEditingAllowed(player)
                || !definitionGenerationId.equals(operation.expectedDefinitionGenerationId())
                || !isStateReady(astPlayer)
                || dirtyPlayerStates.contains(accountId)
                || state(astPlayer).persistedVersion() != operation.expectedPlayerStateVersion()
                || operation.expectedEvaluationFingerprint() != null
                && !operation.expectedEvaluationFingerprint().equals(
                        createRuntimeEvaluationFingerprint(astPlayer, state(astPlayer)))) {
            rejectRuntimeOperation(claimed, astPlayer, "RECONFIRMATION_REQUIRED");
            return;
        }

        if ("BATCH".equalsIgnoreCase(operation.action())) {
            if (operation.changes().isEmpty() || operation.changes().size() > 512) {
                rejectRuntimeOperation(claimed, astPlayer, "FAILED");
                return;
            }
            RuntimeMutationGuard batchGuard = new RuntimeMutationGuard(accountId, definitionGenerationId,
                    operation.expectedPlayerStateVersion(), runtimePlayerContextRevisions.getOrDefault(player.getUniqueId(), 0L),
                    operation.operationId(), claimed.leaseToken(), serverId, operation.expectedEvaluationFingerprint());
            applyRuntimeBatchAsync(astPlayer, operation.changes(), batchGuard).whenComplete((batch, failure) ->
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (failure == null && batch != null) {
                            acknowledgeRuntimeBatch(astPlayer, batch);
                            runtimeOperationAccounts.remove(accountId);
                        } else {
                            rejectRuntimeOperation(claimed, astPlayer, "RECONFIRMATION_REQUIRED");
                        }
                    }));
            return;
        }

        SkillTreeNodeDefinition node = nodesById.get(operation.nodeId());
        if (node == null) {
            rejectRuntimeOperation(claimed, astPlayer, "FAILED");
            return;
        }
        RuntimeMutationGuard runtimeGuard = new RuntimeMutationGuard(
                accountId,
                definitionGenerationId,
                operation.expectedPlayerStateVersion(),
                runtimePlayerContextRevisions.getOrDefault(player.getUniqueId(), 0L),
                operation.operationId(),
                claimed.leaseToken(),
                serverId,
                operation.expectedEvaluationFingerprint()
        );
        CompletableFuture<SkillTreeMutationResult> mutation;
        if ("UNLOCK".equalsIgnoreCase(operation.action())) {
            if (requiresCpSourceSelection(node)
                    && (operation.sourceClassId() == null || operation.sourceClassId().isBlank())) {
                rejectRuntimeOperation(claimed, astPlayer, "RECONFIRMATION_REQUIRED");
                return;
            }
            mutation = unlockNodeAsync(astPlayer, node, operation.sourceClassId(), operation.selectedStatus(), runtimeGuard);
        } else if ("RELOCK".equalsIgnoreCase(operation.action())) {
            mutation = relockNodeAsync(astPlayer, node, runtimeGuard);
        } else {
            rejectRuntimeOperation(claimed, astPlayer, "FAILED");
            return;
        }
        mutation.whenComplete((result, failure) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (failure == null && result != null && result.changed()) {
                acknowledgeCommittedNodeMutation(astPlayer, node, result, "UNLOCK".equalsIgnoreCase(operation.action()));
                runtimeOperationAccounts.remove(accountId);
                return;
            }
            rejectRuntimeOperation(claimed, astPlayer, "RECONFIRMATION_REQUIRED");
        }));
    }

    /** 状態変更なしの拒否結果をroot skillTreeOperation sectionへ保存し、leaseを未確定で残しません。 */
    private void rejectRuntimeOperation(
            @NotNull SkillTreeRuntimeRepository.ClaimedOperation claimed,
            @NotNull AstPlayer astPlayer,
            @NotNull String finalStatus
    ) {
        UUID accountId = claimed.operation().accountId();
        SkillTreeOperationReceiptService receiptService = runtimeOperationReceiptService;
        if (receiptService == null) {
            runtimeOperationAccounts.remove(accountId);
            return;
        }
        SkillTreePlayerState state = state(astPlayer);
        JsonObject receipt = new JsonObject();
        receipt.addProperty("operationId", claimed.operation().operationId().toString());
        receipt.addProperty("serverId", ConfigProperties.getInstance().getApiServerId());
        receipt.addProperty("serverSessionId", runtimeServerSessionId.toString());
        receipt.addProperty("leaseToken", claimed.leaseToken());
        receipt.addProperty("finalStatus", finalStatus);
        receipt.addProperty("failureReason", finalStatus);
        receipt.addProperty("definitionGenerationId", definitionGenerationId);
        receipt.addProperty("finalPlayerStateVersion", state.persistedVersion());
        receipt.addProperty("finalEvaluationFingerprint", createRuntimeEvaluationFingerprint(astPlayer, state));
        receipt.addProperty("migrateLegacyState", false);
        receipt.add("evaluatedView", createRuntimePlayerView(astPlayer));
        receiptService.recordResult(accountId, receipt).whenComplete((ignored, failure) ->
                runtimeOperationAccounts.remove(accountId));
    }

    private @NotNull String runtimeCostText(@NotNull SkillTreeNodeDefinition node) {
        return node.pointType() == SkillTreePointType.PASSIVE_POINT
                ? node.pointCost() + " PP"
                : requiresCpSourceSelection(node) ? "消費元を選択 · " + node.pointCost() + " CP"
                : runtimeClassName(node.unlockCondition().classId()) + " · " + node.pointCost() + " CP";
    }

    private @NotNull String runtimeClassName(@Nullable String classId) {
        if (classId == null) return "クラス共通";
        String name = playerClassService == null ? null : playerClassService.getDisplayName(classId);
        return playerClassService == null || playerClassService.getLoadedClass(classId) == null ? "未登録のクラス" : ColorCodeUtil.toPlainText(name, "未登録のクラス");
    }

    /** 提案時点と確定直前のGold・PP・CP・条件を比較する、表示に依存しない評価指紋を生成します。 */
    private @NotNull String createRuntimeEvaluationFingerprint(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreePlayerState state
    ) {
        return createRuntimeEvaluationFingerprint(astPlayer, state, cpSourceOptions(astPlayer),
                availablePassivePoints(astPlayer), availableRelockGold(astPlayer));
    }

    private @NotNull String createRuntimeEvaluationFingerprint(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreePlayerState state,
            @NotNull List<CpSourceOption> cpOptions,
            int availablePassivePoints,
            long relockGold
    ) {
        StringBuilder canonical = new StringBuilder()
                .append(definitionGenerationId).append('\n')
                .append(astPlayer.getAccount().getLevel()).append('\n')
                .append(astPlayer.getAccount().getHighestLevel()).append('\n')
                .append(astPlayer.getAccount().getClassId()).append('\n')
                .append(astPlayer.getAccount().getMode()).append('\n')
                .append(earnedPassivePoints(astPlayer)).append(':')
                .append(availablePassivePoints).append('\n')
                .append(relockGold).append('\n');
        cpOptions.forEach(option -> canonical
                .append(option.classId()).append(':')
                .append(option.classLevel()).append(':')
                .append(earnedClassPoints(astPlayer, option.classId())).append(':')
                .append(option.availablePoints()).append('\n'));
        nodesById.values().stream().sorted(java.util.Comparator.comparing(SkillTreeNodeDefinition::nodeId))
                .forEach(node -> canonical.append(node.nodeId()).append(':')
                        .append(state.isUnlocked(node.nodeId())).append(':')
                        .append(isNodeUnlockConditionMet(astPlayer, node)).append('\n'));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) result.append(String.format(java.util.Locale.ROOT, "%02x", value));
            return result.toString();
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    private @NotNull String runtimeBlockedReason(
            @NotNull SkillTreeNodeDefinition node,
            boolean unlocked,
            boolean conditionMet,
            long relockGold,
            @NotNull NodePresentationSnapshot snapshot,
            @NotNull List<CpSourceOption> cpOptions
    ) {
        if (unlocked) {
            return relockGold >= RELOCK_GOLD_COST ? "RELOCK_DISCONNECTS_TREE" : "INSUFFICIENT_GOLD";
        }
        if (!conditionMet) {
            return "UNLOCK_CONDITION_NOT_MET";
        }
        boolean hasPoints = node.pointType() == SkillTreePointType.CLASS_POINT
                && requiresCpSourceSelection(node)
                ? cpOptions.stream()
                        .anyMatch(option -> hasRequiredPoints(snapshot, node, option.classId()))
                : hasRequiredPoints(snapshot, node, node.pointType() == SkillTreePointType.CLASS_POINT
                        ? node.unlockCondition().classId() : null);
        if (!hasPoints) {
            return "INSUFFICIENT_POINTS";
        }
        return "NOT_CONNECTED";
    }

    @NotNull
    public Optional<Location> resolveSkillTreeSpawn() {
        WorldMasterData data = worldService.getById(SKILL_TREE_WORLD_ID);
        if (data == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(worldService.resolveSpawnLocation(data));
    }

    public boolean canTeleportFrom(@NotNull World world) {
        WorldMasterData current = worldService.findByBukkitWorld(world);
        return current != null && current.worldType() == WorldType.BASE;
    }

    @NotNull
    public CompletableFuture<Boolean> teleportToSkillTree(@NotNull AstPlayer astPlayer) {
        Optional<Location> spawn = resolveSkillTreeSpawn();
        if (spawn.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        preloadState(astPlayer);
        Player player = astPlayer.getBukkit();
        returnLocations.put(player.getUniqueId(), player.getLocation().clone());
        visualReadyAtMillis.put(player.getUniqueId(), System.currentTimeMillis() + VISUAL_DELAY_MILLIS);
        return worldService.teleportPlayerAsync(player, spawn.get(), () -> markViewerContextDirty(player));
    }

    @NotNull
    public CompletableFuture<Boolean> returnToBase(@NotNull Player player) {
        visualReadyAtMillis.remove(player.getUniqueId());
        stopLoadingPresentation(player);
        Location saved = returnLocations.remove(player.getUniqueId());
        if (saved != null && saved.getWorld() != null) {
            return worldService.teleportPlayerAsync(player, saved, () -> markViewerContextDirty(player));
        }
        for (WorldMasterData data : worldService.getAll()) {
            if (data.worldType() != WorldType.BASE) {
                continue;
            }
            Location spawn = worldService.resolveSpawnLocation(data);
            if (spawn != null) {
                return worldService.teleportPlayerAsync(player, spawn, () -> markViewerContextDirty(player));
            }
        }
        return CompletableFuture.completedFuture(false);
    }

    public boolean isSkillTreeWorld(@NotNull World world) {
        WorldMasterData current = worldService.findByBukkitWorld(world);
        return current != null && SKILL_TREE_WORLD_ID.equals(current.id());
    }

    /**
     * 指定プレイヤー視点の他プレイヤー可視状態を、現在ワールドに応じて同期します。
     *
     * @param player 可視状態を同期するプレイヤー
     */
    public void refreshPlayerVisibility(@NotNull Player player) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (player.equals(other)) {
                continue;
            }
            updateVisibility(player, other);
            updateVisibility(other, player);
        }
    }

    /**
     * 全オンラインプレイヤー間の可視状態を同期します。
     */
    public void refreshAllPlayerVisibility() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            refreshPlayerVisibility(player);
        }
    }

    /**
     * 指定プレイヤーに関する可視制御を解除します。
     *
     * @param player 可視制御を解除するプレイヤー
     */
    public void restorePlayerVisibility(@NotNull Player player) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (player.equals(other)) {
                continue;
            }
            player.showPlayer(plugin, other);
            other.showPlayer(plugin, player);
        }
    }

    /**
     * 全オンラインプレイヤー間の可視制御を解除します。
     */
    public void restoreAllPlayerVisibility() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            restorePlayerVisibility(player);
        }
    }

    public boolean isPlayerModeSkillTree(@NotNull Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        return astPlayer != null
                && !isAdminMode(astPlayer)
                && isSkillTreeWorld(player.getWorld());
    }

    public boolean isAdminMode(@Nullable AstPlayer astPlayer) {
        return astPlayer != null && astPlayer.getAccount().getMode() == AccountMode.ADMIN;
    }

    public boolean shouldShowAdminPosition(@NotNull Player player, @NotNull Location location) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        return isAdminMode(astPlayer) && player.getWorld() == location.getWorld();
    }

    public boolean shouldShowPlayerNode(@NotNull Player player, @NotNull Location location) {
        return isSkillTreeVisualReady(player)
                && isPlayerModeSkillTree(player)
                && player.getWorld() == location.getWorld();
    }

    public boolean isSkillTreeVisualReady(@NotNull Player player) {
        Long readyAt = visualReadyAtMillis.get(player.getUniqueId());
        return readyAt == null || System.currentTimeMillis() >= readyAt;
    }

    /**
     * ノードが解放済みかを返します。
     *
     * @param astPlayer 対象プレイヤー
     * @param node 判定対象ノード
     * @return 解放済みなら {@code true}
     */
    public boolean isNodeUnlocked(@NotNull AstPlayer astPlayer, @NotNull SkillTreeNodeDefinition node) {
        return state(astPlayer).isUnlocked(node.nodeId());
    }

    /**
     * プレイヤーがノード解放用の CP または PP を持っているかを返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 1 以上の CP または PP を持つなら {@code true}
     */
    public boolean hasAvailableUnlockPoint(@NotNull AstPlayer astPlayer) {
        return availablePassivePoints(astPlayer) > 0
                || cpSourceOptions(astPlayer).stream().anyMatch(option -> option.availablePoints() > 0);
    }

    public int availableClassPoints(@NotNull AstPlayer astPlayer) {
        return availableClassPoints(astPlayer, astPlayer.getClassId());
    }

    public int availablePassivePoints(@NotNull AstPlayer astPlayer) {
        SkillTreePlayerState state = state(astPlayer);
        return Math.max(0, earnedPassivePoints(astPlayer) - spentPassivePoints(knownUnlockedNodeIds(state)));
    }

    /** 現在職の CP 表示名を {@code CP[{職業名}]} 形式で返します。 */
    public @NotNull String currentClassPointLabel(@NotNull AstPlayer astPlayer) {
        String className = playerClassService == null
                ? astPlayer.getClassId()
                : playerClassService.getDisplayName(astPlayer.getClassId());
        return "CP[" + ColorCodeUtil.toPlainText(className, astPlayer.getClassId()) + "]";
    }

    /**
     * 保持済みクラス進行度を、CP 消費元候補として返します。
     * 残高 0 のクラスも GUI 上で理由を確認できるように含めます。
     */
    public @NotNull List<CpSourceOption> cpSourceOptions(@NotNull AstPlayer astPlayer) {
        List<CpSourceOption> options = new ArrayList<>();
        for (var progress : astPlayer.getAllClassProgresses()) {
            String classId = progress.getClassId();
            String displayName = playerClassService == null
                    ? classId
                    : playerClassService.getDisplayName(classId);
            options.add(new CpSourceOption(
                    classId,
                    displayName,
                    Math.max(1, progress.getLevel()),
                    playerClassService != null
                            && playerClassService.isMaxClassLevel(classId, progress.getLevel()),
                    availableClassPoints(astPlayer, classId)
            ));
        }
        options.sort(java.util.Comparator.comparing(CpSourceOption::classId));
        return List.copyOf(options);
    }

    /** ビューの評価済みCP残高を使い、同じ解放済みノードを再走査しません。 */
    private @NotNull List<CpSourceOption> runtimeCpSourceOptions(
            @NotNull AstPlayer astPlayer,
            @NotNull NodePresentationSnapshot snapshot
    ) {
        List<CpSourceOption> options = new ArrayList<>();
        for (var progress : astPlayer.getAllClassProgresses()) {
            String classId = progress.getClassId();
            String displayName = playerClassService == null
                    ? classId
                    : playerClassService.getDisplayName(classId);
            options.add(new CpSourceOption(
                    classId,
                    displayName,
                    Math.max(1, progress.getLevel()),
                    playerClassService != null
                            && playerClassService.isMaxClassLevel(classId, progress.getLevel()),
                    snapshot.availableClassPointsByClassId().getOrDefault(normalizeClassId(classId), 0)
            ));
        }
        options.sort(java.util.Comparator.comparing(CpSourceOption::classId));
        return List.copyOf(options);
    }

    public boolean requiresCpSourceSelection(@NotNull SkillTreeNodeDefinition node) {
        return node.pointType() == SkillTreePointType.CLASS_POINT
                && node.pointCost() > 0
                && !node.unlockCondition().hasClassCondition();
    }

    public boolean canUnlockNode(@NotNull AstPlayer astPlayer, @NotNull SkillTreeNodeDefinition node) {
        if (requiresCpSourceSelection(node)) {
            return cpSourceOptions(astPlayer).stream()
                    .anyMatch(option -> canUnlockNode(astPlayer, node, option.classId()));
        }
        String consumedClassId = node.pointType() == SkillTreePointType.CLASS_POINT
                ? node.unlockCondition().classId()
                : null;
        return canUnlockNode(astPlayer, node, consumedClassId);
    }

    public boolean canUnlockNode(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node,
            @Nullable String consumedClassId
    ) {
        SkillTreePlayerState state = state(astPlayer);
        if (state.isUnlocked(node.nodeId()) || !isNodeUnlockConditionMet(astPlayer, node)) {
            return false;
        }
        if (!hasRequiredPoints(astPlayer, node, consumedClassId)) {
            return false;
        }
        if (knownUnlockedNodeIds(state).isEmpty()) {
            return rootNodeId.equals(node.nodeId());
        }
        return isAdjacentToActiveNode(astPlayer, state, node.nodeId());
    }

    /**
     * ノード解除に必要な Gold を支払える状態かを返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 解除コストを支払えるなら {@code true}
     */
    public boolean canAffordRelock(@NotNull AstPlayer astPlayer) {
        return availableRelockGold(astPlayer) >= RELOCK_GOLD_COST;
    }

    /**
     * プレイヤーがスキルツリー操作中で、通常攻撃・特殊攻撃などを抑止すべきか判定します。
     *
     * @param player 判定対象のプレイヤー
     * @return 通常プレイヤーとしてスキルツリーワールドにいる場合は true
     */
    public boolean isSkillTreeEditing(@NotNull Player player) {
        return isPlayerModeSkillTree(player);
    }

    private void updateVisibility(@NotNull Player viewer, @NotNull Player target) {
        if (isSkillTreeWorld(viewer.getWorld())) {
            viewer.hidePlayer(plugin, target);
            return;
        }
        viewer.showPlayer(plugin, target);
    }

    @NotNull
    public Collection<SkillTreePosition> getPositions() {
        return List.copyOf(positionsByNodeId.values());
    }

    @NotNull
    public Collection<SkillTreeEdge> getEdges() {
        return List.copyOf(edgesByKey.values());
    }

    @Nullable
    public SkillTreePosition getPosition(@NotNull String nodeId) {
        return positionsByNodeId.get(nodeId);
    }

    @Nullable
    public SkillTreeNodeDefinition getNode(@NotNull String nodeId) {
        return nodesById.get(nodeId);
    }

    @NotNull
    public Collection<String> getNodeIds() {
        return List.copyOf(nodesById.keySet());
    }

    @NotNull
    public SkillTreePlayerState state(@NotNull AstPlayer astPlayer) {
        UUID accountId = astPlayer.getAccount().getUuid();
        SkillTreePlayerState state = playerStates.get(accountId);
        if (state != null && !failedPlayerStateLoads.contains(accountId)) {
            return state;
        }
        failedPlayerStateLoads.remove(accountId);
        SkillTreePlayerState fallback = new SkillTreePlayerState(accountId, Set.<String>of());
        playerStates.put(accountId, fallback);
        loadStateAsync(accountId);
        return fallback;
    }

    /**
     * プレイヤー状態の非同期ロードを開始します。既にロード済み、またはロード中の場合は何もしません。
     *
     * @param astPlayer 対象プレイヤー
     */
    public void preloadState(@NotNull AstPlayer astPlayer) {
        UUID accountId = astPlayer.getAccount().getUuid();
        if (loadingPlayerStates.contains(accountId)) {
            return;
        }
        if (playerStates.containsKey(accountId) && !failedPlayerStateLoads.contains(accountId)) {
            return;
        }
        failedPlayerStateLoads.remove(accountId);
        playerStates.put(accountId, new SkillTreePlayerState(accountId, Set.<String>of()));
        loadStateAsync(accountId);
    }

    /**
     * 初回ログイン処理で使用するスキルツリー状態を読み込みます。
     * <p>
     * 呼び出し元は Bukkit メインスレッド外で実行し、戻り値は
     * {@link #applyInitialPlayerState(SkillTreePlayerState)} でメインスレッドから反映してください。
     *
     * runtime session 取得後、通常読込より前にAPIで公開パッチを照合・必要時に確定する。
     * 移行不能な状態は保持して参加を拒否する。構造破損の既存補修はパッチ照合後に行う。
     *
     * @param accountId 読み込み対象アカウント UUID
     * @param userId 読み込み対象アカウントを所有するユーザー UUID
     * @param onPatchRequired パッチ確定前に解除対象数を渡す通知処理。Bukkit 操作は呼出側でメインスレッドへ移す
     * @return 保持中の未保存状態、または検証済みのAPI / DB読込状態
     * @throws RuntimeException 読み込みまたは補修APIの呼び出しに失敗した場合
     */
    public @NotNull SkillTreePlayerState loadInitialPlayerState(
            @NotNull UUID accountId,
            @NotNull UUID userId,
            @NotNull IntConsumer onPatchRequired
    ) {
        SkillTreePlayerState retained = retainInitialPlayerState(accountId);
        if (retained != null) {
            if (retained.definitionGenerationId() == null && !retained.unlockedNodeIds().isEmpty()) {
                throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException(
                        "Retained legacy skill tree state has no definition generation.");
            }
            if (retained.definitionGenerationId() != null
                    && !definitionGenerationId.equals(retained.definitionGenerationId())) {
                throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException(
                        "Retained skill tree state belongs to a different definition generation.");
            }
            SkillTreeRuntimeRepository.AccountSession retainedSession = runtimeAccountSessions.get(accountId);
            if (retainedSession == null
                    || !definitionGenerationId.equals(runtimeAccountDefinitionGenerations.get(accountId))) {
                throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException(
                        "Retained skill tree state has no current runtime session.");
            }
            // API の所有権・保存世代だけを照合する。未保存の進行は API の旧snapshotで上書きしない。
            playerStateRepository.load(accountId, ConfigProperties.getInstance().getApiServerId(),
                    runtimeServerSessionId, retainedSession, definitionGenerationId);
            return retained;
        }
        try {
        acquireRuntimeAccount(accountId);
        SkillTreeRuntimeRepository.AccountSession accountSession = runtimeAccountSessions.get(accountId);
        String serverId = ConfigProperties.getInstance().getApiServerId();
        SkillTreeRuntimeRepository.LoginPatchResult patch = runtimeRepository.loginPatch(
                serverId, runtimeServerSessionId, accountId, accountSession, definitionGenerationId, false, 0, List.of());
        if (patch.status() == SkillTreeRuntimeRepository.LoginPatchStatus.UPDATE_REQUIRED
                && !definitionGenerationId.equals(patch.definitionGenerationId())) {
            throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException(
                    "Skill tree login patch target does not match this server.");
        }
        if (patch.status() == SkillTreeRuntimeRepository.LoginPatchStatus.UPDATE_REQUIRED) {
            onPatchRequired.accept(patch.removedNodeIds().size());
            List<String> requestedRemovals = patch.removedNodeIds();
            patch = runtimeRepository.loginPatch(serverId, runtimeServerSessionId, accountId,
                    accountSession, definitionGenerationId, true, patch.stateVersion(), requestedRemovals);
            if (patch.status() == SkillTreeRuntimeRepository.LoginPatchStatus.APPLIED
                    && !requestedRemovals.equals(patch.removedNodeIds())) {
                throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException(
                        "Skill tree login patch removed node set changed during apply.");
            }
        }
        if (patch.status() == SkillTreeRuntimeRepository.LoginPatchStatus.CHANNEL_OUTDATED) {
            throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException(
                    "Skill tree channel is older than the published definition.", true);
        }
        if (patch.status() != SkillTreeRuntimeRepository.LoginPatchStatus.CURRENT
                && patch.status() != SkillTreeRuntimeRepository.LoginPatchStatus.APPLIED) {
            throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException(
                    "Skill tree login patch rejected: " + patch.status());
        }
        if (!definitionGenerationId.equals(patch.definitionGenerationId())) {
            throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException(
                    "Skill tree login patch target does not match this server.");
        }
        SkillTreePlayerState loadedState = playerStateRepository.load(accountId, ConfigProperties.getInstance().getApiServerId(), runtimeServerSessionId, runtimeAccountSessions.get(accountId), definitionGenerationId);
        if (!loadedState.unlockedNodeIds().isEmpty()
                && (loadedState.definitionGenerationId() == null || loadedState.definitionGenerationId().isBlank())) {
            throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException("Skill tree legacy state has no definition generation.");
        }
        if (loadedState.definitionGenerationId() != null
                && !loadedState.definitionGenerationId().equals(definitionGenerationId)) {
            throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException("Skill tree definition generation does not match this server.");
        }
        PlayerStateValidationSnapshot validationSnapshot = playerStateValidationSnapshot;
        if (validationSnapshot.isStructurallyValid(loadedState)) {
            runtimeInitialLoadStates.put(accountId, loadedState);
            return loadedState;
        }
        SkillTreePlayerState repaired = playerStateRepository.repairInvalidState(
                accountId,
                userId,
                loadedState.persistedVersion(),
                loadedState.definitionGenerationId(),
                ConfigProperties.getInstance().getApiServerId(), runtimeServerSessionId, runtimeAccountSessions.get(accountId)
        );
        runtimeInitialLoadStates.put(accountId, repaired);
        return repaired;
        } catch (RuntimeException failure) {
            releaseRuntimeAccount(accountId);
            throw failure;
        }
    }

    /** 初期ロードと同じ非同期スレッドで、前の参加先が終了するまで短時間だけ待機する。 */
    private void acquireRuntimeAccount(UUID accountId) {
        if (!runtimeRepository.isConfigured()) throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException("Skill tree runtime is not configured");
        publishRuntimeHeartbeat();
        SkillTreeRuntimeRepository.AccountSession session = runtimeAccountSessions.computeIfAbsent(accountId, ignored -> SkillTreeRuntimeRepository.AccountSession.create());
        String generation = definitionGenerationId;
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        do {
            if (runtimeRepository.acquireAccount(ConfigProperties.getInstance().getApiServerId(), runtimeServerSessionId, accountId, session, generation)) {
                runtimeAccountDefinitionGenerations.put(accountId, generation);
                return;
            }
            try { Thread.sleep(100); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); break; }
        } while (System.nanoTime() < deadline);
        throw new IllegalStateException("Previous skill tree player session has not finished");
    }

    /** 退出保存後に処理権限を終了する。古い通知は終了したsessionだけを指し、新しい参加先へ影響しない。 */
    private void releaseRuntimeAccount(UUID accountId) {
        SkillTreeRuntimeRepository.AccountSession session = runtimeAccountSessions.remove(accountId);
        if (session == null) return;
        runtimeAccountDefinitionGenerations.remove(accountId);
        runtimeLastViews.remove(accountId);
        runtimeAcknowledgedViews.remove(accountId);
        JsonObject captured = new JsonObject();
        long sequence = runtimeViewSequences.getOrDefault(accountId, 0L) + 1;
        runtimeViewSequences.remove(accountId);
        CompletableFuture.runAsync(() -> {
            try { runtimeRepository.closeAccount(ConfigProperties.getInstance().getApiServerId(), runtimeServerSessionId, accountId, session, captured, sequence); }
            catch (RuntimeException ignored) { /* 終了を確認できない場合はlease期限で失効し、オフライン案は許可しない。 */ }
        });
    }

    /**
     * 全退出保存ACK後かつinventory解放前に、保存済み残高の最終viewと処理権限終了を確定する。
     * @param astPlayer 退出済みのデータ参照。Bukkitの現在位置をここから参照しない
     */
    public void finishRuntimeLogout(@NotNull AstPlayer astPlayer) {
        UUID accountId = astPlayer.getAccount().getUuid();
        RuntimeLogoutSnapshot snapshot = withPlayerStateLocks(accountId, () -> {
            SkillTreeRuntimeRepository.AccountSession session = runtimeAccountSessions.get(accountId);
            if (session == null) return null;
            JsonObject previous = runtimeLastViews.get(accountId);
            JsonObject location = previous == null ? new JsonObject() : previous.getAsJsonObject("location");
            JsonObject view = masterPublicationInProgress ? new JsonObject() : createRuntimePlayerDataView(astPlayer, location, false, false);
            return new RuntimeLogoutSnapshot(session, view, runtimeViewSequences.getOrDefault(accountId, 0L) + 1);
        });
        if (snapshot == null) return;
        pendingRuntimeLogouts.putIfAbsent(accountId, snapshot);
        retryPendingRuntimeLogout(accountId);
    }

    /**
     * 保存済みの最終viewと元のaccount sessionで、失敗した終了確認を再送します。
     * 古い起動sessionの確認を別の起動へ付け替えません。
     *
     * @param accountId 退出したaccount
     * @return 未確認の終了処理がなく、APIの終了応答を確認できた場合だけtrue
     */
    public boolean retryPendingRuntimeLogout(@NotNull UUID accountId) {
        RuntimeLogoutSnapshot snapshot = pendingRuntimeLogouts.get(accountId);
        if (snapshot == null) return !runtimeAccountSessions.containsKey(accountId);
        try {
            runtimeRepository.closeAccount(ConfigProperties.getInstance().getApiServerId(), runtimeServerSessionId,
                    accountId, snapshot.session(), snapshot.view(), snapshot.sequence());
        } catch (RuntimeException failure) {
            // 終了を確認できるまでsessionと最終viewを保持し、後続の退避確認で再試行する。
            return false;
        }
        if (pendingRuntimeLogouts.remove(accountId, snapshot)) {
            synchronized (this) {
                runtimeAccountSessions.remove(accountId, snapshot.session());
                runtimeAccountDefinitionGenerations.remove(accountId);
                runtimeLastViews.remove(accountId);
        runtimeAcknowledgedViews.remove(accountId);
                runtimeViewSequences.remove(accountId);
                discardAccountState(accountId);
            }
        }
        return true;
    }

    private record RuntimeLogoutSnapshot(SkillTreeRuntimeRepository.AccountSession session, JsonObject view, long sequence) { }

    /**
     * 初期ロード状態を公開します。未保存状態またはload時の保持状態は旧API値で上書きしません。
     * <p>
     * {@link AstPlayer} 登録前に呼び出すことで、初回ステータス計算が空のスキルツリー状態を参照しないようにします。
     *
     * @param state 反映するスキルツリー状態
     */
    public synchronized void applyInitialPlayerState(@NotNull SkillTreePlayerState state) {
        if (masterPublicationInProgress || !definitionGenerationId.equals(runtimeAccountDefinitionGenerations.get(state.accountId())))
            throw new io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeCompatibilityException("Definition changed during player admission");
        runtimeInitialLoadStates.remove(state.accountId(), state);
        loadingPlayerStates.remove(state.accountId());
        failedPlayerStateLoads.remove(state.accountId());
        releasedPlayerStates.remove(state.accountId());
        initialPlayerStatePublications.put(state.accountId(), state);
        if (retainedInitialPlayerStates.remove(state.accountId()) || dirtyPlayerStates.contains(state.accountId())) {
            derivedPlayerStates.remove(state.accountId());
            return;
        }
        playerStates.put(state.accountId(), state);
        playerStateEpochs.put(state.accountId(), UUID.randomUUID());
        acknowledgedPlayerStateRevisions.remove(state.accountId());
        playerStateRevisions.remove(state.accountId());
        if (state.persistedVersion() > 0) {
            persistedPlayerStateVersions.put(state.accountId(), state.persistedVersion());
        } else {
            persistedPlayerStateVersions.remove(state.accountId());
        }
        derivedPlayerStates.remove(state.accountId());
        if (state.definitionGenerationId() == null && state.unlockedNodeIds().isEmpty()) {
            SkillTreePlayerState bound = bindCurrentDefinitionGeneration(state);
            playerStates.put(state.accountId(), bound);
            pendingLegacyDefinitionGenerationMigrations.add(state.accountId());
            markDirty(bound);
        }
    }

    /** 未保存状態を初期ロードへ引き継ぎ、applyまでACK後の破棄を抑止します。 */
    private synchronized @Nullable SkillTreePlayerState retainInitialPlayerState(UUID accountId) {
        if (!dirtyPlayerStates.contains(accountId) && !retainedInitialPlayerStates.contains(accountId)) return null;
        retainedInitialPlayerStates.add(accountId);
        releasedPlayerStates.remove(accountId);
        SkillTreePlayerState current = playerStates.get(accountId);
        return current == null ? null : new SkillTreePlayerState(
            accountId, current.unlockedNodes(), current.persistedVersion(), current.definitionGenerationId());
    }

    /**
     * ログイン反映が中断された場合に、当該反映で公開したスキルツリー状態だけを破棄します。
     * 後続セッションが同じアカウントへ別の状態を反映済みの場合は削除しません。
     * 未保存状態は完全ACKまで保持し、その後に破棄します。
     *
     * @param state {@link #applyInitialPlayerState(SkillTreePlayerState)} へ渡した初期状態
     */
    public synchronized void discardInitialPlayerState(@NotNull SkillTreePlayerState state) {
        if (initialPlayerStatePublications.get(state.accountId()) != state) {
            if (runtimeInitialLoadStates.remove(state.accountId(), state)) releaseRuntimeAccount(state.accountId());
            return;
        }
        retainedInitialPlayerStates.remove(state.accountId());
        initialPlayerStatePublications.remove(state.accountId());
        releasedPlayerStates.add(state.accountId());
        if (dirtyPlayerStates.contains(state.accountId())) return;
        evictReleasedPlayerState(state.accountId());
    }

    /** 保存不能の復旧時に、指定 account の未保存スキルツリー状態と表示を保存せず破棄します。 */
    public synchronized void discardAccountState(@NotNull UUID accountId) {
        releaseRuntimeAccount(accountId);
        playerStates.remove(accountId);
        derivedPlayerStates.remove(accountId);
        dirtyPlayerStates.remove(accountId);
        loadingPlayerStates.remove(accountId);
        failedPlayerStateLoads.remove(accountId);
        dirtyPlayerStateDueAtMillis.remove(accountId);
        playerStateRevisions.remove(accountId);
        persistedPlayerStateVersions.remove(accountId);
        retainedInitialPlayerStates.remove(accountId);
        releasedPlayerStates.remove(accountId);
        acknowledgedPlayerStateRevisions.remove(accountId);
        playerStateEpochs.remove(accountId);
        initialPlayerStatePublications.remove(accountId);
        pendingRuntimeOperationReceipts.remove(accountId);
        pendingLegacyDefinitionGenerationMigrations.remove(accountId);
        returnLocations.remove(accountId);
        visualReadyAtMillis.remove(accountId);
        BossBar bossBar = loadingBossBars.remove(accountId);
        if (bossBar != null) {
            bossBar.removeAll();
        }
    }

    /** 保存済みかつ初期反映取消済みの状態を破棄します。serviceのmonitor内から呼びます。 */
    private void evictReleasedPlayerState(UUID accountId) {
        if (!releasedPlayerStates.remove(accountId)) return;
        releaseRuntimeAccount(accountId);
        playerStates.remove(accountId);
        initialPlayerStatePublications.remove(accountId);
        playerStateEpochs.remove(accountId);
        playerStateRevisions.remove(accountId);
        acknowledgedPlayerStateRevisions.remove(accountId);
        persistedPlayerStateVersions.remove(accountId);
        pendingRuntimeOperationReceipts.remove(accountId);
        pendingLegacyDefinitionGenerationMigrations.remove(accountId);
        derivedPlayerStates.remove(accountId);
    }

    /**
     * スキルツリー状態を通信待ちなしで利用できるかを返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return API ロードが完了している場合は true
     */
    public boolean isStateReady(@NotNull AstPlayer astPlayer) {
        UUID accountId = astPlayer.getAccount().getUuid();
        SkillTreePlayerState loaded = playerStates.get(accountId);
        return !masterPublicationInProgress && loaded != null
                && (loaded.definitionGenerationId() == null && loaded.unlockedNodeIds().isEmpty() || definitionGenerationId.equals(loaded.definitionGenerationId()))
                && runtimeAccountSessions.containsKey(accountId)
                && !loadingPlayerStates.contains(accountId)
                && !failedPlayerStateLoads.contains(accountId);
    }

    /**
     * 現在の定義で照合できる、保存済みの解放ノードを返します。主スレッドから呼び出してください。
     * @param player 対象プレイヤー
     * @return 解放済みノード。状態の読込または保存が完了していなければ空
     */
    public synchronized @NotNull List<UnlockedNode> committedUnlockedNodes(@NotNull AstPlayer player) {
        UUID accountId = player.getAccount().getUuid();
        if (!isStateReady(player) || dirtyPlayerStates.contains(accountId)) return List.of();
        return resolveUnlockedNodes(state(player).unlockedNodes());
    }

    /**
     * 確定済みの解放行を現在の定義と照合し、CP消費元を解決します。
     * @param rows 保存済み状態、またはローカルで確定した進行プリセットの解放行
     * @return 現在の定義が見つかった解放ノード
     */
    public synchronized @NotNull List<UnlockedNode> resolveUnlockedNodes(@NotNull List<SkillTreeUnlockedNode> rows) {
        List<UnlockedNode> unlockedNodes = new ArrayList<>();
        for (SkillTreeUnlockedNode row : rows) {
            SkillTreeNodeDefinition node = nodesById.get(row.nodeId());
            if (node != null) unlockedNodes.add(resolvedUnlockedNode(row, node));
        }
        return List.copyOf(unlockedNodes);
    }

    private void loadStateAsync(@NotNull UUID accountId) {
        if (!loadingPlayerStates.add(accountId)) {
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            SkillTreePlayerState loaded = null;
            RuntimeException failure = null;
            try {
                loaded = playerStateRepository.load(accountId, ConfigProperties.getInstance().getApiServerId(), runtimeServerSessionId, runtimeAccountSessions.get(accountId), definitionGenerationId);
                if (loaded.definitionGenerationId() == null && !loaded.unlockedNodeIds().isEmpty()
                        || loaded.definitionGenerationId() != null && !definitionGenerationId.equals(loaded.definitionGenerationId())) {
                    throw new IllegalStateException("Skill tree definition generation is incompatible");
                }
            } catch (RuntimeException e) {
                failure = e;
            }

            SkillTreePlayerState loadedState = loaded;
            RuntimeException loadFailure = failure;
            Bukkit.getScheduler().runTask(plugin, () -> {
                loadingPlayerStates.remove(accountId);
                if (loadFailure != null) {
                    failedPlayerStateLoads.add(accountId);
                    Logger.log(LogId.W_9002, accountId, loadFailure.getMessage());
                    return;
                }
                failedPlayerStateLoads.remove(accountId);
                if (!dirtyPlayerStates.contains(accountId)) {
                    playerStates.put(accountId, loadedState);
                    refreshDerivedState(accountId);
                    markViewerContextDirty(accountId);
                }
            });
        });
    }

    /**
     * ローカル変更の保存世代を進め、完全ACKまで未保存として保持します。
     * @param state キャッシュへ反映済みのアカウント状態
     */
    public synchronized void markDirty(@NotNull SkillTreePlayerState state) {
        playerStateEpochs.computeIfAbsent(state.accountId(), ignored -> UUID.randomUUID());
        dirtyPlayerStates.add(state.accountId());
        dirtyPlayerStateDueAtMillis.remove(state.accountId());
        playerStateRevisions.merge(state.accountId(), 1L, Long::sum);
    }

    /**
     * レベル由来ポイントの変化に合わせてスキルツリー効果と表示を再計算します。
     *
     * @param astPlayer 対象プレイヤー
     */
    public void refreshProgressDerivedState(@NotNull AstPlayer astPlayer) {
        SkillTreePlayerState state = state(astPlayer);
        Set<String> previousSkillIds = derivedState(astPlayer, state).unlockedSkillIds();
        DerivedPlayerState nextDerivedState = rebuildDerivedState(astPlayer, state);
        derivedPlayerStates.put(state.accountId(), nextDerivedState);
        Set<String> addedSkillIds = new LinkedHashSet<>(nextDerivedState.unlockedSkillIds());
        addedSkillIds.removeAll(previousSkillIds);
        Set<String> removedSkillIds = new LinkedHashSet<>(previousSkillIds);
        removedSkillIds.removeAll(nextDerivedState.unlockedSkillIds());
        refreshDerivedState(astPlayer, addedSkillIds, removedSkillIds, true);
        markViewerContextDirty(astPlayer.getBukkit());
    }

    /**
     * プリセットのノードを現在の定義と適用後の PP・CP 獲得量に照合します。
     * @return 解放行。条件またはポイントを満たせない場合は null
     */
    public synchronized @Nullable List<SkillTreeUnlockedNode> prepareProgressionPresetNodes(
            @NotNull AstPlayer player,
            @NotNull String classId,
            int playerLevel,
            @NotNull Map<String, Integer> classLevels,
            @NotNull List<Integer> nodeIds
    ) {
        if (!isStateReady(player) || pendingRuntimeOperationReceipts.containsKey(player.getAccount().getUuid())) {
            return null;
        }
        Set<String> seen = new LinkedHashSet<>();
        Map<String, Integer> classSpent = new HashMap<>();
        List<SkillTreeUnlockedNode> result = new ArrayList<>();
        int passiveBudget = earnedPassivePoints(playerLevel, player.getAccount().getHighestLevel());
        int passiveSpent = 0;
        for (int id : nodeIds) {
            String nodeId = Integer.toString(id);
            SkillTreeNodeDefinition node = nodesById.get(nodeId);
            if (node == null || !seen.add(nodeId) || node.unlockCondition().playerLevel() > playerLevel) {
                return null;
            }
            String required = node.unlockCondition().classId();
            if (required != null && (playerClassService == null
                    || !playerClassService.isClassOrAncestor(classId, required))) {
                return null;
            }
            String source = null;
            if (node.pointType() == SkillTreePointType.PASSIVE_POINT) {
                passiveSpent += node.pointCost();
                if (passiveSpent > passiveBudget) return null;
            } else if (node.pointCost() > 0) {
                source = required == null ? classId : required;
                int spent = classSpent.merge(source, node.pointCost(), Integer::sum);
                Integer presetClassLevel = classLevels.get(source);
                int classBudget = presetClassLevel == null
                        ? earnedClassPoints(player, source)
                        : earnedClassPoints(source, presetClassLevel);
                if (spent > classBudget) {
                    return null;
                }
            }
            String selectedStatus = node.statusChoice() == null ? null : node.statusChoice().options().getFirst().status().getId();
            result.add(new SkillTreeUnlockedNode(nodeId, source, selectedStatus));
        }
        SkillTreePlayerState proposed = new SkillTreePlayerState(player.getAccount().getUuid(), result);
        return playerStateValidationSnapshot.isStructurallyValid(proposed) ? List.copyOf(result) : null;
    }

    /**
     * 同一アカウントの保存ロック内で検証済みのノード構成を全置換します。
     * @param player 変更対象
     * @param nodes 反映する解放行
     */
    public synchronized void applyProgressionPresetNodes(
            @NotNull AstPlayer player, @NotNull List<SkillTreeUnlockedNode> nodes
    ) {
        SkillTreePlayerState previous = state(player);
        SkillTreePlayerState updated = new SkillTreePlayerState(previous.accountId(), nodes,
                previous.persistedVersion(), definitionGenerationId);
        playerStates.put(updated.accountId(), updated);
        markLegacyDefinitionGenerationMigration(updated.accountId(), previous.definitionGenerationId() == null);
        markDirty(updated);
    }

    /**
     * 進行プリセット適用失敗時に、習得ノードと保存差分を復元する処理を作ります。
     * @param player 対象プレイヤー。呼出元はアカウントの保存ロックを保持します
     * @return 習得ノードを復元する処理
     */
    public synchronized @NotNull Runnable captureProgressionPresetRollback(@NotNull AstPlayer player) {
        var checkpoint = captureMutationCheckpoint(player.getAccount().getUuid(), state(player));
        return () -> restoreMutationCheckpointLocked(checkpoint);
    }

    private @NotNull DerivedPlayerState derivedState(@NotNull AstPlayer astPlayer, @NotNull SkillTreePlayerState state) {
        return derivedPlayerStates.computeIfAbsent(state.accountId(), ignored -> rebuildDerivedState(astPlayer, state));
    }

    private @NotNull DerivedPlayerState rebuildDerivedState(@NotNull AstPlayer astPlayer, @Nullable SkillTreePlayerState state) {
        if (state == null) {
            return DerivedPlayerState.EMPTY;
        }
        Set<String> activeNodeIds = activeUnlockedNodeIds(astPlayer, state);
        Set<String> inactiveNodeIds = new LinkedHashSet<>(state.unlockedNodeIds());
        inactiveNodeIds.removeAll(activeNodeIds);
        Set<String> unlockedSkillIds = new LinkedHashSet<>();
        Map<StatusType, StatusBonusTotals> statusBonuses = new java.util.EnumMap<>(StatusType.class);
        for (String nodeId : activeNodeIds) {
            SkillTreeNodeDefinition node = nodesById.get(nodeId);
            if (node == null) {
                continue;
            }
            for (SkillTreeSkillEffect skill : node.skillEffects()) {
                if (!skill.skillId().isBlank()) {
                    unlockedSkillIds.add(skill.skillId());
                }
            }
            SkillTreeStatusChoice.Option selected = node.selectedOption(state.unlockedNode(nodeId));
            if (selected != null) {
                statusBonuses.merge(selected.status(), new StatusBonusTotals(node.statusChoice().value(), 0),
                        (current, added) -> new StatusBonusTotals(current.flat() + added.flat(), current.scalar()));
            }
            for (SkillTreeStatusEffect status : node.statusEffects()) {
                StatusBonusTotals current = statusBonuses.getOrDefault(status.statusType(), StatusBonusTotals.ZERO);
                statusBonuses.put(
                        status.statusType(),
                        status.modifierType() == StatusModifierType.SCALAR
                                ? new StatusBonusTotals(current.flat(), current.scalar() + status.value())
                                : new StatusBonusTotals(current.flat() + status.value(), current.scalar())
                );
            }
        }
        return new DerivedPlayerState(Set.copyOf(unlockedSkillIds), Map.copyOf(statusBonuses), Set.copyOf(inactiveNodeIds));
    }

    private @NotNull Set<String> activeUnlockedNodeIds(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreePlayerState state
    ) {
        return activeUnlockedNodeIds(astPlayer, state, knownUnlockedNodeIds(state));
    }

    private @NotNull Set<String> activeUnlockedNodeIds(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreePlayerState state,
            @NotNull Set<String> knownNodeIds
    ) {
        Set<String> activeNodeIds = new LinkedHashSet<>(knownNodeIds);

        List<String> passiveNodeIds = activeNodeIds.stream()
                .filter(nodeId -> nodesById.get(nodeId).pointType() == SkillTreePointType.PASSIVE_POINT)
                .sorted(this::compareNodeIdDescending)
                .toList();
        int passiveSpent = spentPassivePoints(activeNodeIds);
        int passiveBudget = earnedPassivePoints(astPlayer);
        for (String nodeId : passiveNodeIds) {
            if (passiveSpent <= passiveBudget) {
                break;
            }
            activeNodeIds.remove(nodeId);
            passiveSpent -= nodesById.get(nodeId).pointCost();
        }

        Map<String, List<String>> classNodeIds = new LinkedHashMap<>();
        Map<String, Integer> classSpent = new LinkedHashMap<>();
        for (String nodeId : knownNodeIds) {
            SkillTreeNodeDefinition node = nodesById.get(nodeId);
            if (node.pointType() != SkillTreePointType.CLASS_POINT || node.pointCost() <= 0) {
                continue;
            }
            String consumedClassId = resolvedConsumedClassId(state.unlockedNode(nodeId), node);
            if (consumedClassId == null) {
                activeNodeIds.remove(nodeId);
                continue;
            }
            classNodeIds.computeIfAbsent(consumedClassId, ignored -> new ArrayList<>()).add(nodeId);
            classSpent.merge(consumedClassId, node.pointCost(), Integer::sum);
        }
        for (Map.Entry<String, List<String>> entry : classNodeIds.entrySet()) {
            String classId = entry.getKey();
            int spent = classSpent.getOrDefault(classId, 0);
            int classBudget = earnedClassPoints(astPlayer, classId);
            List<String> descendingNodeIds = entry.getValue();
            descendingNodeIds.sort(this::compareNodeIdDescending);
            for (String nodeId : descendingNodeIds) {
                if (spent <= classBudget) {
                    break;
                }
                activeNodeIds.remove(nodeId);
                spent -= nodesById.get(nodeId).pointCost();
            }
        }

        activeNodeIds.removeIf(nodeId -> !isNodeUnlockConditionMet(astPlayer, nodesById.get(nodeId)));
        return activeNodeIds;
    }

    /**
     * API 状態に残る削除済み ID を除外し、現行ノードマスタに存在する解放済み ID だけを返します。
     *
     * @param state プレイヤーの永続化済み解放状態
     * @return 現行ノードマスタに存在する解放済み ID
     */
    private @NotNull Set<String> knownUnlockedNodeIds(@NotNull SkillTreePlayerState state) {
        Set<String> knownNodeIds = new LinkedHashSet<>();
        for (String nodeId : state.unlockedNodeIds()) {
            if (nodesById.containsKey(nodeId)) {
                knownNodeIds.add(nodeId);
            }
        }
        return knownNodeIds;
    }

    private int availablePoints(@NotNull AstPlayer astPlayer, @NotNull SkillTreePointType pointType) {
        return pointType == SkillTreePointType.CLASS_POINT
                ? availableClassPoints(astPlayer)
                : availablePassivePoints(astPlayer);
    }

    /**
     * 指定クラスのスキルツリー解放に使用できるCP残高を返します。
     *
     * @param astPlayer 対象プレイヤー
     * @param classId CP消費元クラスID
     * @return 指定クラスの未消費CP。残高が負数になる場合は0
     */
    public int availableClassPoints(@NotNull AstPlayer astPlayer, @NotNull String classId) {
        SkillTreePlayerState state = state(astPlayer);
        return Math.max(0, earnedClassPoints(astPlayer, classId) - spentClassPoints(state, classId));
    }

    /** 指定クラスの登録済み進行度に対する CP 獲得量を返します。未開放なら 0 です。 */
    private int earnedClassPoints(@NotNull AstPlayer astPlayer, @NotNull String classId) {
        var progress = astPlayer.findClassProgress(classId);
        return progress == null ? 0 : earnedClassPoints(progress.getClassId(), progress.getLevel());
    }

    /** 開放済みクラスのレベルに対する初期値込みの CP 獲得量を返します。 */
    private int earnedClassPoints(@NotNull String classId, int classLevel) {
        return (int) Math.min(Integer.MAX_VALUE, classLevelPoints(classId, classLevel)
                + publishedConfig.initialClassPoints());
    }

    /**
     * クラスのレベル上昇による CP 獲得量を返します。初期 CP は含みません。
     *
     * @param classId レベルが上がったクラスの ID
     * @param previousLevel 更新前のクラスレベル
     * @param updatedLevel 更新後のクラスレベル
     * @return レベル上昇で獲得した CP
     */
    public static int classPointsGained(@NotNull String classId, int previousLevel, int updatedLevel) {
        long gained = classLevelPoints(classId, updatedLevel) - classLevelPoints(classId, previousLevel);
        return (int) Math.clamp(gained, 0L, Integer.MAX_VALUE);
    }

    /** クラスを開放した Lv.1 からのレベル上昇で獲得した CP を返します。 */
    private static long classLevelPoints(@NotNull String classId, int classLevel) {
        int pointsPerLevel = MasterTagIds.Theme.ADVENTURER.equalsIgnoreCase(classId.trim()) ? 2 : 1;
        return levelsAboveInitial(classLevel) * pointsPerLevel;
    }

    /** アカウントの現在レベルと最高到達レベルに対する PP 獲得量を返します。 */
    private int earnedPassivePoints(@NotNull AstPlayer astPlayer) {
        var account = astPlayer.getAccount();
        return earnedPassivePoints(account.getLevel(), account.getHighestLevel());
    }

    /** 現在レベルと最高到達レベルの大きい方に対する初期値込みの PP 獲得量を返します。 */
    private int earnedPassivePoints(int playerLevel, int highestLevel) {
        return earnedPoints(Math.max(playerLevel, highestLevel), publishedConfig.initialPassivePoints());
    }

    /** 初期値とレベルによる獲得量を合計し、ポイントの int 上限に収めます。 */
    private static int earnedPoints(int level, int initialPoints) {
        return (int) Math.min(Integer.MAX_VALUE, levelsAboveInitial(level) + initialPoints);
    }

    /** 初期レベルを超えたレベル数を返します。 */
    private static long levelsAboveInitial(int level) {
        return Math.max(0L, (long) level - 1);
    }

    private int spentClassPoints(@NotNull SkillTreePlayerState state, @NotNull String classId) {
        String normalizedClassId = normalizeClassId(classId);
        int spent = 0;
        for (String nodeId : knownUnlockedNodeIds(state)) {
            SkillTreeNodeDefinition node = nodesById.get(nodeId);
            if (node.pointType() != SkillTreePointType.CLASS_POINT || node.pointCost() <= 0) {
                continue;
            }
            String consumedClassId = resolvedConsumedClassId(state.unlockedNode(nodeId), node);
            if (normalizedClassId.equals(consumedClassId)) {
                spent += node.pointCost();
            }
        }
        return spent;
    }

    private int spentPassivePoints(@NotNull Set<String> nodeIds) {
        int spent = 0;
        for (String nodeId : nodeIds) {
            SkillTreeNodeDefinition node = nodesById.get(nodeId);
            if (node == null || node.pointType() != SkillTreePointType.PASSIVE_POINT || node.pointCost() <= 0) {
                continue;
            }
            spent += node.pointCost();
        }
        return spent;
    }

    private @Nullable String resolvedConsumedClassId(
            @Nullable SkillTreeUnlockedNode unlockedNode,
            @NotNull SkillTreeNodeDefinition node
    ) {
        if (unlockedNode != null && unlockedNode.consumedClassId() != null) {
            return normalizeClassId(unlockedNode.consumedClassId());
        }
        return node.unlockCondition().hasClassCondition()
                ? normalizeClassId(node.unlockCondition().classId())
                : null;
    }

    /** 解放行と定義から、ガイドが使用するCP消費元を含むスナップショットを作ります。 */
    private @NotNull UnlockedNode resolvedUnlockedNode(
            @Nullable SkillTreeUnlockedNode row,
            @NotNull SkillTreeNodeDefinition node
    ) {
        String consumedClassId = node.pointType() == SkillTreePointType.CLASS_POINT
                ? resolvedConsumedClassId(row, node) : null;
        return new UnlockedNode(node, consumedClassId);
    }

    private @NotNull String normalizeClassId(@NotNull String classId) {
        return classId.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private boolean hasRequiredPoints(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node,
            @Nullable String consumedClassId
    ) {
        if (node.pointType() == SkillTreePointType.PASSIVE_POINT) {
            return consumedClassId == null && availablePassivePoints(astPlayer) >= node.pointCost();
        }

        String requiredClassId = node.unlockCondition().classId();
        String normalizedSource = consumedClassId == null ? null : normalizeClassId(consumedClassId);
        if (requiredClassId != null) {
            String normalizedRequired = normalizeClassId(requiredClassId);
            if (normalizedSource == null) {
                normalizedSource = normalizedRequired;
            }
            return normalizedRequired.equals(normalizedSource)
                    && availableClassPoints(astPlayer, normalizedRequired) >= node.pointCost();
        }
        if (node.pointCost() == 0) {
            // クラス共通の無料ノードは CP 残高や消費元の有無を問わない。
            return true;
        }
        return normalizedSource != null
                && availableClassPoints(astPlayer, normalizedSource) >= node.pointCost();
    }

    /** ノードの現在職・プレイヤーレベル条件が成立しているかを返します。 */
    public boolean isNodeUnlockConditionMet(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node
    ) {
        if (node.unlockCondition().hasPlayerLevelCondition()
                && astPlayer.getAccount().getLevel() < node.unlockCondition().playerLevel()) {
            return false;
        }
        String requiredClassId = node.unlockCondition().classId();
        return requiredClassId == null
                || playerClassService != null
                && playerClassService.matchesCurrentClassCondition(astPlayer, requiredClassId);
    }

    /**
     * 通常プレイヤーにノードを表示してよいかを返します。
     *
     * <p>CPノードは解放条件未達時に非表示とし、PPノードは条件表示のため表示を維持します。</p>
     */
    public boolean isNodeVisible(@NotNull AstPlayer astPlayer, @NotNull SkillTreeNodeDefinition node) {
        return node.pointType() == SkillTreePointType.PASSIVE_POINT
                || isNodeUnlockConditionMet(astPlayer, node);
    }

    /**
     * 指定ノードの強調ビームがプレイヤーに表示される条件を満たすかを返します。
     *
     * @param player 判定対象プレイヤー
     * @param node 判定対象ノード
     * @param position ノードのワールド位置
     * @return 強調ビームが表示対象なら {@code true}
     */
    public boolean isNodeBeaconVisible(
            @NotNull Player player,
            @NotNull SkillTreeNodeDefinition node,
            @NotNull SkillTreePosition position
    ) {
        Location location = position.toLocation();
        return location != null
                && visualizer != null
                && visualizer.isNodeBeaconVisible(player, node, location);
    }

    private int compareNodeIdDescending(@NotNull String left, @NotNull String right) {
        int numeric = Long.compare(nodeIdSortValue(right), nodeIdSortValue(left));
        return numeric != 0 ? numeric : right.compareTo(left);
    }

    private long nodeIdSortValue(@NotNull String nodeId) {
        return nodeIdSortValues.computeIfAbsent(nodeId, this::parseNodeIdSortValue);
    }

    private long parseNodeIdSortValue(@NotNull String nodeId) {
        StringBuilder digits = new StringBuilder(nodeId.length());
        for (int index = 0; index < nodeId.length(); index++) {
            char character = nodeId.charAt(index);
            if (Character.isDigit(character)) {
                digits.append(character);
            }
        }
        if (digits.isEmpty()) {
            return Long.MIN_VALUE;
        }
        try {
            return Long.parseLong(digits.toString());
        } catch (NumberFormatException ignored) {
            return Long.MAX_VALUE;
        }
    }

    private void markNodeStateChanged(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition changedNode,
            @NotNull Set<String> previousSkillIds,
            @NotNull Set<String> currentSkillIds
    ) {
        Set<String> addedSkillIds = new LinkedHashSet<>(currentSkillIds);
        addedSkillIds.removeAll(previousSkillIds);
        Set<String> removedSkillIds = new LinkedHashSet<>(previousSkillIds);
        removedSkillIds.removeAll(currentSkillIds);
        boolean statusAffected = changedNode.hasStatusEffect()
                || !addedSkillIds.isEmpty()
                || !removedSkillIds.isEmpty();
        refreshDerivedState(astPlayer, addedSkillIds, removedSkillIds, statusAffected);
        if (visualizer != null) {
            // point残高の変化は離れた未解放nodeのAVAILABLE状態にも影響するため全体更新にする。
            visualizer.markViewerDirty(astPlayer.getBukkit().getUniqueId());
        }
    }

    public @NotNull Set<String> affectedNodeIds(@NotNull String nodeId) {
        Set<String> affected = new LinkedHashSet<>();
        affected.add(nodeId);
        affected.addAll(adjacentNodeIds(nodeId));
        return affected;
    }

    private long availableRelockGold(@NotNull AstPlayer astPlayer) {
        if (inventoryService == null) {
            return 0L;
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        return inventoryService.getGoldAmount(accountId);
    }

    public void markViewerContextDirty(@NotNull Player player) {
        markRuntimePlayerContextChanged(player);
        if (visualizer != null) {
            visualizer.markViewerDirty(player.getUniqueId());
        }
    }

    /** Web操作の現在地確認に使うプレイヤー文脈世代を更新します。 */
    public void markRuntimePlayerContextChanged(@NotNull Player player) {
        runtimePlayerContextRevisions.merge(player.getUniqueId(), 1L, Long::sum);
    }

    /**
     * 移動による表示更新を、前回描画位置からの累積距離で要求します。
     * 軽量表示では微小移動でも近距離ラベルだけを更新します。回転だけのイベントは呼出元で除外します。
     * teleportや状態変更は {@link #markViewerContextDirty(Player)} を使用します。
     *
     * @param player 移動したviewer
     * @param current 移動イベントで確定した移動先
     */
    public void markViewerMoved(@NotNull Player player, @NotNull Location current) {
        markRuntimePlayerContextChanged(player);
        if (visualizer != null) {
            visualizer.markViewerMoved(player, current);
        }
    }

    /** chunk load/unload等で構造packetの再同期が必要になったことを通知します。 */
    public void markStructureDirty() {
        if (visualizer != null) {
            visualizer.markStructureDirty();
        }
    }

    /** 退出したviewerに紐づく一時表示状態を破棄します。 */
    public void removeViewerPresentation(@NotNull Player player) {
        if (visualizer != null) {
            visualizer.removeViewer(player.getUniqueId());
        }
    }

    /**
     * 指定プレイヤーのスキル使用許可ノード強調表示を設定します。
     * 設定はスキルツリー表示用のプロセス内状態だけへ保持します。
     *
     * @param player 表示設定を変更するプレイヤー
     * @param enabled 有効にする場合は {@code true}
     */
    public void setSkillNodeHighlightEnabled(@NotNull Player player, boolean enabled) {
        if (visualizer != null) {
            visualizer.setSkillNodeHighlightEnabled(player.getUniqueId(), enabled);
        }
    }

    /**
     * 指定プレイヤーのスキル使用許可ノード強調表示を反転します。
     *
     * @param player 表示設定を変更するプレイヤー
     * @return 反転後に有効なら {@code true}
     */
    public boolean toggleSkillNodeHighlight(@NotNull Player player) {
        boolean enabled = !isSkillNodeHighlightEnabled(player);
        setSkillNodeHighlightEnabled(player, enabled);
        return enabled;
    }

    /**
     * 指定プレイヤーのステータス絞り込み対象を設定します。
     * 空集合は絞り込みを解除します。設定はプロセス内状態だけへ保持します。
     *
     * @param player 表示設定を変更するプレイヤー
     * @param statusFilter 絞り込むステータス種別
     */
    public void setStatusFilter(@NotNull Player player, @NotNull Set<StatusType> statusFilter) {
        if (visualizer != null) {
            visualizer.setStatusFilter(player.getUniqueId(), statusFilter);
        }
    }

    /**
     * 指定プレイヤーに設定されたステータス絞り込み対象を返します。
     *
     * @param player 確認対象プレイヤー
     * @return 不変なステータス種別集合。絞り込みなしの場合は空集合
     */
    public @NotNull Set<StatusType> statusFilter(@NotNull Player player) {
        return visualizer == null ? Set.of() : visualizer.statusFilter(player.getUniqueId());
    }

    /**
     * 指定プレイヤーのスキル使用許可ノード強調表示が有効かを返します。
     *
     * @param player 確認対象プレイヤー
     * @return 有効なら {@code true}
     */
    public boolean isSkillNodeHighlightEnabled(@NotNull Player player) {
        return visualizer == null || visualizer.isSkillNodeHighlightEnabled(player.getUniqueId());
    }

    private void markViewerContextDirty(@NotNull UUID accountId) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null && accountId.equals(astPlayer.getAccount().getUuid())) {
                markViewerContextDirty(player);
                return;
            }
        }
    }

    private void markAllViewerContextsDirty() {
        if (visualizer == null) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            visualizer.markViewerDirty(player.getUniqueId());
        }
    }

    /**
     * 解放済みノードに紐づくスキル ID 一覧を返します。
     */
    public @NotNull Set<String> getUnlockedSkillIds(@NotNull AstPlayer astPlayer) {
        SkillTreePlayerState state = state(astPlayer);
        return derivedState(astPlayer, state).unlockedSkillIds();
    }

    /**
     * 解放済みノードから指定ステータスへの補正値を返します。
     */
    public double getStatusBonus(
        @NotNull AstPlayer astPlayer,
        @NotNull StatusType statusType,
        double baseValue
    ) {
        SkillTreePlayerState state = state(astPlayer);
        StatusBonusTotals totals = derivedState(astPlayer, state).statusBonuses()
                .getOrDefault(statusType, StatusBonusTotals.ZERO);
        return totals.flat() + (baseValue * totals.scalar());
    }

    public @NotNull CompletableFuture<SkillTreeMutationResult> unlockNodeAsync(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node
    ) {
        String consumedClassId = node.pointType() == SkillTreePointType.CLASS_POINT
                ? node.unlockCondition().classId()
                : null;
        if (requiresCpSourceSelection(node)) {
            return CompletableFuture.completedFuture(SkillTreeMutationResult.rejected());
        }
        return unlockNodeAsync(astPlayer, node, consumedClassId);
    }

    public @NotNull CompletableFuture<SkillTreeMutationResult> unlockNodeAsync(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node,
            @Nullable String consumedClassId
    ) {
        return unlockNodeAsync(astPlayer, node, consumedClassId, null);
    }

    /**
     * 選択した基本能力値と消費元を現在の定義で照合して解放します。
     * @param astPlayer 解放するプレイヤー
     * @param node 対象ノード
     * @param consumedClassId CPの消費元。PPの場合はnull
     * @param selectedStatus 選んだ基本能力値ID。固定ノードではnull
     * @return 保存成功後の変更結果。定義や選択値が不正な場合は拒否されます
     */
    public @NotNull CompletableFuture<SkillTreeMutationResult> unlockNodeAsync(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node,
            @Nullable String consumedClassId,
            @Nullable String selectedStatus
    ) {
        return unlockNodeAsync(astPlayer, node, consumedClassId, selectedStatus, null);
    }

    /** Web claim の世代・現在地文脈を保存lane内でも再検証して解放します。 */
    private @NotNull CompletableFuture<SkillTreeMutationResult> unlockNodeAsync(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node,
            @Nullable String consumedClassId,
            @Nullable String selectedStatus,
            @Nullable RuntimeMutationGuard runtimeGuard
    ) {
        InventoryService persistence = inventoryService;
        if (persistence == null) {
            return CompletableFuture.completedFuture(SkillTreeMutationResult.rejected());
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        return persistence.executeCriticalPlayerMutation(accountId, () -> withPlayerStateLocks(accountId, () -> {
            InventoryService.InventoryStateSnapshot inventoryBefore = persistence.snapshotState(accountId);
            SkillTreeMutationCheckpoint checkpoint = null;
            try {
                synchronized (this) {
                    if (masterPublicationInProgress || !isStateReady(astPlayer) || nodesById.get(node.nodeId()) != node) {
                        throw new IllegalStateException("Skill tree definition is not ready");
                    }
                    if (runtimeGuard != null && !matchesRuntimeMutationGuard(astPlayer, runtimeGuard)) {
                        throw new IllegalStateException("Skill tree runtime operation is stale.");
                    }
                    if (!canUnlockNode(astPlayer, node, consumedClassId)) {
                        throw new IllegalStateException("Skill tree node is no longer unlockable.");
                    }
                    SkillTreePlayerState state = state(astPlayer);
                    Set<String> previousSkillIds = derivedState(astPlayer, state).unlockedSkillIds();
                    checkpoint = captureMutationCheckpoint(accountId, state);
                    String normalizedSource = node.pointType() == SkillTreePointType.CLASS_POINT && consumedClassId != null
                            ? normalizeClassId(consumedClassId)
                            : null;
                    if (!applyNodeMutationLocked(persistence, accountId, state, node, "UNLOCK", normalizedSource, selectedStatus)) {
                        throw new IllegalStateException("Skill tree node is already unlocked or the status selection is invalid.");
                    }
                    boolean migrateLegacyState = state.definitionGenerationId() == null;
                    SkillTreePlayerState boundState = bindCurrentDefinitionGeneration(state);
                    playerStates.put(accountId, boundState);
                    markLegacyDefinitionGenerationMigration(accountId, migrateLegacyState);
                    registerPendingRuntimeOperation(astPlayer, runtimeGuard, boundState);
                    markDirty(boundState);
                    SkillTreeMutationCheckpoint committedCheckpoint = checkpoint;
                    return new InventorySaveCoordinator.CriticalMutation<>(
                        new SkillTreeMutationResult(true, previousSkillIds,
                                resolvedUnlockedNode(boundState.unlockedNode(node.nodeId()), node)),
                        () -> restoreMutationCheckpoint(committedCheckpoint, inventoryBefore, persistence)
                    );
                }
            } catch (RuntimeException | Error failure) {
                // validation failure happens before CriticalMutation is returned, so the coordinator
                // cannot invoke its rollback callback.
                if (checkpoint != null) restoreMutationCheckpoint(checkpoint, inventoryBefore, persistence);
                else if (inventoryBefore != null) persistence.restoreState(inventoryBefore);
                throw failure;
            }
        }));
    }

    public @NotNull CompletableFuture<SkillTreeMutationResult> relockNodeAsync(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node
    ) {
        return relockNodeAsync(astPlayer, node, null);
    }

    /** Web BATCHを一回のcritical snapshotへまとめ、途中失敗時は全node・Goldを復元します。 */
    private @NotNull CompletableFuture<BatchMutationResult> applyRuntimeBatchAsync(
            @NotNull AstPlayer astPlayer,
            @NotNull List<SkillTreeRuntimeRepository.Change> changes,
            @NotNull RuntimeMutationGuard runtimeGuard
    ) {
        InventoryService persistence = inventoryService;
        if (persistence == null || changes.isEmpty() || changes.size() > 512) {
            return CompletableFuture.failedFuture(new IllegalStateException("Invalid skill tree batch."));
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        return persistence.executeCriticalPlayerMutation(accountId, () -> withPlayerStateLocks(accountId, () -> {
            InventoryService.InventoryStateSnapshot inventoryBefore = persistence.snapshotState(accountId);
            SkillTreeMutationCheckpoint checkpoint = null;
            try {
                synchronized (this) {
                    if (masterPublicationInProgress || !isStateReady(astPlayer)
                            || !matchesRuntimeMutationGuard(astPlayer, runtimeGuard)) {
                        throw new IllegalStateException("Skill tree batch is stale.");
                    }
                    SkillTreePlayerState state = state(astPlayer);
                    Set<String> previousSkillIds = derivedState(astPlayer, state).unlockedSkillIds();
                    checkpoint = captureMutationCheckpoint(accountId, state);
                    List<UnlockedNode> unlockedNodes = new ArrayList<>();
                    List<SkillTreeNodeDefinition> changedNodes = new ArrayList<>();
                    Set<String> requestedNodeIds = new LinkedHashSet<>();
                    for (SkillTreeRuntimeRepository.Change change : changes) {
                        if (!requestedNodeIds.add(change.nodeId())) {
                            throw new IllegalStateException("Skill tree batch has duplicate node IDs.");
                        }
                        SkillTreeNodeDefinition node = nodesById.get(change.nodeId());
                        if (node == null || masterPublicationInProgress
                                || !runtimeGuard.definitionGenerationId().equals(definitionGenerationId)
                                || runtimePlayerContextRevisions.getOrDefault(astPlayer.getBukkit().getUniqueId(), 0L)
                                != runtimeGuard.playerContextRevision()) {
                            throw new IllegalStateException("Skill tree batch node is stale.");
                        }
                        changedNodes.add(node);
                        String action = change.action().trim().toUpperCase(java.util.Locale.ROOT);
                        if ("UNLOCK".equals(action)) {
                            if (requiresCpSourceSelection(node)
                                    && (change.sourceClassId() == null || change.sourceClassId().isBlank())) {
                                throw new IllegalStateException("Skill tree CP source is missing.");
                            }
                            if (!canUnlockNode(astPlayer, node, change.sourceClassId())) {
                                throw new IllegalStateException("Skill tree node is no longer unlockable.");
                            }
                            String source = node.pointType() == SkillTreePointType.CLASS_POINT && change.sourceClassId() != null
                                    ? normalizeClassId(change.sourceClassId()) : null;
                            if (!applyNodeMutationLocked(persistence, accountId, state, node, action, source, change.selectedStatus())) {
                                throw new IllegalStateException("Skill tree unlock failed.");
                            }
                            unlockedNodes.add(resolvedUnlockedNode(state.unlockedNode(node.nodeId()), node));
                        } else if ("RELOCK".equals(action)) {
                            if (!canRelockNode(astPlayer, node)) {
                                throw new IllegalStateException("Skill tree node cannot be relocked.");
                            }
                            if (!applyNodeMutationLocked(persistence, accountId, state, node, action, null, null)) {
                                throw new IllegalStateException("Skill tree relock failed.");
                            }
                        } else {
                            throw new IllegalStateException("Unsupported skill tree batch action.");
                        }
                    }
                    if (!runtimeGuard.definitionGenerationId().equals(definitionGenerationId)
                            || runtimePlayerContextRevisions.getOrDefault(astPlayer.getBukkit().getUniqueId(), 0L)
                            != runtimeGuard.playerContextRevision()) {
                        throw new IllegalStateException("Skill tree batch became stale.");
                    }
                    boolean migrateLegacyState = state.definitionGenerationId() == null;
                    SkillTreePlayerState boundState = bindCurrentDefinitionGeneration(state);
                    playerStates.put(accountId, boundState);
                    markLegacyDefinitionGenerationMigration(accountId, migrateLegacyState);
                    registerPendingRuntimeOperation(astPlayer, runtimeGuard, boundState);
                    markDirty(boundState);
                    SkillTreeMutationCheckpoint committedCheckpoint = checkpoint;
                    return new InventorySaveCoordinator.CriticalMutation<>(
                            new BatchMutationResult(previousSkillIds, List.copyOf(unlockedNodes), List.copyOf(changedNodes)),
                            () -> restoreMutationCheckpoint(committedCheckpoint, inventoryBefore, persistence));
                }
            } catch (RuntimeException | Error failure) {
                if (checkpoint != null) restoreMutationCheckpoint(checkpoint, inventoryBefore, persistence);
                else if (inventoryBefore != null) persistence.restoreState(inventoryBefore);
                throw failure;
            }
        }));
    }

    /** batch ACK後に派生効果を一回だけ再計算し、全UNLOCKのlistenerを通知します。 */
    private void acknowledgeRuntimeBatch(
            @NotNull AstPlayer astPlayer,
            @NotNull BatchMutationResult batch
    ) {
        withPlayerStateLocks(astPlayer.getAccount().getUuid(), () -> {
            acknowledgeRuntimeBatchLocked(astPlayer, batch);
            return null;
        });
    }

    /** インベントリ取得後に呼ぶ、サービス状態の同期処理。 */
    private synchronized void acknowledgeRuntimeBatchLocked(
            @NotNull AstPlayer astPlayer,
            @NotNull BatchMutationResult batch
    ) {
        SkillTreePlayerState state = playerStates.get(astPlayer.getAccount().getUuid());
        if (state == null) return;
        DerivedPlayerState next = rebuildDerivedState(astPlayer, state);
        derivedPlayerStates.put(state.accountId(), next);
        Set<String> added = new LinkedHashSet<>(next.unlockedSkillIds());
        added.removeAll(batch.previousSkillIds());
        Set<String> removed = new LinkedHashSet<>(batch.previousSkillIds());
        removed.removeAll(next.unlockedSkillIds());
        refreshDerivedState(astPlayer, added, removed, !added.isEmpty() || !removed.isEmpty()
                || batch.changedNodes().stream().anyMatch(SkillTreeNodeDefinition::hasStatusEffect));
        if (visualizer != null) visualizer.markViewerDirty(astPlayer.getBukkit().getUniqueId());
        for (UnlockedNode node : batch.unlockedNodes()) nodeUnlockListener.accept(astPlayer, node);
    }

    /** Web claim の世代・現在地文脈を保存lane内でも再検証して再ロックします。 */
    private @NotNull CompletableFuture<SkillTreeMutationResult> relockNodeAsync(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node,
            @Nullable RuntimeMutationGuard runtimeGuard
    ) {
        InventoryService persistence = inventoryService;
        if (persistence == null) {
            return CompletableFuture.completedFuture(SkillTreeMutationResult.rejected());
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        return persistence.executeCriticalPlayerMutation(accountId, () -> withPlayerStateLocks(accountId, () -> {
            InventoryService.InventoryStateSnapshot inventoryBefore = persistence.snapshotState(accountId);
            SkillTreeMutationCheckpoint checkpoint = null;
            try {
                synchronized (this) {
                    if (masterPublicationInProgress || !isStateReady(astPlayer) || nodesById.get(node.nodeId()) != node) {
                        throw new IllegalStateException("Skill tree definition is not ready");
                    }
                    if (runtimeGuard != null && !matchesRuntimeMutationGuard(astPlayer, runtimeGuard)) {
                        throw new IllegalStateException("Skill tree runtime operation is stale.");
                    }
                    if (!canRelockNode(astPlayer, node)) {
                        throw new IllegalStateException("Skill tree node cannot be relocked.");
                    }
                    SkillTreePlayerState state = state(astPlayer);
                    Set<String> previousSkillIds = derivedState(astPlayer, state).unlockedSkillIds();
                    checkpoint = captureMutationCheckpoint(accountId, state);
                    if (!applyNodeMutationLocked(persistence, accountId, state, node, "RELOCK", null, null)) {
                        throw new IllegalStateException("Skill tree node cannot be relocked.");
                    }
                    boolean migrateLegacyState = state.definitionGenerationId() == null;
                    SkillTreePlayerState boundState = bindCurrentDefinitionGeneration(state);
                    playerStates.put(accountId, boundState);
                    markLegacyDefinitionGenerationMigration(accountId, migrateLegacyState);
                    registerPendingRuntimeOperation(astPlayer, runtimeGuard, boundState);
                    markDirty(boundState);
                    SkillTreeMutationCheckpoint committedCheckpoint = checkpoint;
                    return new InventorySaveCoordinator.CriticalMutation<>(
                        new SkillTreeMutationResult(true, previousSkillIds, null),
                        () -> restoreMutationCheckpoint(committedCheckpoint, inventoryBefore, persistence)
                    );
                }
            } catch (RuntimeException | Error failure) {
                if (checkpoint != null) restoreMutationCheckpoint(checkpoint, inventoryBefore, persistence);
                else if (inventoryBefore != null) persistence.restoreState(inventoryBefore);
                throw failure;
            }
        }));
    }

    /**
     * SQL ACK 後、inventory、SkillTreeの順で同期して派生効果と表示を反映します。
     * Bukkit メインスレッドから呼び出してください。
     * @param astPlayer 対象プレイヤー
     * @param node 変更したノード
     * @param mutation 保存が確定した変更結果
     * @param notifyUnlockListener 解放通知を行う場合true
     */
    public void acknowledgeCommittedNodeMutation(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node,
            @NotNull SkillTreeMutationResult mutation,
            boolean notifyUnlockListener
    ) {
        withPlayerStateLocks(astPlayer.getAccount().getUuid(), () -> {
            acknowledgeCommittedNodeMutationLocked(astPlayer, node, mutation, notifyUnlockListener);
            return null;
        });
    }

    /** インベントリ取得後に呼ぶ、サービス状態の同期処理。 */
    private synchronized void acknowledgeCommittedNodeMutationLocked(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node,
            @NotNull SkillTreeMutationResult mutation,
            boolean notifyUnlockListener
    ) {
        if (!mutation.changed()) {
            return;
        }
        SkillTreePlayerState state = playerStates.get(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        DerivedPlayerState next = rebuildDerivedState(astPlayer, state);
        derivedPlayerStates.put(state.accountId(), next);
        markNodeStateChanged(astPlayer, node, mutation.previousSkillIds(), next.unlockedSkillIds());
        if (notifyUnlockListener && mutation.unlockedNode() != null) {
            nodeUnlockListener.accept(astPlayer, mutation.unlockedNode());
        }
    }

    /** 現在公開中の定義世代を、確定予定の状態へだけ関連付けます。 */
    private @NotNull SkillTreePlayerState bindCurrentDefinitionGeneration(@NotNull SkillTreePlayerState state) {
        if (definitionGenerationId.isBlank()) {
            throw new IllegalStateException("Skill tree definition generation is not ready.");
        }
        return new SkillTreePlayerState(
                state.accountId(), state.unlockedNodes(), state.persistedVersion(), definitionGenerationId
        );
    }

    /** 既存の単発・Web batchで共有する、検証済みノード変更とGold消費の最小状態変更です。 */
    private boolean applyNodeMutationLocked(
            @NotNull InventoryService persistence,
            @NotNull UUID accountId,
            @NotNull SkillTreePlayerState state,
            @NotNull SkillTreeNodeDefinition node,
            @NotNull String action,
            @Nullable String consumedClassId,
            @Nullable String selectedStatus
    ) {
        if ("UNLOCK".equals(action)) {
            if (!node.acceptsStatusSelection(selectedStatus)) {
                return false;
            }
            String source = node.pointType() == SkillTreePointType.CLASS_POINT
                    ? consumedClassId != null ? consumedClassId : node.unlockCondition().classId() : null;
            return state.unlock(node.nodeId(), source == null ? null : normalizeClassId(source), selectedStatus);
        }
        return "RELOCK".equals(action)
                && persistence.consumeGold(accountId, RELOCK_GOLD_COST)
                && state.relock(node.nodeId());
    }

    /** 初回legacy bindだけを保存ACKまで保持します。 */
    private void markLegacyDefinitionGenerationMigration(@NotNull UUID accountId, boolean migrateLegacyState) {
        if (migrateLegacyState) {
            pendingLegacyDefinitionGenerationMigrations.add(accountId);
        }
    }

    /** 保存laneでBukkit APIへ触れずに照合できる、Web操作受付時点の安全境界です。 */
    private boolean matchesRuntimeMutationGuard(
            @NotNull AstPlayer astPlayer,
            @NotNull RuntimeMutationGuard guard
    ) {
        SkillTreePlayerState current = playerStates.get(guard.accountId());
        return current != null
                && guard.accountId().equals(astPlayer.getAccount().getUuid())
                && guard.definitionGenerationId().equals(definitionGenerationId)
                && current.persistedVersion() == guard.expectedPlayerStateVersion()
                && !dirtyPlayerStates.contains(guard.accountId())
                && runtimePlayerContextRevisions.getOrDefault(astPlayer.getBukkit().getUniqueId(), 0L)
                == guard.playerContextRevision()
                && guard.expectedEvaluationFingerprint() != null
                && guard.expectedEvaluationFingerprint().equals(createRuntimeEvaluationFingerprint(astPlayer, current));
    }

    /** APPLIED を状態更新と同じ player-state snapshot transaction に同梱するためのreceiptを登録します。 */
    private void registerPendingRuntimeOperation(
            @NotNull AstPlayer astPlayer,
            @Nullable RuntimeMutationGuard guard,
            @NotNull SkillTreePlayerState finalState
    ) {
        if (guard == null || guard.operationId() == null) {
            return;
        }
        pendingRuntimeOperationReceipts.put(guard.accountId(), new PendingRuntimeOperationReceipt(
                guard.operationId(),
                guard.serverId(),
                runtimeServerSessionId,
                guard.leaseToken(),
                definitionGenerationId,
                Math.addExact(finalState.persistedVersion(), 1),
                createRuntimeEvaluationFingerprint(astPlayer, finalState)
        ));
    }

    private @NotNull SkillTreeMutationCheckpoint captureMutationCheckpoint(
            @NotNull UUID accountId,
            @NotNull SkillTreePlayerState state
    ) {
        return new SkillTreeMutationCheckpoint(
            new SkillTreePlayerState(accountId, state.unlockedNodes(), state.persistedVersion(), state.definitionGenerationId()),
            derivedPlayerStates.get(accountId),
            dirtyPlayerStates.contains(accountId),
            dirtyPlayerStateDueAtMillis.get(accountId),
            playerStateRevisions.get(accountId),
            persistedPlayerStateVersions.get(accountId),
            acknowledgedPlayerStateRevisions.get(accountId),
            playerStateEpochs.get(accountId),
            pendingRuntimeOperationReceipts.get(accountId),
            pendingLegacyDefinitionGenerationMigrations.contains(accountId)
        );
    }

    private void restoreMutationCheckpoint(
            @NotNull SkillTreeMutationCheckpoint checkpoint,
            @Nullable InventoryService.InventoryStateSnapshot inventoryBefore,
            @NotNull InventoryService persistence
    ) {
        withPlayerStateLocks(checkpoint.state().accountId(), () -> {
            restoreMutationCheckpointLocked(checkpoint);
            if (inventoryBefore != null) persistence.restoreState(inventoryBefore);
            return null;
        });
    }

    /** インベントリ取得後に呼ぶ、サービス状態の同期処理。 */
    private synchronized void restoreMutationCheckpointLocked(
            @NotNull SkillTreeMutationCheckpoint checkpoint
    ) {
        UUID accountId = checkpoint.state().accountId();
        playerStates.put(accountId, checkpoint.state());
        restoreMapValue(derivedPlayerStates, accountId, checkpoint.derivedState());
        restoreSetValue(dirtyPlayerStates, accountId, checkpoint.dirty());
        restoreMapValue(dirtyPlayerStateDueAtMillis, accountId, checkpoint.dueAtMillis());
        restoreMapValue(playerStateRevisions, accountId, checkpoint.revision());
        restoreMapValue(persistedPlayerStateVersions, accountId, checkpoint.persistedVersion());
        restoreMapValue(acknowledgedPlayerStateRevisions, accountId, checkpoint.acknowledgedRevision());
        restoreMapValue(playerStateEpochs, accountId, checkpoint.epoch());
        restoreMapValue(pendingRuntimeOperationReceipts, accountId, checkpoint.pendingRuntimeOperationReceipt());
        restoreSetValue(
                pendingLegacyDefinitionGenerationMigrations,
                accountId,
                checkpoint.legacyDefinitionGenerationMigrationPending());
    }

    private static <K, V> void restoreMapValue(@NotNull Map<K, V> map, @NotNull K key, @Nullable V value) {
        if (value == null) map.remove(key);
        else map.put(key, value);
    }

    private static <T> void restoreSetValue(@NotNull Set<T> set, @NotNull T value, boolean present) {
        if (present) set.add(value);
        else set.remove(value);
    }

    public boolean canRelockNode(@NotNull AstPlayer astPlayer, @NotNull SkillTreeNodeDefinition node) {
        SkillTreePlayerState state = state(astPlayer);
        return canRelockNode(state, node, knownUnlockedNodeIds(state), isNodeUnlockConditionMet(astPlayer, node));
    }

    private boolean canRelockNode(
            @NotNull SkillTreePlayerState state,
            @NotNull SkillTreeNodeDefinition node,
            @NotNull Set<String> knownUnlockedNodeIds,
            boolean conditionMet
    ) {
        if (!state.isUnlocked(node.nodeId()) || !conditionMet) {
            return false;
        }

        Set<String> remainingUnlocked = new LinkedHashSet<>(knownUnlockedNodeIds);
        remainingUnlocked.remove(node.nodeId());
        if (remainingUnlocked.isEmpty()) {
            return true;
        }

        if (!remainingUnlocked.contains(rootNodeId)) {
            return false;
        }

        Set<String> reachableUnlocked = new LinkedHashSet<>();
        java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>(List.of(rootNodeId));
        Set<String> visitedNodeIds = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            String currentNodeId = queue.removeFirst();
            if (!visitedNodeIds.add(currentNodeId)) {
                continue;
            }
            SkillTreeNodeDefinition current = nodesById.get(currentNodeId);
            if (current == null || !remainingUnlocked.contains(current.nodeId())) {
                continue;
            }
            reachableUnlocked.add(current.nodeId());
            for (String adjacentNodeId : adjacentNodeIds(currentNodeId)) {
                SkillTreeNodeDefinition adjacent = nodesById.get(adjacentNodeId);
                if (adjacent != null && remainingUnlocked.contains(adjacent.nodeId())) {
                    queue.addLast(adjacentNodeId);
                }
            }
        }
        return reachableUnlocked.containsAll(remainingUnlocked);
    }

    /**
     * プレイヤー視線上で最も入口距離が近いスキルツリー位置を返します。
     *
     * @param player 判定対象プレイヤー
     * @return 命中したスキルツリー位置
     */
    @NotNull
    public Optional<SkillTreePosition> findTargetedPosition(@NotNull Player player) {
        return findTargetedPositionHit(player).map(SkillTreePositionHit::position);
    }

    /**
     * プレイヤー視線上で最も入口距離が近いスキルツリー位置を返します。
     * 候補解決だけを行い、ノード状態や表示状態を変更しません。
     *
     * @param player 判定対象プレイヤー
     * @return 命中したスキルツリー位置と入口距離
     */
    @NotNull
    public Optional<SkillTreePositionHit> findTargetedPositionHit(@NotNull Player player) {
        Location eye = player.getEyeLocation();
        PlayerInteractionRayTrace ray = PlayerInteractionRayTrace.create(
                eye.toVector(),
                eye.getDirection(),
                TARGET_DISTANCE
        );
        if (ray == null) {
            return Optional.empty();
        }

        return findTargetedPositionHit(player, ray);
    }

    /**
     * 入力イベントが直接示すノード hitbox を優先し、視線上のスキルツリー位置を返します。
     * 有効な Interaction entity に紐づく表示中のノードは、イベント自体を命中根拠として解決します。
     * entity が無効、位置が未登録、またはノードが非表示の場合は、視線上の表示中ノードを判定します。
     * スキルツリーはバリア等の遮蔽ブロック越しに操作するため、遮蔽距離では候補を除外しません。
     *
     * @param snapshot 判定対象の入力 snapshot
     * @return 命中したスキルツリー位置と入口距離
     */
    @NotNull
    public Optional<SkillTreePositionHit> findTargetedPositionHit(
            @NotNull PlayerInteractionSnapshot snapshot
    ) {
        Entity targetEntity = snapshot.targetEntity();
        if (targetEntity instanceof Interaction
                && targetEntity.isValid()
                && targetEntity.getScoreboardTags().contains(NODE_INTERACTION_TAG)) {
            String nodeId = targetEntity.getPersistentDataContainer().get(
                    nodeInteractionKey,
                    PersistentDataType.STRING
            );
            SkillTreePosition position = nodeId == null ? null : positionsByNodeId.get(nodeId);
            if (position == null || !isNodeVisibleToPlayer(snapshot.player(), nodeId)) {
                return findTargetedPositionHit(snapshot.player(), snapshot.ray());
            }
            Double hitDistance = snapshot.hitDistance(targetEntity);
            if (hitDistance == null) {
                hitDistance = Math.min(
                        snapshot.ray().maxDistance(),
                        snapshot.rayOrigin().distance(targetEntity.getBoundingBox().getCenter())
                );
            }
            return Optional.of(new SkillTreePositionHit(position, hitDistance));
        }

        return findTargetedPositionHit(snapshot.player(), snapshot.ray());
    }

    /**
     * 左クリック対象となる、表示中のノード強調ビームを視線から解決します。
     * 通常ノードの解放・解除対象とは異なり、本人に実際に表示されるビームだけを候補にします。
     *
     * @param snapshot 判定対象の入力snapshot
     * @return 命中した強調ビームのノード位置と入口距離
     */
    @NotNull
    public Optional<SkillTreePositionHit> findTargetedBeaconPositionHit(
            @NotNull PlayerInteractionSnapshot snapshot
    ) {
        PlayerInteractionRayTrace beaconRay = PlayerInteractionRayTrace.create(
                snapshot.rayOrigin(),
                snapshot.ray().direction(),
                NODE_BEACON_TARGET_DISTANCE
        );
        return beaconRay == null
                ? Optional.empty()
                : findTargetedBeaconPositionHit(snapshot.player(), beaconRay);
    }

    /**
     * 視線上で最も入口距離が近い、表示中のノード強調ビームを返します。
     *
     * @param player 判定対象プレイヤー
     * @param ray 視線ray
     * @return 命中した強調ビームのノード位置と入口距離
     */
    @NotNull
    private Optional<SkillTreePositionHit> findTargetedBeaconPositionHit(
            @NotNull Player player,
            @NotNull PlayerInteractionRayTrace ray
    ) {
        SkillTreePositionHit nearest = null;
        Location playerLocation = player.getLocation();
        for (SkillTreePosition position : positionsByNodeId.values()) {
            SkillTreeNodeDefinition node = nodesById.get(position.nodeId());
            Location location = position.toLocation();
            if (node == null || location == null || location.getWorld() != player.getWorld()
                    || !isNodeBeaconVisible(player, node, position)) {
                continue;
            }
            double deltaX = playerLocation.getX() - location.getX();
            double deltaZ = playerLocation.getZ() - location.getZ();
            if (!SkillTreeVisualizer.isNodeBeaconClickable(Math.sqrt(deltaX * deltaX + deltaZ * deltaZ))) {
                continue;
            }
            BoundingBox beaconHitbox = SkillTreeVisualizer.nodeBeaconHitbox(location);
            Double hitDistance = ray.aabbEntryDistance(beaconHitbox);
            if (hitDistance == null || (nearest != null
                    && (hitDistance > nearest.hitDistance()
                    || (Double.compare(hitDistance, nearest.hitDistance()) == 0
                    && position.nodeId().compareTo(nearest.position().nodeId()) >= 0)))) {
                continue;
            }
            nearest = new SkillTreePositionHit(position, hitDistance);
        }
        return Optional.ofNullable(nearest);
    }

    private Optional<SkillTreePositionHit> findTargetedPositionHit(
            @NotNull Player player,
            @NotNull PlayerInteractionRayTrace ray
    ) {

        SkillTreePositionHit nearest = null;
        for (SkillTreePosition position : positionsByNodeId.values()) {
            if (!isNodeVisibleToPlayer(player, position.nodeId())) {
                continue;
            }
            Location location = position.toLocation();
            if (location == null || location.getWorld() != player.getWorld()) {
                continue;
            }
            Location center = location.clone().add(0.0D, 0.6D, 0.0D);
            Double hitDistance = ray.sphereEntryDistance(center.toVector(), TARGET_RADIUS);
            if (hitDistance == null || (nearest != null
                    && (hitDistance > nearest.hitDistance()
                    || (Double.compare(hitDistance, nearest.hitDistance()) == 0
                    && position.nodeId().compareTo(nearest.position().nodeId()) >= 0)))) {
                continue;
            }
            nearest = new SkillTreePositionHit(position, hitDistance);
        }
        return Optional.ofNullable(nearest);
    }

    private boolean isNodeVisibleToPlayer(@NotNull Player player, @NotNull String nodeId) {
        SkillTreeNodeDefinition node = nodesById.get(nodeId);
        if (node == null) {
            return true;
        }
        if (!node.unlockCondition().hasClassCondition()
                && !node.unlockCondition().hasPlayerLevelCondition()) {
            return true;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        // PPノードは表示するが、条件未達中は解放・解除の入力対象にしない。
        return astPlayer != null && isNodeUnlockConditionMet(astPlayer, node);
    }

    /**
     * ノード hitbox に対応する nodeId を保存します。
     *
     * @param interaction 対象の Interaction entity
     * @param nodeId 対応する nodeId
     */
    void tagNodeInteraction(@NotNull Interaction interaction, @NotNull String nodeId) {
        interaction.getPersistentDataContainer().set(
                nodeInteractionKey,
                PersistentDataType.STRING,
                nodeId
        );
    }

    @NotNull
    public Optional<SkillTreeNodeDefinition> findTargetedNode(@NotNull Player player) {
        return findTargetedPosition(player).map(position -> nodesById.get(position.nodeId()));
    }

    /**
     * スキルツリー表示中に使う一時的なプレイヤー表示状態を解除します。
     *
     * @param player 表示状態を解除するプレイヤー
     */
    public void clearPlayerPresentation(@NotNull Player player) {
        markRuntimePlayerContextChanged(player);
        visualReadyAtMillis.remove(player.getUniqueId());
        stopLoadingPresentation(player);
    }

    private void tickPlayerFeedbacks() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isPlayerModeSkillTree(player)) {
                boolean becameReady = updateLoadingPresentation(player);
                if (becameReady) {
                    markViewerContextDirty(player);
                }
            } else {
                visualReadyAtMillis.remove(player.getUniqueId());
                stopLoadingPresentation(player);
            }
        }
    }

    /**
     * 固定されたスキルツリー表示距離を返します。
     *
     * @return 表示距離27ブロック
     */
    public int viewDistance() {
        return DEFAULT_VIEW_DISTANCE;
    }

    /**
     * ノード表示テキストの詳細段階を返します。軽量表示では半径10m以内だけラベルを表示します。
     *
     * @param player 表示対象プレイヤー
     * @param nodeLocation ノード位置
     * @return 距離に応じたテキスト段階
     */
    public @NotNull NodeLabelDetail nodeLabelDetail(@NotNull Player player, @Nullable Location nodeLocation) {
        return nodeLabelDetail(player.getLocation(), nodeLocation, isLightweightDisplayEnabled(player.getUniqueId()));
    }

    /**
     * 保存済みの軽量表示設定を読み、描画周期内で共有する値を返します。API I/O は行いません。
     *
     * @param viewerId 表示対象プレイヤーのUUID
     * @return 軽量表示が有効な場合は {@code true}
     */
    boolean isLightweightDisplayEnabled(@NotNull UUID viewerId) {
        return playerSettingService != null && playerSettingService.isSkillTreeCompactDisplayEnabled(viewerId);
    }

    /**
     * 取得済みの位置と設定からラベル段階を判定し、ノードごとの位置取得・設定参照を避けます。
     *
     * @param viewerLocation 描画周期開始時のプレイヤー位置
     * @param nodeLocation ノード基準位置。未解決または別ワールドなら非表示
     * @param lightweightDisplay 軽量表示が有効な場合は {@code true}
     * @return 距離と設定に対応するラベル段階
     */
    static @NotNull NodeLabelDetail nodeLabelDetail(
            @NotNull Location viewerLocation,
            @Nullable Location nodeLocation,
            boolean lightweightDisplay
    ) {
        if (nodeLocation == null || nodeLocation.getWorld() == null || viewerLocation.getWorld() != nodeLocation.getWorld()) {
            return NodeLabelDetail.HIDDEN;
        }
        double distanceSquared = viewerLocation.distanceSquared(nodeLocation);
        if (lightweightDisplay) {
            return distanceSquared <= LIGHTWEIGHT_LABEL_DISTANCE * LIGHTWEIGHT_LABEL_DISTANCE
                    ? NodeLabelDetail.SIMPLE : NodeLabelDetail.HIDDEN;
        }
        double detailedThreshold = Math.min(DETAILED_LABEL_DISTANCE, DEFAULT_VIEW_DISTANCE);
        if (distanceSquared <= detailedThreshold * detailedThreshold) {
            return NodeLabelDetail.DETAILED;
        }
        double compactThreshold = Math.min(COMPACT_LABEL_DISTANCE, DEFAULT_VIEW_DISTANCE);
        if (distanceSquared <= compactThreshold * compactThreshold) {
            return NodeLabelDetail.COMPACT;
        }
        return NodeLabelDetail.HIDDEN;
    }

    /**
     * ノードのワールド表示用アイテムを返します。
     *
     * @param node 表示対象ノード
     * @param unlocked 解放済み表示にする場合は {@code true}
     * @return キャッシュ済み、または生成したノード表示用アイテム
     */
    @NotNull
    public ItemStack createNodeDisplayItem(@NotNull SkillTreeNodeDefinition node, boolean unlocked) {
        ItemStack cached = unlocked ? unlockedNodeDisplayItems.get(node.nodeId()) : lockedNodeDisplayItems.get(node.nodeId());
        return cached == null ? createCachedNodeDisplayItem(node, unlocked) : cached.clone();
    }

    /**
     * スキルツリーのワールド表示用ラベルを組み立てます。
     *
     * @param node 表示対象ノード定義
     * @param unlocked 解放済み表示にする場合は {@code true}
     * @return ノード名と詳細行を含むラベル
     */
    @NotNull
    public Component nodeFieldLabel(@NotNull SkillTreeNodeDefinition node, boolean unlocked) {
        return nodeFieldLabel(node, unlocked ? NodePresentationState.UNLOCKED : canUnlockWithoutState(node) ? NodePresentationState.AVAILABLE : NodePresentationState.BLOCKED);
    }

    @NotNull
    public Component nodeFieldLabel(@NotNull SkillTreeNodeDefinition node, @NotNull NodePresentationState presentationState) {
        return nodeFieldLabel(node, presentationState, NodeLabelDetail.DETAILED);
    }

    /**
     * スキルツリーノードのワールド表示用ラベルを返します。
     *
     * @param node 表示対象ノード
     * @param presentationState 解放状態
     * @param labelDetail 表示情報量
     * @return ラベル
     */
    @NotNull
    public Component nodeFieldLabel(
            @NotNull SkillTreeNodeDefinition node,
            @NotNull NodePresentationState presentationState,
            @NotNull NodeLabelDetail labelDetail
    ) {
        return switch (presentationState) {
            case BLOCKED -> blockedNodeFieldLabels.getOrDefault(node.nodeId(), NodeLabelSet.EMPTY).component(labelDetail);
            case CONDITION_BLOCKED -> conditionBlockedNodeFieldLabels
                    .getOrDefault(node.nodeId(), NodeLabelSet.EMPTY)
                    .component(labelDetail);
            case AVAILABLE -> availableNodeFieldLabels.getOrDefault(node.nodeId(), NodeLabelSet.EMPTY).component(labelDetail);
            case UNLOCKED -> unlockedNodeFieldLabels.getOrDefault(node.nodeId(), NodeLabelSet.EMPTY).component(labelDetail);
            case INACTIVE -> inactiveNodeFieldLabels.getOrDefault(node.nodeId(), NodeLabelSet.EMPTY).component(labelDetail);
            case INACTIVE_CONDITION -> inactiveConditionNodeFieldLabels
                    .getOrDefault(node.nodeId(), NodeLabelSet.EMPTY)
                    .component(labelDetail);
        };
    }

    public int edgeState(@NotNull Player player, @NotNull SkillTreeEdge edge) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer == null) {
            return 0;
        }
        SkillTreeNodeDefinition left = nodesById.get(edge.sourceNodeId());
        SkillTreeNodeDefinition right = nodesById.get(edge.targetNodeId());
        SkillTreePlayerState state = state(astPlayer);
        Set<String> activeNodeIds = activeUnlockedNodeIds(astPlayer, state);
        boolean leftUnlocked = left != null && activeNodeIds.contains(left.nodeId());
        boolean rightUnlocked = right != null && activeNodeIds.contains(right.nodeId());
        if (leftUnlocked && rightUnlocked) {
            return 2;
        }
        if (leftUnlocked || rightUnlocked) {
            return 1;
        }
        return 0;
    }

    public void saveDirty() {
        InventoryService persistence = inventoryService;
        if (persistence == null) {
            return;
        }
        List.copyOf(dirtyPlayerStates).forEach(persistence::queueLocalPlayerSave);
    }

    /**
     * dirty なスキルツリー状態を非同期で API へ保存します。
     * <p>
     * Bukkit API には触れず、メインスレッドでは保存対象のスナップショット作成だけを行います。
     */
    public void saveDirtyAsync() {
        saveDirty();
    }

    /**
     * 現在のローカル確定済み解放状態を player-state section として返します。
     * 呼出元は account の state lock を保持している必要があります。
     *
     * @param accountId 対象アカウントID
     * @return dirty state がない場合は {@code null}
     */
    public synchronized @Nullable PlayerStateSection snapshotPlayerState(@NotNull UUID accountId) {
        if (!dirtyPlayerStates.contains(accountId)) {
            return null;
        }
        SkillTreePlayerState state = playerStates.get(accountId);
        if (state == null) {
            return null;
        }
        long capturedRevision = playerStateRevisions.getOrDefault(accountId, 0L);
        JsonObject payload = new JsonObject();
        payload.addProperty("accountId", accountId.toString());
        payload.addProperty("clientRevision", capturedRevision);
        Integer expectedVersion = persistedPlayerStateVersions.get(accountId);
        payload.add("expectedVersion", expectedVersion == null
            ? com.google.gson.JsonNull.INSTANCE
            : new com.google.gson.JsonPrimitive(expectedVersion));
        long targetVersion = (expectedVersion == null ? 0 : expectedVersion)
            + capturedRevision - acknowledgedPlayerStateRevisions.getOrDefault(accountId, 0L);
        payload.addProperty("targetVersion", targetVersion);
        if (state.definitionGenerationId() == null) {
            payload.add("definitionGenerationId", com.google.gson.JsonNull.INSTANCE);
        } else {
            payload.addProperty("definitionGenerationId", state.definitionGenerationId());
        }
        payload.addProperty("serverId", ConfigProperties.getInstance().getApiServerId());
        payload.addProperty("serverSessionId", runtimeServerSessionId.toString());
        SkillTreeRuntimeRepository.AccountSession accountSession = runtimeAccountSessions.get(accountId);
        if (accountSession == null) throw new IllegalStateException("Skill tree account session is missing");
        payload.addProperty("accountSessionId", accountSession.id().toString());
        payload.addProperty("accountLeaseToken", accountSession.token());
        payload.addProperty("migrateLegacyState", pendingLegacyDefinitionGenerationMigrations.contains(accountId));
        PendingRuntimeOperationReceipt pendingOperation = pendingRuntimeOperationReceipts.get(accountId);
        if (pendingOperation != null) {
            payload.add("operation", pendingOperation.toJson());
        }
        JsonArray nodes = new JsonArray();
        for (SkillTreeUnlockedNode node : state.unlockedNodes()) {
            JsonObject value = new JsonObject();
            value.addProperty("nodeId", node.nodeId());
            if (node.consumedClassId() == null) {
                value.add("consumedClassId", com.google.gson.JsonNull.INSTANCE);
            } else {
                value.addProperty("consumedClassId", node.consumedClassId());
            }
            value.addProperty("selectedStatus", node.selectedStatus());
            nodes.add(value);
        }
        payload.add("unlockedNodes", nodes);
        UUID capturedEpoch = playerStateEpochs.get(accountId);
        UUID pendingOperationId = pendingOperation == null ? null : pendingOperation.operationId();
        boolean capturedLegacyMigration = pendingLegacyDefinitionGenerationMigrations.contains(accountId);
        return new PlayerStateSection("skillTree", payload,
            acknowledged -> acknowledgeSnapshot(
                    accountId, capturedEpoch, capturedRevision, pendingOperationId, capturedLegacyMigration, acknowledged));
    }

    private synchronized void acknowledgeSnapshot(@NotNull UUID accountId, UUID capturedEpoch,
        long capturedRevision, @Nullable UUID pendingOperationId, boolean capturedLegacyMigration,
        @NotNull JsonElement acknowledged) {
        if (!Objects.equals(capturedEpoch, playerStateEpochs.get(accountId))
            || capturedRevision <= acknowledgedPlayerStateRevisions.getOrDefault(accountId, -1L)) return;
        if (!acknowledged.isJsonObject()) {
            throw new IllegalStateException("skillTree acknowledgement must be an object");
        }
        final int version;
        try {
            JsonObject metadata = acknowledged.getAsJsonObject();
            if (!metadata.has("clientRevision") || metadata.get("clientRevision").getAsLong() != capturedRevision
                || !metadata.has("version") || metadata.get("version").isJsonNull()) {
                throw new IllegalStateException("skillTree acknowledgement metadata is incomplete");
            }
            version = metadata.get("version").getAsInt();
        } catch (RuntimeException malformedAck) {
            throw new IllegalStateException("Invalid skillTree acknowledgement", malformedAck);
        }
        persistedPlayerStateVersions.put(accountId, version);
        SkillTreePlayerState currentState = playerStates.get(accountId);
        if (currentState != null) {
            playerStates.put(accountId, new SkillTreePlayerState(accountId, currentState.unlockedNodes(),
                    version, currentState.definitionGenerationId()));
        }
        if (pendingOperationId != null) {
            PendingRuntimeOperationReceipt pending = pendingRuntimeOperationReceipts.get(accountId);
            if (pending != null && pendingOperationId.equals(pending.operationId())) {
                pendingRuntimeOperationReceipts.remove(accountId);
            }
        }
        if (capturedLegacyMigration) {
            pendingLegacyDefinitionGenerationMigrations.remove(accountId);
        }
        acknowledgedPlayerStateRevisions.put(accountId, capturedRevision);
        if (playerStateRevisions.getOrDefault(accountId, 0L) == capturedRevision) {
            dirtyPlayerStates.remove(accountId);
            dirtyPlayerStateDueAtMillis.remove(accountId);
            evictReleasedPlayerState(accountId);
        }
    }

    @NotNull
    private ItemStack createNodeHotbarItem(@NotNull AstPlayer astPlayer, @NotNull SkillTreeNodeDefinition node) {
        SkillTreePlayerState state = state(astPlayer);
        boolean unlocked = state.isUnlocked(node.nodeId());
        boolean inactive = unlocked && derivedState(astPlayer, state).inactiveUnlockedNodeIds().contains(node.nodeId());
        boolean canUnlock = canUnlockNode(astPlayer, node);
        SkillTreeStatusChoice.Option selected = node.selectedOption(state.unlockedNode(node.nodeId()));
        ItemStack itemStack = selected == null
                ? createNodeDisplayItem(node, unlocked) : createSelectedNodeDisplayItem(node, selected, true);
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            var lore = new java.util.ArrayList<Component>();
            appendNodeStatusInfo(lore, node);
            if (node.statusChoice() != null) {
                lore.add(component((selected == null ? "&7" : "&a") + statusChoiceText(node.statusChoice(), selected)));
            }
            appendNodePassiveInfo(lore, node);
            if (!lore.isEmpty()) {
                lore.add(component(""));
            }
            lore.add(component(unlocked
                    ? inactive ? "&8状態: &c解放済み / 無効" : "&8状態: &f解放済み"
                    : canUnlock
                    ? "&8状態: &a解放可能"
                    : "&8状態: &c隣接ノードの解放が必要"));
            lore.add(component("&8消費: &f" + nodePointDisplayName(node) + " &e" + node.pointCost()));
            lore.add(component("&8" + currentClassPointLabel(astPlayer) + ": &f" + availableClassPoints(astPlayer)
                    + " &8/ PP: &f" + availablePoints(astPlayer, SkillTreePointType.PASSIVE_POINT)));
            if (inactive) {
                lore.add(component("&cCP/PP 不足により効果停止中"));
            }
            lore.add(component(unlocked ? "&6◆ 解放済みノード ◆" : "&7◆ 未解放ノード ◆"));
            lore.add(component("&e左クリック&7でノードを解放"));
            lore.add(component("&6右クリック&7でノードを解除 &8（100ゴールド）"));
            meta.lore(lore);
            itemStack.setItemMeta(meta);
        }
        return itemStack;
    }

    private void appendNodeSkillInfo(@NotNull List<Component> lore, @NotNull SkillTreeNodeDefinition node) {
        if (node.skillEffects().isEmpty()) {
            return;
        }
        lore.add(component(""));
        lore.add(component("&b紐づくスキル"));
        for (SkillTreeSkillEffect effect : node.skillEffects()) {
            String skillId = effect.skillId();
            if (skillService == null) {
                lore.add(component("&7- &f未読込スキル"));
                continue;
            }
            var definition = skillService.registry().getDefinition(skillId);
            if (definition == null) {
                lore.add(component("&7- &f未読込スキル &8(未読込)"));
                continue;
            }
            String kindLabel = definition.getKind().isPassive() ? "パッシブ" : "発動";
            String triggerLabel = definition.getKind().isPassive()
                    ? (definition.getPassiveBindRequired() ? "要バインド" : "所持のみ")
                    : "アクティブ";
            lore.add(component("&7- &f" + SkillPresentationUtil.plainName(definition, "未定義スキル")
                    + " &8[" + kindLabel + " / " + triggerLabel + "]"));
        }
    }

    private void appendNodeStatusInfo(@NotNull List<Component> lore, @NotNull SkillTreeNodeDefinition node) {
        if (node.statusEffects().isEmpty()) {
            return;
        }
        lore.add(component("&8--- &dステータス &8---"));
        for (SkillTreeStatusEffect status : node.statusEffects()) {
            lore.add(component("&7- " + status.statusType().legacyColor() + status.statusType().getDisplayName()
                    + " &a" + formatNodeStatusModifier(status)));
        }
    }

    private void appendNodePassiveInfo(@NotNull List<Component> lore, @NotNull SkillTreeNodeDefinition node) {
        if (node.skillEffects().isEmpty()) {
            return;
        }
        if (!lore.isEmpty()) {
            lore.add(component(""));
        }
        lore.add(component("&8--- &bスキル &8---"));
        appendNodePassiveSkillLines(lore, node);
    }

    private void appendNodePassiveSkillLines(@NotNull List<Component> lore, @NotNull SkillTreeNodeDefinition node) {
        for (SkillTreeSkillEffect effect : node.skillEffects()) {
            String skillId = effect.skillId();
            var definition = skillService == null ? null : skillService.registry().getDefinition(skillId);
            if (definition == null) {
                lore.add(component("&7- &f未読込スキル &8(未読込)"));
                continue;
            }
            lore.add(component("&7- &f" + SkillPresentationUtil.plainName(definition, "未定義スキル")));
        }
    }

    private void appendNodeFieldStatusLines(
            @NotNull List<String> lines,
            @NotNull SkillTreeNodeDefinition node,
            boolean unlocked
    ) {
        if (node.statusEffects().isEmpty()) {
            return;
        }
        lines.add(unlocked ? "&8--- &dステータス &8---" : "&8--- ステータス ---");
        for (SkillTreeStatusEffect status : node.statusEffects()) {
            lines.add((unlocked ? "&7- " + status.statusType().legacyColor() : "&8- &7")
                    + status.statusType().getDisplayName()
                    + " "
                    + (unlocked ? "&a" : "&7")
                    + formatNodeStatusModifier(status));
        }
    }

    /** スキルを付与するノードの解放に必要なポイントと条件を表示します。 */
    private void appendDetailedNodeRequirements(List<Component> lore, SkillTreeNodeDefinition node) {
        SkillLore.section(lore, "ノードの解放条件", NamedTextColor.GOLD);
        lore.add(SkillLore.row("消費", SkillLore.value(nodePointDisplayName(node) + " " + node.pointCost())));
        if (node.unlockCondition().hasPlayerLevelCondition()) {
            lore.add(SkillLore.row("必要レベル", SkillLore.value("Lv." + node.unlockCondition().playerLevel())));
        }
        if (node.unlockCondition().hasClassCondition()) {
            lore.add(SkillLore.row("必要クラス", Component.text(nodeConditionClassDisplayName(node))));
        }
    }

    /** ノードの使用許可から、スキルマネージャーでの習得までを説明します。 */
    private void appendNodeSkillUnlockLore(List<Component> lore, SkillTreeNodeDefinition node) {
        SkillLore.section(lore, "スキルの使用許可", NamedTextColor.AQUA);
        lore.add(SkillLore.note("ノード解放後、未習得ならスキルマネージャーで習得。"));
        for (SkillTreeSkillEffect effect : node.skillEffects()) {
            var definition = skillService == null ? null : skillService.registry().getDefinition(effect.skillId());
            Component name = SkillPresentationUtil.skillNameComponent(definition, "未登録のスキル", NamedTextColor.WHITE);
            if (definition == null) {
                lore.add(SkillLore.row("スキル", name));
                continue;
            }
            String type = definition.getKind().isPassive() ? "パッシブ" : "アクティブ";
            lore.add(SkillLore.row(type, name));
            if (definition.getLearnRequiredItems().isEmpty()) {
                lore.add(SkillLore.row("習得素材", SkillLore.value("なし")));
            }
            for (var cost : definition.getLearnRequiredItems()) {
                var material = itemService == null ? null : itemService.findLoadedById(cost.getItemId());
                Component materialName = SkillPresentationUtil.itemNameComponent(
                    material, "未登録の素材", NamedTextColor.WHITE);
                lore.add(SkillLore.materialRow(cost.getItemId(), "習得素材",
                    materialName.append(Component.space()).append(SkillLore.value("×" + cost.getAmount()))));
            }
        }
    }

    /**
     * 選択ボタンに表示する現在の基本能力値を返します。
     * @param player 表示対象のプレイヤー
     * @param status 候補の基本能力値
     * @return 現在値の表示文字列
     */
    public @NotNull String currentChoiceStatus(AstPlayer player, StatusType status) {
        return statusService == null ? "—" : formatStatusValue(statusService.getStatus(player).getMaxValue(status));
    }

    /**
     * 選択肢の基本能力値名と補正を表示します。
     * @param choice 選択ノードの補正定義
     * @param option 表示する候補
     * @return 候補の表示名と加算値
     */
    public @NotNull String statusChoiceOptionText(SkillTreeStatusChoice choice, SkillTreeStatusChoice.Option option) {
        return option.status().getDisplayName() + " +" + java.math.BigDecimal.valueOf(choice.value()).stripTrailingZeros().toPlainString();
    }

    Component nodeFieldLabel(
            SkillTreeNodeDefinition node, NodePresentationState state, NodeLabelDetail detail,
            @Nullable SkillTreeStatusChoice.Option selected
    ) {
        Component label = nodeFieldLabel(node, state, detail);
        if (node.statusChoice() == null || detail == NodeLabelDetail.HIDDEN) {
            return label;
        }
        return label.append(Component.newline()).append(component(
                (selected == null ? "&7" : "&a") + statusChoiceText(node.statusChoice(), selected)));
    }

    private String statusChoiceText(SkillTreeStatusChoice choice, @Nullable SkillTreeStatusChoice.Option selected) {
        if (selected != null) {
            return PlayerMsgResource.format(PlayerMsgId.P_9056.getId(), statusChoiceOptionText(choice, selected));
        }
        String options = choice.options().stream().map(option -> statusChoiceOptionText(choice, option))
                .collect(java.util.stream.Collectors.joining(" / "));
        return PlayerMsgResource.format(PlayerMsgId.P_9055.getId(), options);
    }

    private JsonObject statusChoiceView(SkillTreeStatusChoice choice) {
        JsonObject result = new JsonObject();
        result.addProperty("modifierType", StatusModifierType.FLAT.name());
        result.addProperty("value", choice.value());
        JsonArray options = new JsonArray();
        for (SkillTreeStatusChoice.Option option : choice.options()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("status", option.status().getId());
            entry.addProperty("icon", option.icon().name());
            entry.addProperty("label", statusChoiceOptionText(choice, option));
            options.add(entry);
        }
        result.add("options", options);
        return result;
    }

    private @NotNull String formatNodeStatusModifier(@NotNull SkillTreeStatusEffect status) {
        if (status.modifierType() == StatusModifierType.SCALAR) {
            double displayValue = status.value() * 100.0D;
            String sign = displayValue > 0.0D ? "+" : "";
            return sign + formatStatusValue(displayValue) + "%";
        }
        return status.statusType().formatSignedValue(status.value());
    }

    private @NotNull String stripLegacy(@NotNull String text) {
        return ColorCodeUtil.toPlainText(text, text);
    }

    private @NotNull String resolveNodeDisplayName(@NotNull SkillTreeNodeDefinition node, boolean unlocked) {
        return unlocked
                ? ColorCodeUtil.toLegacyText(node.name(), node.nodeId())
                : "&7" + stripLegacy(node.name());
    }

    private @NotNull String formatStatusValue(double value) {
        if (value == Math.rint(value)) {
            return String.format(java.util.Locale.ROOT, "%.0f", value);
        }
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    private void refreshDerivedState(@NotNull AstPlayer astPlayer) {
        refreshDerivedState(astPlayer, Set.of(), Set.of(), true);
    }

    private void refreshDerivedState(
            @NotNull AstPlayer astPlayer,
            @NotNull Set<String> addedSkillIds,
            @NotNull Set<String> removedSkillIds,
            boolean statusAffected
    ) {
        if (passiveSkillService != null) {
            if (addedSkillIds.isEmpty() && removedSkillIds.isEmpty()) {
                passiveSkillService.reconcileNow(astPlayer, false);
            } else {
                passiveSkillService.reconcileSkillPermissionDelta(astPlayer, addedSkillIds, removedSkillIds, false);
            }
        }
        if (statusAffected && statusService != null) {
            statusService.refreshStatus(astPlayer);
        }
    }

    private void refreshDerivedState(@NotNull UUID accountId) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null && accountId.equals(astPlayer.getAccount().getUuid())) {
                refreshDerivedState(astPlayer);
                return;
            }
        }
    }

    /**
     * マスタ交換後、進行状態をロード済みのオンラインプレイヤーへ新しい効果を即時反映します。
     * プレイヤー状態が一件もない起動直後や単体テストではオンラインキャッシュへアクセスしません。
     */
    private void refreshLoadedOnlinePlayerDerivedStates() {
        if (playerStates.isEmpty()) {
            return;
        }
        for (AstPlayer astPlayer : AstPlayerCache.getAll()) {
            UUID accountId = astPlayer.getAccount().getUuid();
            if (!playerStates.containsKey(accountId)
                    || loadingPlayerStates.contains(accountId)
                    || failedPlayerStateLoads.contains(accountId)) {
                continue;
            }
            refreshDerivedState(astPlayer);
        }
    }

    private void cacheNodePresentation(@NotNull SkillTreeNodeDefinition node) {
        lockedNodeDisplayItems.put(node.nodeId(), createCachedNodeDisplayItem(node, false));
        unlockedNodeDisplayItems.put(node.nodeId(), createCachedNodeDisplayItem(node, true));
        blockedNodeFieldLabels.put(node.nodeId(), createNodeLabelSet(node, NodePresentationState.BLOCKED));
        conditionBlockedNodeFieldLabels.put(node.nodeId(), createNodeLabelSet(node, NodePresentationState.CONDITION_BLOCKED));
        availableNodeFieldLabels.put(node.nodeId(), createNodeLabelSet(node, NodePresentationState.AVAILABLE));
        unlockedNodeFieldLabels.put(node.nodeId(), createNodeLabelSet(node, NodePresentationState.UNLOCKED));
        inactiveNodeFieldLabels.put(node.nodeId(), createNodeLabelSet(node, NodePresentationState.INACTIVE));
        inactiveConditionNodeFieldLabels.put(node.nodeId(), createNodeLabelSet(node, NodePresentationState.INACTIVE_CONDITION));
    }

    ItemStack createSelectedNodeDisplayItem(SkillTreeNodeDefinition node, SkillTreeStatusChoice.Option selected, boolean active) {
        return createNodeDisplayItem(node, active, selected);
    }

    private @NotNull ItemStack createCachedNodeDisplayItem(@NotNull SkillTreeNodeDefinition node, boolean unlocked) {
        return createNodeDisplayItem(node, unlocked, null);
    }

    private @NotNull ItemStack createNodeDisplayItem(
            SkillTreeNodeDefinition node, boolean unlocked, @Nullable SkillTreeStatusChoice.Option selected
    ) {
        ItemStack itemStack = new ItemStack(selected == null ? node.icon() : selected.icon());
        if (selected == null) {
            HeadTextureItemStackSupport.apply(itemStack, resolveNodeIconTexture(node));
        }
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            meta.displayName(component(resolveNodeDisplayName(node, unlocked)));
            if (node.statusChoice() != null) {
                meta.lore(List.of(component((selected == null ? "&7" : "&a") + statusChoiceText(node.statusChoice(), selected))));
            }
            if (!node.skillEffects().isEmpty()) {
                var lore = new ArrayList<Component>();
                appendDetailedNodeRequirements(lore, node);
                appendNodeSkillUnlockLore(lore, node);
                meta.lore(SkillLore.finish(lore));
            }
            meta.addItemFlags(ItemFlag.values());
            itemStack.setItemMeta(meta);
        }
        List<String> skillIds = node.skillEffects().stream()
            .map(SkillTreeSkillEffect::skillId)
            .distinct()
            .limit(2)
            .toList();
        if (skillIds.isEmpty()) return itemStack;
        return skillIds.size() == 1 ? SkillIconCatalog.apply(itemStack, skillIds.getFirst()) : SkillLore.style(itemStack, null);
    }

    /**
     * ノードに紐づくスキルから、アイコン素材と一致するカスタムヘッドテクスチャを解決します。
     *
     * @param node 表示対象ノード
     * @return 有効なテクスチャ値が一意に定まる場合はその値。それ以外は {@code null}
     */
    private @Nullable String resolveNodeIconTexture(@NotNull SkillTreeNodeDefinition node) {
        if (node.icon() != Material.PLAYER_HEAD || skillService == null) {
            return null;
        }
        Set<String> matchingTextures = new LinkedHashSet<>();
        for (SkillTreeSkillEffect effect : node.skillEffects()) {
            var definition = skillService.registry().getDefinition(effect.skillId());
            if (definition == null || MaterialNameResolver.match(definition.getIcon()) != node.icon()) {
                continue;
            }
            String iconTexture = definition.getIconTexture();
            if (HeadTextureItemStackSupport.isValid(iconTexture)) {
                matchingTextures.add(iconTexture.trim());
                if (matchingTextures.size() > 1) {
                    return null;
                }
            }
        }
        return matchingTextures.isEmpty() ? null : matchingTextures.iterator().next();
    }

    private @NotNull NodeLabelSet createNodeLabelSet(
            @NotNull SkillTreeNodeDefinition node,
            @NotNull NodePresentationState presentationState
    ) {
        return new NodeLabelSet(
                createNodeFieldLabel(node, presentationState, NodeLabelDetail.DETAILED),
                createNodeFieldLabel(node, presentationState, NodeLabelDetail.COMPACT),
                createNodeFieldLabel(node, presentationState, NodeLabelDetail.SIMPLE)
        );
    }

    /**
     * ノードのポイント種別を表示します。
     * classId条件がある場合は解決済みのクラス表示名を角括弧へ付加し、
     * 未登録または未初期化の場合は内部IDを表示せず汎用名へ置き換えます。
     *
     * @param node 表示対象ノード
     * @return ポイント種別の表示名
     */
    private @NotNull String nodePointDisplayName(@NotNull SkillTreeNodeDefinition node) {
        String pointType = node.pointType().displayName();
        if (!node.unlockCondition().hasClassCondition()) {
            return pointType;
        }
        String classId = node.unlockCondition().classId();
        if (classId == null || classId.isBlank()) {
            return pointType;
        }
        String className = playerClassService == null ? "" : playerClassService.getDisplayName(classId);
        String plainClassName = ColorCodeUtil.toPlainText(className, "");
        if (plainClassName.isBlank() || plainClassName.equalsIgnoreCase(classId)) {
            plainClassName = "未登録のクラス";
        }
        return pointType + "[" + plainClassName + "]";
    }

    private @NotNull Component createNodeFieldLabel(
            @NotNull SkillTreeNodeDefinition node,
            @NotNull NodePresentationState presentationState,
            @NotNull NodeLabelDetail labelDetail
    ) {
        List<String> lines = new ArrayList<>();
        boolean emphasized = presentationState == NodePresentationState.AVAILABLE || presentationState == NodePresentationState.UNLOCKED;
        boolean simple = labelDetail == NodeLabelDetail.SIMPLE;
        if (!simple) {
            lines.add(resolveNodeDisplayName(node, presentationState == NodePresentationState.UNLOCKED));
        }
        if (simple) {
            lines.add("&8Cost: &f" + nodePointDisplayName(node) + " &e" + node.pointCost());
            appendNodeFieldSimpleStatusLines(lines, node, emphasized);
            appendNodeFieldSimpleSkillLines(lines, node, emphasized);
            return component(String.join("\n", lines));
        }
        if (labelDetail == NodeLabelDetail.DETAILED) {
            if (presentationState == NodePresentationState.INACTIVE_CONDITION) {
                lines.add("&c効果停止中: 解放条件未達");
            } else if (presentationState == NodePresentationState.INACTIVE) {
                lines.add("&c効果停止中: CP/PP 不足");
            }
        }
        boolean skillDetails = labelDetail == NodeLabelDetail.DETAILED && !node.skillEffects().isEmpty();
        if (!skillDetails && labelDetail == NodeLabelDetail.DETAILED
                && (node.pointCost() > 0 || node.unlockCondition().hasClassCondition())) {
            lines.add("&8Cost: &f" + nodePointDisplayName(node) + " &e" + node.pointCost());
        }
        if (!skillDetails && labelDetail != NodeLabelDetail.HIDDEN) {
            appendNodeFieldConditionLines(lines, node, presentationState);
        }
        if (labelDetail == NodeLabelDetail.DETAILED) {
            appendNodeFieldStatusLines(lines, node, emphasized);
        }
        if (!skillDetails) return component(String.join("\n", lines));
        switch (presentationState) {
            case AVAILABLE -> lines.add("&a解放可能");
            case UNLOCKED -> lines.add("&a解放済み");
            case CONDITION_BLOCKED -> lines.add("&c未解放・必要条件未達");
            case BLOCKED -> lines.add("&7未解放");
            default -> { }
        }
        Component label = component(String.join("\n", lines));
        var lore = new ArrayList<Component>();
        lore.add(label);
        appendDetailedNodeRequirements(lore, node);
        appendNodeSkillUnlockLore(lore, node);
        return Component.join(JoinConfiguration.separator(Component.newline()), lore);
    }

    private void appendNodeFieldSimpleStatusLines(
            @NotNull List<String> lines,
            @NotNull SkillTreeNodeDefinition node,
            boolean emphasized
    ) {
        for (SkillTreeStatusEffect status : node.statusEffects()) {
            lines.add((emphasized ? "&7- " + status.statusType().legacyColor() : "&8- &7")
                    + status.statusType().getDisplayName()
                    + " "
                    + (emphasized ? "&a" : "&7")
                    + formatNodeStatusModifier(status));
        }
    }

    private void appendNodeFieldSimpleSkillLines(
            @NotNull List<String> lines,
            @NotNull SkillTreeNodeDefinition node,
            boolean emphasized
    ) {
        for (SkillTreeSkillEffect effect : node.skillEffects()) {
            var definition = skillService == null ? null : skillService.registry().getDefinition(effect.skillId());
            String skillName = definition == null
                    ? "未読込スキル"
                    : SkillPresentationUtil.plainName(definition, "未定義スキル");
            lines.add((emphasized ? "&7- &f" : "&8- &7") + skillName);
        }
    }

    private void appendNodeFieldConditionLines(
            @NotNull List<String> lines,
            @NotNull SkillTreeNodeDefinition node,
            @NotNull NodePresentationState presentationState
    ) {
        if (node.pointType() != SkillTreePointType.PASSIVE_POINT
                || (!node.unlockCondition().hasClassCondition()
                && !node.unlockCondition().hasPlayerLevelCondition())) {
            return;
        }
        String color = presentationState == NodePresentationState.CONDITION_BLOCKED
                || presentationState == NodePresentationState.INACTIVE_CONDITION
                ? "&c"
                : "&f";
        if (node.unlockCondition().hasPlayerLevelCondition()) {
            lines.add(color + "必要レベル: " + node.unlockCondition().playerLevel());
        }
        if (node.unlockCondition().hasClassCondition()) {
            lines.add(color + "必要クラス: " + nodeConditionClassDisplayName(node));
        }
    }

    private @NotNull String nodeConditionClassDisplayName(@NotNull SkillTreeNodeDefinition node) {
        String classId = node.unlockCondition().classId();
        if (classId == null || classId.isBlank()) {
            return "未登録のクラス";
        }
        String className = playerClassService == null ? "" : playerClassService.getDisplayName(classId);
        String plainClassName = ColorCodeUtil.toPlainText(className, "");
        return plainClassName.isBlank() || plainClassName.equalsIgnoreCase(classId)
                ? "未登録のクラス"
                : plainClassName;
    }

    private boolean canUnlockWithoutState(@NotNull SkillTreeNodeDefinition node) {
        return rootNodeId.equals(node.nodeId());
    }

    private boolean updateLoadingPresentation(@NotNull Player player) {
        Long readyAt = visualReadyAtMillis.get(player.getUniqueId());
        if (readyAt == null) {
            stopLoadingPresentation(player);
            return false;
        }

        long now = System.currentTimeMillis();
        if (now >= readyAt) {
            visualReadyAtMillis.remove(player.getUniqueId());
            stopLoadingPresentation(player);
            return true;
        }

        BossBar bossBar = loadingBossBars.computeIfAbsent(player.getUniqueId(), ignored -> createLoadingBossBar(player));
        if (!bossBar.getPlayers().contains(player)) {
            bossBar.addPlayer(player);
        }
        double progress = 1.0D - ((double) (readyAt - now) / (double) VISUAL_DELAY_MILLIS);
        bossBar.setProgress(Math.max(0.0D, Math.min(1.0D, progress)));
        return false;
    }

    private @NotNull BossBar createLoadingBossBar(@NotNull Player player) {
        BossBar bossBar = Bukkit.createBossBar(
                PlayerMsgResource.getMessage(PlayerMsgId.P_5837.getId()),
                BarColor.BLUE,
                BarStyle.SEGMENTED_12
        );
        bossBar.setVisible(true);
        bossBar.setProgress(0.0D);
        bossBar.addPlayer(player);
        player.showTitle(Title.title(
                Component.empty(),
                PlayerMsgResource.formatComponent(PlayerMsgId.P_5836.getId()),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(VISUAL_DELAY_MILLIS), Duration.ofMillis(200))
        ));
        player.playSound(player.getLocation(), Sound.BLOCK_BEACON_AMBIENT, SoundCategory.PLAYERS, 0.35F, 1.45F);
        return bossBar;
    }

    private void stopLoadingPresentation(@NotNull Player player) {
        BossBar bossBar = loadingBossBars.remove(player.getUniqueId());
        if (bossBar == null) {
            return;
        }
        bossBar.removeAll();
        bossBar.setVisible(false);
    }

    private void clearAllLoadingBossBars() {
        for (BossBar bossBar : loadingBossBars.values()) {
            bossBar.removeAll();
            bossBar.setVisible(false);
        }
        loadingBossBars.clear();
    }

    private boolean isAdjacentToActiveNode(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreePlayerState state,
            @NotNull String nodeId
    ) {
        Set<String> activeNodeIds = activeUnlockedNodeIds(astPlayer, state);
        for (String adjacentNodeId : adjacentNodeIds(nodeId)) {
            SkillTreeNodeDefinition adjacent = nodesById.get(adjacentNodeId);
            if (adjacent != null && activeNodeIds.contains(adjacent.nodeId())) {
                return true;
            }
        }
        return false;
    }

    private @NotNull Set<String> adjacentNodeIds(@NotNull String nodeId) {
        return adjacentNodeIdsByNodeId.getOrDefault(nodeId, Set.of());
    }

    /**
     * 一回のviewer再描画で共有するノード表示判定値を作ります。
     * 解放済み有効ノード・PP/CP残高・隣接表をこの時点で確定し、edgeごとの全体走査を避けます。
     *
     * @param astPlayer 表示対象プレイヤー
     * @return 当該再描画だけで使用する不変スナップショット
     */
    @NotNull NodePresentationSnapshot createNodePresentationSnapshot(@NotNull AstPlayer astPlayer) {
        SkillTreePlayerState state = state(astPlayer);
        Set<String> knownUnlockedNodeIds = knownUnlockedNodeIds(state);
        Set<String> activeUnlockedNodeIds = activeUnlockedNodeIds(astPlayer, state, knownUnlockedNodeIds);
        Set<String> inactiveUnlockedNodeIds = new LinkedHashSet<>(state.unlockedNodeIds());
        inactiveUnlockedNodeIds.removeAll(activeUnlockedNodeIds);
        Map<String, Integer> spentClassPointsByClassId = new HashMap<>();
        for (String nodeId : knownUnlockedNodeIds) {
            SkillTreeNodeDefinition node = nodesById.get(nodeId);
            if (node.pointType() != SkillTreePointType.CLASS_POINT || node.pointCost() <= 0) continue;
            String classId = resolvedConsumedClassId(state.unlockedNode(nodeId), node);
            if (classId != null) spentClassPointsByClassId.merge(classId, node.pointCost(), Integer::sum);
        }
        Map<String, Integer> availableClassPointsByClassId = new LinkedHashMap<>();
        for (var progress : astPlayer.getAllClassProgresses()) {
            String classId = normalizeClassId(progress.getClassId());
            availableClassPointsByClassId.put(classId, Math.max(0,
                    earnedClassPoints(astPlayer, classId) - spentClassPointsByClassId.getOrDefault(classId, 0)));
        }
        for (SkillTreeNodeDefinition node : nodesById.values()) {
            String requiredClassId = node.unlockCondition().classId();
            if (requiredClassId != null) {
                String classId = normalizeClassId(requiredClassId);
                availableClassPointsByClassId.computeIfAbsent(
                        classId,
                        ignored -> Math.max(0, earnedClassPoints(astPlayer, classId)
                                - spentClassPointsByClassId.getOrDefault(classId, 0))
                );
            }
        }
        return new NodePresentationSnapshot(
                astPlayer,
                state,
                knownUnlockedNodeIds.isEmpty(),
                Set.copyOf(knownUnlockedNodeIds),
                Set.copyOf(activeUnlockedNodeIds),
                Set.copyOf(inactiveUnlockedNodeIds),
                Math.max(0, earnedPassivePoints(astPlayer) - spentPassivePoints(knownUnlockedNodeIds)),
                Map.copyOf(availableClassPointsByClassId),
                Map.copyOf(spentClassPointsByClassId)
        );
    }

    @NotNull NodePresentationState nodePresentationState(
            @NotNull NodePresentationSnapshot snapshot,
            @NotNull SkillTreeNodeDefinition node
    ) {
        if (snapshot.state().isUnlocked(node.nodeId())) {
            if (!isNodeUnlockConditionMet(snapshot.astPlayer(), node)) {
                return NodePresentationState.INACTIVE_CONDITION;
            }
            return snapshot.inactiveUnlockedNodeIds().contains(node.nodeId())
                    ? NodePresentationState.INACTIVE
                    : NodePresentationState.UNLOCKED;
        }
        if (!isNodeUnlockConditionMet(snapshot.astPlayer(), node)) {
            return NodePresentationState.CONDITION_BLOCKED;
        }
        return canUnlockNode(snapshot, node) ? NodePresentationState.AVAILABLE : NodePresentationState.BLOCKED;
    }

    private boolean canUnlockNode(
            @NotNull NodePresentationSnapshot snapshot,
            @NotNull SkillTreeNodeDefinition node
    ) {
        if (snapshot.state().isUnlocked(node.nodeId())) {
            return false;
        }
        if (requiresCpSourceSelection(node)) {
            for (Map.Entry<String, Integer> entry : snapshot.availableClassPointsByClassId().entrySet()) {
                if (entry.getValue() >= node.pointCost()
                        && (snapshot.hasNoKnownUnlockedNodeIds()
                        ? rootNodeId.equals(node.nodeId())
                        : isAdjacentToActiveNode(snapshot.activeUnlockedNodeIds(), node.nodeId()))) {
                    return true;
                }
            }
            return false;
        }
        if (!hasRequiredPoints(snapshot, node, node.pointType() == SkillTreePointType.CLASS_POINT
                ? node.unlockCondition().classId()
                : null)) {
            return false;
        }
        return snapshot.hasNoKnownUnlockedNodeIds()
                ? rootNodeId.equals(node.nodeId())
                : isAdjacentToActiveNode(snapshot.activeUnlockedNodeIds(), node.nodeId());
    }

    private boolean hasRequiredPoints(
            @NotNull NodePresentationSnapshot snapshot,
            @NotNull SkillTreeNodeDefinition node,
            @Nullable String consumedClassId
    ) {
        if (node.pointType() == SkillTreePointType.PASSIVE_POINT) {
            return consumedClassId == null && snapshot.availablePassivePoints() >= node.pointCost();
        }
        String requiredClassId = node.unlockCondition().classId();
        String normalizedSource = consumedClassId == null ? null : normalizeClassId(consumedClassId);
        if (requiredClassId != null) {
            String normalizedRequired = normalizeClassId(requiredClassId);
            if (normalizedSource == null) {
                normalizedSource = normalizedRequired;
            }
            return normalizedRequired.equals(normalizedSource)
                    && snapshot.availableClassPointsByClassId().getOrDefault(normalizedRequired, 0) >= node.pointCost();
        }
        if (node.pointCost() == 0) {
            return normalizedSource == null || snapshot.availableClassPointsByClassId().containsKey(normalizedSource);
        }
        return normalizedSource != null
                && snapshot.availableClassPointsByClassId().getOrDefault(normalizedSource, 0) >= node.pointCost();
    }

    private boolean isAdjacentToActiveNode(@NotNull Set<String> activeNodeIds, @NotNull String nodeId) {
        for (String adjacentNodeId : adjacentNodeIds(nodeId)) {
            if (activeNodeIds.contains(adjacentNodeId)) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    private Component component(@NotNull String text) {
        return LegacyComponentSerializer.legacySection().deserialize(ColorCodeUtil.translateAlternateColorCodes(text));
    }

    /**
     * プレイヤー視点のノード表示状態を返します。
     * 条件未達PPノードは、未解放なら {@link NodePresentationState#CONDITION_BLOCKED}、
     * 解放済みなら {@link NodePresentationState#INACTIVE_CONDITION} になります。
     *
     * @param astPlayer 状態を判定するプレイヤー
     * @param node 判定対象ノード
     * @return ノード表示状態
     */
    public @NotNull NodePresentationState nodePresentationState(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreeNodeDefinition node
    ) {
        SkillTreePlayerState state = state(astPlayer);
        if (state.isUnlocked(node.nodeId())) {
            if (!isNodeUnlockConditionMet(astPlayer, node)) {
                return NodePresentationState.INACTIVE_CONDITION;
            }
            return derivedState(astPlayer, state).inactiveUnlockedNodeIds().contains(node.nodeId())
                    ? NodePresentationState.INACTIVE
                    : NodePresentationState.UNLOCKED;
        }
        if (!isNodeUnlockConditionMet(astPlayer, node)) {
            return NodePresentationState.CONDITION_BLOCKED;
        }
        return canUnlockNode(astPlayer, node) ? NodePresentationState.AVAILABLE : NodePresentationState.BLOCKED;
    }

    public enum NodePresentationState {
        BLOCKED,
        CONDITION_BLOCKED,
        AVAILABLE,
        UNLOCKED,
        INACTIVE,
        INACTIVE_CONDITION
    }

    /** viewer再描画中だけ共有する、プレイヤー由来のノード表示状態です。 */
    record NodePresentationSnapshot(
            @NotNull AstPlayer astPlayer,
            @NotNull SkillTreePlayerState state,
            boolean hasNoKnownUnlockedNodeIds,
            @NotNull Set<String> knownUnlockedNodeIds,
            @NotNull Set<String> activeUnlockedNodeIds,
            @NotNull Set<String> inactiveUnlockedNodeIds,
            int availablePassivePoints,
            @NotNull Map<String, Integer> availableClassPointsByClassId,
            @NotNull Map<String, Integer> spentClassPointsByClassId
    ) {
    }

    public enum NodeLabelDetail {
        HIDDEN,
        COMPACT,
        SIMPLE,
        DETAILED
    }

    private record NodeLabelSet(@NotNull Component detailed, @NotNull Component compact, @NotNull Component simple) {
        private static final NodeLabelSet EMPTY = new NodeLabelSet(Component.empty(), Component.empty(), Component.empty());

        private @NotNull Component component(@NotNull NodeLabelDetail detail) {
            return switch (detail) {
                case HIDDEN -> Component.empty();
                case COMPACT -> compact;
                case SIMPLE -> simple;
                case DETAILED -> detailed;
            };
        }
    }

    private record DerivedPlayerState(
            @NotNull Set<String> unlockedSkillIds,
            @NotNull Map<StatusType, StatusBonusTotals> statusBonuses,
            @NotNull Set<String> inactiveUnlockedNodeIds
    ) {
        private static final DerivedPlayerState EMPTY = new DerivedPlayerState(Set.of(), Map.of(), Set.of());
    }

    private record StatusBonusTotals(double flat, double scalar) {
        private static final StatusBonusTotals ZERO = new StatusBonusTotals(0.0D, 0.0D);
    }

    /** 解放済みノードの定義と、旧データの補完を含むCP消費元です。 */
    public record UnlockedNode(@NotNull SkillTreeNodeDefinition definition, @Nullable String consumedClassId) {
    }

    /** SQL ACK 後の派生状態反映に必要な、確定済みノード操作の結果です。 */
    public record SkillTreeMutationResult(
            boolean changed, @NotNull Set<String> previousSkillIds, @Nullable UnlockedNode unlockedNode
    ) {
        public SkillTreeMutationResult {
            previousSkillIds = Set.copyOf(previousSkillIds);
        }

        private static @NotNull SkillTreeMutationResult rejected() {
            return new SkillTreeMutationResult(false, Set.of(), null);
        }
    }

    /** 一回のWeb batchで確定した解放通知と、確定前の派生スキル集合です。 */
    private record BatchMutationResult(
            @NotNull Set<String> previousSkillIds,
            @NotNull List<UnlockedNode> unlockedNodes,
            @NotNull List<SkillTreeNodeDefinition> changedNodes
    ) {
        private BatchMutationResult {
            previousSkillIds = Set.copyOf(previousSkillIds);
            unlockedNodes = List.copyOf(unlockedNodes);
            changedNodes = List.copyOf(changedNodes);
        }
    }

    /** 重要操作が SQL ACK 前に失敗した場合に復元するスキルツリー保存 lane の状態です。 */
    private record SkillTreeMutationCheckpoint(
            @NotNull SkillTreePlayerState state,
            @Nullable DerivedPlayerState derivedState,
            boolean dirty,
            @Nullable Long dueAtMillis,
            @Nullable Long revision,
            @Nullable Integer persistedVersion,
            @Nullable Long acknowledgedRevision,
            @Nullable UUID epoch,
            @Nullable PendingRuntimeOperationReceipt pendingRuntimeOperationReceipt,
            boolean legacyDefinitionGenerationMigrationPending
    ) {
    }

    /** Runtime operation をclaimした時点の定義・保存版数・現在地文脈です。 */
    private record RuntimeMutationGuard(
            @NotNull UUID accountId,
            @NotNull String definitionGenerationId,
            int expectedPlayerStateVersion,
            long playerContextRevision,
            @NotNull UUID operationId,
            @NotNull String leaseToken,
            @NotNull String serverId,
            @Nullable String expectedEvaluationFingerprint
    ) {
    }

    /** state変更と同じAPI transactionで確定する Web操作 receipt の保存用値です。 */
    private record PendingRuntimeOperationReceipt(
            @NotNull UUID operationId,
            @NotNull String serverId,
            @NotNull UUID serverSessionId,
            @NotNull String leaseToken,
            @NotNull String definitionGenerationId,
            int finalPlayerStateVersion,
            @NotNull String finalEvaluationFingerprint
    ) {
        private @NotNull JsonObject toJson() {
            JsonObject value = new JsonObject();
            value.addProperty("operationId", operationId.toString());
            value.addProperty("serverId", serverId);
            value.addProperty("serverSessionId", serverSessionId.toString());
            value.addProperty("leaseToken", leaseToken);
            value.addProperty("finalStatus", "APPLIED");
            value.addProperty("definitionGenerationId", definitionGenerationId);
            value.addProperty("finalPlayerStateVersion", finalPlayerStateVersion);
            value.addProperty("finalEvaluationFingerprint", finalEvaluationFingerprint);
            value.addProperty("migrateLegacyState", false);
            return value;
        }
    }

    /**
     * 旧実装で保存されてしまったスキルツリー可視化 entity を掃除します。 */
    private void purgeSkillTreeVisualEntities() {
        WorldMasterData data = worldService.getById(SKILL_TREE_WORLD_ID);
        if (data == null) {
            return;
        }

        World world = worldService.resolveLoadedWorld(data);
        if (world == null) {
            return;
        }

        int removedCount = 0;
        for (Entity entity : List.copyOf(world.getEntities())) {
            if (entity instanceof Item
                    || entity instanceof ItemDisplay
                    || entity instanceof TextDisplay
                    || entity instanceof BlockDisplay
                    || entity.getScoreboardTags().contains(NODE_INTERACTION_TAG)) {
                entity.remove();
                removedCount++;
            }
        }
        Logger.log(LogId.I_9003, world.getName(), removedCount);

        File entitiesDirectory = new File(world.getWorldFolder(), "entities");
        File[] files = entitiesDirectory.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isFile()) {
                file.delete();
            }
        }
    }
}
