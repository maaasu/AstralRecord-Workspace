package dev.astralrecord.server.feature.skill.tree.view;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewPlan.Presentation.*;

/** Read-only evaluation; does not issue permission to write and never initializes account data. */
public final class SkillTreeViewEvaluation {
    private enum Points { PASSIVE_POINT, CLASS_POINT }
    private record Node(String id, long sortId, Points points, int cost, String requiredClass, int requiredLevel,
                        List<StatusOption> statuses, double selectedValue, Map<String, Modifier> fixedModifiers, boolean grantsSkill) {}
    public record PointBalances(long passivePoints, Map<String, Long> classPoints) {
        public PointBalances {
            classPoints = Map.copyOf(classPoints);
        }
        public long classPointsFor(String classId) {
            if (classId == null) return 0L;
            return classPoints.getOrDefault(classId.trim().toLowerCase(Locale.ROOT), 0L);
        }
    }
    public record EvaluatedView(SkillTreeViewPlan.Viewer viewer, PointBalances points) {}
    /** Web表示・API検証（PUT /view, POST /session-close）へ送る評価済みスナップショット。 */
    public record RuntimeViewPayload(int playerStateVersion, String evaluationFingerprint, JsonObject view) {
        public RuntimeViewPayload {
            Objects.requireNonNull(evaluationFingerprint);
            Objects.requireNonNull(view);
            view = view.deepCopy();
        }
        @Override public JsonObject view() { return view.deepCopy(); }
    }
    private record Evaluation(SkillTreeViewPlan.Viewer viewer, Map<String, Long> classPointsLeft,
                              long passivePointsLeft, Set<String> unlocked) {}
    public enum RelockCheck { ALLOWED, LOCKED_ALREADY, CONDITION_NOT_MET, WOULD_DISCONNECT }
    public record RelockDraft(UUID account, String generation, String nodeId, int expectedVersion, long goldCost, JsonArray remaining) {
        public RelockDraft {
            java.util.Objects.requireNonNull(account);
            if (generation == null || generation.isBlank() || nodeId == null || nodeId.isBlank() || expectedVersion < 1)
                throw new IllegalArgumentException("invalid relock scope");
            if (goldCost < 0) throw new IllegalArgumentException("negative relock cost");
            remaining = remaining.deepCopy();
        }
        @Override public JsonArray remaining() { return remaining.deepCopy(); }
    }
    public record UnlockChoice(String nodeId, String consumedClassId, String selectedStatus) {}
    public record StatusOption(String id, String icon, String label) {}
    public record ClassOption(String id, long remaining, boolean affordable) {}
    public record UnlockOptions(String nodeId, String fixedClass, int cost, boolean classPoint, boolean grantsSkill,
                                List<ClassOption> classChoices,
                                List<StatusOption> statusChoices) {}
    public record Modifier(double flat, double scalar) {
        Modifier add(Modifier other) {
            var result = new Modifier(flat + other.flat, scalar + other.scalar);
            if (!Double.isFinite(result.flat()) || !Double.isFinite(result.scalar()))
                throw new IllegalArgumentException("status bonus overflow");
            return result;
        }
        public double bonus(double base) { return flat + base * scalar; }
    }
    private static final Comparator<Node> NEWEST_FIRST = Comparator.comparingLong(Node::sortId).reversed()
            .thenComparing(Node::id, Comparator.reverseOrder());

    /** These must come from the verified runtime settings, not display-specific defaults. */
    public record InitialPoints(int passive, int classPoints) {
        public InitialPoints {
            if (passive < 0 || classPoints < 0) throw new IllegalArgumentException("negative initial points");
        }
    }
    /** Immutable projection of one selected character's authoritative progression. */
    public record Progress(UUID accountId, int level, int highestLevel, String currentClass, Map<String, Integer> classLevels) {
        public Progress {
            Objects.requireNonNull(accountId);
            Objects.requireNonNull(currentClass);
            classLevels = Map.copyOf(classLevels);
        }
    }

    private final String generation;
    private final Long relockGoldCost;
    private final String rootId;
    private final InitialPoints initial;
    private final Map<String, Node> nodes;
    private final Map<String, Set<String>> adjacent;
    private final Map<String, Set<String>> parents;

    private SkillTreeViewEvaluation(String generation, String rootId, InitialPoints initial, Long relockGoldCost, Map<String, Node> nodes,
                                    Map<String, Set<String>> adjacent, Map<String, Set<String>> parents) {
        this.generation = generation;
        this.rootId = rootId;
        this.initial = initial;
        this.relockGoldCost = relockGoldCost;
        this.nodes = Map.copyOf(nodes);
        this.adjacent = Map.copyOf(adjacent);
        this.parents = Map.copyOf(parents);
    }

    /** Read the same canonical, hash-verified definition that the session already holds. */
    public static Optional<SkillTreeViewEvaluation> fromCanonicalDefinition(String generation, JsonObject definition,
                                                                            InitialPoints initial) {
        try {
            if (generation == null || generation.isBlank() || initial == null) return Optional.empty();
            var root = text(definition, "rootNodeId");
            var parents = new HashMap<String, Set<String>>();
            for (var row : definition.getAsJsonObject("classes").entrySet()) {
                var ancestors = new HashSet<String>();
                var prerequisites = row.getValue().getAsJsonObject().get("unlockClassLevel");
                if (prerequisites != null && !prerequisites.isJsonNull()) {
                    for (var value : prerequisites.getAsJsonArray()) {
                        ancestors.add(classId(text(value.getAsJsonObject(), "classId")));
                    }
                }
                if (parents.putIfAbsent(classId(row.getKey()), Set.copyOf(ancestors)) != null) return Optional.empty();
            }
            if (parents.isEmpty() || parents.values().stream().anyMatch(ids -> !parents.keySet().containsAll(ids))) {
                return Optional.empty();
            }
            var rows = new HashMap<String, Node>();
            for (var value : definition.getAsJsonArray("nodes")) {
                var row = value.getAsJsonObject();
                var id = text(row, "nodeId");
                if (!isAsciiDigits(id)) return Optional.empty();
                var rawCondition = row.get("unlockCondition");
                var condition = rawCondition == null || rawCondition.isJsonNull() ? null : rawCondition.getAsJsonObject();
                String requiredClass = condition == null ? null : optionalClass(condition, "classId");
                var rawLevel = condition == null ? null : condition.get("playerLevel");
                int requiredLevel = rawLevel == null || rawLevel.isJsonNull() ? 0 : number(condition, "playerLevel");
                if (requiredClass != null && !parents.containsKey(requiredClass)) return Optional.empty();
                var node = new Node(id, Long.parseLong(id), Points.valueOf(text(row, "pointType")), number(row, "pointCost"),
                        requiredClass, requiredLevel, choiceStatuses(row), selectedValue(row), fixedModifiers(row), grantsSkill(row));
                if (rows.putIfAbsent(id, node) != null) return Optional.empty();
            }
            var nodes = new HashMap<String, Node>();
            for (var value : definition.getAsJsonArray("positions")) {
                var id = text(value.getAsJsonObject(), "nodeId");
                var row = rows.get(id);
                if (row == null || nodes.putIfAbsent(id, row) != null) return Optional.empty();
            }
            if (!nodes.containsKey(root)) return Optional.empty();
            var adjacent = new HashMap<String, Set<String>>();
            nodes.keySet().forEach(id -> adjacent.put(id, new HashSet<>()));
            for (var value : definition.getAsJsonArray("edges")) {
                if (!(value instanceof JsonPrimitive p) || !p.isString()) return Optional.empty();
                var edge = p.getAsString().split("->", -1);
                if (edge.length != 2 || edge[0].equals(edge[1]) || !nodes.containsKey(edge[0])
                        || !nodes.containsKey(edge[1]) || !adjacent.get(edge[0]).add(edge[1])) return Optional.empty();
                adjacent.get(edge[1]).add(edge[0]);
            }
            if (!reachable(root, nodes.keySet(), adjacent).containsAll(nodes.keySet())) return Optional.empty();
            adjacent.replaceAll((id, other) -> Set.copyOf(other));
            return Optional.of(new SkillTreeViewEvaluation(generation, root, initial, goldCost(definition), nodes, adjacent, parents));
        } catch (RuntimeException invalid) {
            // 定義 JSON の形式不正時は未検証扱い（empty）として表示を抑止する。
            return Optional.empty();
        }
    }

    /** 公開された配置・条件・獲得ポイントを使って、プリセットの全解放行を一括で検証する。 */
    public JsonArray progressionNodes(Progress progress, List<Integer> ids) {
        var state = new JsonObject();
        state.addProperty("definitionGenerationId", generation);
        state.addProperty("accountId", progress.accountId().toString());
        var rows = new JsonArray();
        for (int value : ids) {
            var node = nodes.get(Integer.toString(value));
            if (node == null) throw new IllegalArgumentException("進行プリセットのノードが存在しません: " + value);
            var row = new JsonObject();
            row.addProperty("nodeId", node.id());
            if (node.points() == Points.CLASS_POINT && node.cost() > 0)
                row.addProperty("consumedClassId", node.requiredClass() == null ? progress.currentClass() : node.requiredClass());
            if (!node.statuses().isEmpty()) row.addProperty("selectedStatus", node.statuses().getFirst().id());
            rows.add(row);
        }
        state.add("unlockedNodes", rows);
        var view = evaluate(progress, state).orElseThrow(() -> new IllegalArgumentException("プリセットのノードが接続されていません"));
        if (ids.stream().anyMatch(id -> view.presentations().get(id.toString()) != UNLOCKED))
            throw new IllegalArgumentException("ノードの解放条件またはポイントが不足しています");
        return rows;
    }

    /** Empty means unverified; callers must hide the view, not display guessed lock states. */
    public Optional<SkillTreeViewPlan.Viewer> evaluate(Progress progress, JsonObject retainedState) {
        return assess(progress, retainedState).map(Evaluation::viewer);
    }

    /** 描画用の表示状態と、同じ評価結果から算出した未使用の PP / クラス別 CP を返す。 */
    public Optional<EvaluatedView> evaluateWithPoints(Progress progress, JsonObject retainedState) {
        return assess(progress, retainedState).map(evaluated -> new EvaluatedView(
                evaluated.viewer(),
                new PointBalances(evaluated.passivePointsLeft(), evaluated.classPointsLeft())));
    }

    /** 解除で残る習得済みノードが起点から分断されないことを確認する。書き込みは行わない。 */
    public Optional<RelockCheck> inspectRelock(Progress progress, JsonObject retainedState, String nodeId) {
        var examined = assess(progress, retainedState);
        if (nodeId == null || !nodes.containsKey(nodeId) || examined.isEmpty()) return Optional.empty();
        var evaluated = examined.get();
        if (!evaluated.unlocked().contains(nodeId)) return Optional.of(RelockCheck.LOCKED_ALREADY);
        var presentation = evaluated.viewer().presentations().get(nodeId);
        if (presentation != UNLOCKED && presentation != INACTIVE)
            return Optional.of(RelockCheck.CONDITION_NOT_MET);
        var kept = new HashSet<>(evaluated.unlocked());
        kept.remove(nodeId);
        boolean connected = kept.isEmpty() || kept.contains(rootId)
                && reachable(rootId, kept, adjacent).containsAll(kept);
        return Optional.of(connected ? RelockCheck.ALLOWED : RelockCheck.WOULD_DISCONNECT);
    }

    /**
     * Webスキルツリー表示・API検証（PUT /view, POST /session-close）と互換のview JSONを組み立てる。
     * 計算・解放可否・残高は既存のassess結果を使い、二重実装を避ける。
     */
    public Optional<RuntimeViewPayload> buildRuntimeViewPayload(
            Progress progress,
            JsonObject retainedState,
            JsonObject definition,
            String channelName,
            long relockGold,
            boolean online,
            boolean editEligible,
            JsonObject location
    ) {
        var examined = assess(progress, retainedState);
        if (examined.isEmpty() || definition == null) return Optional.empty();
        var evaluated = examined.get();
        int version = readStateVersion(retainedState);
        if (version < 0) return Optional.empty();

        // クラス表示名マップを正規化定義から取得する（Web側のクラス切替・消費元表示に使用）。
        var classNames = new HashMap<String, String>();
        if (definition.get("classes") instanceof JsonObject classes) {
            for (var entry : classes.entrySet()) {
                var id = classId(entry.getKey());
                String display = id;
                if (entry.getValue() instanceof JsonObject obj) {
                    if (obj.get("displayName") instanceof JsonPrimitive p && p.isString() && !p.getAsString().isBlank()) {
                        display = p.getAsString();
                    } else if (obj.get("name") instanceof JsonPrimitive p && p.isString() && !p.getAsString().isBlank()) {
                        display = p.getAsString();
                    }
                }
                classNames.put(id, display);
            }
        }

        // 解放済みノードごとの選択ステータスと消費クラスIDを集める。
        var unlockedRows = new HashMap<String, JsonObject>();
        var spentCpByClass = new HashMap<String, Integer>();
        int spentPp = 0;
        for (var raw : retainedState.getAsJsonArray("unlockedNodes")) {
            var row = raw.getAsJsonObject();
            var id = text(row, "nodeId");
            unlockedRows.put(id, row);
            var node = nodes.get(id);
            if (node == null) continue;
            if (node.points() == Points.PASSIVE_POINT) {
                spentPp += node.cost();
            } else if (node.cost() > 0) {
                String source = row.has("consumedClassId") && !row.get("consumedClassId").isJsonNull()
                        ? classId(text(row, "consumedClassId"))
                        : node.requiredClass();
                if (source != null) {
                    spentCpByClass.merge(source, node.cost(), Integer::sum);
                }
            }
        }

        var levels = new HashMap<String, Integer>();
        progress.classLevels().forEach((k, v) -> {
            if (k != null && v != null && v >= 1) levels.put(classId(k), v);
        });
        var classScope = classScope(progress.currentClass());
        long earnedPp = total(Math.max(progress.level(), progress.highestLevel()), 1, initial.passive());
        long availablePp = evaluated.passivePointsLeft();
        long goldCost = relockGoldCost == null ? 0L : relockGoldCost;

        var cpEntries = new ArrayList<Map.Entry<String, Long>>(evaluated.classPointsLeft().entrySet());
        cpEntries.sort(Map.Entry.comparingByKey());

        String fingerprint = runtimeEvaluationFingerprint(
                progress, earnedPp, availablePp, relockGold, levels, cpEntries, evaluated, classScope);

        JsonObject view = new JsonObject();
        view.addProperty("accountId", progress.accountId().toString());
        view.addProperty("currentClassId", classId(progress.currentClass()));
        view.addProperty("definitionGenerationId", generation);
        view.addProperty("playerStateVersion", version);
        view.addProperty("playerStateRevision", version);
        view.addProperty("evaluationFingerprint", fingerprint);
        view.addProperty("online", online);
        view.addProperty("editorVersion", 2);
        view.addProperty("channelName", channelName == null ? "" : channelName);
        view.addProperty("editEligible", editEligible);
        view.addProperty("relockGoldCost", goldCost);
        view.add("location", location == null ? new JsonObject() : location.deepCopy());

        JsonObject points = new JsonObject();
        points.addProperty("pp", availablePp);
        points.addProperty("earnedPp", earnedPp);
        points.addProperty("spentPp", spentPp);
        points.addProperty("gold", relockGold);
        JsonArray classPoints = new JsonArray();
        for (var entry : cpEntries) {
            String cid = entry.getKey();
            long earnedCp = total(levels.getOrDefault(cid, 1), cid.equals("adventurer") ? 2 : 1, initial.classPoints());
            JsonObject value = new JsonObject();
            value.addProperty("classId", cid);
            value.addProperty("className", classNames.getOrDefault(cid, cid));
            value.addProperty("availableCp", entry.getValue());
            value.addProperty("earnedCp", earnedCp);
            value.addProperty("spentCp", spentCpByClass.getOrDefault(cid, 0));
            classPoints.add(value);
        }
        points.add("classes", classPoints);
        view.add("points", points);

        // 定義JSONのノード属性・座標をそのまま使い、Webビューア互換のtreeを組み立てる。
        var rawNodes = new HashMap<String, JsonObject>();
        if (definition.get("nodes") instanceof JsonArray arr) {
            for (var el : arr) {
                var obj = el.getAsJsonObject();
                rawNodes.put(text(obj, "nodeId"), obj);
            }
        }
        var rawPositions = new HashMap<String, JsonObject>();
        if (definition.get("positions") instanceof JsonArray arr) {
            for (var el : arr) {
                var obj = el.getAsJsonObject();
                rawPositions.put(text(obj, "nodeId"), obj);
            }
        }

        JsonObject tree = new JsonObject();
        tree.addProperty("structureId", "main");
        tree.addProperty("name", "スキルツリー");
        tree.addProperty("rootNodeId", rootId);

        JsonArray treeNodes = new JsonArray();
        var visibleNodes = new HashSet<String>();
        var presentations = evaluated.viewer().presentations();
        for (var entry : nodes.entrySet()) {
            String id = entry.getKey();
            Node node = entry.getValue();
            var pos = rawPositions.get(id);
            var raw = rawNodes.get(id);
            if (pos == null || raw == null) continue;
            var presentation = presentations.get(id);
            // 条件未達のCPノードはassess()時点で非表示（presentationsに含まれない）。
            if (presentation == null) continue;
            visibleNodes.add(id);

            boolean unlocked = evaluated.unlocked().contains(id);
            boolean conditionMet = meets(node, progress.level(), classScope);
            boolean canUnlock = presentation == AVAILABLE;
            boolean inactive = presentation == INACTIVE || presentation == INACTIVE_CONDITION;
            boolean canRelock = false;
            if (unlocked && (presentation == UNLOCKED || presentation == INACTIVE) && relockGold >= goldCost) {
                var kept = new HashSet<>(evaluated.unlocked());
                kept.remove(id);
                canRelock = kept.isEmpty() || kept.contains(rootId)
                        && reachable(rootId, kept, adjacent).containsAll(kept);
            }

            JsonObject nodeView = new JsonObject();
            nodeView.addProperty("nodeId", id);
            nodeView.addProperty("name", optionalText(raw, "name", "未登録のノード"));
            String baseIcon = optionalText(raw, "icon", "PAPER");
            nodeView.addProperty("icon", baseIcon);
            nodeView.addProperty("pointType", node.points() == Points.CLASS_POINT ? "CP" : "PP");
            nodeView.addProperty("pointCost", node.cost());
            nodeView.addProperty("x", pos.has("x") ? pos.get("x").getAsDouble() : 0d);
            nodeView.addProperty("y", pos.has("y") ? pos.get("y").getAsDouble() : 0d);
            nodeView.addProperty("z", pos.has("z") ? pos.get("z").getAsDouble() : 0d);
            nodeView.addProperty("isUnlocked", unlocked);
            nodeView.addProperty("isEffectiveUnlocked", presentation == UNLOCKED);
            nodeView.addProperty("isConditionMet", conditionMet);
            nodeView.addProperty("stateText", unlocked
                    ? !conditionMet ? "解放済み・条件未達のため無効" : inactive ? "解放済み・ポイント不足のため無効" : "解放済み"
                    : canUnlock ? "解放可能" : !conditionMet ? "未解放・必要条件未達" : "未解放");
            var reqLines = new ArrayList<String>();
            if (node.requiredLevel() > 0) reqLines.add("必要レベル: " + node.requiredLevel());
            if (node.requiredClass() != null) reqLines.add("必要クラス: " + classNames.getOrDefault(node.requiredClass(), node.requiredClass()));
            nodeView.addProperty("requirementText", String.join("\n", reqLines));
            nodeView.addProperty("canUnlock", canUnlock);
            nodeView.addProperty("canRelock", canRelock);
            boolean requiresSourceSelect = node.points() == Points.CLASS_POINT && node.cost() > 0 && node.requiredClass() == null;
            nodeView.addProperty("requiresCpSourceSelection", requiresSourceSelect);
            if (node.points() == Points.CLASS_POINT && node.requiredClass() != null) {
                nodeView.addProperty("cpSourceClassId", node.requiredClass());
                nodeView.addProperty("cpSourceClassName", classNames.getOrDefault(node.requiredClass(), node.requiredClass()));
            } else {
                nodeView.add("cpSourceClassId", com.google.gson.JsonNull.INSTANCE);
                nodeView.add("cpSourceClassName", com.google.gson.JsonNull.INSTANCE);
            }
            nodeView.addProperty("costText", (node.points() == Points.CLASS_POINT ? "CP " : "PP ") + node.cost());
            if (raw.has("tags") && raw.get("tags").isJsonArray()) nodeView.add("tags", raw.get("tags").deepCopy());
            if (raw.has("unlockCondition") && !raw.get("unlockCondition").isJsonNull()) nodeView.add("unlockCondition", raw.get("unlockCondition").deepCopy());
            if (raw.has("effects") && raw.get("effects").isJsonArray()) nodeView.add("effects", raw.get("effects").deepCopy());

            JsonArray displayEffects = new JsonArray();
            if (raw.get("displayEffects") instanceof JsonArray existingDisplay) {
                existingDisplay.forEach(displayEffects::add);
            }
            var unlockedRow = unlockedRows.get(id);
            if (raw.has("statusChoice") && !raw.get("statusChoice").isJsonNull()) {
                nodeView.add("statusChoice", raw.get("statusChoice").deepCopy());
                nodeView.addProperty("unselectedIcon", baseIcon);
                if (unlockedRow != null && unlockedRow.has("selectedStatus") && !unlockedRow.get("selectedStatus").isJsonNull()) {
                    String selected = unlockedRow.get("selectedStatus").getAsString();
                    nodeView.addProperty("selectedStatus", selected);
                    node.statuses().stream().filter(o -> o.id().equals(selected)).findFirst()
                            .ifPresent(option -> nodeView.addProperty("icon", option.icon()));
                }
            }
            nodeView.add("displayEffects", displayEffects);

            String actualSource = null;
            if (unlockedRow != null && node.points() == Points.CLASS_POINT) {
                if (unlockedRow.has("consumedClassId") && !unlockedRow.get("consumedClassId").isJsonNull()) {
                    actualSource = classId(unlockedRow.get("consumedClassId").getAsString());
                } else {
                    actualSource = node.requiredClass();
                }
            }
            if (actualSource == null) {
                nodeView.add("consumedClassName", com.google.gson.JsonNull.INSTANCE);
            } else {
                nodeView.addProperty("consumedClassId", actualSource);
                nodeView.addProperty("consumedClassName", classNames.getOrDefault(actualSource, actualSource));
            }

            JsonArray cpSources = new JsonArray();
            if (node.points() == Points.CLASS_POINT) {
                for (var cp : cpEntries) {
                    JsonObject src = new JsonObject();
                    src.addProperty("classId", cp.getKey());
                    src.addProperty("className", classNames.getOrDefault(cp.getKey(), cp.getKey()));
                    src.addProperty("availableCp", cp.getValue());
                    cpSources.add(src);
                }
            }
            nodeView.add("cpSources", cpSources);

            if (canUnlock || canRelock) {
                nodeView.add("blockedReason", com.google.gson.JsonNull.INSTANCE);
            } else if (!conditionMet) {
                nodeView.addProperty("blockedReason", "解放条件を満たしていません。");
            } else if (unlocked && relockGold < goldCost) {
                nodeView.addProperty("blockedReason", "再ロックに必要なゴールドが不足しています。");
            } else if (unlocked) {
                nodeView.addProperty("blockedReason", "このノードを解除すると他のノードが分断されます。");
            } else {
                nodeView.addProperty("blockedReason", "隣接ノードが未解放、またはポイントが不足しています。");
            }
            treeNodes.add(nodeView);
        }
        tree.add("nodes", treeNodes);

        JsonArray visibleEdges = new JsonArray();
        if (definition.get("edges") instanceof JsonArray arr) {
            for (var el : arr) {
                if (!(el instanceof JsonPrimitive p) || !p.isString()) continue;
                var parts = p.getAsString().split("->", -1);
                if (parts.length != 2) continue;
                if (!visibleNodes.contains(parts[0]) || !visibleNodes.contains(parts[1])) continue;
                JsonObject edge = new JsonObject();
                edge.addProperty("sourceNodeId", parts[0]);
                edge.addProperty("targetNodeId", parts[1]);
                visibleEdges.add(edge);
            }
        }
        tree.add("edges", visibleEdges);
        view.add("tree", tree);
        return Optional.of(new RuntimeViewPayload(version, fingerprint, view));
    }

    private Set<String> classScope(String currentClass) {
        var scope = new HashSet<String>();
        var queue = new ArrayDeque<String>();
        queue.add(classId(currentClass));
        while (!queue.isEmpty()) {
            var id = queue.removeFirst();
            if (!scope.add(id)) continue;
            queue.addAll(parents.getOrDefault(id, Set.of()));
        }
        return scope;
    }

    private String runtimeEvaluationFingerprint(
            Progress progress,
            long earnedPp,
            long availablePp,
            long relockGold,
            Map<String, Integer> levels,
            List<Map.Entry<String, Long>> cpEntries,
            Evaluation evaluated,
            Set<String> classScope
    ) {
        StringBuilder canonical = new StringBuilder()
                .append(generation).append('\n')
                .append(progress.level()).append('\n')
                .append(progress.highestLevel()).append('\n')
                .append(classId(progress.currentClass())).append('\n')
                .append(earnedPp).append(':')
                .append(availablePp).append('\n')
                .append(relockGold).append('\n');
        for (var entry : cpEntries) {
            String cid = entry.getKey();
            long earnedCp = total(levels.getOrDefault(cid, 1), cid.equals("adventurer") ? 2 : 1, initial.classPoints());
            canonical.append(cid).append(':')
                    .append(levels.getOrDefault(cid, 1)).append(':')
                    .append(earnedCp).append(':')
                    .append(entry.getValue()).append('\n');
        }
        nodes.values().stream().sorted(Comparator.comparing(Node::id)).forEach(node ->
                canonical.append(node.id()).append(':')
                        .append(evaluated.unlocked().contains(node.id())).append(':')
                        .append(meets(node, progress.level(), classScope)).append('\n'));
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static int readStateVersion(JsonObject retainedState) {
        if (retainedState == null || !(retainedState.get("version") instanceof JsonPrimitive raw) || !raw.isNumber()) {
            return -1;
        }
        try {
            int v = raw.getAsBigDecimal().intValueExact();
            return v >= 0 ? v : -1;
        } catch (ArithmeticException invalid) {
            return -1;
        }
    }

    private static String optionalText(JsonObject obj, String field, String fallback) {
        if (obj.get(field) instanceof JsonPrimitive p && p.isString() && !p.getAsString().isBlank()) {
            return p.getAsString();
        }
        return fallback;
    }

    static Long goldCost(JsonObject definition) {
        if (!(definition.get("relockGoldCost") instanceof com.google.gson.JsonPrimitive value) || !value.isNumber())
            return null;
        try {
            long amount = value.getAsBigDecimal().longValueExact();
            return amount >= 0 ? amount : null;
        } catch (ArithmeticException invalid) {
            return null;
        }
    }

    /** 共通の習得スキルを削除しないノードに限り、解除後の行を読み取り専用で組み立てる。 */
    public Optional<RelockDraft> draftRelockWithoutLearnedSkill(Progress progress, JsonObject retainedState, String nodeId) {
        if (nodeId == null || !nodes.containsKey(nodeId) || nodes.get(nodeId).grantsSkill()) return Optional.empty();
        return draftRelock(progress, retainedState, nodeId);
    }

    /** 解除可能なノードの解除後データを組み立てる。 */
    public Optional<RelockDraft> draftRelock(Progress progress, JsonObject retainedState, String nodeId) {
        if (relockGoldCost == null || inspectRelock(progress, retainedState, nodeId).orElse(null) != RelockCheck.ALLOWED)
            return Optional.empty();
        if (!(retainedState.get("version") instanceof com.google.gson.JsonPrimitive raw) || !raw.isNumber())
            return Optional.empty();
        final int version;
        try { version = raw.getAsBigDecimal().intValueExact(); }
        catch (ArithmeticException invalid) { return Optional.empty(); }
        if (version < 1 || version == Integer.MAX_VALUE) return Optional.empty();
        var remaining = new JsonArray();
        for (var row : retainedState.getAsJsonArray("unlockedNodes")) {
            if (!nodeId.equals(text(row.getAsJsonObject(), "nodeId"))) remaining.add(row.deepCopy());
        }
        return Optional.of(new RelockDraft(progress.accountId(),generation,nodeId,version,relockGoldCost,remaining));
    }

    /** 選択した能力・消費元を、その時点の正本で再評価する。書込やUI反映は行わない。 */
    public Optional<UnlockChoice> validateUnlock(Progress progress, JsonObject retainedState,
                                                  String nodeId, String sourceClass, String status) {
        var checked = assess(progress, retainedState);
        if (checked.isEmpty() || nodeId == null || !AVAILABLE.equals(checked.get().viewer().presentations().get(nodeId)))
            return Optional.empty();
        var node = nodes.get(nodeId);
        if (node == null || (node.statuses().isEmpty() ? status != null : status == null || node.statuses().stream().noneMatch(option -> option.id().equals(status))))
            return Optional.empty();
        String source = null;
        try {
            if (sourceClass != null) source = classId(sourceClass);
        } catch (IllegalArgumentException invalid) {
            // 不正な職業 ID 入力は未検証扱いとする。
            return Optional.empty();
        }
        if (node.points() == Points.PASSIVE_POINT) {
            if (source != null) return Optional.empty();
        } else if (node.requiredClass() != null) {
            if (source != null && !node.requiredClass().equals(source)) return Optional.empty();
            source = node.requiredClass();
        } else if (node.cost() > 0) {
            if (source == null || checked.get().classPointsLeft().getOrDefault(source, 0L) < node.cost())
                return Optional.empty();
        } else if (source != null && !checked.get().classPointsLeft().containsKey(source)) {
            return Optional.empty();
        }
        return Optional.of(new UnlockChoice(node.id(), source, status));
    }

    /** 残高の足りない職も選択肢として残し、画面で不足理由を表示できる。 */
    public Optional<UnlockOptions> unlockOptions(Progress progress, JsonObject retainedState, String nodeId) {
        var assessed = assess(progress, retainedState);
        if (nodeId == null || assessed.isEmpty() || !AVAILABLE.equals(assessed.get().viewer().presentations().get(nodeId)))
            return Optional.empty();
        var node = nodes.get(nodeId);
        var choices = node.points() == Points.CLASS_POINT && node.cost() > 0 && node.requiredClass() == null
                ? assessed.get().classPointsLeft().entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .map(row -> new ClassOption(row.getKey(), row.getValue(), row.getValue() >= node.cost())).toList()
                : List.<ClassOption>of();
        return Optional.of(new UnlockOptions(nodeId,
                node.points() == Points.CLASS_POINT ? node.requiredClass() : null, node.cost(),
                node.points() == Points.CLASS_POINT, node.grantsSkill(), choices, node.statuses()));
    }

    /** 旧版と同じく、有効なノードのみ。装備後の値全体への乗算とは分けて返す。 */
    public Optional<Map<String, Modifier>> earnedModifiers(Progress progress, JsonObject retainedState) {
        var assessed = assess(progress, retainedState);
        if (assessed.isEmpty()) return Optional.empty();
        var totals = new HashMap<String, Modifier>();
        try {
            for (var raw : retainedState.getAsJsonArray("unlockedNodes")) {
                var row = raw.getAsJsonObject();
                var id = text(row, "nodeId");
                if (!UNLOCKED.equals(assessed.get().viewer().presentations().get(id))) continue;
                var node = nodes.get(id);
                node.fixedModifiers().forEach((stat, effect) -> totals.merge(stat, effect, Modifier::add));
                if (row.has("selectedStatus") && !row.get("selectedStatus").isJsonNull()) {
                    var selected = text(row, "selectedStatus");
                    if (node.statuses().stream().noneMatch(option -> option.id().equals(selected))) return Optional.empty();
                    totals.merge(selected.toUpperCase(Locale.ROOT), new Modifier(node.selectedValue(), 0), Modifier::add);
                }
            }
        } catch (RuntimeException invalid) {
            // 保持状態 JSON の形式不正時は未検証扱い（empty）とする。
            return Optional.empty();
        }
        return Optional.of(Map.copyOf(totals));
    }

    private Optional<Evaluation> assess(Progress progress, JsonObject retainedState) {
        try {
            if (retainedState == null || !generation.equals(text(retainedState, "definitionGenerationId"))
                    || !progress.accountId().equals(UUID.fromString(text(retainedState, "accountId")))
                    || progress.level() < 1 || progress.highestLevel() < 1) return Optional.empty();
            var current = classId(progress.currentClass());
            var levels = new HashMap<String, Integer>();
            for (var entry : progress.classLevels().entrySet()) {
                String id = classId(entry.getKey());
                int level = entry.getValue();
                if (!parents.containsKey(id) || level < 1 || levels.putIfAbsent(id, level) != null) {
                    return Optional.empty();
                }
            }
            if (!levels.containsKey(current)) return Optional.empty();
            var classScope = reachable(current, parents.keySet(), parents);
            var unlocked = new HashSet<String>();
            var chosen = new HashMap<String,SkillTreeViewPlan.SelectedEffect>();
            var spentPassive = new ArrayList<Node>();
            var spentClasses = new HashMap<String, List<Node>>();
            if (!(retainedState.get("unlockedNodes") instanceof JsonArray retained)) return Optional.empty();
            for (var value : retained) {
                var row = value.getAsJsonObject();
                var id = text(row, "nodeId");
                var node = nodes.get(id);
                if (node == null || !unlocked.add(id)) return Optional.empty();
                var selected = row.has("selectedStatus") && row.get("selectedStatus").isJsonPrimitive()
                        ? row.get("selectedStatus").getAsString() : null;
                if (selected != null && node.statuses().stream().anyMatch(option -> option.id().equals(selected)))
                    chosen.put(id,new SkillTreeViewPlan.SelectedEffect(selected.toUpperCase(Locale.ROOT),
                            new Modifier(node.selectedValue(),0d)));
                var source = optionalClass(row, "consumedClassId");
                if (node.points() == Points.PASSIVE_POINT) {
                    if (source != null) return Optional.empty();
                    spentPassive.add(node);
                } else if (node.cost() > 0) {
                    if (source == null) source = node.requiredClass();
                    if (source == null || !levels.containsKey(source)
                            || node.requiredClass() != null && !source.equals(node.requiredClass())) return Optional.empty();
                    spentClasses.computeIfAbsent(source, key -> new ArrayList<>()).add(node);
                }
            }
            // Paper would first repair incompatible persisted topology; this read-only adapter cannot do that.
            if (!unlocked.isEmpty() && (!unlocked.contains(rootId)
                    || !reachable(rootId, unlocked, adjacent).containsAll(unlocked))) return Optional.empty();

            var active = new HashSet<>(unlocked);
            var earnedPp = total(Math.max(progress.level(), progress.highestLevel()), 1, initial.passive());
            long ppLeft = remaining(spentPassive, earnedPp, active);
            var cpLeft = new HashMap<String, Long>();
            for (var row : levels.entrySet()) {
                var id = row.getKey();
                var earnedCp = total(row.getValue(), id.equals("adventurer") ? 2 : 1, initial.classPoints());
                cpLeft.put(id, remaining(spentClasses.getOrDefault(id, List.of()), earnedCp, active));
            }
            active.removeIf(id -> !meets(nodes.get(id), progress.level(), classScope));
            var presentations = new HashMap<String, SkillTreeViewPlan.Presentation>();
            for (var node : nodes.values()) {
                var id = node.id();
                boolean conditions = meets(node, progress.level(), classScope);
                if (!conditions && node.points() == Points.CLASS_POINT) continue;
                if (unlocked.contains(id)) {
                    presentations.put(id, !conditions ? INACTIVE_CONDITION : active.contains(id) ? UNLOCKED : INACTIVE);
                    continue;
                }
                if (!conditions) {
                    presentations.put(id, CONDITION_BLOCKED);
                    continue;
                }
                boolean connected = unlocked.isEmpty() ? id.equals(rootId)
                        : adjacent.get(id).stream().anyMatch(active::contains);
                boolean affordable;
                if (node.points() == Points.PASSIVE_POINT) affordable = ppLeft >= node.cost();
                else if (node.requiredClass() != null) affordable = cpLeft.getOrDefault(node.requiredClass(), 0L) >= node.cost();
                else affordable = node.cost() == 0 || cpLeft.values().stream().anyMatch(left -> left >= node.cost());
                presentations.put(id, connected && affordable ? AVAILABLE : BLOCKED);
            }
            return Optional.of(new Evaluation(new SkillTreeViewPlan.Viewer(generation, presentations, chosen),
                    Map.copyOf(cpLeft), ppLeft, Set.copyOf(unlocked)));
        } catch (RuntimeException invalid) {
            // 保持状態 JSON の形式不正時は未検証扱い（empty）とする。
            return Optional.empty();
        }
    }

    private static long total(int level, int pointsPerLevel, int initial) {
        return Math.min(Integer.MAX_VALUE, (long) (level - 1) * pointsPerLevel + initial);
    }

    private static long remaining(List<Node> spent, long budget, Set<String> active) {
        long sum = spent.stream().mapToLong(Node::cost).sum(), payable = sum;
        if (sum > budget) {
            for (var node : spent.stream().sorted(NEWEST_FIRST).toList()) {
                if (payable <= budget) break;
                active.remove(node.id());
                payable -= node.cost();
            }
        }
        // Paper counts all recorded spending, including temporarily ineffective nodes.
        return Math.max(0L, budget - sum);
    }

    private static boolean meets(Node node, int level, Set<String> classScope) {
        return level >= node.requiredLevel() && (node.requiredClass() == null || classScope.contains(node.requiredClass()));
    }

    private static Set<String> reachable(String root, Set<String> permitted, Map<String, Set<String>> links) {
        var visited = new HashSet<String>();
        var pending = new ArrayDeque<String>();
        pending.add(root);
        while (!pending.isEmpty()) {
            var id = pending.removeFirst();
            if (!permitted.contains(id) || !visited.add(id)) continue;
            pending.addAll(links.getOrDefault(id, Set.of()));
        }
        return visited;
    }

    static List<String> skillIds(JsonObject row) {
        if (!(row.get("effects") instanceof JsonArray effects)) return List.of();
        var ids = new ArrayList<String>();
        for (var element : effects) {
            var effect = element.getAsJsonObject();
            if (!"skill".equals(text(effect, "type"))) continue;
            String id = dev.astralrecord.server.feature.skill.SkillDefinition.reference(effect.get("skillId"));
            if (!id.isBlank()) ids.add(id);
        }
        return List.copyOf(ids);
    }

    static String requiredClass(JsonObject row) {
        var rawCondition = row.get("unlockCondition");
        if (rawCondition == null || rawCondition.isJsonNull() || !rawCondition.isJsonObject()) return null;
        return optionalClass(rawCondition.getAsJsonObject(), "classId");
    }

    static boolean grantsSkill(JsonObject row) {
        if (!(row.get("effects") instanceof JsonArray effects)) return false;
        for (var element : effects) {
            if ("skill".equals(text(element.getAsJsonObject(), "type"))) return true;
        }
        return false;
    }

    static Map<String, Modifier> fixedModifiers(JsonObject row) {
        var results = new HashMap<String, Modifier>();
        var effects = row.get("effects");
        if (effects == null || effects.isJsonNull()) return Map.of();
        for (var raw : effects.getAsJsonArray()) {
            var effect = raw.getAsJsonObject();
            if (!"status".equals(text(effect, "type"))) continue;
            var id = text(effect, "status").toUpperCase(Locale.ROOT);
            var amount = finite(effect, "value");
            var modifier = switch (text(effect, "modifierType")) {
                case "FLAT" -> new Modifier(amount, 0);
                case "SCALAR" -> new Modifier(0, amount);
                default -> throw new IllegalArgumentException("unknown status modifier");
            };
            results.merge(id, modifier, Modifier::add);
        }
        return Map.copyOf(results);
    }

    static double selectedValue(JsonObject row) {
        var value = row.get("statusChoice");
        if (value == null || value.isJsonNull()) return 0;
        var choice = value.getAsJsonObject();
        if (!"FLAT".equals(text(choice, "modifierType"))) throw new IllegalArgumentException("choice modifier");
        double bonus = finite(choice, "value");
        if (bonus <= 0) throw new IllegalArgumentException("choice value");
        return bonus;
    }

    private static double finite(JsonObject row, String field) {
        if (row.get(field) instanceof JsonPrimitive p && p.isNumber()) {
            var value = p.getAsDouble();
            if (Double.isFinite(value)) return value;
        }
        throw new IllegalArgumentException("invalid " + field);
    }

    static List<StatusOption> choiceStatuses(JsonObject row) {
        var raw = row.get("statusChoice");
        if (raw == null || raw.isJsonNull()) return List.of();
        var config = raw.getAsJsonObject();
        var options = config.getAsJsonArray("options");
        var statuses = new HashSet<String>();
        var ordered = new ArrayList<StatusOption>();
        if (options.size() < 2) throw new IllegalArgumentException("status choices");
        for (var option : options) {
            var fields = option.getAsJsonObject();
            var status = text(fields, "status");
            if (!status.equals(status.strip()) || !statuses.add(status))
                throw new IllegalArgumentException("invalid or duplicate status choice");
            var icon = fields.has("icon") ? text(fields, "icon") : "PAPER";
            var label = fields.has("label") ? text(fields, "label") : status;
            ordered.add(new StatusOption(status, icon, label));
        }
        return List.copyOf(ordered);
    }

    private static String classId(String value) {
        var id = value.trim().toLowerCase(Locale.ROOT);
        if (!isValidClassId(id)) throw new IllegalArgumentException("invalid class id");
        return id;
    }

    private static boolean isAsciiDigits(String value) {
        int len = value.length();
        if (len == 0) return false;
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    private static boolean isValidClassId(String value) {
        int len = value.length();
        if (len == 0) return false;
        char first = value.charAt(0);
        if (!((first >= 'a' && first <= 'z') || (first >= '0' && first <= '9'))) return false;
        for (int i = 1; i < len; i++) {
            char c = value.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-')) return false;
        }
        return true;
    }
    private static String optionalClass(JsonObject object, String field) {
        return !object.has(field) || object.get(field).isJsonNull() ? null : classId(text(object, field));
    }
    private static String text(JsonObject object, String field) {
        if (object.get(field) instanceof JsonPrimitive p && p.isString() && !p.getAsString().isBlank()) return p.getAsString();
        throw new IllegalArgumentException("missing string " + field);
    }
    private static int number(JsonObject object, String field) {
        if (object.get(field) instanceof JsonPrimitive p && p.isNumber()) {
            int n = p.getAsBigDecimal().intValueExact();
            if (n >= 0) return n;
        }
        throw new IllegalArgumentException("missing nonnegative integer " + field);
    }
}
