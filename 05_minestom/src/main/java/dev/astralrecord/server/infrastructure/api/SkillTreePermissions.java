package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation.InitialPoints;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Paper と同じポイント・職業条件で、実際に有効になっているスキル使用許可を求めます。 */
final class SkillTreePermissions {
    private static final int INITIAL_PASSIVE_POINTS = 5;
    private static final int INITIAL_CLASS_POINTS = 4;
    private enum PointType { PASSIVE_POINT, CLASS_POINT }

    private record Node(String id, long sortId, PointType points, int cost, String requiredClassId,
                        int requiredPlayerLevel, List<String> skills) {}

    private static final Comparator<Node> DESCENDING = Comparator.comparingLong(Node::sortId).reversed()
            .thenComparing(Node::id, Comparator.reverseOrder());
    private final Map<String, Node> nodes = new HashMap<>();
    private final Map<String, List<String>> classParents = new HashMap<>();
    private final int initialPassivePoints;
    private final int initialClassPoints;

    SkillTreePermissions(JsonObject definition, JsonObject settings) throws IOException {
        try {
            initialPassivePoints = nonnegative(settings, "initial_passive_points", INITIAL_PASSIVE_POINTS);
            initialClassPoints = nonnegative(settings, "initial_class_points", INITIAL_CLASS_POINTS);
            for (var raw : array(definition, "nodes")) {
                var node = raw.getAsJsonObject();
                String id = node.get("nodeId").getAsString();
                var conditionValue = node.get("unlockCondition");
                // Some valid nodes, including the initial node, have no condition.
                var condition = conditionValue == null || conditionValue.isJsonNull() ? new JsonObject()
                        : conditionValue.getAsJsonObject();
                var grants = new ArrayList<String>();
                for (var element : array(node, "effects")) {
                    var effect = element.getAsJsonObject();
                    if (!"skill".equals(effect.get("type").getAsString())) continue;
                    String skill = SkillDefinition.reference(effect.get("skillId"));
                    if (skill.isBlank()) throw new IllegalArgumentException("ノードのスキルIDが空です");
                    grants.add(skill);
                }
                int cost = nonnegative(node, "pointCost", -1);
                if (cost < 0) throw new IllegalArgumentException("ノードの消費ポイントがありません");
                var entry = new Node(id, sortId(id), PointType.valueOf(node.get("pointType").getAsString()),
                        cost, optionalId(condition, "classId"),
                        nonnegative(condition, "playerLevel", 0), List.copyOf(grants));
                if (id.isBlank() || nodes.put(id, entry) != null) {
                    throw new IllegalArgumentException("スキルツリーのノードIDが空、または重複しています");
                }
            }
            if (definition.get("classes") instanceof JsonObject classes) {
                for (var row : classes.entrySet()) {
                    var parents = new ArrayList<String>();
                    for (var raw : array(row.getValue().getAsJsonObject(), "unlockClassLevel")) {
                        String parent = optionalId(raw.getAsJsonObject(), "classId");
                        if (parent != null) parents.add(parent);
                    }
                    classParents.put(normalize(row.getKey()), List.copyOf(parents));
                }
            }
        } catch (RuntimeException invalid) {
            throw new IOException("スキルツリーのノードまたは初期ポイント設定が不正です", invalid);
        }
    }

    InitialPoints initialPoints() {
        return new InitialPoints(
                initialPassivePoints, initialClassPoints);
    }

    Set<String> unlockedSkills(JsonObject state, JsonObject account) throws IOException {
        try {
            var active = new HashSet<Node>();
            var seen = new HashSet<Node>();
            var passive = new ArrayList<Node>();
            var grouped = new HashMap<String, List<Node>>();
            for (var raw : array(state, "unlockedNodes")) {
                var row = raw.getAsJsonObject();
                var node = nodes.get(row.get("nodeId").getAsString());
                if (node == null) continue;
                if (!seen.add(node)) throw new IllegalArgumentException("解放済みノードが重複しています");
                active.add(node);
                if (node.points() == PointType.PASSIVE_POINT) {
                    passive.add(node);
                } else if (node.cost() > 0) {
                    String source = optionalId(row, "consumedClassId");
                    if (source == null) source = node.requiredClassId();
                    if (source == null) active.remove(node);
                    else grouped.computeIfAbsent(source, ignored -> new ArrayList<>()).add(node);
                }
            }

            int playerLevel = nonnegative(account, "level", 1);
            int highestLevel = nonnegative(account, "highestLevel", playerLevel);
            long earnedPp = Math.max(0L, (long) Math.max(playerLevel, highestLevel) - 1) + initialPassivePoints;
            trim(active, passive, Math.min(Integer.MAX_VALUE, earnedPp));

            var classLevels = new HashMap<String, Integer>();
            for (var raw : array(account, "classProgresses")) {
                var progress = raw.getAsJsonObject();
                String id = optionalId(progress, "classId");
                if (id == null || classLevels.put(id, nonnegative(progress, "level", 1)) != null) {
                    throw new IllegalArgumentException("キャラクターの職業進行が不正です");
                }
            }
            String currentClass = optionalId(account, "classId");
            if (currentClass == null) return Set.of();
            classLevels.putIfAbsent(currentClass, nonnegative(account, "classLevel", 1));
            for (var group : grouped.entrySet()) {
                String id = group.getKey();
                Integer level = classLevels.get(id);
                int gain = "adventurer".equals(id) ? 2 : 1;
                long earnedCp = level == null ? 0 : Math.max(0L, (long) level - 1) * gain + initialClassPoints;
                trim(active, group.getValue(), Math.min(Integer.MAX_VALUE, earnedCp));
            }

            Set<String> availableClasses = classScope(currentClass);
            var granted = new HashSet<String>();
            for (var node : active) {
                if (node.requiredPlayerLevel() <= playerLevel && (node.requiredClassId() == null
                        || availableClasses.contains(node.requiredClassId()))) granted.addAll(node.skills());
            }
            return Set.copyOf(granted);
        } catch (RuntimeException invalid) {
            throw new IOException("解放済みスキルツリーの評価に失敗しました", invalid);
        }
    }

    record SkillDelta(Set<String> added, Set<String> removed) {
        SkillDelta { added = Set.copyOf(added); removed = Set.copyOf(removed); }
    }

    /**
     * A read-only projection after a proposed node removal. Explicitly verified independent
     * permissions (such as a skill book) are preserved, as are grants from other active nodes.
     * Callers still need the separate graph, generation, account, and save-acknowledgement checks.
     */
    SkillDelta relockDelta(JsonObject state, JsonObject account, String nodeId, Set<String> independent) throws IOException {
        try {
            if (nodeId == null || !nodes.containsKey(nodeId)
                    || !(state.get("unlockedNodes") instanceof JsonArray retained))
                throw new IllegalArgumentException("Unknown skill tree node");
            var other = new JsonArray();
            int matches = 0;
            for (var raw : retained) {
                if (nodeId.equals(raw.getAsJsonObject().get("nodeId").getAsString())) matches++;
                else other.add(raw.deepCopy());
            }
            if (matches != 1) throw new IllegalArgumentException("Missing or duplicated relock target");
            var next = state.deepCopy();
            next.add("unlockedNodes", other);
            var before = new HashSet<>(unlockedSkills(state, account));
            var after = new HashSet<>(unlockedSkills(next, account));
            before.addAll(independent);
            after.addAll(independent);
            var added = new HashSet<>(after);
            added.removeAll(before);
            var removed = new HashSet<>(before);
            removed.removeAll(after);
            return new SkillDelta(added, removed);
        } catch (RuntimeException invalid) {
            throw new IOException("スキルツリー解除による使用許可の差分を評価できません", invalid);
        }
    }

    private Set<String> classScope(String currentClass) {
        var scope = new HashSet<String>();
        var pending = new ArrayDeque<String>();
        pending.add(currentClass);
        while (!pending.isEmpty()) {
            String id = pending.removeFirst();
            if (scope.add(id)) pending.addAll(classParents.getOrDefault(id, List.of()));
        }
        return scope;
    }

    private static void trim(Set<Node> active, List<Node> group, long budget) {
        long spent = group.stream().mapToLong(Node::cost).sum();
        if (spent <= budget) return;
        group.sort(DESCENDING);
        for (var node : group) {
            if (spent <= budget) break;
            active.remove(node);
            spent -= node.cost();
        }
    }

    private static long sortId(String id) {
        var digits = new StringBuilder();
        for (int i = 0; i < id.length(); i++) {
            if (Character.isDigit(id.charAt(i))) digits.append(id.charAt(i));
        }
        if (digits.isEmpty()) return Long.MIN_VALUE;
        try {
            return Long.parseLong(digits.toString());
        } catch (NumberFormatException overflow) {
            return Long.MAX_VALUE;
        }
    }

    private static int nonnegative(JsonObject object, String key, int fallback) {
        var value = object.get(key);
        if (value == null || value.isJsonNull()) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(key + " は整数で指定してください");
        }
        int result = value.getAsBigDecimal().intValueExact();
        if (result < 0) throw new IllegalArgumentException(key + " は0以上で指定してください");
        return result;
    }

    private static String optionalId(JsonObject object, String key) {
        var value = object.get(key);
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(key + " は文字列で指定してください");
        }
        String id = normalize(value.getAsString());
        return id.isBlank() ? null : id;
    }

    private static String normalize(String id) {
        return id.trim().toLowerCase(Locale.ROOT);
    }

    private static JsonArray array(JsonObject object, String key) {
        var value = object.get(key);
        return value == null || value.isJsonNull() ? new JsonArray() : value.getAsJsonArray();
    }
}
