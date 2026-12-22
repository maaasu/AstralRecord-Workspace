package dev.astralrecord.server.feature.skill.tree.view;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/** Projects a validated, generation-pinned definition; this class does not evaluate unlock rules or spawn entities. */
public final class SkillTreeViewPlan {

    // The same presentation states Paper computes for each viewer. Absent entries are hidden.
    public enum Presentation { BLOCKED, CONDITION_BLOCKED, AVAILABLE, UNLOCKED, INACTIVE, INACTIVE_CONDITION }
    public enum Connection { LOCKED, CONNECTED, UNLOCKED }
    public record Position(String world, double x, double y, double z) {}
    public enum PointType { PP, CP }
    public record PointCost(PointType type, int amount) {
        public PointCost {
            if (type == null || amount < 0) throw invalid("invalid point cost");
        }
    }
    public record Node(String id, String name, String icon, Position position, Presentation presentation,
                       int requiredLevel, PointCost cost, boolean grantsSkill,
                       Map<String, SkillTreeViewEvaluation.Modifier> effects, Set<String> filterStatuses,
                       String requiredClass, List<String> skillIds,
                       List<SkillTreeViewEvaluation.StatusOption> statusChoices, double statusChoiceValue,
                       long relockGoldCost) {
        public Node {
            effects = Map.copyOf(effects);
            filterStatuses = Set.copyOf(filterStatuses);
            skillIds = skillIds == null ? List.of() : List.copyOf(skillIds);
            statusChoices = statusChoices == null ? List.of() : List.copyOf(statusChoices);
        }
        public Node(String id, String name, String icon, Position position, Presentation presentation, int requiredLevel,
                    PointCost cost, boolean grantsSkill, Map<String, SkillTreeViewEvaluation.Modifier> effects,
                    Set<String> filterStatuses) {
            this(id, name, icon, position, presentation, requiredLevel, cost, grantsSkill, effects, filterStatuses,
                    null, List.of(), List.of(), 0d, -1L);
        }
        public Node(String id, String name, String icon, Position position, Presentation presentation, int requiredLevel,
                    PointCost cost, boolean grantsSkill, Map<String, SkillTreeViewEvaluation.Modifier> effects) {
            this(id, name, icon, position, presentation, requiredLevel, cost, grantsSkill, effects, effects.keySet());
        }
        public Node(String id, String name, String icon, Position position, Presentation presentation, int requiredLevel,
                    PointCost cost, boolean grantsSkill) {
            this(id, name, icon, position, presentation, requiredLevel, cost, grantsSkill, Map.of());
        }
        public Node(String id, String name, String icon, Position position, Presentation presentation, int requiredLevel) {
            this(id, name, icon, position, presentation, requiredLevel, null, false);
        }
        public Node(String id, String name, String icon, Position position, Presentation presentation) {
            this(id, name, icon, position, presentation, 0);
        }
    }
    public record Edge(String sourceId, String targetId, Connection connection) {}
    public record View(List<Node> nodes, List<Edge> edges) {
        public View {
            nodes = List.copyOf(nodes);
            edges = List.copyOf(edges);
        }
    }
    /** The caller supplies only visible, evaluated nodes, scoped to this viewer and definition generation. */
    public record SelectedEffect(String status, SkillTreeViewEvaluation.Modifier modifier) {}
    public record Viewer(String generation, Map<String, Presentation> presentations, Map<String, SelectedEffect> selectedEffects) {
        public Viewer(String generation, Map<String, Presentation> presentations) {
            this(generation,presentations,Map.of());
        }
        public Viewer {
            Objects.requireNonNull(generation);
            presentations = Map.copyOf(presentations);
            selectedEffects = Map.copyOf(selectedEffects);
        }
    }

    private static final double CELL_SIZE = 8d;

    private record Appearance(String name, String icon, int requiredLevel, PointCost cost, boolean grantsSkill,
                              Map<String, SkillTreeViewEvaluation.Modifier> effects, Set<String> filterStatuses,
                              String requiredClass, List<String> skillIds,
                              List<SkillTreeViewEvaluation.StatusOption> statusChoices, double statusChoiceValue,
                              long relockGoldCost) {}
    private record Placed(String id, Appearance appearance, Position position) {}
    private record Link(String left, String right) {}

    private static final class WorldIndex {
        final Position origin;
        final Position center;
        final List<Placed> all;
        final Map<String, Placed> byId;
        final Map<Long, List<Placed>> cells;

        WorldIndex(Position origin, Position center, List<Placed> all, Map<String, Placed> byId, Map<Long, List<Placed>> cells) {
            this.origin = origin;
            this.center = center;
            this.all = all;
            this.byId = byId;
            this.cells = cells;
        }
    }

    private final String generation;
    private final Map<String, WorldIndex> worlds;
    private final List<Link> links;
    private final Map<String, List<Link>> incidentLinks;

    private SkillTreeViewPlan(String generation, Map<String, WorldIndex> worlds, List<Link> links,
                              Map<String, List<Link>> incidentLinks) {
        this.generation = generation;
        this.worlds = worlds;
        this.links = List.copyOf(links);
        this.incidentLinks = incidentLinks;
    }

    private static long cellKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xffffffffL);
    }

    private static int cellCoord(double value) {
        return (int) Math.floor(value / CELL_SIZE);
    }

    /** Supply the exact canonical definition JSON and generation already verified by the owning runtime. */
    public static SkillTreeViewPlan fromCanonicalDefinition(String generation, JsonObject definition) {
        Objects.requireNonNull(definition);
        if (generation == null || generation.isBlank()) throw invalid("missing generation");
        Long parsedRelockGold = SkillTreeViewEvaluation.goldCost(definition);
        long relockGoldCost = parsedRelockGold == null ? -1L : parsedRelockGold;
        var appearances = new HashMap<String, Appearance>();
        for (var raw : array(definition, "nodes")) {
            var node = raw.getAsJsonObject();
            var id = nodeId(string(node, "nodeId"));
            var effects = SkillTreeViewEvaluation.fixedModifiers(node);
            var statuses = new HashSet<>(effects.keySet());
            var choices = SkillTreeViewEvaluation.choiceStatuses(node);
            choices.forEach(option -> statuses.add(option.id()));
            var skillIds = SkillTreeViewEvaluation.skillIds(node);
            var requiredClass = SkillTreeViewEvaluation.requiredClass(node);
            double choiceValue = choices.isEmpty() ? 0d : SkillTreeViewEvaluation.selectedValue(node);
            if (appearances.putIfAbsent(id, new Appearance(string(node, "name"), string(node, "icon"), requiredLevel(node), pointCost(node),
                    !skillIds.isEmpty(), effects, Set.copyOf(statuses), requiredClass, skillIds, choices, choiceValue,
                    relockGoldCost)) != null) {
                throw invalid("duplicate node " + id);
            }
        }
        var positioned = new HashMap<String, Position>();
        var rawWorlds = new HashMap<String, List<Placed>>();
        for (var raw : array(definition, "positions")) {
            var row = raw.getAsJsonObject();
            var id = nodeId(string(row, "nodeId"));
            var appearance = appearances.get(id);
            if (appearance == null) throw invalid("placement references undefined node " + id);
            var point = new Position(string(row, "world"), coordinate(row, "x"), coordinate(row, "y"),
                    coordinate(row, "z"));
            if (positioned.putIfAbsent(id, point) != null) throw invalid("duplicate placement " + id);
            rawWorlds.computeIfAbsent(point.world(), ignored -> new ArrayList<>()).add(new Placed(id, appearance, point));
        }
        var rootId = nodeId(string(definition, "rootNodeId"));
        if (!positioned.containsKey(rootId)) throw invalid("root is not placed");
        var links = new ArrayList<Link>();
        var seen = new HashSet<Link>();
        var incident = new HashMap<String, List<Link>>();
        for (var raw : array(definition, "edges")) {
            if (!(raw instanceof JsonPrimitive val) || !val.isString()) throw invalid("invalid edge");
            var parts = val.getAsString().split("->", -1);
            if (parts.length != 2) throw invalid("invalid edge");
            String left = nodeId(parts[0]), right = nodeId(parts[1]);
            if (left.equals(right) || !positioned.containsKey(left) || !positioned.containsKey(right)) {
                throw invalid("edge references an invalid placement");
            }
            var edge = left.compareTo(right) < 0 ? new Link(left, right) : new Link(right, left);
            if (!seen.add(edge)) throw invalid("duplicate edge");
            links.add(edge);
            incident.computeIfAbsent(left, ignored -> new ArrayList<>()).add(edge);
            incident.computeIfAbsent(right, ignored -> new ArrayList<>()).add(edge);
        }
        var indexedWorlds = new HashMap<String, WorldIndex>();
        for (var entry : rawWorlds.entrySet()) {
            var worldName = entry.getKey();
            var rows = List.copyOf(entry.getValue());
            var byId = new HashMap<String, Placed>(rows.size() * 2);
            var cells = new HashMap<Long, List<Placed>>();
            Position rootPos = null;
            double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
            double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            double ySum = 0d;
            for (var placed : rows) {
                byId.put(placed.id(), placed);
                var p = placed.position();
                if (placed.id().equals(rootId)) rootPos = p;
                minX = Math.min(minX, p.x());
                maxX = Math.max(maxX, p.x());
                minZ = Math.min(minZ, p.z());
                maxZ = Math.max(maxZ, p.z());
                ySum += p.y();
                cells.computeIfAbsent(cellKey(cellCoord(p.x()), cellCoord(p.z())), ignored -> new ArrayList<>()).add(placed);
            }
            cells.replaceAll((k, v) -> List.copyOf(v));
            Position center = new Position(worldName, (minX + maxX) / 2d, ySum / Math.max(1, rows.size()), (minZ + maxZ) / 2d);
            Position origin = rootPos != null ? rootPos : center;
            indexedWorlds.put(worldName, new WorldIndex(origin, center, rows, Map.copyOf(byId), Map.copyOf(cells)));
        }
        incident.replaceAll((k, v) -> List.copyOf(v));
        return new SkillTreeViewPlan(generation, Map.copyOf(indexedWorlds), links, Map.copyOf(incident));
    }

    public Optional<Position> origin(String world) {
        var index = worlds.get(world);
        return index == null ? Optional.empty() : Optional.of(index.origin);
    }

    /** 配置済みノードの外接矩形中心（円盤中央・俯瞰カメラ基準）を返す。 */
    public Optional<Position> center(String world) {
        var index = worlds.get(world);
        return index == null ? Optional.empty() : Optional.of(index.center);
    }

    /** 空間グリッドを使って半径内のノードだけを O(近傍セル数) で取得する。 */
    public List<Node> nearbyNodes(String world, double centerX, double centerY, double centerZ, double radius,
                                  Predicate<Position> loaded, Viewer viewer, int limit) {
        return nearbyNodes(world, centerX, centerY, centerZ, radius, loaded, viewer, limit, false);
    }

    public List<Node> nearbyNodes(String world, double centerX, double centerY, double centerZ, double radius,
                                  Predicate<Position> loaded, Viewer viewer, int limit, boolean excludeConditionBlocked) {
        Objects.requireNonNull(loaded);
        if (!generation.equals(viewer.generation()) || limit <= 0 || !(radius >= 0d)) return List.of();
        var index = worlds.get(world);
        if (index == null) return List.of();
        double maxDistSq = radius * radius;
        int minCx = cellCoord(centerX - radius), maxCx = cellCoord(centerX + radius);
        int minCz = cellCoord(centerZ - radius), maxCz = cellCoord(centerZ + radius);
        var candidates = new ArrayList<Placed>();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                var bucket = index.cells.get(cellKey(cx, cz));
                if (bucket == null) continue;
                for (var placed : bucket) {
                    var p = placed.position();
                    double dx = p.x() - centerX, dy = p.y() - centerY, dz = p.z() - centerZ;
                    if (dx * dx + dy * dy + dz * dz > maxDistSq) continue;
                    var state = viewer.presentations().get(placed.id());
                    if (state == null || (excludeConditionBlocked && state == Presentation.CONDITION_BLOCKED)) continue;
                    if (!loaded.test(p)) continue;
                    candidates.add(placed);
                }
            }
        }
        candidates.sort(java.util.Comparator.<Placed>comparingDouble(pl -> {
            var p = pl.position();
            double dx = p.x() - centerX, dy = p.y() - centerY, dz = p.z() - centerZ;
            return dx * dx + dy * dy + dz * dz;
        }).thenComparing(Placed::id));
        int count = Math.min(limit, candidates.size());
        var result = new ArrayList<Node>(count);
        for (int i = 0; i < count; i++) {
            var placed = candidates.get(i);
            result.add(materialize(placed, viewer.presentations().get(placed.id()), viewer));
        }
        return List.copyOf(result);
    }

    /** 指定した (x, z) に最も近いノードを空間グリッドから取得する。 */
    public Optional<Node> nearestNode(String world, double x, double z, double maxRadius, Viewer viewer) {
        return nearestNode(world, x, z, maxRadius, viewer, false);
    }

    public Optional<Node> nearestNode(String world, double x, double z, double maxRadius, Viewer viewer,
                                      boolean excludeConditionBlocked) {
        if (!generation.equals(viewer.generation()) || !(maxRadius >= 0d)) return Optional.empty();
        var index = worlds.get(world);
        if (index == null) return Optional.empty();
        double bestSq = maxRadius * maxRadius;
        Placed best = null;
        int minCx = cellCoord(x - maxRadius), maxCx = cellCoord(x + maxRadius);
        int minCz = cellCoord(z - maxRadius), maxCz = cellCoord(z + maxRadius);
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                var bucket = index.cells.get(cellKey(cx, cz));
                if (bucket == null) continue;
                for (var placed : bucket) {
                    var state = viewer.presentations().get(placed.id());
                    if (state == null || (excludeConditionBlocked && state == Presentation.CONDITION_BLOCKED)) continue;
                    var p = placed.position();
                    double dx = p.x() - x, dz = p.z() - z;
                    double sq = dx * dx + dz * dz;
                    if (sq <= bestSq && (best == null || sq < bestSq || placed.id().compareTo(best.id()) < 0)) {
                        bestSq = sq;
                        best = placed;
                    }
                }
            }
        }
        if (best == null) return Optional.empty();
        return Optional.of(materialize(best, viewer.presentations().get(best.id()), viewer));
    }

    /** 解放済み・解放可能・効果停止など静的ベースから状態変化したノードと接続エッジだけを抽出する。 */
    public Optional<View> activeOverlay(String world, Viewer viewer, int maxNodes, int maxEdges) {
        if (!generation.equals(viewer.generation())) return Optional.empty();
        var index = worlds.get(world);
        if (index == null) return Optional.of(new View(List.of(), List.of()));
        var candidates = new ArrayList<Node>();
        var unlockedIds = new ArrayList<String>();
        var unlockedSet = new HashSet<String>();
        for (var entry : viewer.presentations().entrySet()) {
            var state = entry.getValue();
            if (state == Presentation.BLOCKED || state == Presentation.CONDITION_BLOCKED) continue;
            var placed = index.byId.get(entry.getKey());
            if (placed == null) continue;
            if (state == Presentation.UNLOCKED) {
                unlockedIds.add(placed.id());
                unlockedSet.add(placed.id());
            }
            candidates.add(materialize(placed, state, viewer));
        }
        candidates.sort(java.util.Comparator
                .<Node>comparingInt(n -> n.presentation() == Presentation.UNLOCKED ? (n.grantsSkill() ? 0 : 1)
                        : n.presentation() == Presentation.AVAILABLE ? 2 : 3)
                .thenComparing(Node::id));
        var activeNodes = maxNodes <= 0 ? List.<Node>of()
                : List.copyOf(candidates.subList(0, Math.min(maxNodes, candidates.size())));

        unlockedIds.sort(String::compareTo);
        var seenEdges = new HashSet<Link>();
        var edges = new ArrayList<Edge>();
        if (maxEdges > 0) {
            for (var id : unlockedIds) {
                for (var link : incidentLinks.getOrDefault(id, List.of())) {
                    if (edges.size() >= maxEdges) break;
                    if (!seenEdges.add(link)) continue;
                    var leftState = viewer.presentations().get(link.left());
                    var rightState = viewer.presentations().get(link.right());
                    if (leftState == null || rightState == null
                            || leftState == Presentation.CONDITION_BLOCKED
                            || rightState == Presentation.CONDITION_BLOCKED) continue;
                    var left = index.byId.get(link.left());
                    var right = index.byId.get(link.right());
                    if (left == null || right == null) continue;
                    var a = left.position();
                    var b = right.position();
                    if (a.x() == b.x() && a.y() == b.y() && a.z() == b.z()) continue;
                    boolean leftActive = unlockedSet.contains(link.left());
                    boolean rightActive = unlockedSet.contains(link.right());
                    var connection = leftActive && rightActive ? Connection.UNLOCKED : Connection.CONNECTED;
                    edges.add(new Edge(link.left(), link.right(), connection));
                }
                if (edges.size() >= maxEdges) break;
            }
        }
        return Optional.of(new View(activeNodes, List.copyOf(edges)));
    }

    /** 指定ノード群に接続する可視エッジ（未解放含む）を隣接リストから O(近傍ノード数) で抽出する。 */
    public List<Edge> nearbyEdges(String world, List<Node> nodes, Viewer viewer, boolean excludeConditionBlocked) {
        if (!generation.equals(viewer.generation()) || nodes == null || nodes.isEmpty()) return List.of();
        var index = worlds.get(world);
        if (index == null) return List.of();
        var seen = new HashSet<Link>();
        var edges = new ArrayList<Edge>();
        for (var node : nodes) {
            for (var link : incidentLinks.getOrDefault(node.id(), List.of())) {
                if (!seen.add(link)) continue;
                var leftState = viewer.presentations().get(link.left());
                var rightState = viewer.presentations().get(link.right());
                if (leftState == null || rightState == null) continue;
                if (excludeConditionBlocked
                        && (leftState == Presentation.CONDITION_BLOCKED || rightState == Presentation.CONDITION_BLOCKED)) {
                    continue;
                }
                var left = index.byId.get(link.left());
                var right = index.byId.get(link.right());
                if (left == null || right == null) continue;
                var a = left.position();
                var b = right.position();
                if (a.x() == b.x() && a.y() == b.y() && a.z() == b.z()) continue;
                boolean leftActive = leftState == Presentation.UNLOCKED;
                boolean rightActive = rightState == Presentation.UNLOCKED;
                var connection = leftActive && rightActive ? Connection.UNLOCKED
                        : leftActive || rightActive ? Connection.CONNECTED : Connection.LOCKED;
                edges.add(new Edge(link.left(), link.right(), connection));
            }
        }
        return List.copyOf(edges);
    }

    public Optional<Position> positionOf(String world, String nodeId) {
        var index = worlds.get(world);
        if (index == null) return Optional.empty();
        var placed = index.byId.get(nodeId);
        return placed == null ? Optional.empty() : Optional.of(placed.position());
    }

    /** 空間グリッドを使って半径内のノード（ハイライト対象など）を抽出する。 */
    public List<Node> nearbyHorizontalNodes(String world, double centerX, double centerZ, double radius,
                                            Predicate<Position> loaded, Viewer viewer) {
        Objects.requireNonNull(loaded);
        if (!generation.equals(viewer.generation()) || !(radius >= 0d)) return List.of();
        var index = worlds.get(world);
        if (index == null) return List.of();
        double maxDistSq = radius * radius;
        int minCx = cellCoord(centerX - radius), maxCx = cellCoord(centerX + radius);
        int minCz = cellCoord(centerZ - radius), maxCz = cellCoord(centerZ + radius);
        var result = new ArrayList<Node>();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                var bucket = index.cells.get(cellKey(cx, cz));
                if (bucket == null) continue;
                for (var placed : bucket) {
                    var p = placed.position();
                    double dx = p.x() - centerX, dz = p.z() - centerZ;
                    if (dx * dx + dz * dz > maxDistSq) continue;
                    var state = viewer.presentations().get(placed.id());
                    if (state == null || !loaded.test(p)) continue;
                    result.add(materialize(placed, state, viewer));
                }
            }
        }
        return List.copyOf(result);
    }

    private static Node materialize(Placed row, Presentation state, Viewer viewer) {
        var effects = row.appearance().effects();
        var selected = viewer.selectedEffects().get(row.id());
        if (selected != null && (state == Presentation.UNLOCKED || state == Presentation.INACTIVE
                || state == Presentation.INACTIVE_CONDITION)) {
            var combined = new HashMap<>(effects);
            combined.merge(selected.status(), selected.modifier(), SkillTreeViewEvaluation.Modifier::add);
            effects = combined;
        }
        var appearance = row.appearance();
        return new Node(row.id(), appearance.name(), appearance.icon(),
                row.position(), state, appearance.requiredLevel(), appearance.cost(),
                appearance.grantsSkill(), effects, appearance.filterStatuses(),
                appearance.requiredClass(), appearance.skillIds(), appearance.statusChoices(),
                appearance.statusChoiceValue(), appearance.relockGoldCost());
    }

    /** Incompatible viewer state suppresses the full view. Region filtering is supplied by the transport. */
    public Optional<View> project(String world, Predicate<Position> withinView, Viewer viewer) {
        Objects.requireNonNull(withinView);
        if (!generation.equals(viewer.generation())) return Optional.empty();
        var index = worlds.get(world);
        var rows = index == null ? List.<Placed>of() : index.all;
        var displayed = new LinkedHashMap<String, Node>();
        for (var row : rows) {
            var state = viewer.presentations().get(row.id());
            if (state == null || !withinView.test(row.position())) continue;
            displayed.put(row.id(), materialize(row, state, viewer));
        }
        var edges = new ArrayList<Edge>();
        for (var link : links) {
            var left = displayed.get(link.left());
            var right = displayed.get(link.right());
            if (left == null || right == null) continue;
            var a = left.position();
            var b = right.position();
            // Paper keeps such graph edges but does not emit zero-length geometry.
            if (a.x() == b.x() && a.y() == b.y() && a.z() == b.z()) continue;
            boolean leftActive = left.presentation() == Presentation.UNLOCKED;
            boolean rightActive = right.presentation() == Presentation.UNLOCKED;
            var connection = leftActive && rightActive ? Connection.UNLOCKED
                    : leftActive || rightActive ? Connection.CONNECTED : Connection.LOCKED;
            edges.add(new Edge(link.left(), link.right(), connection));
        }
        return Optional.of(new View(List.copyOf(displayed.values()), edges));
    }

    private static PointCost pointCost(JsonObject node) {
        if (!(node.get("pointCost") instanceof JsonPrimitive value) || !value.isNumber()
                || !(node.get("pointType") instanceof JsonPrimitive kind) || !kind.isString()) return null;
        final int amount;
        try { amount = value.getAsBigDecimal().intValueExact(); }
        catch (ArithmeticException invalid) { return null; }
        if (amount < 0) return null;
        return switch (kind.getAsString()) {
            case "PASSIVE_POINT" -> new PointCost(PointType.PP, amount);
            case "CLASS_POINT" -> new PointCost(PointType.CP, amount);
            default -> null;
        };
    }

    private static int requiredLevel(JsonObject node) {
        if (!(node.get("unlockCondition") instanceof JsonObject condition)
                || !(condition.get("playerLevel") instanceof JsonPrimitive level) || !level.isNumber()) return 0;
        return Math.max(0, level.getAsInt());
    }

    private static JsonArray array(JsonObject o, String field) {
        if (o.get(field) instanceof JsonArray array) return array;
        throw invalid("missing or invalid " + field);
    }

    private static String string(JsonObject o, String field) {
        if (o.get(field) instanceof JsonPrimitive p && p.isString() && !p.getAsString().isBlank()) {
            return p.getAsString();
        }
        throw invalid("missing or invalid " + field);
    }

    private static String nodeId(String value) {
        int len = value.length();
        if (len == 0) throw invalid("invalid node ID");
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') throw invalid("invalid node ID");
        }
        return value;
    }

    private static double coordinate(JsonObject o, String field) {
        if (o.get(field) instanceof JsonPrimitive p && p.isNumber() && Double.isFinite(p.getAsDouble())) {
            return p.getAsDouble();
        }
        throw invalid("invalid coordinate " + field);
    }

    private static IllegalArgumentException invalid(String detail) {
        return new IllegalArgumentException("Invalid skill tree view definition: " + detail);
    }
}
