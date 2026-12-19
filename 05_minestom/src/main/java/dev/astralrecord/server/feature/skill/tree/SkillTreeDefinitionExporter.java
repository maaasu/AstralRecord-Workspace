package dev.astralrecord.server.feature.skill.tree;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * 40_filebase のスキルツリー・職業・スキル・ステータス定義から、
 * CharacterRuntime と API が検証する正規化 JSON スナップショットを生成する。
 */
public final class SkillTreeDefinitionExporter {
    private static final String RULES_REVISION = "skilltree-operation-v1";
    private static final long RELOCK_GOLD_COST = 100L;
    private static final double ORIGIN_X = 1000.0d;
    private static final double ORIGIN_Y = 65.0d;
    private static final double ORIGIN_Z = 1000.0d;
    private static final String DEFAULT_WORLD = "plugins/AstralRecord/worlds/hub/skill_tree";
    private static final String DEFAULT_STRUCTURE = "astral";
    private static final Pattern LEGACY_COLOR = Pattern.compile("(?i)[&§](?:#[0-9a-f]{6}|[0-9a-fk-orx])");
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();

    private record StatusMeta(String id, String displayName, String suffix, int decimalPlaces) {}

    public record ExportResult(String generation, String canonicalJson, int nodeCount, int edgeCount,
                               int classCount, int skillCount) {}

    private SkillTreeDefinitionExporter() {}

    public static void main(String[] args) throws IOException {
        if (args.length < 2 || args.length > 3) {
            throw new IllegalArgumentException(
                    "Usage: SkillTreeDefinitionExporter <filebaseDir> <outputFile> [structureId]");
        }
        Path filebaseDir = Path.of(args[0]);
        Path outputFile = Path.of(args[1]);
        String structureId = args.length == 3 && !args[2].isBlank() ? args[2] : DEFAULT_STRUCTURE;
        ExportResult result = export(filebaseDir, structureId);
        writeAtomically(outputFile, result.canonicalJson().getBytes(StandardCharsets.UTF_8));
        JsonObject summary = new JsonObject();
        summary.addProperty("generation", result.generation());
        summary.addProperty("nodes", result.nodeCount());
        summary.addProperty("edges", result.edgeCount());
        summary.addProperty("classes", result.classCount());
        summary.addProperty("skills", result.skillCount());
        System.out.println(GSON.toJson(summary));
    }

    public static ExportResult export(Path filebaseDir, String structureId) throws IOException {
        Map<String, StatusMeta> statuses = loadStatuses(filebaseDir.resolve("75.shared.status/v1.status_types.yml"));
        String worldName = loadSkillTreeWorld(filebaseDir.resolve("60.features.world/v1.skill_tree.yml"));
        Map<String, JsonObject> classes = loadClasses(filebaseDir.resolve("20.features.class"));
        Map<String, JsonObject> skills = loadSkills(filebaseDir.resolve("30.features.skill"));
        if (classes.isEmpty()) {
            throw new IOException("職業定義が見つかりません: " + filebaseDir.resolve("20.features.class"));
        }

        Path treeDir = filebaseDir.resolve("35.features.skilltree");
        Path structurePath = treeDir.resolve("structures").resolve(structureId + ".json");
        JsonObject structure = JsonParser.parseString(Files.readString(structurePath, StandardCharsets.UTF_8))
                .getAsJsonObject();
        String rootNodeId = requiredString(structure, "rootNodeId");

        Map<String, JsonObject> nodeMasters = loadNodes(treeDir.resolve("nodes"));
        List<JsonObject> rawPositions = new ArrayList<>();
        Set<String> placedIds = new HashSet<>();
        for (JsonElement element : structure.getAsJsonArray("nodes")) {
            JsonObject row = element.getAsJsonObject();
            String nodeId = requiredString(row, "nodeId");
            if (!placedIds.add(nodeId)) {
                throw new IOException("スキルツリー配置の nodeId が重複しています: " + nodeId);
            }
            if (!nodeMasters.containsKey(nodeId)) {
                throw new IOException("スキルツリー配置が参照するノード定義が見つかりません: " + nodeId);
            }
            rawPositions.add(row);
        }
        if (!placedIds.contains(rootNodeId)) {
            throw new IOException("スキルツリー配置に rootNodeId が含まれていません: " + rootNodeId);
        }

        TreeSet<String> edgeKeys = new TreeSet<>();
        for (JsonElement element : structure.getAsJsonArray("edges")) {
            JsonObject row = element.getAsJsonObject();
            String source = requiredString(row, "sourceNodeId");
            String target = requiredString(row, "targetNodeId");
            if (source.equals(target) || !placedIds.contains(source) || !placedIds.contains(target)) {
                throw new IOException("スキルツリー接続が不正です: " + source + " -> " + target);
            }
            String first = source.compareTo(target) <= 0 ? source : target;
            String second = source.compareTo(target) <= 0 ? target : source;
            edgeKeys.add(first + "->" + second);
        }

        List<String> sortedIds = placedIds.stream().sorted().toList();
        JsonArray nodesOut = new JsonArray();
        Map<String, JsonObject> usedSkills = new TreeMap<>();
        for (String nodeId : sortedIds) {
            JsonObject raw = nodeMasters.get(nodeId);
            nodesOut.add(convertNode(raw, classes, skills, statuses, usedSkills));
        }

        rawPositions.sort(Comparator.comparing(row -> row.get("nodeId").getAsString()));
        JsonArray positionsOut = new JsonArray();
        for (JsonObject row : rawPositions) {
            JsonObject pos = new JsonObject();
            pos.addProperty("nodeId", requiredString(row, "nodeId"));
            pos.addProperty("world", worldName);
            pos.addProperty("x", ORIGIN_X + row.get("x").getAsDouble());
            pos.addProperty("y", ORIGIN_Y + row.get("y").getAsDouble());
            pos.addProperty("z", ORIGIN_Z + row.get("z").getAsDouble());
            positionsOut.add(pos);
        }

        JsonArray edgesOut = new JsonArray();
        edgeKeys.forEach(edgesOut::add);

        JsonObject classesOut = new JsonObject();
        classes.forEach(classesOut::add);

        JsonObject skillsOut = new JsonObject();
        usedSkills.forEach(skillsOut::add);

        JsonObject root = new JsonObject();
        root.addProperty("rulesRevision", RULES_REVISION);
        root.addProperty("relockGoldCost", RELOCK_GOLD_COST);
        root.addProperty("rootNodeId", rootNodeId);
        root.add("nodes", nodesOut);
        root.add("positions", positionsOut);
        root.add("edges", edgesOut);
        root.add("classes", classesOut);
        root.add("skills", skillsOut);

        String canonicalJson = GSON.toJson(canonicalize(root));
        String generation = sha256Hex(canonicalJson.getBytes(StandardCharsets.UTF_8));
        return new ExportResult(generation, canonicalJson, nodesOut.size(), edgesOut.size(),
                classesOut.size(), skillsOut.size());
    }

    private static JsonObject convertNode(JsonObject raw, Map<String, JsonObject> classes,
                                          Map<String, JsonObject> skills, Map<String, StatusMeta> statuses,
                                          Map<String, JsonObject> usedSkills) throws IOException {
        String nodeId = requiredString(raw, "nodeId");
        JsonObject out = new JsonObject();
        out.addProperty("nodeId", nodeId);
        out.addProperty("name", plainText(optionalString(raw, "name"), nodeId));
        out.addProperty("icon", requiredString(raw, "icon"));
        out.addProperty("pointType", normalizePointType(requiredString(raw, "pointType")));
        out.addProperty("pointCost", raw.get("pointCost").getAsInt());

        JsonObject condition = new JsonObject();
        JsonObject rawCondition = raw.has("unlockCondition") && raw.get("unlockCondition").isJsonObject()
                ? raw.getAsJsonObject("unlockCondition") : null;
        String classId = rawCondition == null ? null : optionalString(rawCondition, "classId");
        if (classId == null || classId.isBlank()) {
            condition.add("classId", JsonNull.INSTANCE);
        } else {
            String normalizedClass = classId.trim().toLowerCase(Locale.ROOT);
            JsonObject classObj = classes.get(normalizedClass);
            if (classObj == null) {
                throw new IOException("ノード " + nodeId + " が参照する職業が未定義です: " + normalizedClass);
            }
            condition.addProperty("classId", normalizedClass);
            condition.addProperty("classDisplayName", plainText(optionalString(classObj, "name"), normalizedClass));
        }
        int playerLevel = rawCondition != null && rawCondition.has("playerLevel") && !rawCondition.get("playerLevel").isJsonNull()
                ? rawCondition.get("playerLevel").getAsInt() : 0;
        condition.addProperty("playerLevel", playerLevel);
        out.add("unlockCondition", condition);

        JsonArray effectsOut = new JsonArray();
        if (raw.has("effects") && raw.get("effects").isJsonArray()) {
            for (JsonElement element : raw.getAsJsonArray("effects")) {
                JsonObject effect = element.getAsJsonObject();
                String type = requiredString(effect, "type");
                JsonObject converted = new JsonObject();
                if ("skill".equals(type)) {
                    String skillId = requiredString(effect, "skillId").trim().toLowerCase(Locale.ROOT);
                    JsonObject skill = skills.get(skillId);
                    if (skill == null) {
                        throw new IOException("ノード " + nodeId + " が参照するスキルが未定義です: " + skillId);
                    }
                    usedSkills.put(skillId, skill);
                    converted.addProperty("type", "skill");
                    converted.addProperty("skillId", skillId);
                    converted.addProperty("displayName", plainText(optionalString(skill, "name"), skillId));
                } else if ("status".equals(type)) {
                    String statusId = requiredString(effect, "status").trim().toUpperCase(Locale.ROOT);
                    StatusMeta meta = statuses.get(statusId);
                    if (meta == null) {
                        throw new IOException("ノード " + nodeId + " が参照するステータスが未定義です: " + statusId);
                    }
                    converted.addProperty("type", "status");
                    converted.addProperty("status", meta.id());
                    converted.addProperty("modifierType", requiredString(effect, "modifierType"));
                    converted.addProperty("value", effect.get("value").getAsDouble());
                    converted.addProperty("displayName", meta.displayName());
                    converted.addProperty("suffix", meta.suffix());
                    converted.addProperty("decimalPlaces", meta.decimalPlaces());
                } else {
                    throw new IOException("ノード " + nodeId + " に未対応の effect type があります: " + type);
                }
                effectsOut.add(converted);
            }
        }
        out.add("effects", effectsOut);

        if (raw.has("statusChoice") && raw.get("statusChoice").isJsonObject()) {
            JsonObject rawChoice = raw.getAsJsonObject("statusChoice");
            double value = rawChoice.get("value").getAsDouble();
            String formattedValue = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
            JsonObject choice = new JsonObject();
            choice.addProperty("modifierType", "FLAT");
            choice.addProperty("value", value);
            JsonArray optionsOut = new JsonArray();
            for (JsonElement optEl : rawChoice.getAsJsonArray("options")) {
                JsonObject opt = optEl.getAsJsonObject();
                String statusId = requiredString(opt, "status").trim().toUpperCase(Locale.ROOT);
                StatusMeta meta = statuses.get(statusId);
                if (meta == null) {
                    throw new IOException("ノード " + nodeId + " の statusChoice が参照するステータスが未定義です: " + statusId);
                }
                JsonObject entry = new JsonObject();
                entry.addProperty("status", meta.id());
                entry.addProperty("icon", requiredString(opt, "icon"));
                entry.addProperty("label", meta.displayName() + " +" + formattedValue);
                optionsOut.add(entry);
            }
            choice.add("options", optionsOut);
            out.add("statusChoice", choice);
        }
        return out;
    }

    private static Map<String, StatusMeta> loadStatuses(Path path) throws IOException {
        Map<String, Object> root = loadYaml(path);
        Map<String, StatusMeta> result = new HashMap<>();
        Object list = root.get("statuses");
        if (list instanceof List<?> rows) {
            for (Object item : rows) {
                if (!(item instanceof Map<?, ?> row)) continue;
                String id = String.valueOf(row.get("id")).trim().toUpperCase(Locale.ROOT);
                String displayName = row.get("displayName") == null ? id : String.valueOf(row.get("displayName"));
                String suffix = row.get("suffix") == null ? "" : String.valueOf(row.get("suffix"));
                int decimalPlaces = row.get("decimalPlaces") instanceof Number n ? n.intValue() : 0;
                result.put(id, new StatusMeta(id, displayName, suffix, decimalPlaces));
            }
        }
        return result;
    }

    private static String loadSkillTreeWorld(Path path) throws IOException {
        if (!Files.isRegularFile(path)) return DEFAULT_WORLD;
        Map<String, Object> root = loadYaml(path);
        Object value = root.get("baseWorldPath");
        return value instanceof String s && !s.isBlank() ? s.trim() : DEFAULT_WORLD;
    }

    private static Map<String, JsonObject> loadClasses(Path dir) throws IOException {
        Map<String, JsonObject> result = new TreeMap<>();
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path path : stream.filter(SkillTreeDefinitionExporter::isMasterYaml).sorted().toList()) {
                Map<String, Object> raw = loadYaml(path);
                if (!"CLASS".equals(raw.get("type"))) continue;
                String id = String.valueOf(raw.get("id")).trim().toLowerCase(Locale.ROOT);
                JsonObject obj = new JsonObject();
                obj.addProperty("schemaVersion", intVal(raw.get("schemaVersion"), 1));
                obj.addProperty("id", id);
                obj.addProperty("type", "CLASS");
                obj.addProperty("name", strVal(raw.get("name"), id));
                obj.addProperty("order", doubleVal(raw.get("order"), 0.0d));
                obj.addProperty("shortName", strVal(raw.get("shortName"), id));
                obj.addProperty("description", strVal(raw.get("description"), ""));
                obj.addProperty("icon", strVal(raw.get("icon"), "BOOK"));
                if (raw.get("classGui") != null) obj.add("classGui", toJson(raw.get("classGui")));
                obj.addProperty("role", strVal(raw.get("role"), ""));
                obj.addProperty("maxLevel", intVal(raw.get("maxLevel"), 100));
                obj.addProperty("unlockLevel", intVal(raw.get("unlockLevel"), 1));
                JsonArray unlockClasses = new JsonArray();
                if (raw.get("unlockClassLevel") instanceof List<?> reqs) {
                    for (Object reqObj : reqs) {
                        if (!(reqObj instanceof Map<?, ?> req)) continue;
                        Object ref = req.containsKey("classId") ? req.get("classId") : req.get("class");
                        if (ref == null) continue;
                        JsonObject row = new JsonObject();
                        row.addProperty("classId", String.valueOf(ref).trim().toLowerCase(Locale.ROOT));
                        row.addProperty("level", intVal(req.get("level"), 1));
                        unlockClasses.add(row);
                    }
                }
                obj.add("unlockClassLevel", unlockClasses);
                obj.addProperty("adminChangeOnly", boolVal(raw.get("adminChangeOnly"), false));
                obj.addProperty("commandOnly", boolVal(raw.get("commandOnly"), false));
                obj.add("baseStats", statArray(raw.get("baseStats")));
                obj.add("growthPerLevel", statArray(raw.get("growthPerLevel")));
                obj.addProperty("expRate", intVal(raw.get("expRate"), 100));
                obj.add("usableSkills", stringArray(raw.get("usableSkills")));
                obj.add("tags", stringArray(raw.get("tags")));
                result.put(id, obj);
            }
        }
        return result;
    }

    private static Map<String, JsonObject> loadSkills(Path dir) throws IOException {
        Map<String, JsonObject> result = new TreeMap<>();
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path path : stream.filter(SkillTreeDefinitionExporter::isMasterYaml).sorted().toList()) {
                Map<String, Object> raw = loadYaml(path);
                if (!"SKILL".equals(raw.get("type"))) continue;
                String id = String.valueOf(raw.get("id")).trim().toLowerCase(Locale.ROOT);
                JsonObject obj = new JsonObject();
                obj.addProperty("id", id);
                obj.addProperty("implementationId", strVal(raw.get("implementationId"), id));
                obj.addProperty("name", strVal(raw.get("name"), id));
                obj.addProperty("description", strVal(raw.get("description"), ""));
                obj.addProperty("icon", strVal(raw.get("icon"), "ENCHANTED_BOOK"));
                if (raw.get("iconTexture") instanceof String iconTexture && !iconTexture.isBlank()) {
                    obj.addProperty("iconTexture", iconTexture);
                }
                obj.add("lore", stringArray(raw.get("lore")));
                obj.add("conditionalLore", raw.get("conditionalLore") != null ? toJson(raw.get("conditionalLore")) : new JsonArray());
                obj.addProperty("cooldownTicks", intVal(raw.get("cooldownTicks"), 0));
                String resourceType = strVal(raw.get("resourceType"), "MANA").toUpperCase(Locale.ROOT);
                double manaCost = doubleVal(raw.get("manaCost"), 0.0d);
                double resourceCost = raw.get("resourceCost") != null ? doubleVal(raw.get("resourceCost"), 0.0d) : manaCost;
                obj.addProperty("resourceType", resourceType);
                obj.addProperty("resourceCost", resourceCost);
                obj.addProperty("manaCost", manaCost);
                obj.addProperty("castTimeTicks", intVal(raw.get("castTimeTicks"), 0));
                obj.addProperty("requiredLevel", intVal(raw.get("requiredLevel"), 1));
                obj.add("requiredStatuses", raw.get("requiredStatuses") != null ? toJson(raw.get("requiredStatuses")) : new JsonArray());
                obj.addProperty("maxLevel", intVal(raw.get("maxLevel"), 1));
                obj.add("levels", raw.get("levels") != null ? toJson(raw.get("levels")) : new JsonArray());
                obj.add("sigilSlotsByLevel", raw.get("sigilSlotsByLevel") != null ? toJson(raw.get("sigilSlotsByLevel")) : new JsonArray());
                obj.add("allowedSigilIds", stringArray(raw.get("allowedSigilIds")));
                obj.add("learnRequiredItems", raw.get("learnRequiredItems") != null ? toJson(raw.get("learnRequiredItems")) : new JsonArray());
                obj.add("levelUpRequiredItems", raw.get("levelUpRequiredItems") != null ? toJson(raw.get("levelUpRequiredItems")) : new JsonArray());
                boolean isPassive = raw.get("passive") instanceof Map<?, ?>;
                boolean bindRequired = !isPassive
                        || !((Map<?, ?>) raw.get("passive")).containsKey("bindRequired")
                        || boolVal(((Map<?, ?>) raw.get("passive")).get("bindRequired"), true);
                obj.addProperty("kind", isPassive ? "PASSIVE" : "ACTIVE");
                obj.addProperty("passiveBindRequired", bindRequired);
                if (raw.get("onCast") instanceof Map<?, ?> onCast && onCast.get("sound") instanceof String sound && !sound.isBlank()) {
                    obj.addProperty("onCastSound", sound);
                }
                obj.add("tags", stringArray(raw.get("tags")));
                obj.add("params", raw.get("params") != null ? toJson(raw.get("params")) : new JsonObject());
                result.put(id, obj);
            }
        }
        return result;
    }

    private static Map<String, JsonObject> loadNodes(Path dir) throws IOException {
        Map<String, JsonObject> result = new HashMap<>();
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path path : stream.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".json")).toList()) {
                JsonObject obj = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
                String nodeId = requiredString(obj, "nodeId");
                if (result.putIfAbsent(nodeId, obj) != null) {
                    throw new IOException("スキルツリーノードの nodeId が重複しています: " + nodeId);
                }
            }
        }
        return result;
    }

    private static boolean isMasterYaml(Path path) {
        if (!Files.isRegularFile(path)) return false;
        String name = path.getFileName().toString();
        return (name.endsWith(".yml") || name.endsWith(".yaml")) && !name.startsWith("docs.");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadYaml(Path path) throws IOException {
        LoaderOptions options = new LoaderOptions();
        options.setMaxAliasesForCollections(100);
        Yaml yaml = new Yaml(new SafeConstructor(options));
        Object loaded = yaml.load(Files.readString(path, StandardCharsets.UTF_8));
        if (loaded == null) return Map.of();
        if (loaded instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), v));
            return result;
        }
        throw new IOException("YAML ルートがマップではありません: " + path);
    }

    private static JsonArray statArray(Object value) {
        JsonArray array = new JsonArray();
        if (value instanceof List<?> rows) {
            for (Object item : rows) {
                if (!(item instanceof Map<?, ?> row)) continue;
                JsonObject entry = new JsonObject();
                entry.addProperty("status", String.valueOf(row.get("status")));
                entry.addProperty("value", doubleVal(row.get("value"), 0.0d));
                array.add(entry);
            }
        }
        return array;
    }

    private static JsonArray stringArray(Object value) {
        JsonArray array = new JsonArray();
        if (value instanceof List<?> rows) {
            for (Object item : rows) {
                if (item != null) array.add(String.valueOf(item));
            }
        }
        return array;
    }

    private static JsonElement toJson(Object value) {
        return GSON.toJsonTree(value);
    }

    private static JsonElement canonicalize(JsonElement element) {
        if (element == null || element.isJsonNull()) return JsonNull.INSTANCE;
        if (element.isJsonObject()) {
            JsonObject out = new JsonObject();
            element.getAsJsonObject().keySet().stream().sorted().forEach(
                    key -> out.add(key, canonicalize(element.getAsJsonObject().get(key))));
            return out;
        }
        if (element.isJsonArray()) {
            JsonArray out = new JsonArray();
            element.getAsJsonArray().forEach(item -> out.add(canonicalize(item)));
            return out;
        }
        return element.deepCopy();
    }

    private static String normalizePointType(String raw) throws IOException {
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "PP", "PASSIVE_POINT" -> "PASSIVE_POINT";
            case "CP", "CLASS_POINT" -> "CLASS_POINT";
            default -> throw new IOException("未対応の pointType です: " + raw);
        };
    }

    private static String plainText(String raw, String fallback) {
        if (raw == null) return fallback;
        String stripped = LEGACY_COLOR.matcher(raw).replaceAll("").trim();
        return stripped.isEmpty() ? fallback : stripped;
    }

    private static String requiredString(JsonObject obj, String key) throws IOException {
        String value = optionalString(obj, key);
        if (value == null || value.isBlank()) {
            throw new IOException("必須項目が欠けています: " + key);
        }
        return value;
    }

    private static String optionalString(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) return null;
        JsonElement el = obj.get(key);
        return el instanceof JsonPrimitive p ? p.getAsString() : null;
    }

    private static String strVal(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private static int intVal(Object value, int fallback) {
        return value instanceof Number n ? n.intValue() : fallback;
    }

    private static double doubleVal(Object value, double fallback) {
        return value instanceof Number n ? n.doubleValue() : fallback;
    }

    private static boolean boolVal(Object value, boolean fallback) {
        return value instanceof Boolean b ? b : fallback;
    }

    private static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static void writeAtomically(Path target, byte[] bytes) throws IOException {
        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = target.resolveSibling(target.getFileName().toString() + ".tmp");
        try {
            Files.write(tmp, bytes);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
