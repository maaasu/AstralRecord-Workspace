package io.github.maaasu.astralRecord.feature.skilltree.service;

import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeEdge;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeNodeDefinition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeStatusChoice;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePosition;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.logging.MasterDataLoadProgress;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinition;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.BoundingBox;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class SkillTreeVisualizer {
    /** Bedrock edge粒子の従来再表示周期です。 */
    static final long MAINTENANCE_INTERVAL_TICKS = 10L;
    /** node・label・edgeの通常再描画周期です。 */
    static final long VIEWER_REFRESH_INTERVAL_TICKS = 10L;
    private static final long BEAM_SCALE_INTERVAL_TICKS = 2L;
    private static final double ADMIN_ITEM_Y_OFFSET = 0.15D;
    private static final double NODE_ITEM_Y_OFFSET = 1.15D;
    static final double NODE_BEAM_Y_OFFSET = 2.95D;
    private static final float EDGE_THICKNESS = 0.045F;
    private static final double EDGE_Y_OFFSET = 0.02D;
    private static final double BEDROCK_EDGE_PARTICLE_SPACING = 0.75D;
    private static final int BEDROCK_EDGE_PARTICLE_MIN_COUNT = 6;
    private static final int BEDROCK_EDGE_PARTICLE_MAX_COUNT = 16;
    private static final double TEXT_Y_OFFSET = 1.2D;
    private static final double NODE_TEXT_Y_OFFSET = 1.65D;
    private static final float NODE_ITEM_SCALE = 0.72F;
    static final float NODE_BEAM_WIDTH = 0.36F;
    static final float NODE_BEAM_DEPTH = 0.08F;
    static final float NODE_BEAM_HEIGHT = 12.0F;
    private static final double NODE_BEACON_FULL_SCALE_DISTANCE = 5.0D;
    private static final double NODE_BEACON_HIDDEN_DISTANCE = 1.0D;
    private static final float NODE_TEXT_SCALE = 0.85F;
    private static final float NODE_TEXT_COMPACT_SCALE = 0.72F;
    private static final float ADMIN_ITEM_SCALE = 0.72F;
    private static final float ADMIN_TEXT_SCALE = 0.72F;
    private static final int NODE_LIGHT_LEVEL = 15;
    private static final float NODE_INTERACTION_WIDTH = 1.8F;
    private static final float NODE_INTERACTION_HEIGHT = 1.8F;

    private final Plugin plugin;
    private final SkillTreeService service;
    private final @Nullable ParticleDisplayService particleDisplayService;
    private final SkillTreePacketDisplay packetDisplay;
    private final Map<String, NodeVisual> nodeVisuals = new HashMap<>();
    private final Map<String, AdminPositionVisual> adminPositionVisuals = new HashMap<>();
    private final Map<String, EdgeVisual> edgeVisuals = new HashMap<>();
    private final Set<String> loggedInvalidPositions = new HashSet<>();
    private final Set<String> loggedInvalidEdges = new HashSet<>();
    private final Set<UUID> dirtyViewers = new HashSet<>();
    /** 部分更新より常に優先する全体更新要求です。 */
    private final Set<UUID> fullDirtyViewers = new HashSet<>();
    /** 軽量表示の移動によるラベルだけの更新要求。通常表示の移動基準は進めません。 */
    private final Set<UUID> proximityDirtyViewers = new HashSet<>();
    private final Map<UUID, Set<String>> dirtyNodeStateNodeIds = new HashMap<>();
    private final Map<UUID, ViewerEmphasisState> viewerEmphasisStates = new HashMap<>();
    /** 前回実際にviewerを描画した位置。微小移動を累積して判定します。 */
    private final Map<UUID, Location> lastViewerRefreshLocations = new HashMap<>();
    private boolean structureDirty = true;
    /** 起動・定義再読込の表示準備だけ、件数と割合を集約して出力します。 */
    private boolean visualProgressPending;
    private int maintenanceTicksSinceViewerRefresh = (int) (VIEWER_REFRESH_INTERVAL_TICKS / MAINTENANCE_INTERVAL_TICKS) - 1;
    private BukkitTask task;
    private BukkitTask beamScaleTask;

    SkillTreeVisualizer(@NotNull Plugin plugin, @NotNull SkillTreeService service) {
        this(plugin, service, null);
    }

    /**
     * 表示の同期担当を生成し、定義公開済みの場合だけ初回の進捗出力を予約します。
     *
     * @param plugin メインスレッドの表示処理を登録するプラグイン
     * @param service 公開済みスキルツリー定義と表示状態の取得元
     * @param particleDisplayService Bedrock向け共通粒子表示。未使用時はnull
     */
    SkillTreeVisualizer(
            @NotNull Plugin plugin,
            @NotNull SkillTreeService service,
            @Nullable ParticleDisplayService particleDisplayService
    ) {
        this.plugin = plugin;
        this.service = service;
        this.particleDisplayService = particleDisplayService;
        this.packetDisplay = new SkillTreePacketDisplay(plugin);
        this.visualProgressPending = !service.definitionGenerationId().isBlank();
    }

    void start() {
        if (task != null) {
            return;
        }
        task = plugin.getServer().getScheduler().runTaskTimer(
                plugin,
                this::tick,
                1L,
                MAINTENANCE_INTERVAL_TICKS
        );
        beamScaleTask = plugin.getServer().getScheduler().runTaskTimer(
                plugin,
                this::refreshVisibleBeamScales,
                1L,
                BEAM_SCALE_INTERVAL_TICKS
        );
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (beamScaleTask != null) {
            beamScaleTask.cancel();
            beamScaleTask = null;
        }
        nodeVisuals.values().forEach(NodeVisual::remove);
        adminPositionVisuals.values().forEach(AdminPositionVisual::remove);
        edgeVisuals.values().forEach(EdgeVisual::remove);
        nodeVisuals.clear();
        adminPositionVisuals.clear();
        edgeVisuals.clear();
        viewerEmphasisStates.clear();
        lastViewerRefreshLocations.clear();
        proximityDirtyViewers.clear();
    }

    void markStructureDirty() {
        structureDirty = true;
        currentOnlineViewerIds().forEach(this::markViewerDirty);
    }

    /** 定義再読込後の全体同期と進捗出力を予約します。チャンク更新では使用しません。 */
    void markDefinitionsDirty() {
        visualProgressPending = true;
        markStructureDirty();
    }

    void markViewerDirty(@NotNull UUID viewerId) {
        dirtyViewers.add(viewerId);
        fullDirtyViewers.add(viewerId);
        dirtyNodeStateNodeIds.remove(viewerId);
        proximityDirtyViewers.remove(viewerId);
    }

    /**
     * 前回描画位置から1 block以上移動したviewerだけを通常再描画対象へ加えます。
     * 軽量表示のラベルだけは微小移動でも更新し、teleportや状態変更は {@link #markViewerDirty(UUID)} を使います。
     *
     * @param player 移動したviewer
     * @param current イベントで確定した移動先
     */
    void markViewerMoved(@NotNull Player player, @NotNull Location current) {
        UUID viewerId = player.getUniqueId();
        Location previous = lastViewerRefreshLocations.get(viewerId);
        if (shouldRefreshForMovement(previous, current)) {
            dirtyViewers.add(viewerId);
        }
        if (!fullDirtyViewers.contains(viewerId) && service.isLightweightDisplayEnabled(viewerId)) {
            proximityDirtyViewers.add(viewerId);
        }
    }

    /** 前回描画位置から1 block以上の累積移動かを判定します。 */
    static boolean shouldRefreshForMovement(@Nullable Location previous, @NotNull Location current) {
        if (previous == null || previous.getWorld() != current.getWorld()) {
            return true;
        }
        double deltaX = previous.getX() - current.getX();
        double deltaY = previous.getY() - current.getY();
        double deltaZ = previous.getZ() - current.getZ();
        return deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ >= 1.0D;
    }

    /** 退出したviewerに紐づく一時表示状態を破棄します。 */
    void removeViewer(@NotNull UUID viewerId) {
        dirtyViewers.remove(viewerId);
        fullDirtyViewers.remove(viewerId);
        dirtyNodeStateNodeIds.remove(viewerId);
        viewerEmphasisStates.remove(viewerId);
        lastViewerRefreshLocations.remove(viewerId);
        proximityDirtyViewers.remove(viewerId);
    }

    void markNodeStateDirty(@NotNull UUID viewerId, @NotNull Set<String> nodeIds) {
        dirtyViewers.add(viewerId);
        if (!fullDirtyViewers.contains(viewerId)) {
            dirtyNodeStateNodeIds.computeIfAbsent(viewerId, ignored -> new HashSet<>()).addAll(nodeIds);
        }
    }

    boolean isSkillNodeHighlightEnabled(@NotNull UUID viewerId) {
        return viewerEmphasisState(viewerId).skillNodeHighlightEnabled();
    }

    void setSkillNodeHighlightEnabled(@NotNull UUID viewerId, boolean enabled) {
        ViewerEmphasisState current = viewerEmphasisState(viewerId);
        updateViewerEmphasisState(viewerId, new ViewerEmphasisState(enabled, current.statusFilter()));
    }

    void setStatusFilter(@NotNull UUID viewerId, @NotNull Set<StatusType> statusFilter) {
        ViewerEmphasisState current = viewerEmphasisState(viewerId);
        updateViewerEmphasisState(viewerId, new ViewerEmphasisState(current.skillNodeHighlightEnabled(), statusFilter));
    }

    @NotNull Set<StatusType> statusFilter(@NotNull UUID viewerId) {
        return viewerEmphasisState(viewerId).statusFilter();
    }

    /**
     * 指定ノードの強調ビームがプレイヤーへ表示対象かを返します。
     *
     * @param player 判定対象プレイヤー
     * @param node 判定対象ノード
     * @param nodeLocation ノード基準位置
     * @return 強調ビームが表示対象なら {@code true}
     */
    boolean isNodeBeaconVisible(
            @NotNull Player player,
            @NotNull SkillTreeNodeDefinition node,
            @NotNull Location nodeLocation
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        return resolveMode(player) == RenderMode.PLAYER
                && astPlayer != null
                && service.isNodeVisible(astPlayer, node)
                && isBeamVisibleTo(player, nodeLocation)
                && resolveNodeBeamState(
                        node,
                        isSkillNodeHighlightEnabled(player.getUniqueId()),
                        statusFilter(player.getUniqueId())
                ) != NodeBeamState.HIDDEN;
    }

    private @NotNull ViewerEmphasisState viewerEmphasisState(@NotNull UUID viewerId) {
        return viewerEmphasisStates.getOrDefault(viewerId, ViewerEmphasisState.DEFAULT);
    }

    private void updateViewerEmphasisState(
            @NotNull UUID viewerId,
            @NotNull ViewerEmphasisState nextState
    ) {
        if (nextState.equals(ViewerEmphasisState.DEFAULT)) {
            viewerEmphasisStates.remove(viewerId);
        } else {
            viewerEmphasisStates.put(viewerId, nextState);
        }
        markViewerDirty(viewerId);
    }

    private void tick() {
        if (structureDirty) {
            syncVisuals();
            structureDirty = false;
            visualProgressPending = false;
            currentOnlineViewerIds().forEach(this::markViewerDirty);
        }

        maintenanceTicksSinceViewerRefresh++;
        if (maintenanceTicksSinceViewerRefresh < VIEWER_REFRESH_INTERVAL_TICKS / MAINTENANCE_INTERVAL_TICKS) {
            cleanupAndRenderBedrockEdges();
            return;
        }
        maintenanceTicksSinceViewerRefresh = 0;

        Set<UUID> onlineViewerIds = currentOnlineViewerIds();
        Set<UUID> viewersToRefresh = new HashSet<>(dirtyViewers);
        viewersToRefresh.retainAll(onlineViewerIds);

        for (UUID viewerId : viewersToRefresh) {
            Player player = plugin.getServer().getPlayer(viewerId);
            if (player == null) {
                continue;
            }
            boolean fullRefresh = fullDirtyViewers.remove(viewerId);
            if (refreshViewer(player, fullRefresh ? null : dirtyNodeStateNodeIds.remove(viewerId))) {
                lastViewerRefreshLocations.put(viewerId, player.getLocation().clone());
                proximityDirtyViewers.remove(viewerId);
            }
        }

        for (UUID viewerId : proximityDirtyViewers) {
            Player player = plugin.getServer().getPlayer(viewerId);
            if (player != null) {
                refreshViewerLabels(player);
            }
        }
        proximityDirtyViewers.clear();

        dirtyViewers.removeAll(viewersToRefresh);
        dirtyNodeStateNodeIds.keySet().removeIf(viewerId -> !onlineViewerIds.contains(viewerId));
        fullDirtyViewers.removeIf(viewerId -> !onlineViewerIds.contains(viewerId));
        viewerEmphasisStates.keySet().removeIf(viewerId -> !onlineViewerIds.contains(viewerId));
        nodeVisuals.values().forEach(visual -> visual.pruneViewers(onlineViewerIds));
        adminPositionVisuals.values().forEach(visual -> visual.pruneViewers(onlineViewerIds));
        edgeVisuals.values().forEach(visual -> visual.pruneViewers(onlineViewerIds));
        renderBedrockEdgeFallbacks();
    }

    private void cleanupAndRenderBedrockEdges() {
        Set<UUID> onlineViewerIds = currentOnlineViewerIds();
        dirtyNodeStateNodeIds.keySet().removeIf(viewerId -> !onlineViewerIds.contains(viewerId));
        fullDirtyViewers.removeIf(viewerId -> !onlineViewerIds.contains(viewerId));
        viewerEmphasisStates.keySet().removeIf(viewerId -> !onlineViewerIds.contains(viewerId));
        lastViewerRefreshLocations.keySet().removeIf(viewerId -> !onlineViewerIds.contains(viewerId));
        nodeVisuals.values().forEach(visual -> visual.pruneViewers(onlineViewerIds));
        adminPositionVisuals.values().forEach(visual -> visual.pruneViewers(onlineViewerIds));
        edgeVisuals.values().forEach(visual -> visual.pruneViewers(onlineViewerIds));
        renderBedrockEdgeFallbacks();
    }

    /**
     * 表示中の強調ビームだけを短い間隔で再評価し、距離に応じたscaleを更新します。
     * ノード本体・ラベル・edgeの再描画は通常周期へ委ねます。
     */
    private void refreshVisibleBeamScales() {
        for (NodeVisual visual : nodeVisuals.values()) {
            visual.refreshBeamScales();
        }
    }

    /**
     * Bedrock Edition では edge の BlockDisplay を送らず、edge 上の複数点へ状態色付き粒子を再表示します。
     */
    private void renderBedrockEdgeFallbacks() {
        ParticleDisplayService particles = particleDisplayService;
        if (particles == null || edgeVisuals.isEmpty()) {
            return;
        }
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            ViewerRenderContext context = createViewerRenderContext(player);
            if (context.astPlayer() == null || !context.astPlayer().isBedrock()) {
                continue;
            }
            if (context.mode() == RenderMode.HIDDEN) {
                continue;
            }
            for (EdgeVisual visual : edgeVisuals.values()) {
                if (visual.bedrockParticleLocations().isEmpty()) {
                    continue;
                }
                Location midpoint = visual.midpoint();
                if (!isVisibleTo(context.viewerLocation, midpoint)) {
                    continue;
                }
                EdgeState state = resolveEdgeState(context, visual.edge());
                if (state == EdgeState.HIDDEN) {
                    continue;
                }
                SharedParticleDefinition particle = edgeParticle(state);
                if (particle != null) {
                    particles.spawnForViewer(context.astPlayer(), visual.bedrockParticleLocations(), particle);
                }
            }
        }
    }

    private @NotNull Set<UUID> currentOnlineViewerIds() {
        Set<UUID> onlineViewerIds = new HashSet<>();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            onlineViewerIds.add(player.getUniqueId());
        }
        return onlineViewerIds;
    }

    private boolean refreshViewer(@NotNull Player player, @Nullable Set<String> dirtyPositions) {
        ViewerRenderContext context = createViewerRenderContext(player);
        boolean partialNodeRefresh = dirtyPositions != null
                && !dirtyPositions.isEmpty()
                && context.mode() == RenderMode.PLAYER;

        for (AdminPositionVisual visual : adminPositionVisuals.values()) {
            boolean visible = context.mode() == RenderMode.ADMIN && isVisibleTo(context.viewerLocation, visual.baseLocation);
            visual.updateViewer(player, visible);
        }
        for (NodeVisual visual : nodeVisuals.values()) {
            if (partialNodeRefresh && !dirtyPositions.contains(visual.node().nodeId())) {
                continue;
            }
            boolean nodeAvailableToViewer = context.mode() == RenderMode.PLAYER
                    && context.astPlayer() != null
                    && service.isNodeVisible(context.astPlayer(), visual.node());
            boolean visible = nodeAvailableToViewer && isVisibleTo(context.viewerLocation, visual.baseLocation);
            SkillTreeService.NodePresentationState nodeState = visible
                    ? service.nodePresentationState(context.nodePresentationSnapshot(), visual.node())
                    : SkillTreeService.NodePresentationState.BLOCKED;
            SkillTreeService.NodeLabelDetail labelDetail = visible
                    ? SkillTreeService.nodeLabelDetail(context.viewerLocation, visual.baseLocation, context.lightweightDisplay)
                    : SkillTreeService.NodeLabelDetail.HIDDEN;
            NodeBeamState beamState = nodeAvailableToViewer && isBeamVisibleTo(player, visual.baseLocation)
                    ? resolveNodeBeamState(
                            visual.node(),
                            isSkillNodeHighlightEnabled(player.getUniqueId()),
                            statusFilter(player.getUniqueId())
                    )
                    : NodeBeamState.HIDDEN;
            SkillTreeStatusChoice.Option selected = visible && visual.node().statusChoice() != null
                    ? visual.node().selectedOption(context.nodePresentationSnapshot().state().unlockedNode(visual.node().nodeId()))
                    : null;
            visual.updateViewer(player, visible, nodeState, labelDetail, beamState, selected);
        }
        for (EdgeVisual visual : edgeVisuals.values()) {
            if (partialNodeRefresh
                    && !dirtyPositions.contains(visual.edge().sourceNodeId())
                    && !dirtyPositions.contains(visual.edge().targetNodeId())) {
                continue;
            }
            if (!isVisibleTo(context.viewerLocation, visual.midpoint())) {
                visual.updateViewer(player, EdgeState.HIDDEN);
                continue;
            }
            EdgeState state = resolveEdgeState(context, visual.edge());
            boolean visible = state != EdgeState.HIDDEN;
            visual.updateViewer(player, visible ? state : EdgeState.HIDDEN);
        }
        return !partialNodeRefresh;
    }

    /**
     * 軽量表示の微小移動を10 tickごとにまとめ、表示済みノードのラベルだけを更新します。
     * ノード状態・アイコン・edge・通常再描画の移動基準は変更しません。
     *
     * @param player 移動した表示対象プレイヤー
     */
    private void refreshViewerLabels(@NotNull Player player) {
        ViewerRenderContext context = createViewerRenderContext(player);
        if (context.mode() != RenderMode.PLAYER || !context.lightweightDisplay) {
            return;
        }
        for (NodeVisual visual : nodeVisuals.values()) {
            visual.refreshViewerLabel(player, context.viewerLocation);
        }
    }

    /**
     * 読込済み構造と表示を同期し、起動・定義再読込時は表示準備済み件数を集約します。
     * 解決不能な位置、未ロードのチャンク、定義のないノードは成功件数に含めません。
     * 通常のチャンク更新では進捗を出力せず、位置解決失敗の既存警告は維持します。
     */
    private void syncVisuals() {
        Collection<SkillTreePosition> positions = service.getPositions();
        MasterDataLoadProgress nodeProgress = visualProgressPending
                ? new MasterDataLoadProgress(LogId.I_9002, positions.size()) : null;
        Set<String> activeNodeIds = new HashSet<>();
        for (SkillTreePosition position : positions) {
            Location location = position.toLocation();
            if (location == null || location.getWorld() == null) {
                if (loggedInvalidPositions.add(position.nodeId())) {
                    Logger.log(LogId.W_9000, position.nodeId(), position.worldName(), "location_resolve_failed");
                }
                if (nodeProgress != null) nodeProgress.record(false);
                continue;
            }
            if (!isChunkLoaded(location)) {
                removeAdminPositionVisual(position.nodeId());
                removeNodeVisual(position.nodeId());
                if (nodeProgress != null) nodeProgress.record(false);
                continue;
            }
            ensureNodeLight(location);
            loggedInvalidPositions.remove(position.nodeId());
            activeNodeIds.add(position.nodeId());

            AdminPositionVisual adminVisual = adminPositionVisuals.get(position.nodeId());
            if (adminVisual == null || !adminVisual.isValid()) {
                if (adminVisual != null) {
                    adminVisual.remove();
                }
                adminPositionVisuals.put(position.nodeId(), new AdminPositionVisual(position.nodeId(), location));
            } else {
                adminVisual.teleport(location);
            }

            SkillTreeNodeDefinition node = service.getNode(position.nodeId());
            if (node == null) {
                removeNodeVisual(position.nodeId());
                if (nodeProgress != null) nodeProgress.record(false);
                continue;
            }

            NodeVisual nodeVisual = nodeVisuals.get(position.nodeId());
            if (nodeVisual == null || !nodeVisual.isValid() || nodeDefinitionsDiffer(nodeVisual.node(), node)) {
                removeNodeVisual(position.nodeId());
                nodeVisuals.put(position.nodeId(), new NodeVisual(node, location));
            } else {
                nodeVisual.teleport(location);
            }
            if (nodeProgress != null) nodeProgress.record(true);
        }

        adminPositionVisuals.entrySet().removeIf(entry -> {
            if (activeNodeIds.contains(entry.getKey())) {
                return false;
            }
            entry.getValue().remove();
            return true;
        });
        nodeVisuals.entrySet().removeIf(entry -> {
            if (activeNodeIds.contains(entry.getKey())) {
                return false;
            }
            entry.getValue().remove();
            return true;
        });
        if (nodeProgress != null) nodeProgress.finish();

        Collection<SkillTreeEdge> edges = service.getEdges();
        MasterDataLoadProgress edgeProgress = visualProgressPending
                ? new MasterDataLoadProgress(LogId.I_9004, edges.size()) : null;
        Set<String> activeEdgeKeys = new HashSet<>();
        for (SkillTreeEdge edge : edges) {
            SkillTreePosition left = service.getPosition(edge.sourceNodeId());
            SkillTreePosition right = service.getPosition(edge.targetNodeId());
            if (left == null || right == null) {
                if (edgeProgress != null) edgeProgress.record(false);
                continue;
            }
            Location leftLocation = left.toLocation();
            Location rightLocation = right.toLocation();
            if (leftLocation == null
                    || rightLocation == null
                    || leftLocation.getWorld() == null
                    || leftLocation.getWorld() != rightLocation.getWorld()) {
                if (loggedInvalidEdges.add(edge.key())) {
                    Logger.log(
                            LogId.W_9000,
                            edge.key(),
                            left == null ? "null" : left.worldName(),
                            "edge_location_resolve_failed"
                    );
                }
                if (edgeProgress != null) edgeProgress.record(false);
                continue;
            }
            if (!isChunkLoaded(leftLocation) || !isChunkLoaded(rightLocation)) {
                removeEdgeVisual(edge.key());
                if (edgeProgress != null) edgeProgress.record(false);
                continue;
            }
            loggedInvalidEdges.remove(edge.key());
            // 同じ座標を結ぶエッジはグラフに残し、長さゼロの表示だけ省きます。
            if (leftLocation.distanceSquared(rightLocation) == 0.0D) {
                if (edgeProgress != null) edgeProgress.record(true);
                continue;
            }

            activeEdgeKeys.add(edge.key());
            EdgeVisual edgeVisual = edgeVisuals.get(edge.key());
            if (edgeVisual == null || !edgeVisual.isValid()) {
                if (edgeVisual != null) {
                    edgeVisual.remove();
                }
                edgeVisuals.put(edge.key(), new EdgeVisual(edge, leftLocation, rightLocation));
            } else {
                edgeVisual.teleport(leftLocation, rightLocation);
            }
            if (edgeProgress != null) edgeProgress.record(true);
        }

        edgeVisuals.entrySet().removeIf(entry -> {
            if (activeEdgeKeys.contains(entry.getKey())) {
                return false;
            }
            entry.getValue().remove();
            return true;
        });
        if (edgeProgress != null) edgeProgress.finish();
    }

    /**
     * 同じ nodeId でも表示内容を含むノード定義が変化したかを判定します。
     *
     * @param current 現在表示中のノード定義
     * @param updated 再読込後のノード定義
     * @return 内容が異なる場合は {@code true}
     */
    static boolean nodeDefinitionsDiffer(
            @NotNull SkillTreeNodeDefinition current,
            @NotNull SkillTreeNodeDefinition updated
    ) {
        return !current.equals(updated);
    }

    private void removeNodeVisual(@NotNull String nodeId) {
        NodeVisual removed = nodeVisuals.remove(nodeId);
        if (removed != null) {
            removed.remove();
        }
    }

    private void removeAdminPositionVisual(@NotNull String nodeId) {
        AdminPositionVisual removed = adminPositionVisuals.remove(nodeId);
        if (removed != null) {
            removed.remove();
        }
    }

    private void removeEdgeVisual(@NotNull String edgeKey) {
        EdgeVisual removed = edgeVisuals.remove(edgeKey);
        if (removed != null) {
            removed.remove();
        }
    }

    private @NotNull RenderMode resolveMode(@NotNull Player player) {
        return resolveMode(player, AstPlayerCache.get(player));
    }

    private @NotNull RenderMode resolveMode(@NotNull Player player, @Nullable AstPlayer astPlayer) {
        if (service.isAdminMode(astPlayer)) {
            return RenderMode.ADMIN;
        }
        if (service.isPlayerModeSkillTree(player) && service.isSkillTreeVisualReady(player)) {
            return RenderMode.PLAYER;
        }
        return RenderMode.HIDDEN;
    }

    /**
     * 1回の描画で共有するモード・位置・軽量表示設定を取得します。
     *
     * @param player 表示対象プレイヤー
     * @return メインスレッド内の描画用スナップショット
     */
    private @NotNull ViewerRenderContext createViewerRenderContext(@NotNull Player player) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        RenderMode mode = resolveMode(player, astPlayer);
        return new ViewerRenderContext(mode, astPlayer, player.getLocation(),
                service.isLightweightDisplayEnabled(player.getUniqueId()));
    }

    private @NotNull EdgeState resolveEdgeState(
            @NotNull ViewerRenderContext context,
            @NotNull SkillTreeEdge edge
    ) {
        if (context.mode() == RenderMode.ADMIN) {
            return EdgeState.ADMIN;
        }
        if (context.mode() != RenderMode.PLAYER || context.astPlayer() == null) {
            return EdgeState.HIDDEN;
        }

        SkillTreeNodeDefinition leftNode = service.getNode(edge.sourceNodeId());
        SkillTreeNodeDefinition rightNode = service.getNode(edge.targetNodeId());
        if (leftNode == null || rightNode == null) {
            return EdgeState.HIDDEN;
        }
        if (!service.isNodeVisible(context.astPlayer(), leftNode)
                || !service.isNodeVisible(context.astPlayer(), rightNode)) {
            return EdgeState.HIDDEN;
        }

        SkillTreeService.NodePresentationSnapshot snapshot = context.nodePresentationSnapshot();
        boolean leftUnlocked = snapshot.activeUnlockedNodeIds().contains(leftNode.nodeId());
        boolean rightUnlocked = snapshot.activeUnlockedNodeIds().contains(rightNode.nodeId());
        if (leftUnlocked && rightUnlocked) {
            return EdgeState.UNLOCKED;
        }
        if (leftUnlocked || rightUnlocked) {
            return EdgeState.CONNECTED;
        }
        return EdgeState.LOCKED;
    }

    /**
     * 描画周期内で共有したviewer位置から表示範囲を判定します。
     *
     * @param viewerLocation 表示対象プレイヤーの位置
     * @param location 表示基準位置
     * @return 同じワールドの表示範囲内なら {@code true}
     */
    private boolean isVisibleTo(@NotNull Location viewerLocation, @Nullable Location location) {
        double viewDistance = service.viewDistance();
        return location != null
                && location.getWorld() != null
                && viewerLocation.getWorld() == location.getWorld()
                && viewerLocation.distanceSquared(location) <= viewDistance * viewDistance;
    }

    private boolean isBeamVisibleTo(@NotNull Player player, @Nullable Location location) {
        return location != null
                && location.getWorld() != null
                && player.getWorld() == location.getWorld();
    }

    /**
     * 2地点のXZ平面上の距離を返します。
     *
     * @param left 一方の地点
     * @param right 他方の地点
     * @return XZ平面上のユークリッド距離
     */
    private static double horizontalDistance(@NotNull Location left, @NotNull Location right) {
        double deltaX = left.getX() - right.getX();
        double deltaZ = left.getZ() - right.getZ();
        return Math.sqrt(deltaX * deltaX + deltaZ * deltaZ);
    }

    static @NotNull NodeBeamState resolveNodeBeamState(
            @NotNull SkillTreeNodeDefinition node,
            boolean skillNodeHighlightEnabled,
            @NotNull Set<StatusType> statusFilter
    ) {
        if (!statusFilter.isEmpty()) {
            Set<StatusType> nodeStatusTypes = new HashSet<>();
            node.statusEffects().forEach(effect -> nodeStatusTypes.add(effect.statusType()));
            if (node.statusChoice() != null) {
                node.statusChoice().options().forEach(option -> nodeStatusTypes.add(option.status()));
            }
            if (nodeStatusTypes.stream().anyMatch(statusFilter::contains)) {
                return statusFilter.size() > 1 && nodeStatusTypes.containsAll(statusFilter)
                        ? NodeBeamState.FILTER_ALL
                        : NodeBeamState.FILTER_MATCH;
            }
        }
        return skillNodeHighlightEnabled && !node.skillEffects().isEmpty()
                ? NodeBeamState.SKILL
                : NodeBeamState.HIDDEN;
    }

    private @Nullable SharedParticleDefinition edgeParticle(@NotNull EdgeState state) {
        return switch (state) {
            case ADMIN -> SharedParticleDefinitions.SKILLTREE_EDGE_ADMIN_DUST;
            case LOCKED -> SharedParticleDefinitions.SKILLTREE_EDGE_LOCKED_DUST;
            case CONNECTED -> SharedParticleDefinitions.SKILLTREE_EDGE_CONNECTED_DUST;
            case UNLOCKED -> SharedParticleDefinitions.SKILLTREE_EDGE_UNLOCKED_DUST;
            case HIDDEN -> null;
        };
    }

    private boolean isChunkLoaded(@NotNull Location location) {
        World world = location.getWorld();
        return world != null && world.isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    private void ensureNodeLight(@NotNull Location location) {
        if (location.getWorld() == null) {
            return;
        }
        BlockData desired = Material.LIGHT.createBlockData();
        if (desired instanceof Levelled levelled) {
            levelled.setLevel(NODE_LIGHT_LEVEL);
        }
        BlockData current = location.getBlock().getBlockData();
        if (current.getMaterial() == Material.LIGHT
                && current instanceof Levelled levelled
                && levelled.getLevel() == NODE_LIGHT_LEVEL) {
            return;
        }
        location.getBlock().setBlockData(desired, false);
    }

    private @NotNull Location itemLocation(@NotNull Location location, double yOffset) {
        return location.clone().add(0.0D, yOffset, 0.0D);
    }

    private @NotNull Location textLocation(@NotNull Location location) {
        return location.clone().add(0.0D, TEXT_Y_OFFSET, 0.0D);
    }

    private @NotNull Location nodeTextLocation(@NotNull Location location) {
        return location.clone().add(0.0D, NODE_TEXT_Y_OFFSET, 0.0D);
    }

    private static @NotNull Location interpolate(@NotNull Location left, @NotNull Location right, double t) {
        Vector vector = left.toVector().multiply(1.0D - t).add(right.toVector().multiply(t));
        return vector.toLocation(left.getWorld()).add(0.0D, EDGE_Y_OFFSET, 0.0D);
    }

    /**
     * edge の長さに応じた Bedrock 向けの最大密度候補点数を返します。
     *
     * @param edgeLength edge の両端間の距離
     * @return 最大密度向け候補点数。無効または長さ0以下の場合は {@code 0}
     */
    static int bedrockEdgeParticleCount(double edgeLength) {
        if (!Double.isFinite(edgeLength) || edgeLength <= 0.0D) {
            return 0;
        }
        return Math.min(
                BEDROCK_EDGE_PARTICLE_MAX_COUNT,
                Math.max(
                        BEDROCK_EDGE_PARTICLE_MIN_COUNT,
                        (int) Math.ceil(edgeLength / BEDROCK_EDGE_PARTICLE_SPACING)
                )
        );
    }

    /**
     * edge の両端のノード表示に重ならない Bedrock 向け最大密度候補位置を生成します。
     *
     * @param left edge の一方の端点
     * @param right edge のもう一方の端点
     * @return edge 内部へ等間隔に配置した粒子位置
     */
    static @NotNull List<Location> bedrockEdgeParticleLocations(
            @NotNull Location left,
            @NotNull Location right
    ) {
        Vector direction = right.toVector().subtract(left.toVector());
        int count = bedrockEdgeParticleCount(direction.length());
        if (count == 0) {
            return List.of();
        }

        List<Location> locations = new ArrayList<>(count);
        for (int index = 1; index <= count; index++) {
            locations.add(interpolate(left, right, (double) index / (count + 1.0D)));
        }
        return List.copyOf(locations);
    }

    private @NotNull Component component(@NotNull String text) {
        return LegacyComponentSerializer.legacySection().deserialize(ColorCodeUtil.translateAlternateColorCodes(text));
    }

    private @NotNull SkillTreePacketDisplay.PacketEntity packetItemDisplay(
            @NotNull Location location,
            @NotNull ItemStack itemStack,
            float scale,
            double yOffset,
            boolean glowing
    ) {
        return packetDisplay.item(itemLocation(location, yOffset), itemStack, scale, ItemDisplay.ItemDisplayTransform.FIXED, glowing);
    }

    private @NotNull SkillTreePacketDisplay.PacketEntity packetTextDisplay(
            @NotNull Location location,
            @NotNull Component text,
            float scale
    ) {
        return packetDisplay.text(textLocation(location), text, scale);
    }

    private @NotNull SkillTreePacketDisplay.PacketEntity packetNodeTextDisplay(
            @NotNull Location location,
            @NotNull Component text,
            float scale
    ) {
        return packetDisplay.text(nodeTextLocation(location), text, scale);
    }

    private @NotNull SkillTreePacketDisplay.PacketEntity packetNodeBeamDisplay(
            @NotNull Location location,
            @NotNull Material material
    ) {
        return packetDisplay.beam(nodeBeamLocation(location), material, nodeBeamTransform());
    }

    private @NotNull SkillTreePacketDisplay.PacketEntity packetEdgeDisplay(
            @NotNull Location left,
            @NotNull Location right,
            @NotNull Material material
    ) {
        Location start = interpolate(left, right, 0.0D);
        Location end = interpolate(left, right, 1.0D);
        return packetDisplay.block(start, material, edgeTransform(start, end));
    }

    private @NotNull SkillTreePacketDisplay.EdgeTransform edgeTransform(@NotNull Location start, @NotNull Location end) {
        Vector direction = end.toVector().subtract(start.toVector());
        float length = (float) Math.max(0.01D, direction.length());
        Vector normalized = direction.normalize();
        Quaternionf rotation = new Quaternionf().rotationTo(
                new Vector3f(1.0F, 0.0F, 0.0F),
                new Vector3f((float) normalized.getX(), (float) normalized.getY(), (float) normalized.getZ())
        );
        return new SkillTreePacketDisplay.EdgeTransform(
                new Vector3f(0.0F, -EDGE_THICKNESS * 0.5F, -EDGE_THICKNESS * 0.5F),
                new Vector3f(length, EDGE_THICKNESS, EDGE_THICKNESS),
                rotation
        );
    }

    private @NotNull Location nodeBeamLocation(@NotNull Location location) {
        return location.clone().add(0.0D, NODE_BEAM_Y_OFFSET, 0.0D);
    }

    /**
     * ノード強調ビームをクリック判定するための境界箱を返します。
     *
     * @param location ノード基準位置
     * @return ビーム全長を覆う軸平行境界箱
     */
    static @NotNull BoundingBox nodeBeaconHitbox(@NotNull Location location) {
        double halfWidth = NODE_BEAM_WIDTH * 0.5D;
        double halfDepth = NODE_BEAM_DEPTH * 0.5D;
        return new BoundingBox(
                location.getX() - halfWidth,
                location.getY() + NODE_BEAM_Y_OFFSET,
                location.getZ() - halfDepth,
                location.getX() + halfWidth,
                location.getY() + NODE_BEAM_Y_OFFSET + NODE_BEAM_HEIGHT,
                location.getZ() + halfDepth
        );
    }

    /**
     * ノードの水平距離から、プレイヤーごとの強調ビーム拡大率を求めます。
     * 5m以上は等倍、1m以下は0、間は線形補間します。
     *
     * @param horizontalDistance ノードまでのXZ平面上の距離
     * @return 0.0から1.0までの一様スケール
     */
    static float nodeBeaconScale(double horizontalDistance) {
        if (!Double.isFinite(horizontalDistance) || horizontalDistance >= NODE_BEACON_FULL_SCALE_DISTANCE) {
            return 1.0F;
        }
        if (horizontalDistance <= NODE_BEACON_HIDDEN_DISTANCE) {
            return 0.0F;
        }
        return (float) ((horizontalDistance - NODE_BEACON_HIDDEN_DISTANCE)
                / (NODE_BEACON_FULL_SCALE_DISTANCE - NODE_BEACON_HIDDEN_DISTANCE));
    }

    /**
     * ノード強調ビームがクリック対象として残る拡大率かを判定します。
     *
     * @param horizontalDistance ノードまでのXZ平面上の距離
     * @return scaleが0より大きく、プレイヤーから視認可能なら {@code true}
     */
    static boolean isNodeBeaconClickable(double horizontalDistance) {
        return nodeBeaconScale(horizontalDistance) > 0.0F;
    }

    private @NotNull SkillTreePacketDisplay.BeamTransform nodeBeamTransform() {
        return nodeBeamTransform(1.0F);
    }

    /**
     * 指定倍率を反映したノード強調ビームの変形を作成します。
     *
     * @param scale X/Y/Zへ一様適用する0.0から1.0までの倍率
     * @return ビーム描画用の変形
     */
    private @NotNull SkillTreePacketDisplay.BeamTransform nodeBeamTransform(float scale) {
        return new SkillTreePacketDisplay.BeamTransform(
                new Vector3f(-NODE_BEAM_WIDTH * scale * 0.5F, 0.0F, -NODE_BEAM_DEPTH * scale * 0.5F),
                new Vector3f(NODE_BEAM_WIDTH * scale, NODE_BEAM_HEIGHT * scale, NODE_BEAM_DEPTH * scale),
                new Quaternionf()
        );
    }

    /** 一回のviewer更新で共有する表示モードとノード状態です。 */
    private final class ViewerRenderContext {
        private final @NotNull RenderMode mode;
        private final @Nullable AstPlayer astPlayer;
        private final @NotNull Location viewerLocation;
        private final boolean lightweightDisplay;
        private @Nullable SkillTreeService.NodePresentationSnapshot nodePresentationSnapshot;

        private ViewerRenderContext(
                @NotNull RenderMode mode,
                @Nullable AstPlayer astPlayer,
                @NotNull Location viewerLocation,
                boolean lightweightDisplay
        ) {
            this.mode = mode;
            this.astPlayer = astPlayer;
            this.viewerLocation = viewerLocation;
            this.lightweightDisplay = lightweightDisplay;
        }

        private @NotNull RenderMode mode() {
            return mode;
        }

        private @Nullable AstPlayer astPlayer() {
            return astPlayer;
        }

        private @NotNull SkillTreeService.NodePresentationSnapshot nodePresentationSnapshot() {
            if (nodePresentationSnapshot == null) {
                if (astPlayer == null) {
                    throw new IllegalStateException("Player render context has no AstPlayer.");
                }
                nodePresentationSnapshot = service.createNodePresentationSnapshot(astPlayer);
            }
            return nodePresentationSnapshot;
        }
    }

    private enum RenderMode {
        HIDDEN,
        ADMIN,
        PLAYER
    }

    enum NodeBeamState {
        HIDDEN(Material.AIR),
        SKILL(Material.YELLOW_STAINED_GLASS),
        FILTER_MATCH(Material.PURPLE_STAINED_GLASS),
        FILTER_ALL(Material.MAGENTA_STAINED_GLASS);

        private final Material material;

        NodeBeamState(@NotNull Material material) {
            this.material = material;
        }
    }

    private record ViewerEmphasisState(
            boolean skillNodeHighlightEnabled,
            @NotNull Set<StatusType> statusFilter
    ) {
        private static final ViewerEmphasisState DEFAULT = new ViewerEmphasisState(true, Set.of());

        private ViewerEmphasisState {
            statusFilter = Set.copyOf(statusFilter);
        }
    }

    private enum EdgeState {
        HIDDEN(Material.AIR),
        ADMIN(Material.YELLOW_STAINED_GLASS),
        LOCKED(Material.RED_STAINED_GLASS),
        CONNECTED(Material.BLUE_STAINED_GLASS),
        UNLOCKED(Material.LIME_STAINED_GLASS);

        private final Material material;

        EdgeState(@NotNull Material material) {
            this.material = material;
        }
    }

    private final class AdminPositionVisual {
        private final Location baseLocation;
        private final SkillTreePacketDisplay.PacketEntity item;
        private final SkillTreePacketDisplay.PacketEntity marker;
        private final SkillTreePacketDisplay.PacketEntity label;
        private final Set<UUID> visibleViewers = new HashSet<>();

        private AdminPositionVisual(@NotNull String nodeId, @NotNull Location location) {
            this.baseLocation = location.clone();
            this.item = packetItemDisplay(location, new ItemStack(Material.ARMOR_STAND), ADMIN_ITEM_SCALE, ADMIN_ITEM_Y_OFFSET, false);
            this.marker = packetTextDisplay(location, component("&d*"), ADMIN_TEXT_SCALE);
            Location labelLocation = location.clone().add(0.0D, 0.45D, 0.0D);
            this.label = packetTextDisplay(labelLocation, component("&d" + nodeId), ADMIN_TEXT_SCALE);
        }

        private void teleport(@NotNull Location location) {
            if (sameLocation(baseLocation, location)) {
                return;
            }
            hideCurrentViewers();
            baseLocation.setWorld(location.getWorld());
            baseLocation.setX(location.getX());
            baseLocation.setY(location.getY());
            baseLocation.setZ(location.getZ());
            item.move(itemLocation(location, ADMIN_ITEM_Y_OFFSET));
            marker.move(textLocation(location));
            label.move(textLocation(location.clone().add(0.0D, 0.45D, 0.0D)));
            showCurrentViewers();
        }

        private void updateViewer(@NotNull Player player, boolean visible) {
            UUID playerId = player.getUniqueId();
            if (!visible) {
                if (!visibleViewers.remove(playerId)) {
                    return;
                }
                destroy(player, item, marker, label);
                return;
            }
            if (!visibleViewers.add(playerId)) {
                return;
            }
            spawn(player, item, marker, label);
        }

        private void pruneViewers(@NotNull Set<UUID> onlineViewerIds) {
            visibleViewers.removeIf(playerId -> !onlineViewerIds.contains(playerId));
        }

        private boolean isValid() {
            return true;
        }

        private void remove() {
            hideCurrentViewers();
            visibleViewers.clear();
        }

        private void hideCurrentViewers() {
            for (UUID playerId : visibleViewers) {
                Player player = plugin.getServer().getPlayer(playerId);
                if (player != null) {
                    destroy(player, item, marker, label);
                }
            }
        }

        private void showCurrentViewers() {
            for (UUID playerId : visibleViewers) {
                Player player = plugin.getServer().getPlayer(playerId);
                if (player != null) {
                    spawn(player, item, marker, label);
                }
            }
        }
    }

    private final class NodeVisual {
        private final SkillTreeNodeDefinition node;
        private final Location baseLocation;
        private final Interaction interaction;
        private final SkillTreePacketDisplay.PacketEntity lockedItem;
        private final SkillTreePacketDisplay.PacketEntity unlockedItem;
        private final SkillTreePacketDisplay.PacketEntity beam;
        private final Map<NodeSelectedItemKey, SkillTreePacketDisplay.PacketEntity> selectedItems = new HashMap<>();
        private final Map<NodeLabelKey, SkillTreePacketDisplay.PacketEntity> labels = new HashMap<>();
        private final Map<UUID, NodeRenderState> viewerStates = new HashMap<>();
        private final Map<UUID, NodeBeamState> beamViewerStates = new HashMap<>();
        private final Map<UUID, Float> beamViewerScales = new HashMap<>();

        private NodeVisual(@NotNull SkillTreeNodeDefinition node, @NotNull Location location) {
            this.node = node;
            this.baseLocation = location.clone();
            this.interaction = createNodeInteraction(location, node.nodeId());
            this.lockedItem = packetItemDisplay(location, service.createNodeDisplayItem(node, false), NODE_ITEM_SCALE, NODE_ITEM_Y_OFFSET, false);
            this.unlockedItem = packetItemDisplay(location, service.createNodeDisplayItem(node, true), NODE_ITEM_SCALE, NODE_ITEM_Y_OFFSET, true);
            this.beam = packetNodeBeamDisplay(location, NodeBeamState.SKILL.material);
        }

        private @NotNull SkillTreeNodeDefinition node() {
            return node;
        }

        private void teleport(@NotNull Location location) {
            if (sameLocation(baseLocation, location)) {
                return;
            }
            hideCurrentViewers();
            baseLocation.setWorld(location.getWorld());
            baseLocation.setX(location.getX());
            baseLocation.setY(location.getY());
            baseLocation.setZ(location.getZ());
            interaction.teleport(location);
            Location itemLocation = itemLocation(location, NODE_ITEM_Y_OFFSET);
            Location nodeTextLocation = nodeTextLocation(location);
            lockedItem.move(itemLocation);
            unlockedItem.move(itemLocation);
            selectedItems.values().forEach(item -> item.move(itemLocation));
            packetDisplay.moveBeam(beam, nodeBeamLocation(location), NodeBeamState.SKILL.material, nodeBeamTransform());
            labels.values().forEach(label -> label.move(nodeTextLocation));
            showCurrentViewers();
        }

        /**
         * ノード本体とラベルの表示状態を独立して更新し、変更したentityだけを送信します。
         *
         * @param player 送信先プレイヤー
         * @param visible アイコンの表示可否。ラベルの表示距離には依存しません
         * @param nodePresentationState 解放・条件の表示状態
         * @param labelDetail ラベルの表示段階
         * @param nextBeamState 強調ビームの表示状態
         * @param selected 解放済みノードの選択結果
         */
        private void updateViewer(
                @NotNull Player player,
                boolean visible,
                @NotNull SkillTreeService.NodePresentationState nodePresentationState,
                @NotNull SkillTreeService.NodeLabelDetail labelDetail,
                @NotNull NodeBeamState nextBeamState,
                @Nullable SkillTreeStatusChoice.Option selected
        ) {
            NodeRenderState nextState = visible
                    ? new NodeRenderState(true, nodePresentationState, labelDetail, selected)
                    : NodeRenderState.HIDDEN;
            UUID playerId = player.getUniqueId();
            NodeRenderState previousState = viewerStates.getOrDefault(playerId, NodeRenderState.HIDDEN);

            if (!previousState.equals(nextState)) {
                if (nextState.hidden()) {
                    viewerStates.remove(playerId);
                } else {
                    viewerStates.put(playerId, nextState);
                }
                updateState(player, previousState, nextState);
            }
            updateBeamViewer(player, nextBeamState);
        }

        /**
         * 表示済みノードのラベルだけを距離に合わせ、アイコンとビームを維持します。
         *
         * @param player 送信先プレイヤー
         * @param viewerLocation 描画周期開始時のプレイヤー位置
         */
        private void refreshViewerLabel(@NotNull Player player, @NotNull Location viewerLocation) {
            UUID playerId = player.getUniqueId();
            NodeRenderState previousState = viewerStates.getOrDefault(playerId, NodeRenderState.HIDDEN);
            if (previousState.hidden()) {
                return;
            }
            SkillTreeService.NodeLabelDetail detail = SkillTreeService.nodeLabelDetail(viewerLocation, baseLocation, true);
            if (previousState.labelDetail() != detail) {
                NodeRenderState nextState = new NodeRenderState(true, previousState.presentationState(), detail, previousState.selected());
                viewerStates.put(playerId, nextState);
                updateState(player, previousState, nextState);
            }
        }

        /**
         * 状態間で同じアイコンを再送せず、ラベルを含めた表示差分だけを反映します。
         *
         * @param player 送信先プレイヤー
         * @param previousState 現在の表示状態
         * @param nextState 反映する表示状態
         */
        private void updateState(@NotNull Player player, @NotNull NodeRenderState previousState, @NotNull NodeRenderState nextState) {
            SkillTreePacketDisplay.PacketEntity previousItem = previousState.hidden() ? null : resolveItem(previousState);
            SkillTreePacketDisplay.PacketEntity nextItem = nextState.hidden() ? null : resolveItem(nextState);
            if (previousItem != nextItem) {
                if (previousItem != null) {
                    previousItem.destroy(player);
                }
                if (nextItem != null) {
                    nextItem.spawn(player);
                }
            }
            SkillTreePacketDisplay.PacketEntity previousLabel = previousState.hidden() ? null : resolveLabel(previousState);
            SkillTreePacketDisplay.PacketEntity nextLabel = nextState.hidden() ? null : resolveLabel(nextState);
            if (previousLabel != nextLabel) {
                if (previousLabel != null) {
                    previousLabel.destroy(player);
                }
                if (nextLabel != null) {
                    nextLabel.spawn(player);
                }
            }
        }

        private void hideState(@NotNull Player player, @NotNull NodeRenderState state) {
            if (state.hidden()) {
                return;
            }
            SkillTreePacketDisplay.PacketEntity item = resolveItem(state);
            SkillTreePacketDisplay.PacketEntity label = resolveLabel(state);
            if (label == null) {
                destroy(player, item);
                return;
            }
            destroy(player, item, label);
        }

        private void showState(@NotNull Player player, @NotNull NodeRenderState state) {
            if (state.hidden()) {
                return;
            }
            SkillTreePacketDisplay.PacketEntity item = resolveItem(state);
            SkillTreePacketDisplay.PacketEntity label = resolveLabel(state);
            if (label == null) {
                spawn(player, item);
                return;
            }
            spawn(player, item, label);
        }

        private @NotNull SkillTreePacketDisplay.PacketEntity resolveItem(
                @NotNull NodeRenderState state
        ) {
            boolean active = state.presentationState() == SkillTreeService.NodePresentationState.UNLOCKED;
            if (state.selected() != null) {
                return selectedItems.computeIfAbsent(new NodeSelectedItemKey(state.selected(), active), key -> packetItemDisplay(
                        baseLocation, service.createSelectedNodeDisplayItem(node, key.option(), key.active()),
                        NODE_ITEM_SCALE, NODE_ITEM_Y_OFFSET, key.active()));
            }
            return active ? unlockedItem : lockedItem;
        }

        /**
         * 必要なラベルだけを生成して共有し、未表示の状態・詳細段階のmetadata生成を省きます。
         *
         * @param state ラベルを解決するノード表示状態
         * @return キャッシュしたpacket entity。ラベル非表示ならnull
         */
        private @Nullable SkillTreePacketDisplay.PacketEntity resolveLabel(@NotNull NodeRenderState state) {
            if (state.labelDetail() == SkillTreeService.NodeLabelDetail.HIDDEN) {
                return null;
            }
            return labels.computeIfAbsent(new NodeLabelKey(state.presentationState(), state.labelDetail(), state.selected()), key ->
                    packetNodeTextDisplay(baseLocation, service.nodeFieldLabel(node, key.presentationState(), key.labelDetail(), key.selected()),
                            key.labelDetail() == SkillTreeService.NodeLabelDetail.DETAILED ? NODE_TEXT_SCALE : NODE_TEXT_COMPACT_SCALE));
        }

        private void updateBeamViewer(@NotNull Player player, @NotNull NodeBeamState nextState) {
            UUID playerId = player.getUniqueId();
            NodeBeamState previousState = beamViewerStates.getOrDefault(playerId, NodeBeamState.HIDDEN);
            if (nextState == NodeBeamState.HIDDEN) {
                beamViewerStates.remove(playerId);
                beamViewerScales.remove(playerId);
                if (previousState != NodeBeamState.HIDDEN) {
                    beam.destroy(player);
                }
                return;
            }
            float nextScale = nodeBeaconScale(horizontalDistance(player.getLocation(), baseLocation));
            Float previousScale = beamViewerScales.put(playerId, nextScale);
            beamViewerStates.put(playerId, nextState);
            if (previousState == NodeBeamState.HIDDEN) {
                packetDisplay.spawnBeam(player, beam, nextState.material, nodeBeamTransform(nextScale));
                return;
            }
            if (previousState != nextState
                    || previousScale == null
                    || Float.compare(previousScale, nextScale) != 0) {
                packetDisplay.updateBeam(player, beam, nextState.material, nodeBeamTransform(nextScale));
            }
        }

        /**
         * 現在ビームを表示しているプレイヤーへ、距離変化分だけscale metadataを送信します。
         */
        private void refreshBeamScales() {
            for (Map.Entry<UUID, NodeBeamState> entry : beamViewerStates.entrySet()) {
                Player player = plugin.getServer().getPlayer(entry.getKey());
                if (player == null) {
                    continue;
                }
                float nextScale = nodeBeaconScale(horizontalDistance(player.getLocation(), baseLocation));
                Float previousScale = beamViewerScales.put(entry.getKey(), nextScale);
                if (previousScale == null || Float.compare(previousScale, nextScale) != 0) {
                    packetDisplay.updateBeam(player, beam, entry.getValue().material, nodeBeamTransform(nextScale));
                }
            }
        }

        private void pruneViewers(@NotNull Set<UUID> onlineViewerIds) {
            viewerStates.entrySet().removeIf(entry -> !onlineViewerIds.contains(entry.getKey()));
            beamViewerStates.entrySet().removeIf(entry -> !onlineViewerIds.contains(entry.getKey()));
            beamViewerScales.entrySet().removeIf(entry -> !onlineViewerIds.contains(entry.getKey()));
        }

        private boolean isValid() {
            return interaction.isValid();
        }

        private void remove() {
            hideCurrentViewers();
            viewerStates.clear();
            beamViewerStates.clear();
            beamViewerScales.clear();
            interaction.remove();
        }

        private void hideCurrentViewers() {
            for (Map.Entry<UUID, NodeRenderState> entry : viewerStates.entrySet()) {
                Player player = plugin.getServer().getPlayer(entry.getKey());
                if (player != null) {
                    hideState(player, entry.getValue());
                }
            }
            for (UUID playerId : beamViewerStates.keySet()) {
                Player player = plugin.getServer().getPlayer(playerId);
                if (player != null) {
                    beam.destroy(player);
                }
            }
        }

        private void showCurrentViewers() {
            for (Map.Entry<UUID, NodeRenderState> entry : viewerStates.entrySet()) {
                Player player = plugin.getServer().getPlayer(entry.getKey());
                if (player != null) {
                    showState(player, entry.getValue());
                }
            }
            for (Map.Entry<UUID, NodeBeamState> entry : beamViewerStates.entrySet()) {
                Player player = plugin.getServer().getPlayer(entry.getKey());
                if (player != null) {
                    float scale = beamViewerScales.getOrDefault(entry.getKey(), 1.0F);
                    packetDisplay.spawnBeam(player, beam, entry.getValue().material, nodeBeamTransform(scale));
                }
            }
        }
    }

    /**
     * packet-only ノード表示へ左右クリックを届ける不可視 hitbox を生成します。
     *
     * @param location ノード基準位置
     * @param nodeId hitbox が示す nodeId
     * @return サーバーが追跡する非永続 Interaction entity
     * @throws IllegalArgumentException ワールドを解決できない場合
     */
    private @NotNull Interaction createNodeInteraction(
            @NotNull Location location,
            @NotNull String nodeId
    ) {
        World world = location.getWorld();
        if (world == null) {
            throw new IllegalArgumentException("skill tree node location must have a world");
        }
        return world.spawn(location, Interaction.class, interaction -> {
            interaction.setInteractionWidth(NODE_INTERACTION_WIDTH);
            interaction.setInteractionHeight(NODE_INTERACTION_HEIGHT);
            interaction.setResponsive(true);
            interaction.setPersistent(false);
            interaction.setGravity(false);
            interaction.setInvulnerable(true);
            interaction.setSilent(true);
            interaction.addScoreboardTag(SkillTreeService.NODE_INTERACTION_TAG);
            service.tagNodeInteraction(interaction, nodeId);
        });
    }

    private record NodeSelectedItemKey(@NotNull SkillTreeStatusChoice.Option option, boolean active) {
    }

    private record NodeLabelKey(
            @NotNull SkillTreeService.NodePresentationState presentationState,
            @NotNull SkillTreeService.NodeLabelDetail labelDetail,
            @Nullable SkillTreeStatusChoice.Option selected
    ) {
    }

    private record NodeRenderState(
            boolean visible,
            @NotNull SkillTreeService.NodePresentationState presentationState,
            @NotNull SkillTreeService.NodeLabelDetail labelDetail,
            @Nullable SkillTreeStatusChoice.Option selected
    ) {
        private static final NodeRenderState HIDDEN =
                new NodeRenderState(false, SkillTreeService.NodePresentationState.BLOCKED, SkillTreeService.NodeLabelDetail.HIDDEN, null);

        /** ラベル段階とは独立したノード本体の非表示状態を返します。 */
        private boolean hidden() {
            return !visible;
        }
    }

    private final class EdgeVisual {
        private final SkillTreeEdge edge;
        private final SkillTreePacketDisplay.PacketEntity block;
        private final Map<UUID, EdgeState> viewerStates = new HashMap<>();
        private Location leftLocation;
        private Location rightLocation;
        private Location midpoint;
        private List<Location> bedrockParticleLocations;

        private EdgeVisual(@NotNull SkillTreeEdge edge, @NotNull Location left, @NotNull Location right) {
            this.edge = edge;
            this.block = packetEdgeDisplay(left, right, EdgeState.LOCKED.material);
            this.leftLocation = left.clone();
            this.rightLocation = right.clone();
            this.midpoint = interpolate(left, right, 0.5D);
            this.bedrockParticleLocations = bedrockEdgeParticleLocations(left, right);
        }

        private @NotNull SkillTreeEdge edge() {
            return edge;
        }

        private @NotNull Location midpoint() {
            return midpoint.clone();
        }

        private void teleport(@NotNull Location left, @NotNull Location right) {
            if (sameLocation(leftLocation, left) && sameLocation(rightLocation, right)) {
                return;
            }
            hideCurrentViewers();
            leftLocation = left.clone();
            rightLocation = right.clone();
            Location start = interpolate(left, right, 0.0D);
            Location end = interpolate(left, right, 1.0D);
            packetDisplay.moveBlock(block, start, EdgeState.LOCKED.material, edgeTransform(start, end));
            midpoint = interpolate(left, right, 0.5D);
            bedrockParticleLocations = bedrockEdgeParticleLocations(left, right);
            showCurrentViewers();
        }

        private @NotNull List<Location> bedrockParticleLocations() {
            return bedrockParticleLocations;
        }

        private void updateViewer(@NotNull Player player, @NotNull EdgeState nextState) {
            UUID playerId = player.getUniqueId();
            EdgeState previousState = viewerStates.getOrDefault(playerId, EdgeState.HIDDEN);

            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null && astPlayer.isBedrock()) {
                if (previousState != EdgeState.HIDDEN) {
                    block.destroy(player);
                }
                viewerStates.remove(playerId);
                return;
            }

            if (previousState == nextState) {
                return;
            }

            if (nextState == EdgeState.HIDDEN) {
                viewerStates.remove(playerId);
            } else {
                viewerStates.put(playerId, nextState);
            }

            if (previousState == EdgeState.HIDDEN) {
                block.spawn(player);
            }
            if (nextState == EdgeState.HIDDEN) {
                block.destroy(player);
            } else {
                packetDisplay.updateBlock(player, block, nextState.material);
            }
        }

        private void pruneViewers(@NotNull Set<UUID> onlineViewerIds) {
            viewerStates.entrySet().removeIf(entry -> !onlineViewerIds.contains(entry.getKey()));
        }

        private boolean isValid() {
            return true;
        }

        private void remove() {
            hideCurrentViewers();
            viewerStates.clear();
        }

        private void hideCurrentViewers() {
            for (UUID playerId : viewerStates.keySet()) {
                Player player = plugin.getServer().getPlayer(playerId);
                if (player != null) {
                    block.destroy(player);
                }
            }
        }

        private void showCurrentViewers() {
            for (Map.Entry<UUID, EdgeState> entry : viewerStates.entrySet()) {
                Player player = plugin.getServer().getPlayer(entry.getKey());
                if (player != null && entry.getValue() != EdgeState.HIDDEN) {
                    block.spawn(player);
                    packetDisplay.updateBlock(player, block, entry.getValue().material);
                }
            }
        }
    }

    private boolean sameLocation(@NotNull Location left, @NotNull Location right) {
        return left.getWorld() == right.getWorld()
                && Double.compare(left.getX(), right.getX()) == 0
                && Double.compare(left.getY(), right.getY()) == 0
                && Double.compare(left.getZ(), right.getZ()) == 0;
    }

    private void spawn(@NotNull Player player, @NotNull SkillTreePacketDisplay.PacketEntity... entities) {
        for (SkillTreePacketDisplay.PacketEntity entity : entities) {
            entity.spawn(player);
        }
    }

    private void destroy(@NotNull Player player, @NotNull SkillTreePacketDisplay.PacketEntity... entities) {
        for (SkillTreePacketDisplay.PacketEntity entity : entities) {
            entity.destroy(player);
        }
    }
}
