package dev.astralrecord.dev2.feature.skilltree.view;

import dev.astralrecord.dev2.infrastructure.api.ApiConnectionStatus;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.item.ItemTooltip;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** スキルツリーのノードはプレイヤーごとの描画だけに使う。 */
public final class SkillTreeDisplays {
    private static final String PREVIEW = "astralrecord.skilltree.preview";
    private static final String TREE = "skill_tree";
    private static final int REFRESH_TICKS = 10; // Paper viewer cadence.
    private static final int RADIUS = 27; // Paper's default view distance.
    private static final int MAX_JAVA_EDGES = 96;
    private static final int MAX_SKILL_BEACONS = 48;
    private static final double EDGE_Y_OFFSET = .02;
    private static final double EDGE_WIDTH = .045;
    private static final float NODE_INTERACTION_SIZE = 1.8f; // Paper node hitbox.
    private static final int MAX_NODES = 48; // Probe safety cap, not a master value.

    public record Source(CharacterState character, UUID lease, long characterGeneration) {
        Key key() {
            return new Key(character.accountId(), lease, characterGeneration, character.level(), character.classId(),
                    character.classLevel());
        }
    }
    public record Evaluated(SkillTreeViewPlan plan, SkillTreeViewPlan.Viewer viewer) {}
    private record Key(UUID account, UUID lease, long generation, int level, String classId, int classLevel) {}
    record EdgeKey(String first, String second) {}
    record EdgePacket(Pos from, Pos to, SkillTreeViewPlan.Connection state) {}
    enum LabelDetail { DETAILED, COMPACT, SIMPLE, HIDDEN }
    record Visual(Entity icon, Entity label, Entity interaction, SkillTreeViewPlan.Node node, LabelDetail detail) {}
    record JavaEdge(Entity display, EdgePacket packet) {}
    private static final class Entry {
        final SkillTreeViewRenderer.Scope scope;
        final Key key;
        final SkillTreeViewRenderer.Session renderer;
        final PreviewLoad load = new PreviewLoad();
        final LoadingCue loading = new LoadingCue();
        final Map<String, Visual> packets = new HashMap<>();
        final Map<String, Pos> nodePositions = new HashMap<>();
        final Map<EdgeKey, SkillTreeViewPlan.Edge> edges = new HashMap<>();
        final Map<EdgeKey, JavaEdge> javaEdges = new HashMap<>();
        final Map<String, SkillTreeBeaconPackets.Beacon> beacons = new HashMap<>();
        long revision;
        Entry(SkillTreeViewRenderer.Scope scope, Key key, SkillTreeViewRenderer.Session renderer) {
            this.scope = scope;
            this.key = key;
            this.renderer = renderer;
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
        private static final long RETRY_TICKS = 200;
        private CompletableFuture<Optional<Evaluated>> response;
        private Thread worker;
        private long retryAt;
        private boolean closed;
        private boolean retryNoticeSent;

        Optional<Evaluated> poll(long tick, PreviewReader reader) {
            if (closed) return Optional.empty();
            var loaded = current();
            if (loaded.isPresent() || (response != null && !response.isDone()) || tick < retryAt) return loaded;
            var attempt = new CompletableFuture<Optional<Evaluated>>();
            response = attempt;
            retryAt = tick + RETRY_TICKS;
            worker = Thread.startVirtualThread(() -> {
                try {
                    attempt.complete(reader.read());
                } catch (IOException | RuntimeException unavailable) {
                    attempt.complete(Optional.empty());
                }
            });
            return Optional.empty();
        }

        boolean takeRetryNotice() {
            if (closed || retryNoticeSent || response == null || !response.isDone() || current().isPresent())
                return false;
            retryNoticeSent = true;
            return true;
        }

        Optional<Evaluated> current() {
            return closed || response == null ? Optional.empty() : response.getNow(Optional.empty());
        }

        void close() {
            closed = true;
            if (response != null) response.complete(Optional.empty());
            if (worker != null && worker.isAlive()) worker.interrupt();
        }
    }

    private final Worlds worlds;
    private final AstralApi api;
    private final Function<Player, Source> sources;
    private final Function<Player, String> language;
    private final SkillTreeViewRenderer reconciliation = new SkillTreeViewRenderer();
    private final Map<Player, Entry> entries = new HashMap<>();

    public static boolean previewEnabled() { return displayEnabled(false); }
    static boolean displayEnabled(boolean bedrock) {
        return Boolean.parseBoolean(System.getProperty(PREVIEW, "true"))
                && (!bedrock || Boolean.parseBoolean(System.getProperty("astralrecord.skilltree.bedrockPreview", "true")));
    }
    // 保存済みの能力補正は表示設定や新規習得フラグとは独立して適用する。
    public static boolean modifiersEnabled() {
        return Boolean.parseBoolean(System.getProperty("astralrecord.skilltree.modifiers", "true"));
    }
    public static boolean unlockEnabled() {
        return Boolean.getBoolean(PREVIEW) && modifiersEnabled() && Boolean.getBoolean("astralrecord.skilltree.unlock");
    }
    public SkillTreeDisplays(Worlds worlds, AstralApi api, Function<Player, Source> sources,
                             Function<Player, String> language) {
        this.worlds = worlds;
        this.api = api;
        this.sources = sources;
        this.language = language;
    }
    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerTickEvent.class, e -> {
            var player = e.getPlayer();
            if (player.getAliveTicks() % REFRESH_TICKS == 0) update(player);
        });
        events.addListener(PlayerDisconnectEvent.class, e -> clear(e.getPlayer()));
        events.addListener(RemoveEntityFromInstanceEvent.class, e -> {
            if (e.getEntity() instanceof Player player) clear(player);
        });
    }
    private synchronized void update(Player player) { update(player, true); }

    private synchronized void update(Player player, boolean showLoading) {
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
        var entry = entries.get(player);
        if (entry == null || !entry.key.equals(key) || !entry.scope.equals(scope)) {
            clear(player);
            entry = new Entry(scope, key, reconciliation.enter(player.getUuid()).session());
            entries.put(player, entry);
            if (showLoading) entry.loading.show(player, api.messages().component(language.apply(player), "P_5837"));
        }
        if (entry.load.takeRetryNotice()) {
            entry.loading.hide(player);
            api.messages().sendSystem(player, language.apply(player), "skilltree_load_retry");
        }
        var known = entry.load.poll(player.getAliveTicks(),
                () -> ApiConnectionStatus.forSender(player).call(() -> api.readSkillTreePreview(source.character(), source.lease())));
        if (known.isEmpty()) return;
        entry.loading.hide(player);
        var active = known.get();
        var viewerPosition = player.getPosition();
        boolean lightweight = PlayerSettings.enabled(player,PlayerSettingKey.SKILL_TREE_COMPACT_DISPLAY);
        var selected = nearest(active, world, viewerPosition, p -> instance.isChunkLoaded(position(p)));
        var update = reconciliation.refresh(entry.renderer, ++entry.revision, scope, active.plan(), p -> true, selected);
        if (update.isPresent()) for (var change : update.get().changes()) {
            if (change instanceof SkillTreeViewRenderer.RemoveNode node) {
                hide(player, entry.packets.remove(node.id()));
                entry.nodePositions.remove(node.id());
            } else if (change instanceof SkillTreeViewRenderer.PutNode node) {
                show(player, entry.packets, node.node(), labelDetail(viewerPosition,position(node.node().position()),lightweight));
                entry.nodePositions.put(node.node().id(), position(node.node().position()));
            } else if (change instanceof SkillTreeViewRenderer.PutEdge link) {
                var edge = link.edge();
                entry.edges.put(new EdgeKey(edge.sourceId(), edge.targetId()), edge);
            } else if (change instanceof SkillTreeViewRenderer.RemoveEdge edge) {
                entry.edges.remove(new EdgeKey(edge.sourceId(), edge.targetId()));
            }
        }
        refreshLabelDetails(player,entry.packets,viewerPosition,lightweight);
        if (bedrock) sendBedrockEdges(player, instance, entry);
        else sendJavaEdges(player, entry);
        var sites = new HashMap<String,SkillTreeBeaconPackets.Site>();
        var highlight = SkillTreeHighlight.get(player);
        var currentPosition = player.getPosition();
        active.plan().project(world, p -> {
            var at = position(p);
            return SkillTreeBeaconPackets.horizontalDistanceSquared(at,currentPosition) <= SkillTreeBeaconPackets.RANGE * SkillTreeBeaconPackets.RANGE
                    && instance.isChunkLoaded(at);
        }, active.viewer()).ifPresent(visible -> visible.nodes().stream().filter(node -> highlight.beam(node) != null)
                .sorted(Comparator.comparingDouble((SkillTreeViewPlan.Node n) ->
                                SkillTreeBeaconPackets.horizontalDistanceSquared(position(n.position()),currentPosition))
                        .thenComparing(SkillTreeViewPlan.Node::id))
                .limit(MAX_SKILL_BEACONS).forEach(node -> sites.put(node.id(),
                        new SkillTreeBeaconPackets.Site(position(node.position()), highlight.beam(node)))));
        SkillTreeBeaconPackets.reconcile(player,entry.beacons,sites);
    }

    private static void sendJavaEdges(Player player, Entry entry) {
        var eye = player.getPosition();
        var nearby = new HashMap<EdgeKey, EdgePacket>();
        entry.edges.keySet().stream().filter(edge -> entry.packets.containsKey(edge.first())
                        && entry.packets.containsKey(edge.second()))
                .sorted(Comparator.comparingDouble((EdgeKey edge) -> Math.min(
                                entry.nodePositions.get(edge.first()).distanceSquared(eye),
                                entry.nodePositions.get(edge.second()).distanceSquared(eye)))
                        .thenComparing(EdgeKey::first).thenComparing(EdgeKey::second))
                .limit(MAX_JAVA_EDGES)
                .forEach(key -> nearby.put(key, new EdgePacket(entry.nodePositions.get(key.first()),
                        entry.nodePositions.get(key.second()), entry.edges.get(key).connection())));
        reconcileJavaEdges(player, entry.javaEdges, nearby);
    }

    static void reconcileJavaEdges(Player player, Map<EdgeKey, JavaEdge> shown, Map<EdgeKey, EdgePacket> wanted) {
        var removed = new java.util.ArrayList<Integer>();
        shown.entrySet().removeIf(entry -> {
            var next = wanted.get(entry.getKey());
            var old = entry.getValue();
            if (next != null && old.packet().from().equals(next.from()) && old.packet().to().equals(next.to()))
                return false;
            removed.add(old.display().getEntityId());
            return true;
        });
        if (!removed.isEmpty() && player.isOnline()) player.sendPacket(new DestroyEntitiesPacket(removed));
        wanted.forEach((key, edge) -> {
            var old = shown.get(key);
            if (old != null && old.packet().state() == edge.state()) return;
            var delta = edge.to().sub(edge.from());
            double length = delta.distance(Pos.ZERO);
            if (!(length > 0) || !Double.isFinite(length)) return;
            var entity = old == null ? new Entity(EntityType.BLOCK_DISPLAY) : old.display();
            entity.editEntityMeta(BlockDisplayMeta.class, meta -> {
                if (old == null) {
                    meta.setTranslation(new Vec(0, -EDGE_WIDTH / 2, -EDGE_WIDTH / 2));
                    meta.setScale(new Vec(length, EDGE_WIDTH, EDGE_WIDTH));
                    meta.setLeftRotation(edgeRotation(delta.x() / length, delta.y() / length, delta.z() / length));
                    meta.setBillboardRenderConstraints(BillboardConstraints.FIXED);
                }
                meta.setBlockState(switch (edge.state()) {
                    case LOCKED -> Block.RED_STAINED_GLASS;
                    case CONNECTED -> Block.BLUE_STAINED_GLASS;
                    case UNLOCKED -> Block.LIME_STAINED_GLASS;
                });
            });
            if (old == null) send(player, entity, edge.from().add(0, EDGE_Y_OFFSET, 0));
            else player.sendPacket(entity.getMetadataPacket());
            shown.put(key, new JavaEdge(entity, edge));
        });
    }

    // Quaternion rotating the displayed block's positive X axis to the edge direction.
    private static float[] edgeRotation(double x, double y, double z) {
        if (x < -.999999999) return new float[]{0, 1, 0, 0};
        double divisor = Math.sqrt(2 * (1 + x));
        return new float[]{0, (float) (-z / divisor), (float) (y / divisor), (float) (divisor / 2)};
    }

    private static void sendBedrockEdges(Player player, net.minestom.server.instance.Instance instance, Entry entry) {
        var eye = player.getPosition();
        // Cap per viewer, not per world: no player receives someone else's active-node graph.
        entry.edges.values().stream().flatMap(edge -> {
            Pos first = entry.nodePositions.get(edge.sourceId()), second = entry.nodePositions.get(edge.targetId());
            if (first == null || second == null || !entry.packets.containsKey(edge.sourceId())
                    || !entry.packets.containsKey(edge.targetId())) return java.util.stream.Stream.empty();
            return java.util.stream.Stream.of(new EdgePacket(first, second, edge.connection()));
        }).sorted(Comparator.comparingDouble(edge -> Math.min(edge.from().distanceSquared(eye), edge.to().distanceSquared(eye))))
                .limit(16).forEach(edge -> {
                    for (var sample : SkillTreeEdgeEffects.points(edge.from(), edge.to())) {
                        if (instance.isChunkLoaded(sample)) player.sendPacket(SkillTreeEdgeEffects.dust(sample, edge.state()));
                    }
                });
    }

    public enum DiagnosticState { OUTSIDE, WAITING, READY }
    public record Diagnostic(DiagnosticState state, int nodes, int labels, int candidateEdges,
                             int javaDisplays, int beacons, boolean bedrock) {}

    /** ビューアの現在の表示状態を読むだけ。読み込みや再描画は開始しない。 */
    public synchronized Diagnostic diagnose(Player player) {
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        var instance = player.getInstance();
        if (instance == null || !TREE.equals(worlds.worldId(instance))) {
            return new Diagnostic(DiagnosticState.OUTSIDE, 0, 0, 0, 0, 0, bedrock);
        }
        var entry = entries.get(player);
        var source = sources.apply(player);
        if (entry == null || source == null || !entry.key.equals(source.key())
                || !entry.scope.instanceId().equals(instance.getUuid()) || entry.load.current().isEmpty()) {
            return new Diagnostic(DiagnosticState.WAITING, 0, 0, 0, 0, 0, bedrock);
        }
        int labels = (int) entry.packets.values().stream().filter(visual -> visual.detail() != LabelDetail.HIDDEN).count();
        int edges = (int) entry.edges.keySet().stream().filter(edge ->
                entry.packets.containsKey(edge.first()) && entry.packets.containsKey(edge.second())).count();
        return new Diagnostic(DiagnosticState.READY, entry.packets.size(), labels, edges,
                entry.javaEdges.size(), entry.beacons.size(), bedrock);
    }

    /** 表示済みのビームのみ、遮蔽物と同一インスタンスを確認したうえで移動先にする。 */
    public synchronized Optional<Pos> targetBeacon(Player player, Source source) {
        var entry = entries.get(player);
        var instance = player.getInstance();
        if (source == null || entry == null || !entry.key.equals(source.key()) || instance == null
                || !TREE.equals(worlds.worldId(instance)) || !entry.scope.instanceId().equals(instance.getUuid()))
            return Optional.empty();
        var here = player.getPosition();
        var eye = here.add(0,player.getEyeHeight(),0);
        var direction = here.direction();
        var aimed = SkillTreeBeaconPackets.target(here,eye,direction,entry.beacons);
        if (aimed.isEmpty() || !SkillTreeBeaconPackets.pathClear(eye,direction,aimed.get().distance(),
                p -> instance.isChunkLoaded(p) && !instance.getBlock(p).solid())) return Optional.empty();
        var site = aimed.get().site();
        var to = new Pos(site.x(),here.y(),site.z(),here.yaw(),here.pitch());
        if (!instance.isChunkLoaded(to) || instance.getBlock(to).solid() || instance.getBlock(to.add(0,1,0)).solid())
            return Optional.empty();
        return Optional.of(to);
    }

    public synchronized Optional<SkillTreeViewPlan.Node> targetNode(Player player, Source source) {
        var entry = entries.get(player);
        var instance = player.getInstance();
        if (source == null || entry == null || !entry.key.equals(source.key()) || instance == null
                || !TREE.equals(worlds.worldId(instance)) || !entry.scope.instanceId().equals(instance.getUuid()))
            return Optional.empty();
        var known = entry.load.current();
        if (known.isEmpty()) return Optional.empty();
        var active = known.get();
        var position = player.getPosition();
        var view = active.plan().project(worlds.worldName(TREE), p -> instance.isChunkLoaded(position(p)), active.viewer());
        return view.flatMap(nodes -> SkillTreeTargeting.nearest(
                nodes.nodes().stream().filter(node -> entry.packets.containsKey(node.id())).toList(),
                worlds.worldName(TREE), position.add(0d, player.getEyeHeight(), 0d), position.direction()))
                .map(SkillTreeTargeting.Hit::node);
    }

    /** 実際に当該プレイヤーへ表示したノードのIDだけを、同じインスタンスで受け付ける。 */
    public synchronized Optional<SkillTreeViewPlan.Node> tappedNode(Player player, Source source, int targetId) {
        var entry = entries.get(player);
        var instance = player.getInstance();
        if (source == null || entry == null || !entry.key.equals(source.key()) || instance == null
                || !TREE.equals(worlds.worldId(instance)) || !entry.scope.instanceId().equals(instance.getUuid()))
            return Optional.empty();
        var known = entry.load.current();
        if (known.isEmpty()) return Optional.empty();
        String selected = visibleTarget(entry.packets, targetId);
        if (selected == null) return Optional.empty();
        var knownState = known.get().viewer().presentations().get(selected);
        if (knownState == null || knownState == SkillTreeViewPlan.Presentation.CONDITION_BLOCKED
                || knownState == SkillTreeViewPlan.Presentation.INACTIVE_CONDITION) return Optional.empty();
        var filtered = new SkillTreeViewPlan.Viewer(known.get().viewer().generation(), Map.of(selected, knownState), known.get().viewer().selectedEffects());
        PointLimit limit = new PointLimit(player.getPosition().add(0d, player.getEyeHeight(), 0d));
        return known.get().plan().project(entry.scope.canonicalWorld(), at ->
                instance.isChunkLoaded(position(at)) && limit.inRange(position(at)), filtered)
                .flatMap(projected -> projected.nodes().stream().findFirst());
    }

    /** 表示済みだが解放条件未達のノードでも、入力を通常攻撃へ渡さない。 */
    public synchronized boolean ownsDisplayedTarget(Player player, Source source, int targetId) {
        var entry = entries.get(player);
        var instance = player.getInstance();
        if (source == null || entry == null || !entry.key.equals(source.key()) || instance == null
                || !TREE.equals(worlds.worldId(instance)) || !entry.scope.instanceId().equals(instance.getUuid()))
            return false;
        String id = visibleTarget(entry.packets, targetId);
        Pos base = id == null ? null : entry.nodePositions.get(id);
        return base != null && instance.isChunkLoaded(base)
                && new PointLimit(player.getPosition().add(0d, player.getEyeHeight(), 0d)).inRange(base);
    }

    static String visibleTarget(Map<String, Visual> packets, int targetId) {
        for (var unit : packets.entrySet()) {
            var visual = unit.getValue();
            if (targetId == visual.icon().getEntityId() || targetId == visual.label().getEntityId()
                    || visual.interaction() != null && targetId == visual.interaction().getEntityId())
                return unit.getKey();
        }
        return null;
    }

    private record PointLimit(Pos eye) {
        boolean inRange(Pos feet) { return feet.add(0, .6, 0).distanceSquared(eye) <= 8d * 8d; }
    }

    static SkillTreeViewPlan.Viewer nearest(Evaluated active, String world, Pos point,
                                           Predicate<SkillTreeViewPlan.Position> loaded) {
        var visible = active.plan().project(world, p -> position(p).distanceSquared(point) <= RADIUS * RADIUS
                && loaded.test(p), active.viewer());
        var result = new HashMap<String, SkillTreeViewPlan.Presentation>();
        visible.ifPresent(view -> view.nodes().stream().sorted(Comparator
                        .<SkillTreeViewPlan.Node>comparingDouble(n -> position(n.position()).distanceSquared(point))
                        .thenComparing(SkillTreeViewPlan.Node::id))
                .limit(MAX_NODES).forEach(n -> result.put(n.id(), n.presentation())));
        return new SkillTreeViewPlan.Viewer(active.viewer().generation(), result,active.viewer().selectedEffects());
    }
    public synchronized void refresh(Player player) { clear(player); update(player, false); }

    private synchronized void clear(Player player) {
        var entry = entries.remove(player);
        if (entry == null) return;
        entry.load.close();
        entry.loading.hide(player);
        reconciliation.leave(entry.renderer);
        entry.packets.values().forEach(node -> hide(player, node));
        reconcileJavaEdges(player, entry.javaEdges, Map.of());
        SkillTreeBeaconPackets.reconcile(player,entry.beacons,Map.of());
    }
    static LabelDetail labelDetail(Pos viewer, Pos site) {
        return labelDetail(viewer,site,false);
    }

    static LabelDetail labelDetail(Pos viewer, Pos site, boolean lightweight) {
        double distance = viewer.distanceSquared(site);
        if (lightweight) return distance <= 10d * 10d ? LabelDetail.SIMPLE : LabelDetail.HIDDEN;
        return distance <= 14d * 14d ? LabelDetail.DETAILED : LabelDetail.COMPACT;
    }

    private static void refreshLabelDetails(Player player, Map<String, Visual> packets,Pos viewer,boolean lightweight) {
        packets.replaceAll((id, visual) -> patchLabel(player,visual,visual.node(),
                labelDetail(viewer,position(visual.node().position()),lightweight)));
    }

    private static Visual patchLabel(Player player,Visual visual,SkillTreeViewPlan.Node node,LabelDetail detail) {
        if (node.equals(visual.node()) && detail == visual.detail()) return visual;
        if (detail == LabelDetail.HIDDEN) {
            if (visual.detail() != LabelDetail.HIDDEN)
                player.sendPacket(new DestroyEntitiesPacket(List.of(visual.label().getEntityId())));
        } else {
            setLabel(visual.label(),node,detail);
            if (visual.detail() == LabelDetail.HIDDEN)
                send(player,visual.label(),position(node.position()).add(0,1.65,0));
            else player.sendPacket(visual.label().getMetadataPacket());
        }
        return new Visual(visual.icon(),visual.label(),visual.interaction(),node,detail);
    }

    static void show(Player player, Map<String, Visual> packets, SkillTreeViewPlan.Node node) {
        show(player,packets,node,LabelDetail.DETAILED);
    }

    static void show(Player player, Map<String, Visual> packets, SkillTreeViewPlan.Node node, LabelDetail detail) {
        var existing = packets.get(node.id());
        if (existing != null) {
            packets.put(node.id(),patchLabel(player,existing,node,detail));
            return;
        }
        var material = Material.fromKey(node.icon().toLowerCase(Locale.ROOT));
        if (material == null || material == Material.AIR) return;
        var icon = new Entity(EntityType.ITEM_DISPLAY);
        icon.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(ItemStack.of(material));
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setScale(new Vec(.72)); // Paper node item scale.
        });
        var label = new Entity(EntityType.TEXT_DISPLAY);
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setScale(new Vec(.85));
            meta.setLineWidth(160);
            meta.setBackgroundColor(0);
            meta.setUseDefaultBackground(false);
            meta.setTextOpacity((byte) -1);
            meta.setShadow(true);
        });
        setLabel(label, node, detail);
        var at = position(node.position());
        send(player, icon, at.add(0, 1.15, 0));
        if (detail != LabelDetail.HIDDEN) send(player, label, at.add(0, 1.65, 0));
        // ItemDisplay と TextDisplay だけでは Java のクリック先 ID にならない。
        var interaction = new Entity(EntityType.INTERACTION);
        interaction.setNoGravity(true);
        interaction.editEntityMeta(InteractionMeta.class, meta -> {
            meta.setWidth(NODE_INTERACTION_SIZE);
            meta.setHeight(NODE_INTERACTION_SIZE);
            meta.setResponse(true);
        });
        send(player, interaction, at);
        packets.put(node.id(), new Visual(icon, label, interaction,node,detail));
    }

    private static void setLabel(Entity label, SkillTreeViewPlan.Node node, LabelDetail detail) {
        var name = LegacyComponentSerializer.legacyAmpersand().deserialize(node.name().replace('§', '&'));
        boolean unlocked = node.presentation() == SkillTreeViewPlan.Presentation.UNLOCKED;
        Component heading = unlocked ? name : Component.text(
                PlainTextComponentSerializer.plainText().serialize(name), NamedTextColor.GRAY);
        Component state = switch (node.presentation()) {
            case BLOCKED -> Component.text("未解放", NamedTextColor.GRAY);
            case CONDITION_BLOCKED -> Component.text("未解放・必要条件未達", NamedTextColor.RED);
            case AVAILABLE -> Component.text("解放可能", NamedTextColor.GREEN);
            case UNLOCKED -> Component.text("解放済み", NamedTextColor.GREEN);
            case INACTIVE -> Component.text("効果停止中: CP/PP 不足", NamedTextColor.RED);
            case INACTIVE_CONDITION -> Component.text("効果停止中: 解放条件未達", NamedTextColor.RED);
        };
        boolean detailed = detail == LabelDetail.DETAILED;
        boolean simple = detail == LabelDetail.SIMPLE;
        Component labelText = detailed ? heading.append(Component.newline()).append(state) : heading;
        if (node.cost() != null && (simple || detailed && node.cost().amount() > 0)) {
            var cost = Component.text("Cost: ", NamedTextColor.DARK_GRAY)
                    .append(Component.text(node.cost().type().name() + " ", NamedTextColor.WHITE))
                    .append(Component.text(node.cost().amount(), NamedTextColor.YELLOW));
            labelText = simple ? cost : labelText.append(Component.newline()).append(cost);
        }
        if (!simple && node.requiredLevel() > 0) {
            var levelColor = switch (node.presentation()) {
                case CONDITION_BLOCKED, INACTIVE_CONDITION -> NamedTextColor.RED;
                default -> NamedTextColor.WHITE;
            };
            labelText = labelText.append(Component.newline()).append(Component.text("必要レベル: " + node.requiredLevel(), levelColor));
        }
        if (detailed || simple) {
            boolean active = unlocked || node.presentation() == SkillTreeViewPlan.Presentation.AVAILABLE;
            for (var effect : new java.util.TreeMap<>(node.effects()).entrySet()) {
                var flat = ItemTooltip.skillTreeEffect(effect.getKey(),effect.getValue().flat(),false,active);
                var scalar = ItemTooltip.skillTreeEffect(effect.getKey(),effect.getValue().scalar(),true,active);
                if (!Component.empty().equals(flat)) labelText = labelText.append(Component.newline()).append(flat);
                if (!Component.empty().equals(scalar)) labelText = labelText.append(Component.newline()).append(scalar);
            }
        }
        var text = labelText;
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setScale(new Vec(detailed ? .85 : .72));
            meta.setText(text);
        });
    }

    private static Pos position(SkillTreeViewPlan.Position p) { return new Pos(p.x(), p.y(), p.z()); }
    static void hide(Player player, Visual visual) {
        if (visual == null || !player.isOnline()) return;
        var ids = new ArrayList<Integer>();
        ids.add(visual.icon().getEntityId());
        if (visual.detail() != LabelDetail.HIDDEN) ids.add(visual.label().getEntityId());
        if (visual.interaction() != null) ids.add(visual.interaction().getEntityId());
        player.sendPacket(new DestroyEntitiesPacket(ids));
    }
    static void send(Player player, Entity entity, Pos position) {
        player.sendPacket(new SpawnEntityPacket(entity.getEntityId(), entity.getUuid(), entity.getEntityType(),
                position, 0f, 0, Vec.ZERO));
        player.sendPacket(entity.getMetadataPacket());
    }
}
