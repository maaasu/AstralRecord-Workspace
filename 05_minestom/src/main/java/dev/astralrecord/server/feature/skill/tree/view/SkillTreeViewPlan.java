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
                       Map<String, SkillTreeViewEvaluation.Modifier> effects, Set<String> filterStatuses) {
        public Node {
            effects = Map.copyOf(effects);
            filterStatuses = Set.copyOf(filterStatuses);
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

    private record Appearance(String name, String icon, int requiredLevel, PointCost cost, boolean grantsSkill,
                              Map<String, SkillTreeViewEvaluation.Modifier> effects, Set<String> filterStatuses) {}
    private record Placed(String id, Appearance appearance, Position position) {}
    private record Link(String left, String right) {}

    private final String generation;
    private final Map<String, List<Placed>> worlds;
    private final List<Link> links;

    private SkillTreeViewPlan(String generation, Map<String, List<Placed>> worlds, List<Link> links) {
        this.generation = generation;
        this.worlds = worlds;
        this.links = List.copyOf(links);
    }

    /** Supply the exact canonical definition JSON and generation already verified by the owning runtime. */
    public static SkillTreeViewPlan fromCanonicalDefinition(String generation, JsonObject definition) {
        Objects.requireNonNull(definition);
        if (generation == null || generation.isBlank()) throw invalid("missing generation");
        var appearances = new HashMap<String, Appearance>();
        for (var raw : array(definition, "nodes")) {
            var node = raw.getAsJsonObject();
            var id = nodeId(string(node, "nodeId"));
            var effects = SkillTreeViewEvaluation.fixedModifiers(node);
            var statuses = new HashSet<>(effects.keySet());
            SkillTreeViewEvaluation.choiceStatuses(node).forEach(option -> statuses.add(option.id()));
            if (appearances.putIfAbsent(id, new Appearance(string(node, "name"), string(node, "icon"), requiredLevel(node), pointCost(node),
                    SkillTreeViewEvaluation.grantsSkill(node), effects, Set.copyOf(statuses))) != null) {
                throw invalid("duplicate node " + id);
            }
        }
        var positioned = new HashMap<String, Position>();
        var worlds = new HashMap<String, List<Placed>>();
        for (var raw : array(definition, "positions")) {
            var row = raw.getAsJsonObject();
            var id = nodeId(string(row, "nodeId"));
            var appearance = appearances.get(id);
            if (appearance == null) throw invalid("placement references undefined node " + id);
            var point = new Position(string(row, "world"), coordinate(row, "x"), coordinate(row, "y"),
                    coordinate(row, "z"));
            if (positioned.putIfAbsent(id, point) != null) throw invalid("duplicate placement " + id);
            worlds.computeIfAbsent(point.world(), ignored -> new ArrayList<>()).add(new Placed(id, appearance, point));
        }
        if (!positioned.containsKey(nodeId(string(definition, "rootNodeId")))) throw invalid("root is not placed");
        var links = new ArrayList<Link>();
        var seen = new HashSet<Link>();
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
        }
        worlds.replaceAll((world, rows) -> List.copyOf(rows));
        return new SkillTreeViewPlan(generation, Map.copyOf(worlds), links);
    }

    /** Incompatible viewer state suppresses the full view. Region filtering is supplied by the transport. */
    public Optional<View> project(String world, Predicate<Position> withinView, Viewer viewer) {
        Objects.requireNonNull(withinView);
        if (!generation.equals(viewer.generation())) return Optional.empty();
        var displayed = new LinkedHashMap<String, Node>();
        for (var row : worlds.getOrDefault(world, List.of())) {
            var state = viewer.presentations().get(row.id());
            if (state == null || !withinView.test(row.position())) continue;
            var effects = row.appearance().effects();
            var selected = viewer.selectedEffects().get(row.id());
            if (selected != null && (state == Presentation.UNLOCKED || state == Presentation.INACTIVE
                    || state == Presentation.INACTIVE_CONDITION)) {
                var combined = new HashMap<>(effects);
                combined.merge(selected.status(),selected.modifier(),SkillTreeViewEvaluation.Modifier::add);
                effects = combined;
            }
            displayed.put(row.id(), new Node(row.id(), row.appearance().name(), row.appearance().icon(),
                    row.position(), state, row.appearance().requiredLevel(), row.appearance().cost(), row.appearance().grantsSkill(), effects, row.appearance().filterStatuses()));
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
        if (!value.matches("[0-9]+")) throw invalid("invalid node ID");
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
