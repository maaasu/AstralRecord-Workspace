package dev.astralrecord.server.feature.skill.tree.view;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/**
 * 全体俯瞰用の静的ベースタイル（4x4=16枚）と、同じ星座盤デザインの
 * 軽量フラット動的オーバーレイ（解放済み・解放可能ノード／エッジ）をプレイヤー単位で管理する。
 */
final class SkillTreeOverviewTiles {
    static final int GRID = 4;
    static final double TILE_BLOCKS = 32d;
    static final double HALF_SPAN = (GRID * TILE_BLOCKS) / 2d;
    static final double TILE_Y_OFFSET = 0.015;
    static final double EDGE_Y_OFFSET = 0.09;
    static final double NODE_Y_OFFSET = 0.045;
    static final double EDGE_HEIGHT = 0.24;
    static final double EDGE_WIDTH = 0.28;
    static final double NODE_SCALE = 0.80;
    static final double SKILL_NODE_SCALE = 1.08;
    static final double NODE_AURA_HEIGHT = 0.85;
    static final double SKILL_AURA_HEIGHT = 1.15;
    static final float VIEW_RANGE = 512f;
    static final double GROUND_OVERLAY_RADIUS = 44d;
    static final int MAX_OVERLAY_NODES = 120;
    static final int MAX_OVERLAY_EDGES = 140;

    private static final String MODEL_TILE_PREFIX = "astralrecord:skilltree_tile_";
    private static final String MODEL_EDGE_UNLOCKED = "astralrecord:skilltree_edge_unlocked";
    private static final String MODEL_EDGE_CONNECTED = "astralrecord:skilltree_edge_connected";
    private static final String MODEL_NODE_UNLOCKED = "astralrecord:skilltree_node_unlocked";
    private static final String MODEL_NODE_AVAILABLE = "astralrecord:skilltree_node_available";
    private static final String MODEL_NODE_SKILL = "astralrecord:skilltree_node_skill";
    // Minecraft ItemDisplayRenderer が内部で Y 軸 180° 回転を適用するため、静的タイル側で打ち消す。
    private static final float[] CANCEL_DISPLAY_Y_FLIP = new float[]{0f, 1f, 0f, 0f};

    private record TileManifest(String fallback, Map<String, List<int[]>> sets, Map<String, String> classes) {}
    private static final TileManifest TILE_MANIFEST = loadTileManifest();

    record OverlayNode(Entity display, Pos at, String model, double scale, double height) {}
    record OverlayEdge(Entity display, Pos from, Pos to, SkillTreeViewPlan.Connection state) {}

    private SkillTreeOverviewTiles() {}

    private static TileManifest loadTileManifest() {
        try (var stream = SkillTreeOverviewTiles.class.getResourceAsStream("skilltree-class-tiles.json")) {
            if (stream == null) return new TileManifest("shared", Map.of(), Map.of());
            var root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            String fallback = root.has("fallback") ? root.get("fallback").getAsString() : "shared";
            var sets = new HashMap<String, List<int[]>>();
            if (root.has("sets") && root.get("sets").isJsonObject()) {
                for (var entry : root.getAsJsonObject("sets").entrySet()) {
                    var coords = new ArrayList<int[]>();
                    for (var el : entry.getValue().getAsJsonArray()) {
                        var pair = el.getAsJsonArray();
                        coords.add(new int[]{pair.get(0).getAsInt(), pair.get(1).getAsInt()});
                    }
                    sets.put(entry.getKey(), List.copyOf(coords));
                }
            }
            var classes = new HashMap<String, String>();
            if (root.has("classes") && root.get("classes").isJsonObject()) {
                for (var entry : root.getAsJsonObject("classes").entrySet()) {
                    classes.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue().getAsString());
                }
            }
            return new TileManifest(fallback, Map.copyOf(sets), Map.copyOf(classes));
        } catch (IOException | RuntimeException failure) {
            return new TileManifest("shared", Map.of(), Map.of());
        }
    }

    static List<Entity> spawnStaticTiles(Player player, Pos origin, String classId) {
        String normalized = classId == null ? "" : classId.toLowerCase(Locale.ROOT);
        String setName = TILE_MANIFEST.classes().getOrDefault(normalized, TILE_MANIFEST.fallback());
        var coords = TILE_MANIFEST.sets().getOrDefault(setName, List.of());
        if (coords.isEmpty()) return new ArrayList<>();
        var tiles = new ArrayList<Entity>(coords.size());
        var packets = new ArrayList<SendablePacket>(coords.size() * 2);
        for (var coord : coords) {
            int tx = coord[0], tz = coord[1];
            double cx = origin.x() - HALF_SPAN + (tx + 0.5) * TILE_BLOCKS;
            double cz = origin.z() - HALF_SPAN + (tz + 0.5) * TILE_BLOCKS;
            var entity = flatDisplay(MODEL_TILE_PREFIX + setName + "_" + tx + "_" + tz,
                    new Vec(TILE_BLOCKS, 1d, TILE_BLOCKS), CANCEL_DISPLAY_Y_FLIP);
            var at = new Pos(cx, origin.y() + TILE_Y_OFFSET, cz);
            tiles.add(entity);
            packets.add(new SpawnEntityPacket(entity.getEntityId(), entity.getUuid(), EntityType.ITEM_DISPLAY,
                    at, 0f, 0, Vec.ZERO));
            packets.add(entity.getMetadataPacket());
        }
        if (player.isOnline()) player.sendPackets(packets);
        return tiles;
    }

    static void destroyTiles(Player player, List<Entity> tiles) {
        if (tiles.isEmpty()) return;
        if (player.isOnline()) {
            var ids = new ArrayList<Integer>(tiles.size());
            for (var tile : tiles) ids.add(tile.getEntityId());
            player.sendPacket(new DestroyEntitiesPacket(ids));
        }
        tiles.clear();
    }

    /**
     * 地上視点ではプレイヤー周囲 GROUND_OVERLAY_RADIUS 以内を距離優先で最大 MAX_OVERLAY_* 件、
     * 俯瞰視点では全体から解放済み・スキルノード優先で最大 MAX_OVERLAY_* 件を同期する。
     */
    static void reconcileOverlay(Player player, SkillTreeViewPlan plan, String world, SkillTreeViewPlan.View overlay,
                                 Pos viewerPos, boolean overviewMode,
                                 Map<String, OverlayNode> shownNodes, Map<SkillTreeDisplays.EdgeKey, OverlayEdge> shownEdges) {
        double maxDistSq = GROUND_OVERLAY_RADIUS * GROUND_OVERLAY_RADIUS;
        var nodeCandidates = new ArrayList<SkillTreeViewPlan.Node>(overlay.nodes().size());
        for (var node : overlay.nodes()) {
            if (nodeModel(node) == null) continue;
            if (!overviewMode) {
                var p = node.position();
                double dx = p.x() - viewerPos.x(), dz = p.z() - viewerPos.z();
                if (dx * dx + dz * dz > maxDistSq) continue;
            }
            nodeCandidates.add(node);
        }
        if (!overviewMode) {
            nodeCandidates.sort(Comparator.<SkillTreeViewPlan.Node>comparingDouble(n -> {
                var p = n.position();
                double dx = p.x() - viewerPos.x(), dz = p.z() - viewerPos.z();
                return dx * dx + dz * dz;
            }).thenComparing(SkillTreeViewPlan.Node::id));
        }

        var wantedNodes = new HashMap<String, OverlaySpec>(Math.min(MAX_OVERLAY_NODES, nodeCandidates.size()) * 2);
        int nodeLimit = Math.min(MAX_OVERLAY_NODES, nodeCandidates.size());
        for (int i = 0; i < nodeLimit; i++) {
            var node = nodeCandidates.get(i);
            String model = nodeModel(node);
            double scale = node.grantsSkill() ? SKILL_NODE_SCALE : NODE_SCALE;
            double height = node.grantsSkill() ? SKILL_AURA_HEIGHT : NODE_AURA_HEIGHT;
            var pos = node.position();
            wantedNodes.put(node.id(), new OverlaySpec(new Pos(pos.x(), pos.y() + NODE_Y_OFFSET, pos.z()), model, scale, height));
        }

        var edgeCandidates = new ArrayList<EdgeCandidate>(overlay.edges().size());
        for (var edge : overlay.edges()) {
            var fromOpt = plan.positionOf(world, edge.sourceId());
            var toOpt = plan.positionOf(world, edge.targetId());
            if (fromOpt.isEmpty() || toOpt.isEmpty()) continue;
            var a = fromOpt.get();
            var b = toOpt.get();
            double midX = (a.x() + b.x()) / 2d, midZ = (a.z() + b.z()) / 2d;
            double dx = midX - viewerPos.x(), dz = midZ - viewerPos.z();
            double distSq = dx * dx + dz * dz;
            if (!overviewMode && distSq > maxDistSq) continue;
            edgeCandidates.add(new EdgeCandidate(
                    new SkillTreeDisplays.EdgeKey(edge.sourceId(), edge.targetId()),
                    new EdgeSpec(new Pos(a.x(), a.y(), a.z()), new Pos(b.x(), b.y(), b.z()), edge.connection()),
                    distSq));
        }
        if (!overviewMode) {
            edgeCandidates.sort(Comparator.comparingDouble(EdgeCandidate::distSq)
                    .thenComparing(c -> c.key().first()).thenComparing(c -> c.key().second()));
        } else {
            edgeCandidates.sort(Comparator.<EdgeCandidate>comparingInt(
                            c -> c.spec().state() == SkillTreeViewPlan.Connection.UNLOCKED ? 0 : 1)
                    .thenComparing(c -> c.key().first()).thenComparing(c -> c.key().second()));
        }
        var wantedEdges = new HashMap<SkillTreeDisplays.EdgeKey, EdgeSpec>(Math.min(MAX_OVERLAY_EDGES, edgeCandidates.size()) * 2);
        int edgeLimit = Math.min(MAX_OVERLAY_EDGES, edgeCandidates.size());
        for (int i = 0; i < edgeLimit; i++) {
            var candidate = edgeCandidates.get(i);
            wantedEdges.put(candidate.key(), candidate.spec());
        }

        var removed = new ArrayList<Integer>();
        shownNodes.entrySet().removeIf(entry -> {
            var next = wantedNodes.get(entry.getKey());
            var old = entry.getValue();
            if (next != null && old.at().equals(next.at())) return false;
            removed.add(old.display().getEntityId());
            return true;
        });
        shownEdges.entrySet().removeIf(entry -> {
            var next = wantedEdges.get(entry.getKey());
            var old = entry.getValue();
            if (next != null && old.from().equals(next.from()) && old.to().equals(next.to())) return false;
            removed.add(old.display().getEntityId());
            return true;
        });
        if (!removed.isEmpty() && player.isOnline()) player.sendPacket(new DestroyEntitiesPacket(removed));

        var packets = new ArrayList<SendablePacket>();
        wantedNodes.forEach((id, spec) -> {
            var old = shownNodes.get(id);
            if (old != null && old.model().equals(spec.model()) && old.scale() == spec.scale() && old.height() == spec.height()) return;
            var entity = old == null ? flatDisplay(spec.model(), new Vec(spec.scale(), spec.height(), spec.scale()), null) : old.display();
            if (old != null) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, spec.model()));
                    meta.setScale(new Vec(spec.scale(), spec.height(), spec.scale()));
                });
                packets.add(entity.getMetadataPacket());
            } else {
                packets.add(new SpawnEntityPacket(entity.getEntityId(), entity.getUuid(), EntityType.ITEM_DISPLAY,
                        spec.at(), 0f, 0, Vec.ZERO));
                packets.add(entity.getMetadataPacket());
            }
            shownNodes.put(id, new OverlayNode(entity, spec.at(), spec.model(), spec.scale(), spec.height()));
        });

        wantedEdges.forEach((key, spec) -> {
            var old = shownEdges.get(key);
            if (old != null && old.state() == spec.state()) return;
            var delta = spec.to().sub(spec.from());
            double length = delta.distance(Pos.ZERO);
            if (!(length > 0d) || !Double.isFinite(length)) return;
            String model = spec.state() == SkillTreeViewPlan.Connection.UNLOCKED ? MODEL_EDGE_UNLOCKED : MODEL_EDGE_CONNECTED;
            var entity = old == null
                    ? flatDisplay(model, new Vec(length, EDGE_HEIGHT, EDGE_WIDTH),
                            edgeRotation(delta.x() / length, delta.y() / length, delta.z() / length))
                    : old.display();
            if (old != null) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta ->
                        meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, model)));
                packets.add(entity.getMetadataPacket());
            } else {
                var mid = new Pos((spec.from().x() + spec.to().x()) / 2d,
                        (spec.from().y() + spec.to().y()) / 2d + EDGE_Y_OFFSET,
                        (spec.from().z() + spec.to().z()) / 2d);
                packets.add(new SpawnEntityPacket(entity.getEntityId(), entity.getUuid(), EntityType.ITEM_DISPLAY,
                        mid, 0f, 0, Vec.ZERO));
                packets.add(entity.getMetadataPacket());
            }
            shownEdges.put(key, new OverlayEdge(entity, spec.from(), spec.to(), spec.state()));
        });
        if (!packets.isEmpty() && player.isOnline()) player.sendPackets(packets);
    }

    static void clearOverlay(Player player, Map<String, OverlayNode> shownNodes,
                             Map<SkillTreeDisplays.EdgeKey, OverlayEdge> shownEdges) {
        if (shownNodes.isEmpty() && shownEdges.isEmpty()) return;
        if (player.isOnline()) {
            var ids = new ArrayList<Integer>(shownNodes.size() + shownEdges.size());
            shownNodes.values().forEach(n -> ids.add(n.display().getEntityId()));
            shownEdges.values().forEach(e -> ids.add(e.display().getEntityId()));
            player.sendPacket(new DestroyEntitiesPacket(ids));
        }
        shownNodes.clear();
        shownEdges.clear();
    }

    private static String nodeModel(SkillTreeViewPlan.Node node) {
        return switch (node.presentation()) {
            case UNLOCKED -> node.grantsSkill() ? MODEL_NODE_SKILL : MODEL_NODE_UNLOCKED;
            case AVAILABLE, INACTIVE, INACTIVE_CONDITION -> MODEL_NODE_AVAILABLE;
            case BLOCKED, CONDITION_BLOCKED -> null;
        };
    }

    private static Entity flatDisplay(String model, Vec scale, float[] rotation) {
        var entity = new Entity(EntityType.ITEM_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, model));
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.NONE);
            meta.setBillboardRenderConstraints(BillboardConstraints.FIXED);
            meta.setBrightness(15, 15);
            meta.setViewRange(VIEW_RANGE);
            meta.setScale(scale);
            if (rotation != null) meta.setLeftRotation(rotation);
        });
        return entity;
    }

    // Quaternion rotating the positive X axis to (x, y, z).
    static float[] edgeRotation(double x, double y, double z) {
        if (x < -.999999999) return new float[]{0, 1, 0, 0};
        double divisor = Math.sqrt(2 * (1 + x));
        return new float[]{0, (float) (-z / divisor), (float) (y / divisor), (float) (divisor / 2)};
    }

    private record OverlaySpec(Pos at, String model, double scale, double height) {}
    private record EdgeSpec(Pos from, Pos to, SkillTreeViewPlan.Connection state) {}
    private record EdgeCandidate(SkillTreeDisplays.EdgeKey key, EdgeSpec spec, double distSq) {}
}
