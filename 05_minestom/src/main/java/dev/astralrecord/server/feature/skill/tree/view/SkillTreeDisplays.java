package dev.astralrecord.server.feature.skill.tree.view;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.combat.CombatDisplay;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.input.ActionRingIcons;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.item.ItemTooltip;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/**
 * スキルツリーの統一デザイン2層ハイブリッド描画（遠景静的ベース＋同デザインの軽量フラット動的オーバーレイ
 * ＋近景アイコン＋2段階LODラベル＋単一当たり判定）と俯瞰モードをプレイヤー単位で管理する。
 */
public final class SkillTreeDisplays {
    private static final String TREE = "skill_tree";
    private static final int FOCUS_TICKS = 2;
    private static final int REFRESH_TICKS = 10;
    private static final double NEAR_RADIUS = 24d;
    private static final int MAX_NEAR_NODES = 48;
    private static final double LABEL_RADIUS = 20d;
    private static final int MAX_AMBIENT_LABELS = 24;
    private static final double BEDROCK_RADIUS = 24d;
    private static final int MAX_BEDROCK_NODES = 32;
    private static final int MAX_SKILL_BEACONS = 48;
    private static final double MOVE_THRESHOLD_SQ = 1.0d;
    private static final double OVERLAY_MOVE_THRESHOLD_SQ = 4.0d; // 2m 移動ごとに地上3D台座・導線を再評価
    private static final double BEACON_MOVE_THRESHOLD_SQ = 2.25d;
    private static final double OVERVIEW_ALTITUDE = 114d;
    private static final double OVERVIEW_HEIGHT_THRESHOLD = 14d;
    private static final double OVERVIEW_RAY_MAX = 240d;
    private static final float NODE_INTERACTION_SIZE = 1.8f;
    private static final net.kyori.adventure.key.Key DIALOG_ICON_FONT =
            net.kyori.adventure.key.Key.key("astralrecord", "dialog_icons");
    private static final net.kyori.adventure.key.Key SKILL_TOOLTIP_FONT =
            net.kyori.adventure.key.Key.key("astralrecord", "skill_tooltip");
    private static final Component LABEL_DIVIDER = Component.text("◈──────────◈", NamedTextColor.DARK_GRAY);
    private static final Component BEDROCK_LABEL_DIVIDER = Component.text("------------", NamedTextColor.DARK_GRAY);

    public record Source(CharacterState character, UUID lease, long characterGeneration) {
        Key key() {
            return new Key(character.accountId(), lease, characterGeneration, character.level(), character.classId(),
                    character.classLevel());
        }
    }
    public record ClassPoint(String classId, String className, long points) {}
    public record PointBalance(long classPoints, long passivePoints, List<ClassPoint> classLineage) {
        public PointBalance(long classPoints, long passivePoints) {
            this(classPoints, passivePoints, List.of());
        }
        public PointBalance {
            classLineage = List.copyOf(classLineage);
        }
    }
    public record Evaluated(SkillTreeViewPlan plan, SkillTreeViewPlan.Viewer viewer,
                            SkillTreeViewEvaluation.PointBalances points) {
        public Evaluated(SkillTreeViewPlan plan, SkillTreeViewPlan.Viewer viewer) {
            this(plan, viewer, null);
        }
    }
    private record Key(UUID account, UUID lease, long generation, int level, String classId, int classLevel) {}
    record EdgeKey(String first, String second) {}
    record EdgePacket(Pos from, Pos to, SkillTreeViewPlan.Connection state) {}
    enum LabelDetail { DETAILED, COMPACT, SIMPLE, HIDDEN }
    record NearVisual(Entity icon, SkillTreeViewPlan.Node node) {}
    record LabelVisual(Entity display, SkillTreeViewPlan.Node node, LabelDetail detail) {}
    private record OverviewState(Pos returnPosition, boolean previousAllowFlying, GameMode entryGameMode) {}

    private static final class Entry {
        final SkillTreeViewRenderer.Scope scope;
        final Key key;
        final PreviewLoad load = new PreviewLoad();
        final LoadingCue loading = new LoadingCue();
        final List<Entity> staticTiles = new ArrayList<>();
        final Map<String, SkillTreeOverviewTiles.OverlayNode> overlayNodes = new HashMap<>();
        final Map<EdgeKey, SkillTreeOverviewTiles.OverlayEdge> overlayEdges = new HashMap<>();
        final Map<String, NearVisual> nearNodes = new HashMap<>();
        final Map<String, LabelVisual> labels = new HashMap<>();
        final Map<String, SkillTreeBeaconPackets.Beacon> beacons = new HashMap<>();
        final List<EdgePacket> bedrockEdges = new ArrayList<>();
        Entity bedrockCenterNotice;
        SkillTreeViewPlan.View cachedOverlay;
        Entity focusInteraction;
        String focusedNodeId;
        Pos origin;
        Pos center;
        boolean overlayDataReady;
        boolean overlayModeAtSync;
        Pos lastOverlayPos;
        boolean nearApplied;
        Pos lastNearPos;
        boolean lastLightweight;
        boolean lastJavaPack;
        Pos lastBeaconPos;
        SkillTreeHighlight lastHighlight;
        volatile PointBalance pointBalance;
        OverviewState overview;

        Entry(SkillTreeViewRenderer.Scope scope, Key key) {
            this.scope = scope;
            this.key = key;
        }
    }

    /** 実測できない進捗率は表示せず、読み込み中だけ案内を残す。 */
    static final class LoadingCue {
        private BossBar bar;

        void show(Player player, Component label) {
            if (bar != null) return;
            bar = BossBar.bossBar(label, 0, BossBar.Color.BLUE, BossBar.Overlay.NOTCHED_12);
            player.showBossBar(bar);
        }

        void hide(Player player) {
            if (bar == null) return;
            player.hideBossBar(bar);
            bar = null;
        }
    }

    @FunctionalInterface interface PreviewReader { Optional<Evaluated> read() throws IOException; }

    static final class PreviewLoad {
        private static final long RETRY_TICKS = 40;
        private volatile CompletableFuture<Optional<Evaluated>> response;
        private volatile Optional<Evaluated> latest = Optional.empty();
        private volatile boolean closed;
        private Thread worker;
        private long retryAt;
        private boolean retryNoticeSent;

        synchronized Optional<Evaluated> poll(long tick, PreviewReader reader) {
            if (closed) return Optional.empty();
            var loaded = current();
            if (loaded.isPresent() || (response != null && !response.isDone()) || tick < retryAt) return loaded;
            startFetch(tick + RETRY_TICKS, reader, null);
            return Optional.empty();
        }

        /** ローカルの最新評価結果を即座に反映する。 */
        synchronized void setImmediate(Evaluated value) {
            if (closed || value == null) return;
            if (worker != null && worker.isAlive()) worker.interrupt();
            latest = Optional.of(value);
            response = CompletableFuture.completedFuture(latest);
            retryNoticeSent = false;
        }

        /** 既存の表示データを維持したまま非同期で最新状態を再取得し、完了直後にコールバックする。 */
        synchronized void reload(PreviewReader reader, Runnable onReady) {
            if (closed) return;
            if (worker != null && worker.isAlive()) worker.interrupt();
            startFetch(0L, reader, onReady);
        }

        private void startFetch(long nextRetryAt, PreviewReader reader, Runnable onReady) {
            var attempt = new CompletableFuture<Optional<Evaluated>>();
            response = attempt;
            if (nextRetryAt > 0L) retryAt = nextRetryAt;
            worker = Thread.startVirtualThread(() -> {
                Optional<Evaluated> value = Optional.empty();
                try {
                    value = reader.read();
                } catch (IOException | RuntimeException unavailable) {
                    ServerExceptions.report("SkillTreeDisplays#startFetch", unavailable);
                    value = Optional.empty();
                }
                boolean notify = false;
                synchronized (this) {
                    if (closed || response != attempt) {
                        attempt.complete(Optional.empty());
                        return;
                    }
                    if (value.isPresent()) {
                        latest = value;
                        notify = onReady != null;
                    }
                    attempt.complete(value);
                }
                if (notify) onReady.run();
            });
        }

        synchronized boolean takeRetryNotice() {
            if (closed || retryNoticeSent || response == null || !response.isDone() || current().isPresent())
                return false;
            retryNoticeSent = true;
            return true;
        }

        synchronized Optional<Evaluated> current() {
            if (closed) return Optional.empty();
            var cached = latest;
            if (cached.isPresent()) return cached;
            var currentResponse = response;
            return currentResponse == null ? Optional.empty() : currentResponse.getNow(Optional.empty());
        }

        synchronized void close() {
            closed = true;
            latest = Optional.empty();
            if (response != null) response.complete(Optional.empty());
            if (worker != null && worker.isAlive()) worker.interrupt();
        }
    }

    private final Worlds worlds;
    private final AstralApi api;
    private final Function<Player, Source> sources;
    private final Function<Player, String> language;
    private final Supplier<MasterData.Snapshot> masters;
    private final Predicate<Player> javaPack;
    private final ConcurrentHashMap<Player, Entry> entries = new ConcurrentHashMap<>();

    public static boolean previewEnabled() { return true; }
    static boolean displayEnabled(boolean bedrock) { return true; }
    public static boolean modifiersEnabled() { return true; }
    public static boolean unlockEnabled() { return true; }
    public static boolean relockEnabled() { return true; }

    public boolean isSkillTreeWorld(Player player) {
        return player != null && worlds.isSkillTree(player.getInstance());
    }

    /** スキルツリーワールド滞在中の現在クラスの未使用 CP と未使用 PP を返す。未検証・対象外なら null。 */
    public PointBalance pointBalance(Player player) {
        if (player == null || !worlds.isSkillTree(player.getInstance())) return null;
        var entry = entries.get(player);
        return entry == null ? null : entry.pointBalance;
    }

    /** スキルツリーワールド滞在中の未使用 PP と現在クラス〜下位クラスの未使用 CP を HUD 共通行へ整形する。 */
    public static List<ChallengeHud.Row> hudRows(PointBalance balance) {
        if (balance == null) return List.of();
        var rows = new ArrayList<ChallengeHud.Row>(2 + Math.min(6, balance.classLineage().size()));
        rows.add(new ChallengeHud.Row(new ChallengeHud.Cell("スキルポイント", null, ChallengeHud.Tone.GOLD)));
        rows.add(new ChallengeHud.Row(new ChallengeHud.Cell("PP",
                Long.toString(Math.max(0L, balance.passivePoints())), ChallengeHud.Tone.WHITE)));
        int limit = Math.min(6, balance.classLineage().size());
        for (int index = 0; index < limit; index++) {
            var entry = balance.classLineage().get(index);
            var tone = index == 0 ? ChallengeHud.Tone.GOLD : ChallengeHud.Tone.WHITE;
            rows.add(new ChallengeHud.Row(new ChallengeHud.Cell(entry.className(),
                    Math.max(0L, entry.points()) + " CP", tone)));
        }
        return List.copyOf(rows);
    }

    public SkillTreeDisplays(Worlds worlds, AstralApi api, Function<Player, Source> sources,
                             Function<Player, String> language) {
        this(worlds, api, sources, language, () -> null, ignored -> false);
    }

    public SkillTreeDisplays(Worlds worlds, AstralApi api, Function<Player, Source> sources,
                             Function<Player, String> language, Supplier<MasterData.Snapshot> masters,
                             Predicate<Player> javaPack) {
        this.worlds = worlds;
        this.api = api;
        this.sources = sources;
        this.language = language;
        this.masters = masters == null ? () -> null : masters;
        this.javaPack = javaPack == null ? ignored -> false : javaPack;
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerTickEvent.class, e -> {
            var player = e.getPlayer();
            long ticks = player.getAliveTicks();
            if (ticks % REFRESH_TICKS == 0) update(player, true);
            else if (ticks % FOCUS_TICKS == 0) updateFocusOnly(player);
        });
        events.addListener(PlayerDisconnectEvent.class, e -> clear(e.getPlayer()));
        events.addListener(RemoveEntityFromInstanceEvent.class, e -> {
            if (e.getEntity() instanceof Player player) clear(player);
        });
    }

    private void updateFocusOnly(Player player) {
        var entry = entries.get(player);
        if (entry == null || !player.isOnline()) return;
        var instance = player.getInstance();
        if (instance == null || !TREE.equals(worlds.worldId(instance))) return;
        synchronized (entry) {
            if (entries.get(player) != entry || !entry.scope.instanceId().equals(instance.getUuid())) return;
            var known = entry.load.current();
            if (known.isEmpty() || entry.origin == null) return;
            boolean lightweight = PlayerSettings.enabled(player, PlayerSettingKey.SKILL_TREE_COMPACT_DISPLAY);
            boolean packReady = javaPack.test(player);
            var pos = player.getPosition();
            if (isOverviewHeight(pos, entry.origin)) {
                clearLabelsAndInteraction(player, entry);
                return;
            }
            reconcileLabelsAndFocus(player, entry, known.get(), pos, lightweight, packReady,
                    BedrockInventoryBridge.isBedrock(player), entry.lastJavaPack != packReady);
            entry.lastJavaPack = packReady;
        }
    }

    private void update(Player player, boolean showLoading) {
        var instance = player.getInstance();
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        Source source = instance == null || !TREE.equals(worlds.worldId(instance))
                || !player.isOnline() || !displayEnabled(bedrock)
                ? null : sources.apply(player);
        if (source == null || !api.characterRuntimeReady()
                || !api.hasCharacterRuntime(player.getUuid(), source.character().accountId(), source.lease())) {
            clear(player);
            return;
        }
        var world = worlds.worldName(TREE);
        if (world == null || world.isBlank()) {
            clear(player);
            return;
        }
        var scope = new SkillTreeViewRenderer.Scope(instance.getUuid(), world);
        var key = source.key();
        var existing = entries.get(player);
        boolean created = false;
        Entry entry;
        if (existing == null || !existing.key.equals(key) || !existing.scope.equals(scope)) {
            boolean sameScope = existing != null && existing.scope.equals(scope);
            var preservedOverview = clear(player, sameScope);
            entry = new Entry(scope, key);
            entry.overview = preservedOverview;
            entries.put(player, entry);
            created = true;
        } else {
            entry = existing;
        }
        synchronized (entry) {
            if (entries.get(player) != entry) return;
            if (!player.isOnline()) {
                clear(player, false);
                return;
            }
            if (created && showLoading) {
                entry.loading.show(player, api.messages().component(language.apply(player), "P_5837"));
            }
            if (entry.load.takeRetryNotice()) {
                entry.loading.hide(player);
                api.messages().sendSystem(player, language.apply(player), "skilltree_load_retry");
            }
            var known = entry.load.current();
            if (known.isEmpty()) {
                var local = api.readSkillTreePreviewLocal(source.character(), source.lease());
                if (local.isPresent()) {
                    entry.load.setImmediate(local.get());
                    known = local;
                } else {
                    known = entry.load.poll(player.getAliveTicks(),
                            () -> ApiConnectionStatus.forSender(player).call(() -> api.readSkillTreePreview(source.character(), source.lease())));
                }
            }
            if (known.isEmpty()) return;
            entry.loading.hide(player);
            var active = known.get();
            var nextBalance = buildPointBalance(active.points(), source.character(), masters.get());
            if (!Objects.equals(entry.pointBalance, nextBalance)) {
                entry.pointBalance = nextBalance;
                CombatDisplay.invalidateHud(player);
            }
            if (entry.origin == null) {
                entry.origin = active.plan().origin(world).map(SkillTreeDisplays::position).orElse(player.getPosition());
                entry.center = active.plan().center(world).map(SkillTreeDisplays::position).orElse(entry.origin);
            }
            var viewerPosition = player.getPosition();
            boolean lightweight = PlayerSettings.enabled(player, PlayerSettingKey.SKILL_TREE_COMPACT_DISPLAY);
            boolean packReady = javaPack.test(player);
            boolean highOverview = isOverviewHeight(viewerPosition, entry.origin);

            // Layer 3 & Layer 4: 近景アイコン（24m/最大48）＋2段階LODラベル（周囲16mステータス付き＋フォーカス先詳細）
            boolean nearUpdated = false;
            if (highOverview) {
                if (!entry.nearNodes.isEmpty()) {
                    clearNearNodes(player, entry);
                    entry.lastNearPos = null;
                }
                clearLabelsAndInteraction(player, entry);
            } else {
                boolean nearRefresh = !entry.nearApplied;
                boolean movedEnough = entry.lastNearPos == null
                        || viewerPosition.distanceSquared(entry.lastNearPos) >= MOVE_THRESHOLD_SQ;
                boolean settingChanged = entry.lastLightweight != lightweight || entry.lastJavaPack != packReady;
                if (nearRefresh || movedEnough) {
                    double radius = bedrock ? BEDROCK_RADIUS : NEAR_RADIUS;
                    int limit = bedrock ? MAX_BEDROCK_NODES : MAX_NEAR_NODES;
                    var nearby = active.plan().nearbyNodes(world, viewerPosition.x(), viewerPosition.y(), viewerPosition.z(),
                            radius, p -> instance.isChunkLoaded(position(p)), active.viewer(), limit, true);
                    reconcileNearNodes(player, entry, nearby, bedrock);
                    if (bedrock) rebuildBedrockEdges(entry, active, world, nearby);
                    if (!nearby.isEmpty()) {
                        entry.lastNearPos = viewerPosition;
                        entry.nearApplied = true;
                    } else {
                        // チャンク読込直後などで近傍ノードが0件のときはラッチせず、次周期で再評価する。
                        entry.nearApplied = false;
                    }
                    nearUpdated = true;
                }
                reconcileLabelsAndFocus(player, entry, active, viewerPosition, lightweight, packReady, bedrock,
                        nearRefresh || movedEnough || settingChanged);
                entry.lastLightweight = lightweight;
                entry.lastJavaPack = packReady;
                if (bedrock) sendBedrockEdges(player, instance, entry);
            }

            // Layer 1 & Layer 2 (Java): 多層パララックス静的星図＋3D立体台座・宙に浮く3D導線
            if (!bedrock) {
                if (entry.staticTiles.isEmpty()) {
                    entry.staticTiles.addAll(SkillTreeOverviewTiles.spawnStaticTiles(
                            player, entry.origin, source.character().classId()));
                }
                if (!entry.overlayDataReady) {
                    entry.cachedOverlay = active.plan().activeOverlay(world, active.viewer(), 4096, 4600)
                            .orElse(new SkillTreeViewPlan.View(List.of(), List.of()));
                    entry.overlayDataReady = true;
                    entry.lastOverlayPos = null;
                }
                boolean overlayMoved = nearUpdated
                        || entry.lastOverlayPos == null
                        || entry.overlayModeAtSync != highOverview
                        || (!highOverview && viewerPosition.distanceSquared(entry.lastOverlayPos) >= OVERLAY_MOVE_THRESHOLD_SQ);
                if (overlayMoved && entry.cachedOverlay != null) {
                    List<SkillTreeViewPlan.Node> nearList = List.of();
                    List<SkillTreeViewPlan.Edge> nearEdges = List.of();
                    if (!highOverview && !entry.nearNodes.isEmpty()) {
                        nearList = new ArrayList<>(entry.nearNodes.size());
                        for (var visual : entry.nearNodes.values()) nearList.add(visual.node());
                        nearEdges = active.plan().nearbyEdges(world, nearList, active.viewer(), true);
                    }
                    SkillTreeOverviewTiles.reconcileOverlay(player, active.plan(), world, entry.cachedOverlay,
                            nearList, nearEdges, viewerPosition, highOverview, entry.overlayNodes, entry.overlayEdges);
                    entry.lastOverlayPos = viewerPosition;
                    entry.overlayModeAtSync = highOverview;
                }
            } else {
                reconcileBedrockCenterNotice(player, entry, highOverview);
            }

            // ビーコン（ハイライト設定または移動時のみ空間グリッドで更新）
            var highlight = SkillTreeHighlight.get(player);
            boolean beaconMoved = entry.lastBeaconPos == null
                    || viewerPosition.distanceSquared(entry.lastBeaconPos) >= BEACON_MOVE_THRESHOLD_SQ;
            if (beaconMoved || !Objects.equals(entry.lastHighlight, highlight)) {
                var sites = new HashMap<String, SkillTreeBeaconPackets.Site>();
                active.plan().nearbyHorizontalNodes(world, viewerPosition.x(), viewerPosition.z(),
                                SkillTreeBeaconPackets.RANGE, p -> instance.isChunkLoaded(position(p)), active.viewer())
                        .stream()
                        .filter(node -> node.presentation() != SkillTreeViewPlan.Presentation.CONDITION_BLOCKED)
                        .filter(node -> highlight.beam(node) != null)
                        .sorted(Comparator.comparingDouble((SkillTreeViewPlan.Node n) ->
                                        SkillTreeBeaconPackets.horizontalDistanceSquared(position(n.position()), viewerPosition))
                                .thenComparing(SkillTreeViewPlan.Node::id))
                        .limit(MAX_SKILL_BEACONS)
                        .forEach(node -> sites.put(node.id(),
                                new SkillTreeBeaconPackets.Site(position(node.position()), highlight.beam(node))));
                SkillTreeBeaconPackets.reconcile(player, entry.beacons, sites);
                entry.lastBeaconPos = viewerPosition;
                entry.lastHighlight = highlight;
            }
        }
    }

    private void reconcileBedrockCenterNotice(Player player, Entry entry, boolean highOverview) {
        if (highOverview || entry.origin == null) {
            clearBedrockCenterNotice(player, entry);
            return;
        }
        if (entry.bedrockCenterNotice != null) return;
        var notice = new Entity(EntityType.TEXT_DISPLAY);
        notice.setNoGravity(true);
        var text = api.messages().component(language.apply(player), "skilltree_bedrock_center_notice");
        notice.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(text);
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setScale(new Vec(1.0));
            meta.setLineWidth(320);
            meta.setBackgroundColor(0xA80A1020);
            meta.setUseDefaultBackground(false);
            meta.setTextOpacity((byte) -1);
            meta.setShadow(true);
        });
        var anchor = entry.center != null ? entry.center : entry.origin;
        send(player, notice, anchor.add(0, 1.8, 0));
        entry.bedrockCenterNotice = notice;
    }

    private static void clearBedrockCenterNotice(Player player, Entry entry) {
        if (entry.bedrockCenterNotice == null) return;
        if (player.isOnline()) player.sendPacket(new DestroyEntitiesPacket(List.of(entry.bedrockCenterNotice.getEntityId())));
        entry.bedrockCenterNotice = null;
    }

    private static boolean isOverviewHeight(Pos viewerPos, Pos origin) {
        return origin != null && viewerPos.y() - origin.y() > OVERVIEW_HEIGHT_THRESHOLD;
    }

    private static void reconcileNearNodes(Player player, Entry entry, List<SkillTreeViewPlan.Node> wantedList,
                                           boolean bedrock) {
        var wanted = new HashMap<String, SkillTreeViewPlan.Node>(wantedList.size() * 2);
        for (var node : wantedList) wanted.put(node.id(), node);

        var removed = new ArrayList<Integer>();
        entry.nearNodes.entrySet().removeIf(e -> {
            var next = wanted.get(e.getKey());
            var old = e.getValue();
            if (next != null && old.node().position().equals(next.position())
                    && old.node().icon().equals(next.icon())) {
                return false;
            }
            removed.add(old.icon().getEntityId());
            return true;
        });
        if (!removed.isEmpty() && player.isOnline()) player.sendPacket(new DestroyEntitiesPacket(removed));

        wanted.forEach((id, node) -> {
            var existing = entry.nearNodes.get(id);
            if (existing != null) {
                if (!existing.node().equals(node)) entry.nearNodes.put(id, new NearVisual(existing.icon(), node));
                return;
            }
            var material = Material.fromKey(node.icon().toLowerCase(Locale.ROOT));
            if (material == null || material == Material.AIR) return;
            Entity icon;
            Pos iconPos;
            if (bedrock) {
                // 統合版では未置換の ITEM_DISPLAY が描画されないため、浮遊 ItemEntity でアイコンを表示する。
                var dropped = new ItemEntity(ItemStack.of(material));
                dropped.setNoGravity(true);
                icon = dropped;
                iconPos = position(node.position()).add(0, 1.05, 0);
            } else {
                var display = new Entity(EntityType.ITEM_DISPLAY);
                display.setNoGravity(true);
                display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setItemStack(ItemStack.of(material));
                    meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                    meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                    meta.setScale(new Vec(.72));
                });
                icon = display;
                iconPos = position(node.position()).add(0, 1.25, 0);
            }
            send(player, icon, iconPos);
            entry.nearNodes.put(id, new NearVisual(icon, node));
        });
    }

    private static void clearNearNodes(Player player, Entry entry) {
        if (entry.nearNodes.isEmpty()) return;
        if (player.isOnline()) {
            var ids = new ArrayList<Integer>(entry.nearNodes.size());
            entry.nearNodes.values().forEach(v -> ids.add(v.icon().getEntityId()));
            player.sendPacket(new DestroyEntitiesPacket(ids));
        }
        entry.nearNodes.clear();
    }

    /**
     * 2段階LODラベルと単一当たり判定を同期する:
     * - 通常設定時: 周囲16m（最大24ノード）にノード名とステータス効果／種別（COMPACT）を表示し、視線先の1ノードだけ詳細（DETAILED）展開。
     * - 軽量表示設定時: 視線先の1ノードだけ簡易詳細（SIMPLE）を表示。
     */
    private void reconcileLabelsAndFocus(Player player, Entry entry, Evaluated active, Pos viewerPos,
                                         boolean lightweight, boolean packReady, boolean bedrock, boolean refreshAmbient) {
        var eye = viewerPos.add(0d, player.getEyeHeight(), 0d);
        var forward = viewerPos.direction();
        var candidates = new ArrayList<SkillTreeViewPlan.Node>(entry.nearNodes.size());
        entry.nearNodes.values().forEach(v -> candidates.add(v.node()));
        var aimed = SkillTreeTargeting.nearest(candidates, entry.scope.canonicalWorld(), eye, forward, true)
                .map(SkillTreeTargeting.Hit::node);
        if (aimed.isEmpty() && entry.origin != null) {
            aimed = SkillTreeTargeting.planeIntersection(eye, forward, entry.origin.y() + 0.6, 8d)
                    .flatMap(hit -> active.plan().nearestNode(entry.scope.canonicalWorld(), hit.x(), hit.z(), 1.1, active.viewer(), true))
                    .filter(node -> entry.nearNodes.containsKey(node.id()));
        }

        String nextFocusId = aimed.map(SkillTreeViewPlan.Node::id).orElse(null);
        boolean focusChanged = !Objects.equals(nextFocusId, entry.focusedNodeId);

        // 単一 INTERACTION エンティティをフォーカス中ノードへ追従させる（素手右クリック対応）
        if (aimed.isEmpty()) {
            if (entry.focusInteraction != null) {
                if (player.isOnline()) {
                    player.sendPacket(new DestroyEntitiesPacket(List.of(entry.focusInteraction.getEntityId())));
                }
                entry.focusInteraction = null;
            }
        } else {
            var basePos = position(aimed.get().position());
            if (entry.focusInteraction == null) {
                var interaction = new Entity(EntityType.INTERACTION);
                interaction.setNoGravity(true);
                interaction.editEntityMeta(InteractionMeta.class, meta -> {
                    meta.setWidth(NODE_INTERACTION_SIZE);
                    meta.setHeight(NODE_INTERACTION_SIZE);
                    meta.setResponse(true);
                });
                send(player, interaction, basePos);
                entry.focusInteraction = interaction;
            } else if (focusChanged && player.isOnline()) {
                player.sendPacket(new EntityTeleportPacket(entry.focusInteraction.getEntityId(), basePos, Vec.ZERO, 0, false));
            }
        }
        entry.focusedNodeId = nextFocusId;

        if (!focusChanged && !refreshAmbient) return;

        var wanted = new HashMap<String, LabelTarget>();
        if (!lightweight) {
            double labelRadiusSq = LABEL_RADIUS * LABEL_RADIUS;
            candidates.stream()
                    .filter(n -> position(n.position()).distanceSquared(viewerPos) <= labelRadiusSq)
                    .sorted(Comparator.<SkillTreeViewPlan.Node>comparingDouble(n -> position(n.position()).distanceSquared(viewerPos))
                            .thenComparing(SkillTreeViewPlan.Node::id))
                    .limit(MAX_AMBIENT_LABELS)
                    .forEach(n -> wanted.put(n.id(), new LabelTarget(n, LabelDetail.COMPACT)));
        }
        if (aimed.isPresent()) {
            var target = aimed.get();
            wanted.put(target.id(), new LabelTarget(target, lightweight ? LabelDetail.SIMPLE : LabelDetail.DETAILED));
        }

        var removed = new ArrayList<Integer>();
        entry.labels.entrySet().removeIf(e -> {
            var next = wanted.get(e.getKey());
            var old = e.getValue();
            if (next != null && old.node().position().equals(next.node().position())) return false;
            removed.add(old.display().getEntityId());
            return true;
        });
        if (!removed.isEmpty() && player.isOnline()) player.sendPacket(new DestroyEntitiesPacket(removed));

        var definitions = masters.get();
        wanted.forEach((id, target) -> {
            var old = entry.labels.get(id);
            boolean packChanged = entry.lastJavaPack != packReady;
            if (old != null && !packChanged && old.detail() == target.detail() && old.node().equals(target.node())) return;
            var label = old == null ? newLabelEntity() : old.display();
            setLabel(label, target.node(), target.detail(), definitions, packReady, bedrock);
            if (old == null) {
                send(player, label, position(target.node().position()).add(0, 1.85, 0));
            } else if (player.isOnline()) {
                player.sendPacket(label.getMetadataPacket());
            }
            entry.labels.put(id, new LabelVisual(label, target.node(), target.detail()));
        });
    }

    private record LabelTarget(SkillTreeViewPlan.Node node, LabelDetail detail) {}

    private static Entity newLabelEntity() {
        var label = new Entity(EntityType.TEXT_DISPLAY);
        label.setNoGravity(true);
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setScale(new Vec(.85));
            meta.setLineWidth(250);
            meta.setBackgroundColor(0xA80A1020);
            meta.setUseDefaultBackground(false);
            meta.setTextOpacity((byte) -1);
            meta.setShadow(true);
        });
        return label;
    }

    private static void clearLabelsAndInteraction(Player player, Entry entry) {
        if (entry.labels.isEmpty() && entry.focusInteraction == null) return;
        if (player.isOnline()) {
            var ids = new ArrayList<Integer>(entry.labels.size() + 1);
            entry.labels.values().forEach(l -> ids.add(l.display().getEntityId()));
            if (entry.focusInteraction != null) ids.add(entry.focusInteraction.getEntityId());
            player.sendPacket(new DestroyEntitiesPacket(ids));
        }
        entry.labels.clear();
        entry.focusInteraction = null;
        entry.focusedNodeId = null;
    }

    private static void rebuildBedrockEdges(Entry entry, Evaluated active, String world, List<SkillTreeViewPlan.Node> nearby) {
        entry.bedrockEdges.clear();
        var visibleIds = new HashMap<String, SkillTreeViewPlan.Presentation>(nearby.size() * 2);
        for (var node : nearby) visibleIds.put(node.id(), node.presentation());
        var subset = new SkillTreeViewPlan.Viewer(active.viewer().generation(), visibleIds, active.viewer().selectedEffects());
        active.plan().project(world, p -> true, subset).ifPresent(view -> {
            for (var edge : view.edges()) {
                var a = entry.nearNodes.get(edge.sourceId());
                var b = entry.nearNodes.get(edge.targetId());
                if (a != null && b != null) {
                    entry.bedrockEdges.add(new EdgePacket(position(a.node().position()),
                            position(b.node().position()), edge.connection()));
                }
            }
        });
    }

    private static void sendBedrockEdges(Player player, Instance instance, Entry entry) {
        if (entry.bedrockEdges.isEmpty()) return;
        var eye = player.getPosition();
        entry.bedrockEdges.stream()
                .sorted(Comparator.comparingDouble(edge -> Math.min(edge.from().distanceSquared(eye), edge.to().distanceSquared(eye))))
                .limit(16)
                .forEach(edge -> {
                    for (var sample : SkillTreeEdgeEffects.points(edge.from(), edge.to())) {
                        if (instance.isChunkLoaded(sample)) player.sendPacket(SkillTreeEdgeEffects.dust(sample, edge.state()));
                    }
                });
    }

    public enum OverviewResult { ENTERED, EXITED, OUTSIDE, WAITING, UNSUPPORTED }

    /** スキルツリー全体の俯瞰モード（円盤中央上空114m・飛行許可）と地上視点を切り替える。 */
    public OverviewResult toggleOverview(Player player) {
        var instance = player.getInstance();
        if (instance == null || !TREE.equals(worlds.worldId(instance))) return OverviewResult.OUTSIDE;
        if (BedrockInventoryBridge.isBedrock(player)) return OverviewResult.UNSUPPORTED;
        var entry = entries.get(player);
        if (entry == null) return OverviewResult.WAITING;
        synchronized (entry) {
            if (!entry.scope.instanceId().equals(instance.getUuid()) || entry.origin == null) {
                return OverviewResult.WAITING;
            }
            if (entry.overview != null) {
                var saved = entry.overview;
                entry.overview = null;
                restoreFlight(player, saved);
                entry.lastOverlayPos = null;
                entry.lastNearPos = null;
                ServerExceptions.observe("SkillTreeDisplays#toggleOverview", player.teleport(saved.returnPosition()));
                return OverviewResult.EXITED;
            }
            var current = player.getPosition();
            entry.overview = new OverviewState(current, player.isAllowFlying(), player.getGameMode());
            player.setAllowFlying(true);
            player.setFlying(true);
            clearNearNodes(player, entry);
            clearLabelsAndInteraction(player, entry);
            entry.lastNearPos = null;
            entry.lastOverlayPos = null;
            var overviewAnchor = entry.center != null ? entry.center : entry.origin;
            ServerExceptions.observe("SkillTreeDisplays#toggleOverview",
                    player.teleport(new Pos(overviewAnchor.x(), overviewAnchor.y() + OVERVIEW_ALTITUDE, overviewAnchor.z(), 0f, 90f)));
            return OverviewResult.ENTERED;
        }
    }

    /** 俯瞰高度から見下ろした視線先の着地地点（最寄りノードへスナップ）を返す。 */
    public Optional<Pos> overviewWarpTarget(Player player, Source source) {
        var entry = entries.get(player);
        var instance = player.getInstance();
        if (source == null || entry == null || instance == null || !TREE.equals(worlds.worldId(instance))) {
            return Optional.empty();
        }
        synchronized (entry) {
            if (!entry.key.equals(source.key()) || !entry.scope.instanceId().equals(instance.getUuid())
                    || entry.origin == null || entry.overview == null) {
                return Optional.empty();
            }
            var here = player.getPosition();
            if (!isOverviewHeight(here, entry.origin)) return Optional.empty();
            var known = entry.load.current();
            if (known.isEmpty()) return Optional.empty();
            var eye = here.add(0d, player.getEyeHeight(), 0d);
            var hitOpt = SkillTreeTargeting.planeIntersection(eye, here.direction(), entry.origin.y(), OVERVIEW_RAY_MAX);
            if (hitOpt.isEmpty()) return Optional.empty();
            var hit = hitOpt.get();
            double dx = hit.x() - entry.origin.x(), dz = hit.z() - entry.origin.z();
            double bound = SkillTreeOverviewTiles.HALF_SPAN + 4d;
            if (Math.abs(dx) > bound || Math.abs(dz) > bound) return Optional.empty();
            var snapped = known.get().plan().nearestNode(entry.scope.canonicalWorld(), hit.x(), hit.z(), 6d, known.get().viewer(), true);
            double tx = snapped.map(n -> n.position().x()).orElse(hit.x());
            double tz = snapped.map(n -> n.position().z()).orElse(hit.z());
            double ty = entry.overview.returnPosition().y();
            var dest = new Pos(tx, ty, tz, here.yaw(), 25f);
            if (!instance.isChunkLoaded(dest) || instance.getBlock(dest).solid() || instance.getBlock(dest.add(0, 1, 0)).solid()) {
                return Optional.empty();
            }
            return Optional.of(dest);
        }
    }

    /** 俯瞰モードを終了して指定座標へワープする。 */
    public void exitOverviewTo(Player player, Pos destination) {
        var entry = entries.get(player);
        if (entry != null) {
            synchronized (entry) {
                if (entry.overview != null) {
                    restoreFlight(player, entry.overview);
                    entry.overview = null;
                }
                entry.lastNearPos = null;
                entry.lastOverlayPos = null;
            }
        }
        ServerExceptions.observe("SkillTreeDisplays#exitOverviewTo", player.teleport(destination));
    }

    private static void restoreFlight(Player player, OverviewState saved) {
        if (!player.isOnline()) return;
        var mode = player.getGameMode();
        if (mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR) return;
        player.setFlying(false);
        boolean grantFlight = saved.previousAllowFlying()
                && saved.entryGameMode() != GameMode.CREATIVE
                && saved.entryGameMode() != GameMode.SPECTATOR;
        player.setAllowFlying(grantFlight);
    }

    public enum DiagnosticState { OUTSIDE, WAITING, READY }
    public record Diagnostic(DiagnosticState state, int nodes, int labels, int candidateEdges,
                             int javaDisplays, int beacons, boolean bedrock) {}

    /** ビューアの現在の表示状態を読むだけ。読み込みや再描画は開始しない。 */
    public Diagnostic diagnose(Player player) {
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        var instance = player.getInstance();
        if (instance == null || !TREE.equals(worlds.worldId(instance))) {
            return new Diagnostic(DiagnosticState.OUTSIDE, 0, 0, 0, 0, 0, bedrock);
        }
        var entry = entries.get(player);
        var source = sources.apply(player);
        if (entry == null || source == null) {
            return new Diagnostic(DiagnosticState.WAITING, 0, 0, 0, 0, 0, bedrock);
        }
        synchronized (entry) {
            if (!entry.key.equals(source.key()) || !entry.scope.instanceId().equals(instance.getUuid())
                    || entry.load.current().isEmpty()) {
                return new Diagnostic(DiagnosticState.WAITING, 0, 0, 0, 0, 0, bedrock);
            }
            int labels = entry.labels.size();
            int edges = bedrock ? entry.bedrockEdges.size() : entry.overlayEdges.size();
            int javaDisplays = entry.staticTiles.size() + entry.overlayNodes.size() + entry.overlayEdges.size();
            return new Diagnostic(DiagnosticState.READY, entry.nearNodes.size(), labels, edges,
                    javaDisplays, entry.beacons.size(), bedrock);
        }
    }

    /** 表示済みのビームのみ、遮蔽物と同一インスタンスを確認したうえで移動先にする。 */
    public Optional<Pos> targetBeacon(Player player, Source source) {
        var entry = entries.get(player);
        var instance = player.getInstance();
        if (source == null || entry == null || instance == null || !TREE.equals(worlds.worldId(instance))) {
            return Optional.empty();
        }
        synchronized (entry) {
            if (!entry.key.equals(source.key()) || !entry.scope.instanceId().equals(instance.getUuid())) {
                return Optional.empty();
            }
            var here = player.getPosition();
            var eye = here.add(0, player.getEyeHeight(), 0);
            var direction = here.direction();
            var aimed = SkillTreeBeaconPackets.target(here, eye, direction, entry.beacons);
            if (aimed.isEmpty() || !SkillTreeBeaconPackets.pathClear(eye, direction, aimed.get().distance(),
                    p -> instance.isChunkLoaded(p) && !instance.getBlock(p).solid())) return Optional.empty();
            var site = aimed.get().site();
            var to = new Pos(site.x(), here.y(), site.z(), here.yaw(), here.pitch());
            if (!instance.isChunkLoaded(to) || instance.getBlock(to).solid() || instance.getBlock(to.add(0, 1, 0)).solid())
                return Optional.empty();
            return Optional.of(to);
        }
    }

    public Optional<SkillTreeViewPlan.Node> targetNode(Player player, Source source) {
        var entry = entries.get(player);
        var instance = player.getInstance();
        if (source == null || entry == null || instance == null || !TREE.equals(worlds.worldId(instance))) {
            return Optional.empty();
        }
        synchronized (entry) {
            if (!entry.key.equals(source.key()) || !entry.scope.instanceId().equals(instance.getUuid())) {
                return Optional.empty();
            }
            var known = entry.load.current();
            if (known.isEmpty()) return Optional.empty();
            var active = known.get();
            var position = player.getPosition();
            var world = entry.scope.canonicalWorld();
            var eye = position.add(0d, player.getEyeHeight(), 0d);
            var forward = position.direction();
            var nearby = active.plan().nearbyNodes(world, position.x(), position.y(), position.z(), NEAR_RADIUS,
                    p -> instance.isChunkLoaded(position(p)), active.viewer(), MAX_NEAR_NODES, true);
            var hit = SkillTreeTargeting.nearest(nearby, world, eye, forward).map(SkillTreeTargeting.Hit::node);
            if (hit.isPresent()) return hit;
            if (entry.origin == null) return Optional.empty();
            return SkillTreeTargeting.planeIntersection(eye, forward, entry.origin.y() + 0.6, 8d)
                    .flatMap(point -> active.plan().nearestNode(world, point.x(), point.z(), 1.1, active.viewer(), true))
                    .filter(node -> switch (node.presentation()) {
                        case CONDITION_BLOCKED, INACTIVE_CONDITION -> false;
                        default -> instance.isChunkLoaded(position(node.position()));
                    });
        }
    }

    /** 実際に当該プレイヤーへ表示したノードのIDだけを、同じインスタンスで受け付ける。 */
    public Optional<SkillTreeViewPlan.Node> tappedNode(Player player, Source source, int targetId) {
        var entry = entries.get(player);
        var instance = player.getInstance();
        if (source == null || entry == null || instance == null || !TREE.equals(worlds.worldId(instance))) {
            return Optional.empty();
        }
        synchronized (entry) {
            if (!entry.key.equals(source.key()) || !entry.scope.instanceId().equals(instance.getUuid())) {
                return Optional.empty();
            }
            var known = entry.load.current();
            if (known.isEmpty()) return Optional.empty();
            String selected = visibleTarget(entry, targetId);
            if (selected == null) return Optional.empty();
            var visual = entry.nearNodes.get(selected);
            if (visual == null) return Optional.empty();
            var node = visual.node();
            if (node.presentation() == SkillTreeViewPlan.Presentation.CONDITION_BLOCKED
                    || node.presentation() == SkillTreeViewPlan.Presentation.INACTIVE_CONDITION) return Optional.empty();
            var pos = position(node.position());
            var limit = new PointLimit(player.getPosition().add(0d, player.getEyeHeight(), 0d));
            return instance.isChunkLoaded(pos) && limit.inRange(pos) ? Optional.of(node) : Optional.empty();
        }
    }

    /** 表示済みだが解放条件未達のノードでも、入力を通常攻撃へ渡さない。 */
    public boolean ownsDisplayedTarget(Player player, Source source, int targetId) {
        var entry = entries.get(player);
        var instance = player.getInstance();
        if (source == null || entry == null || instance == null || !TREE.equals(worlds.worldId(instance))) {
            return false;
        }
        synchronized (entry) {
            if (!entry.key.equals(source.key()) || !entry.scope.instanceId().equals(instance.getUuid())) {
                return false;
            }
            String id = visibleTarget(entry, targetId);
            var visual = id == null ? null : entry.nearNodes.get(id);
            if (visual == null) return false;
            Pos base = position(visual.node().position());
            return instance.isChunkLoaded(base)
                    && new PointLimit(player.getPosition().add(0d, player.getEyeHeight(), 0d)).inRange(base);
        }
    }

    private static String visibleTarget(Entry entry, int targetId) {
        if (entry.focusInteraction != null && targetId == entry.focusInteraction.getEntityId()) {
            return entry.focusedNodeId;
        }
        for (var unit : entry.labels.entrySet()) {
            if (targetId == unit.getValue().display().getEntityId()) return unit.getKey();
        }
        for (var unit : entry.nearNodes.entrySet()) {
            if (targetId == unit.getValue().icon().getEntityId()) return unit.getKey();
        }
        return null;
    }

    private record PointLimit(Pos eye) {
        boolean inRange(Pos feet) { return feet.add(0, .6, 0).distanceSquared(eye) <= 8d * 8d; }
    }

    /**
     * ノード習得・解除後の再描画。静的タイルや既存表示を破棄せず、最新状態の取得完了と同時に
     * 次の 1 tick で動的オーバーレイ・近景・ラベルだけを差分反映する。
     */
    public void refresh(Player player) {
        var instance = player.getInstance();
        var source = instance == null || !TREE.equals(worlds.worldId(instance)) || !player.isOnline()
                ? null : sources.apply(player);
        var entry = entries.get(player);
        if (source == null || entry == null) {
            clear(player, false);
            update(player, false);
            return;
        }
        boolean fallbackUpdate = false;
        boolean localApplied = false;
        synchronized (entry) {
            if (entries.get(player) != entry || !entry.scope.instanceId().equals(instance.getUuid())
                    || !entry.key.equals(source.key())) {
                fallbackUpdate = true;
            } else {
                var local = api.readSkillTreePreviewLocal(source.character(), source.lease());
                if (local.isPresent()) {
                    entry.load.setImmediate(local.get());
                    entry.overlayDataReady = false;
                    entry.nearApplied = false;
                    entry.lastBeaconPos = null;
                    localApplied = true;
                } else {
                    entry.load.reload(
                            () -> ApiConnectionStatus.forSender(player).call(() -> api.readSkillTreePreview(source.character(), source.lease())),
                            () -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                                if (!player.isOnline() || entries.get(player) != entry) return;
                                synchronized (entry) {
                                    if (entries.get(player) != entry) return;
                                    entry.overlayDataReady = false;
                                    entry.nearApplied = false;
                                    entry.lastBeaconPos = null;
                                }
                                update(player, false);
                            }));
                }
            }
        }
        if (fallbackUpdate || localApplied) {
            update(player, false);
        }
    }

    private void clear(Player player) {
        clear(player, false);
    }

    private OverviewState clear(Player player, boolean preserveOverview) {
        var entry = entries.remove(player);
        if (entry == null) return null;
        synchronized (entry) {
            entry.load.close();
            entry.loading.hide(player);
            OverviewState preserved = null;
            if (entry.overview != null) {
                if (preserveOverview) {
                    preserved = entry.overview;
                } else {
                    restoreFlight(player, entry.overview);
                }
                entry.overview = null;
            }
            SkillTreeOverviewTiles.destroyTiles(player, entry.staticTiles);
            SkillTreeOverviewTiles.clearOverlay(player, entry.overlayNodes, entry.overlayEdges);
            clearNearNodes(player, entry);
            clearLabelsAndInteraction(player, entry);
            clearBedrockCenterNotice(player, entry);
            SkillTreeBeaconPackets.reconcile(player, entry.beacons, Map.of());
            entry.bedrockEdges.clear();
            if (entry.pointBalance != null) {
                entry.pointBalance = null;
                if (!preserveOverview) CombatDisplay.invalidateHud(player);
            }
            return preserved;
        }
    }

    private static void setLabel(Entity label, SkillTreeViewPlan.Node node, LabelDetail detail,
                                 MasterData.Snapshot definitions, boolean javaPack, boolean bedrock) {
        var name = LegacyComponentSerializer.legacyAmpersand().deserialize(node.name().replace('§', '&'));
        boolean unlocked = node.presentation() == SkillTreeViewPlan.Presentation.UNLOCKED;
        boolean available = node.presentation() == SkillTreeViewPlan.Presentation.AVAILABLE;
        boolean detailed = detail == LabelDetail.DETAILED;
        boolean simple = detail == LabelDetail.SIMPLE;
        boolean compact = detail == LabelDetail.COMPACT;
        Component divider = bedrock ? BEDROCK_LABEL_DIVIDER : LABEL_DIVIDER;

        Component baseHeading = unlocked ? name
                : available ? Component.text(PlainTextComponentSerializer.plainText().serialize(name), NamedTextColor.AQUA)
                : Component.text(PlainTextComponentSerializer.plainText().serialize(name), NamedTextColor.GRAY);
        Component heading = nodeHeaderIcon(node, javaPack, bedrock).append(Component.space()).append(baseHeading);

        Component state = switch (node.presentation()) {
            case BLOCKED -> Component.text((bedrock ? "× " : "✖ ") + "未解放", NamedTextColor.GRAY);
            case CONDITION_BLOCKED -> Component.text((bedrock ? "× " : "✖ ") + "未解放・必要条件未達", NamedTextColor.RED);
            case AVAILABLE -> Component.text((bedrock ? "○ " : "● ") + "解放可能", NamedTextColor.GREEN);
            case UNLOCKED -> Component.text((bedrock ? "○ " : "✔ ") + "解放済み", NamedTextColor.GREEN);
            case INACTIVE -> Component.text((bedrock ? "! " : "⚠ ") + "効果停止中: CP/PP 不足", NamedTextColor.RED);
            case INACTIVE_CONDITION -> Component.text((bedrock ? "! " : "⚠ ") + "効果停止中: 解放条件未達", NamedTextColor.RED);
        };

        var lines = new ArrayList<Component>();
        lines.add(heading);
        if (detailed) {
            lines.add(state);
            lines.add(divider);
        }

        // ポイント消費・使用クラス情報
        String classDisplay = resolveClassName(node.requiredClass(), definitions);
        boolean conditionError = node.presentation() == SkillTreeViewPlan.Presentation.CONDITION_BLOCKED
                || node.presentation() == SkillTreeViewPlan.Presentation.INACTIVE_CONDITION;
        NamedTextColor conditionColor = conditionError ? NamedTextColor.RED : NamedTextColor.WHITE;

        if (node.cost() != null && (detailed || simple || (compact && node.cost().type() == SkillTreeViewPlan.PointType.CP && classDisplay != null))) {
            var costLine = Component.empty();
            if (detailed) {
                costLine = costLine.append(dialogIcon('\uE703', bedrock ? "*" : "◈", NamedTextColor.GOLD, javaPack)).append(Component.space());
            }
            if (node.cost().type() == SkillTreeViewPlan.PointType.CP) {
                if (classDisplay != null) {
                    costLine = costLine.append(Component.text("消費: ", NamedTextColor.GRAY))
                            .append(Component.text("CP", NamedTextColor.AQUA))
                            .append(Component.text("[" + classDisplay + "] ", NamedTextColor.WHITE))
                            .append(Component.text(node.cost().amount(), NamedTextColor.YELLOW));
                } else {
                    costLine = costLine.append(Component.text("消費: ", NamedTextColor.GRAY))
                            .append(Component.text("CP", NamedTextColor.AQUA))
                            .append(Component.text("[任意クラス] ", NamedTextColor.LIGHT_PURPLE))
                            .append(Component.text(node.cost().amount(), NamedTextColor.YELLOW));
                }
            } else {
                costLine = costLine.append(Component.text("消費: ", NamedTextColor.GRAY))
                        .append(Component.text("PP ", NamedTextColor.WHITE))
                        .append(Component.text(node.cost().amount(), NamedTextColor.YELLOW));
            }
            lines.add(costLine);
        }

        if (detailed) {
            if (node.cost() != null && node.cost().type() == SkillTreeViewPlan.PointType.CP) {
                if (classDisplay != null) {
                    lines.add(dialogIcon('\uE700', bedrock ? "-" : "◆", NamedTextColor.AQUA, javaPack)
                            .append(Component.space())
                            .append(Component.text("使用クラス: ", NamedTextColor.GRAY))
                            .append(Component.text(classDisplay, conditionColor)));
                } else if (node.cost().amount() > 0) {
                    lines.add(dialogIcon('\uE700', bedrock ? "-" : "◆", NamedTextColor.LIGHT_PURPLE, javaPack)
                            .append(Component.space())
                            .append(Component.text("使用クラス: ", NamedTextColor.GRAY))
                            .append(Component.text("クリック時にGUIで選択", NamedTextColor.LIGHT_PURPLE)));
                }
            } else if (classDisplay != null) {
                lines.add(dialogIcon('\uE700', bedrock ? "-" : "◆", NamedTextColor.AQUA, javaPack)
                        .append(Component.space())
                        .append(Component.text("必要クラス: ", NamedTextColor.GRAY))
                        .append(Component.text(classDisplay, conditionColor)));
            }
            if (node.requiredLevel() > 0) {
                lines.add(Component.text(bedrock ? " > 必要レベル: " : " ▸ 必要レベル: ", NamedTextColor.GRAY)
                        .append(Component.text("Lv." + node.requiredLevel(), conditionColor)));
            }
        } else if (simple && classDisplay != null) {
            lines.add(Component.text("クラス: ", NamedTextColor.GRAY).append(Component.text(classDisplay, conditionColor)));
        }

        // ステータス効果・選択ステータス・スキル習得情報
        boolean active = unlocked || available;
        for (var effect : new java.util.TreeMap<>(node.effects()).entrySet()) {
            var flat = ItemTooltip.skillTreeEffect(effect.getKey(), effect.getValue().flat(), false, active);
            var scalar = ItemTooltip.skillTreeEffect(effect.getKey(), effect.getValue().scalar(), true, active);
            if (!Component.empty().equals(flat)) lines.add(flat);
            if (!Component.empty().equals(scalar)) lines.add(scalar);
        }

        if (!node.statusChoices().isEmpty()) {
            if (detailed) {
                String bonusText = BigDecimal.valueOf(node.statusChoiceValue())
                        .setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
                var candidateNames = node.statusChoices().stream()
                        .map(option -> {
                            String labelName = ItemTooltip.statusLabel(option.id());
                            return labelName.isBlank() ? option.label() : labelName;
                        })
                        .toList();
                lines.add(dialogIcon('\uE701', "*", NamedTextColor.LIGHT_PURPLE, javaPack)
                        .append(Component.space())
                        .append(Component.text("選択候補 (+" + bonusText + "): ", NamedTextColor.LIGHT_PURPLE))
                        .append(Component.text(String.join(" / ", candidateNames), NamedTextColor.WHITE)));
            } else if (node.effects().isEmpty()) {
                lines.add(Component.text("* 選択ステータス", NamedTextColor.LIGHT_PURPLE));
            }
        }

        if (node.grantsSkill()) {
            if (detailed && !node.skillIds().isEmpty()) {
                lines.add(divider);
                lines.add(dialogIcon('\uE702', bedrock ? "*" : "★", NamedTextColor.GOLD, javaPack)
                        .append(Component.space())
                        .append(Component.text("スキル使用許可", NamedTextColor.GOLD)));
                for (String skillId : node.skillIds()) {
                    appendSkillDetailLines(lines, skillId, definitions, javaPack, bedrock);
                }
                lines.add(Component.text(" 解放後、スキルメニューから習得", NamedTextColor.GRAY));
            } else if (!node.skillIds().isEmpty()) {
                for (String skillId : node.skillIds()) {
                    var skillJson = definitions == null ? null : definitions.skill(skillId);
                    Component skillName = skillJson == null
                            ? Component.text("スキル習得", NamedTextColor.GOLD)
                            : new SkillDefinition(skillJson).name().colorIfAbsent(NamedTextColor.GOLD);
                    lines.add(skillIcon(skillId, javaPack, bedrock).append(Component.space()).append(skillName));
                }
            } else {
                lines.add(Component.text((bedrock ? "* " : "★") + "スキル習得", NamedTextColor.GOLD));
            }
        } else if (node.effects().isEmpty() && node.statusChoices().isEmpty() && !node.filterStatuses().isEmpty()) {
            lines.add(Component.text("選択ステータス", NamedTextColor.LIGHT_PURPLE));
        }

        // 操作ガイド（詳細表示時のみ）
        if (detailed) {
            if (available) {
                boolean needsGui = !node.statusChoices().isEmpty()
                        || (node.cost() != null && node.cost().type() == SkillTreeViewPlan.PointType.CP
                                && node.cost().amount() > 0 && node.requiredClass() == null);
                lines.add(divider);
                lines.add(dialogIcon('\uE705', bedrock ? ">" : "▸", NamedTextColor.YELLOW, javaPack)
                        .append(Component.space())
                        .append(Component.text(needsGui ? "左クリック: 選択GUIを開いて解放" : "左クリック: ノードを解放",
                                NamedTextColor.YELLOW)));
            } else if ((unlocked || node.presentation() == SkillTreeViewPlan.Presentation.INACTIVE) && relockEnabled()) {
                lines.add(divider);
                String costSuffix = node.relockGoldCost() >= 0 ? " (" + node.relockGoldCost() + "G)" : "";
                lines.add(dialogIcon('\uE703', bedrock ? ">" : "▸", NamedTextColor.GOLD, javaPack)
                        .append(Component.space())
                        .append(Component.text("右クリック: ノードを解除" + costSuffix, NamedTextColor.GOLD)));
            }
        }

        Component text = Component.join(net.kyori.adventure.text.JoinConfiguration.separator(Component.newline()), lines);
        double scale = detailed ? .84 : simple ? .74 : .72;
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setScale(new Vec(scale));
            meta.setText(text);
        });
    }

    private static Component nodeHeaderIcon(SkillTreeViewPlan.Node node, boolean javaPack, boolean bedrock) {
        if (node.grantsSkill()) {
            if (!node.skillIds().isEmpty()) return skillIcon(node.skillIds().getFirst(), javaPack, bedrock);
            return dialogIcon('\uE702', bedrock ? "*" : "★", NamedTextColor.GOLD, javaPack);
        }
        if (!node.statusChoices().isEmpty()) {
            return dialogIcon('\uE701', "*", NamedTextColor.LIGHT_PURPLE, javaPack);
        }
        return dialogIcon('\uE701', bedrock ? "-" : "◆", NamedTextColor.AQUA, javaPack);
    }

    private static Component dialogIcon(char glyph, String fallback, NamedTextColor fallbackColor, boolean javaPack) {
        if (!javaPack) return Component.empty().append(Component.text(fallback, fallbackColor).decoration(TextDecoration.ITALIC, false));
        // カスタムフォントが後続の append() へ継承されないよう空コンポーネントでスコープを区切る。
        return Component.empty().append(Component.text(String.valueOf(glyph), NamedTextColor.WHITE)
                .font(DIALOG_ICON_FONT)
                .decoration(TextDecoration.ITALIC, false));
    }

    private static Component skillIcon(String skillId, boolean javaPack, boolean bedrock) {
        if (!javaPack) return Component.empty().append(Component.text(bedrock ? "*" : "★", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        String glyph = ActionRingIcons.tooltipGlyph(skillId);
        if (glyph != null) {
            return Component.empty().append(Component.text(glyph, NamedTextColor.WHITE)
                    .font(SKILL_TOOLTIP_FONT)
                    .decoration(TextDecoration.ITALIC, false));
        }
        return dialogIcon('\uE702', "★", NamedTextColor.GOLD, true);
    }

    private static PointBalance buildPointBalance(SkillTreeViewEvaluation.PointBalances points,
                                                  CharacterState character, MasterData.Snapshot definitions) {
        if (points == null) return null;
        String currentId = character.classId();
        long currentCp = points.classPointsFor(currentId);
        var lineage = new ArrayList<ClassPoint>(Math.max(1, points.classLineage().size()));
        for (var entry : points.classLineage()) {
            String name = resolveClassName(entry.classId(), definitions);
            if (name == null || name.isBlank()) name = entry.classId();
            lineage.add(new ClassPoint(entry.classId(), name, entry.points()));
        }
        if (lineage.isEmpty() && currentId != null && !currentId.isBlank()) {
            String name = resolveClassName(currentId, definitions);
            if (name == null || name.isBlank()) name = currentId;
            lineage.add(new ClassPoint(currentId, name, currentCp));
        }
        return new PointBalance(currentCp, points.passivePoints(), lineage);
    }

    private static String resolveClassName(String classId, MasterData.Snapshot definitions) {
        if (classId == null || classId.isBlank()) return null;
        if (definitions != null) {
            var clazz = definitions.characterClass(classId);
            if (clazz != null && clazz.has("name") && !clazz.get("name").isJsonNull()) {
                var parsed = LegacyComponentSerializer.legacyAmpersand()
                        .deserialize(clazz.get("name").getAsString().replace('§', '&'));
                String plain = PlainTextComponentSerializer.plainText().serialize(parsed).strip();
                if (!plain.isBlank() && !plain.equalsIgnoreCase(classId)) return plain;
            }
        }
        return classId;
    }

    private static void appendSkillDetailLines(List<Component> lines, String skillId,
                                               MasterData.Snapshot definitions, boolean javaPack, boolean bedrock) {
        var raw = definitions == null ? null : definitions.skill(skillId);
        String bullet = bedrock ? " > " : " ▸ ";
        if (raw == null) {
            lines.add(Component.text(bullet, NamedTextColor.DARK_GRAY)
                    .append(skillIcon(skillId, javaPack, bedrock))
                    .append(Component.space())
                    .append(Component.text(skillId, NamedTextColor.WHITE)));
            return;
        }
        var def = new SkillDefinition(raw);
        String kindLabel = def.passive() ? "パッシブ" : "アクティブ";
        NamedTextColor kindColor = def.passive() ? NamedTextColor.LIGHT_PURPLE : NamedTextColor.AQUA;
        lines.add(Component.text(bullet, NamedTextColor.DARK_GRAY)
                .append(skillIcon(skillId, javaPack, bedrock))
                .append(Component.space())
                .append(def.name().colorIfAbsent(NamedTextColor.WHITE))
                .append(Component.text(" [" + kindLabel + "]", kindColor)));

        var resolved = def.resolveForLevel(1, definitions::item);
        var statsParts = new ArrayList<String>();
        if (resolved.cooldownTicks() > 0) {
            String sec = BigDecimal.valueOf(resolved.cooldownTicks())
                    .divide(BigDecimal.valueOf(20), 1, RoundingMode.HALF_UP)
                    .stripTrailingZeros().toPlainString();
            statsParts.add("CT: " + sec + "秒");
        }
        double mp = resolved.costs().getOrDefault(SkillDefinition.Resource.MANA, 0d);
        if (mp > 0d) statsParts.add("MP: " + trimNumber(mp));
        double eng = resolved.costs().getOrDefault(SkillDefinition.Resource.ENERGY, 0d);
        if (eng > 0d) statsParts.add("ENG: " + trimNumber(eng));
        if (!statsParts.isEmpty()) {
            lines.add(Component.text("   " + String.join(bedrock ? " | " : " │ ", statsParts), NamedTextColor.GRAY));
        }

        var ingredients = def.aggregatedIngredients(false);
        if (!ingredients.isEmpty()) {
            int shown = 0;
            for (var ing : ingredients) {
                if (shown >= 3) break;
                var itemJson = definitions.item(ing.id());
                Component itemName = itemJson != null && itemJson.has("name") && !itemJson.get("name").isJsonNull()
                        ? LegacyComponentSerializer.legacyAmpersand()
                                .deserialize(itemJson.get("name").getAsString().replace('§', '&'))
                        : Component.text(ing.id(), NamedTextColor.WHITE);
                lines.add(Component.text("   習得素材: ", NamedTextColor.DARK_GRAY)
                        .append(itemName.colorIfAbsent(NamedTextColor.WHITE))
                        .append(Component.text(" ×" + ing.amount(), NamedTextColor.YELLOW)));
                shown++;
            }
        }
    }

    private static String trimNumber(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static Pos position(SkillTreeViewPlan.Position p) { return new Pos(p.x(), p.y(), p.z()); }

    static void send(Player player, Entity entity, Pos position) {
        if (!player.isOnline()) return;
        player.sendPacket(new SpawnEntityPacket(entity.getEntityId(), entity.getUuid(), entity.getEntityType(),
                position, 0f, 0, Vec.ZERO));
        player.sendPacket(entity.getMetadataPacket());
    }
}
