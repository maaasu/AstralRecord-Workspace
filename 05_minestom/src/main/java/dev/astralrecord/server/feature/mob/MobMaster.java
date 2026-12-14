package dev.astralrecord.server.feature.mob;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minestom.server.entity.attribute.Attribute;
import dev.astralrecord.server.feature.challenge.ChallengeLoot;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.NormalAttack;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.master.RuntimeFilebaseCategory;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** 配信済みの配置・スポナー定義・Mobのレベルプロファイルを出現条件へ変換する。 */
final class MobMaster {
    private static final System.Logger LOG = System.getLogger(MobMaster.class.getName());
    private static final String SPAWNER_PATH = RuntimeFilebaseCategory.MOB_SPAWNER.directory() + "/";
    private static final int DAY_LENGTH = 24_000;
    private static final int NIGHT_START = 12_000;
    private static final int REVISION_ATTEMPTS = 3;
    private static final Gson GSON = new Gson();

    record Placement(String id, Instance instance, Pos origin, String template, Spawner spawner) {
        Placement(String id, Instance instance, Pos origin, Spawner spawner) {
            this(id, instance, origin, id, spawner);
        }

        boolean canRetainMobs(Placement next) {
            return id.equals(next.id) && instance == next.instance && origin.equals(next.origin)
                    && template.equals(next.template) && spawner.canRetainMobs(next.spawner);
        }
    }

    record Summary(String id, String name, boolean spawnable) {
        String combinedName() { return id + "（" + name + "）"; }
    }

    record Tool(Material material, String label, String region, double radius, int interval,
                List<String> targets, int siteLimit, int nearbyLimit, int playerLimit) {}

    record Snapshot(Map<String, Summary> mobs, Map<String, Tool> tools, List<Placement> locations, boolean awaitingLoot) {
        static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of(), List.of(), false);
    }

    record Spawner(double radius, Set<Block> ground, List<Candidate> candidates, List<Window> times,
                   int interval, double chance, int limit, int nearbyLimit, int typeLimit, int perPlayer) {
        List<Candidate> candidatesAt(long time, boolean overworld) {
            if (times.stream().noneMatch(window -> window.contains(time))) return List.of();
            TimeOfDay now = Math.floorMod(time, DAY_LENGTH) < NIGHT_START ? TimeOfDay.DAY : TimeOfDay.NIGHT;
            return candidates.stream().filter(entry -> !overworld || entry.time == TimeOfDay.ANY || entry.time == now).toList();
        }

        boolean canRetainMobs(Spawner next) {
            if (Double.compare(radius, next.radius) != 0 || !ground.equals(next.ground) || !times.equals(next.times)
                    || interval != next.interval || Double.compare(chance, next.chance) != 0 || limit != next.limit
                    || nearbyLimit != next.nearbyLimit || typeLimit != next.typeLimit || perPlayer != next.perPlayer
                    || candidates.size() != next.candidates.size()) return false;
            for (int i = 0; i < candidates.size(); i++) {
                var before = candidates.get(i);
                var after = next.candidates.get(i);
                if (before.weight != after.weight || before.time != after.time
                        || !before.field.canRetainMobs(after.field)) return false;
            }
            return true;
        }
    }

    enum TimeOfDay { ANY, DAY, NIGHT }

    record Window(long start, long end) {
        boolean contains(long time) {
            long now = Math.floorMod(time, DAY_LENGTH);
            return start <= end ? now >= start && now <= end : now >= start || now <= end;
        }
    }

    record Candidate(FieldDefinition field, int weight, TimeOfDay time) {
        Definition mob() { return field.mob(); }
    }

    record FieldDefinition(Definition mob, String category, long experience, JsonObject drops, FieldDrops loot,
                           String tableId, boolean awaitingLoot, MobEquipment equipment) {
        FieldDefinition(Definition mob, String category, long experience, JsonObject drops, FieldDrops loot,
                        String tableId, boolean awaitingLoot) {
            this(mob, category, experience, drops, loot, tableId, awaitingLoot, MobEquipment.EMPTY);
        }

        boolean canRetainMobs(FieldDefinition next) {
            if (!mob.equals(next.mob) || !category.equals(next.category) || experience != next.experience
                    || !equipment.equals(next.equipment)) return false;
            if (!awaitingLoot && !next.awaitingLoot) return loot.equals(next.loot);
            // 取得待ちの間は表の内容を比較できない。参照先と、表以外の解決済み報酬を照合する。
            return Objects.equals(tableId, next.tableId) && loot.items.equals(next.loot.items)
                    && loot.goldMin == next.loot.goldMin && loot.goldMax == next.loot.goldMax;
        }
    }

    record FieldDrops(List<ChallengeLoot.Entry> items, ChallengeLoot.Table table, long goldMin, long goldMax) {}

    record Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                      Behavior behavior, Offense offense, Map<String, Double> stats, String historyName,
                      MobBowSkill bow, MobHexSkill hex, MobEmberSkill ember, MobGroveSkill grove, MobWebSkill web,
                      JsonObject scriptParams) {
        Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                   Behavior behavior, Offense offense, Map<String, Double> stats, String historyName,
                   MobBowSkill bow, MobHexSkill hex, MobEmberSkill ember, MobGroveSkill grove, MobWebSkill web) {
            this(id, level, type, name, health, defense, behavior, offense, stats, historyName, bow, hex, ember, grove, web, new JsonObject());
        }
        Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                   Behavior behavior, Offense offense, Map<String, Double> stats, String historyName,
                   MobBowSkill bow, MobHexSkill hex, MobEmberSkill ember, MobGroveSkill grove) {
            this(id, level, type, name, health, defense, behavior, offense, stats, historyName, bow, hex, ember, grove, null, new JsonObject());
        }
        Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                   Behavior behavior, Offense offense, Map<String, Double> stats, String historyName,
                   MobBowSkill bow, MobHexSkill hex, MobEmberSkill ember) {
            this(id, level, type, name, health, defense, behavior, offense, stats, historyName, bow, hex, ember, null, null, new JsonObject());
        }
        Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                   Behavior behavior, Offense offense, Map<String, Double> stats, String historyName,
                   MobBowSkill bow, MobHexSkill hex) {
            this(id, level, type, name, health, defense, behavior, offense, stats, historyName, bow, hex, null, null, null, new JsonObject());
        }
        Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                   Behavior behavior, Offense offense, Map<String, Double> stats, String historyName, MobBowSkill bow) {
            this(id, level, type, name, health, defense, behavior, offense, stats, historyName, bow, null, null, null, null, new JsonObject());
        }
        Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                   Behavior behavior, Offense offense, Map<String, Double> stats, String historyName) {
            this(id, level, type, name, health, defense, behavior, offense, stats, historyName, null, null, null, null, null, new JsonObject());
        }
        Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                   Behavior behavior, Offense offense) {
            this(id, level, type, name, health, defense, behavior, offense, Map.of(),
                    LegacyComponentSerializer.legacyAmpersand().serialize(name));
        }
        Definition {
            scriptParams = scriptParams == null ? new JsonObject() : scriptParams.deepCopy();
        }
    }

    record Behavior(double aggro, double deaggro, double leash, boolean retaliateOnly, double speed,
                    double wanderRadius, double wanderSpeed) {
        Behavior(double aggro, double deaggro, double leash, boolean retaliateOnly, double speed) {
            this(aggro, deaggro, leash, retaliateOnly, speed, 0, 1);
        }
    }

    record Offense(NormalAttack.Kind kind, double power, double accuracy, double criticalRate, double criticalMultiplier,
                   double range, int interval, double preferredRange) {
        Offense(NormalAttack.Kind kind, double power, double accuracy, double criticalRate,
                double criticalMultiplier, double range, int interval) {
            this(kind, power, accuracy, criticalRate, criticalMultiplier, range, interval, range);
        }
    }

    private MobMaster() {}

    static Snapshot load(JsonArray placements, Function<String, Instance> worlds, MasterData.Source source)
            throws IOException {
        return consistentRead(source, () -> readPlacements(placements, worlds, source));
    }

    @FunctionalInterface
    private interface Read<T> { T get() throws IOException; }

    private static <T> T consistentRead(MasterData.Source source, Read<T> read) throws IOException {
        for (int attempt = 1; attempt <= REVISION_ATTEMPTS; attempt++) {
            String revision = revisionForAttempt(source, attempt);
            if (revision == null) continue;
            T result;
            try {
                result = read.get();
            } catch (IOException | RuntimeException failure) {
                if (revision.equals(revisionForAttempt(source, attempt))) throw failure;
                continue;
            }
            if (revision.equals(revisionForAttempt(source, attempt))) return result;
        }
        throw new IOException("読み込み中に Mob マスターの版が変わりました（" + REVISION_ATTEMPTS + " 回）");
    }

    private static String revisionForAttempt(MasterData.Source source, int attempt) throws IOException {
        try {
            return MasterData.seedRevision(source);
        } catch (IOException unavailable) {
            if (attempt == REVISION_ATTEMPTS) throw unavailable;
            return null;
        }
    }

    private static Snapshot readPlacements(JsonArray placements, Function<String, Instance> worlds, MasterData.Source source)
            throws IOException {
        var mobs = summaries(source);
        var filebase = spawnerFilebase(source);
        var tools = new LinkedHashMap<String, Tool>();
        for (var entry : filebase.entrySet()) {
            try {
                tools.put(entry.getKey(), tool(entry.getValue(), mobs));
            } catch (RuntimeException invalid) {
                throw new IOException("スポナー定義が不正です　" + entry.getKey(), invalid);
            }
        }
        var locations = new ArrayList<PlacementRow>();
        for (JsonElement row : placements) {
            var value = row.getAsJsonObject();
            if (!"spawner".equals(text(value, "kind", "spawner")) || !bool(value, "enabled", true)) continue;
            Instance instance = worlds.apply(text(value, "worldId", ""));
            if (instance == null) instance = worlds.apply(text(value, "worldName", ""));
            if (instance == null) continue;
            var position = new Pos(number(value, "x", 0), number(value, "y", 0), number(value, "z", 0));
            locations.add(new PlacementRow(text(value, "placementId", ""), text(value, "templateId", ""), instance, position));
        }
        Map<String, Map<Integer, FieldProfile>> profiles = new HashMap<>();
        Map<Target, FieldProfile> targets = new LinkedHashMap<>();
        for (String template : locations.stream().map(PlacementRow::template).distinct().toList()) {
            JsonObject definition = filebase.get(template);
            if (definition == null) throw new IOException("スポナーの定義がありません　" + template);
            try {
                for (JsonElement entry : array(definition, "spawnMobs")) {
                    Target target = target(entry.getAsJsonObject());
                    var levels = profiles.get(target.id());
                    if (levels == null) {
                        levels = fieldLevels(target.id(), source);
                        profiles.put(target.id(), levels);
                    }
                    targets.put(target, levels.getOrDefault(target.level(), levels.values().iterator().next()));
                }
            } catch (RuntimeException invalid) {
                throw new IOException("スポナーの定義が不正です　" + template, invalid);
            }
        }
        ChallengeLoot loot = null;
        boolean awaitingLoot = false;
        if (targets.values().stream().anyMatch(profile -> profile.tableId() != null)) {
            try {
                loot = ChallengeLoot.loadFieldTables(source);
            } catch (IOException unavailable) {
                awaitingLoot = true;
                LOG.log(System.Logger.Level.WARNING, "戦利品表を参照するスポナー候補の出現を保留します", unavailable);
            }
        }
        Map<Target, FieldDefinition> fields = new HashMap<>();
        for (var entry : targets.entrySet()) {
            var profile = entry.getValue();
            fields.put(entry.getKey(), profile.resolve(loot));
        }
        Map<String, Spawner> spawners = new HashMap<>();
        List<Placement> result = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (PlacementRow location : locations) {
            if (!seen.add(location.id())) throw new IOException("スポナー配置 ID が重複しています　" + location.id());
            Spawner spawner = spawners.get(location.template());
            if (spawner == null) {
                JsonObject definition = filebase.get(location.template());
                try {
                    spawner = spawner(definition, fields);
                } catch (RuntimeException invalid) {
                    throw new IOException("スポナーの定義が不正です　" + location.template(), invalid);
                }
                spawners.put(location.template(), spawner);
            }
            result.add(new Placement(location.id(), location.instance(), location.origin(), location.template(), spawner));
        }
        return new Snapshot(mobs, Collections.unmodifiableMap(tools), List.copyOf(result), awaitingLoot);
    }

    private record PlacementRow(String id, String template, Instance instance, Pos origin) {}

    private static Map<String, Summary> summaries(MasterData.Source source) throws IOException {
        Map<String, Summary> result = new TreeMap<>();
        for (JsonElement row : source.get("Mob").getAsJsonArray()) {
            JsonObject value = row.getAsJsonObject();
            String id = text(value, "id", "");
            if (!id.matches("[a-zA-Z0-9_-]+")) throw new IOException("Mob IDが不正です　" + id);
            String category = text(value, "category", "");
            boolean spawnable = "ENEMY".equalsIgnoreCase(category) || "BOSS".equalsIgnoreCase(category);
            var name = PlainTextComponentSerializer.plainText().serialize(displayName(value, id)).strip();
            if (result.putIfAbsent(id, new Summary(id, name, spawnable)) != null) {
                throw new IOException("Mob IDが重複しています　" + id);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, JsonObject> spawnerFilebase(MasterData.Source source) throws IOException {
        JsonObject snapshot = source.get("master-data/runtime-filebase").getAsJsonObject();
        if (number(snapshot, "schemaVersion", 0) != 1) throw new IOException("定義配信の版が一致しません");
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        var yaml = new Yaml(new SafeConstructor(options));
        Map<String, JsonObject> spawners = new TreeMap<>();
        for (JsonElement row : array(snapshot, "files")) {
            var file = row.getAsJsonObject();
            String path = text(file, "path", "");
            if (!path.startsWith(SPAWNER_PATH + "v1.") || !path.endsWith(".yml")) continue;
            JsonObject master;
            try {
                master = GSON.toJsonTree(yaml.load(text(file, "content", ""))).getAsJsonObject();
            } catch (RuntimeException invalid) {
                throw new IOException("スポナー定義を読み込めません　" + path, invalid);
            }
            String id = text(master, "id", "");
            if (number(master, "schemaVersion", 0) != 1 || !"MOB_SPAWNER".equals(text(master, "type", "MOB_SPAWNER"))
                    || !path.equals(SPAWNER_PATH + "v1." + id + ".yml")
                    || spawners.putIfAbsent(id, master) != null) {
                throw new IOException("スポナー定義の版・種別・IDを確認してください　" + path);
            }
        }
        return spawners;
    }

    private static Tool tool(JsonObject row, Map<String, Summary> mobs) {
        String materialKey = registryKey(text(row, "itemMaterial", "SPAWNER"));
        Material material = Material.fromKey(materialKey);
        if (material == null || material.block() == null) throw new IllegalArgumentException("表示ブロックが不正です");
        List<String> names = new ArrayList<>();
        List<String> targets = new ArrayList<>();
        for (JsonElement entry : array(row, "spawnMobs")) {
            var value = entry.getAsJsonObject();
            var id = mobReference(value);
            var summary = mobs.get(id);
            String name = summary == null ? id : summary.name();
            names.add(name);
            int level = (int) number(value, "level", 0);
            String time = switch (text(value, "timeOfDay", "ANY").toUpperCase(Locale.ROOT)) {
                case "DAY" -> "昼";
                case "NIGHT" -> "夜";
                default -> "終日";
            };
            targets.add(name + (level > 0 ? " Lv." + level : "") + "　"
                    + time + "　重み " + (int) number(value, "weight", 1));
        }
        var limits = object(row, "spawnLimit");
        return new Tool(material, String.join("、", names.stream().distinct().toList()), text(row, "region", ""),
                number(row, "radiusMeters", 16), (int) number(row, "spawnIntervalTicks", 100), List.copyOf(targets),
                (int) number(limits, "maxAlivePerSpawner", 8), (int) number(limits, "maxNearbyMobs", 18),
                (int) number(limits, "spawnPerPlayer", 1));
    }

    private record Target(String id, int level) {}

    private static Target target(JsonObject row) {
        return new Target(mobReference(row), (int) number(row, "level", 0));
    }

    private static Spawner spawner(JsonObject row, Map<Target, FieldDefinition> fields) {
        Set<Block> ground = array(row, "spawnGroundMaterials").asList().stream()
                .map(value -> Block.fromKey(registryKey(value.getAsString()))).map(Objects::requireNonNull)
                .collect(Collectors.toUnmodifiableSet());
        List<Window> times = array(row, "spawnTimes").asList().stream().map(JsonElement::getAsJsonObject)
                .map(time -> new Window(Math.floorMod((long) number(time, "startTick", 0), DAY_LENGTH),
                        Math.floorMod((long) number(time, "endTick", DAY_LENGTH - 1), DAY_LENGTH))).toList();
        if (times.isEmpty()) times = List.of(new Window(0, DAY_LENGTH - 1));
        var candidates = new ArrayList<Candidate>();
        for (JsonElement entry : array(row, "spawnMobs")) {
            JsonObject value = entry.getAsJsonObject();
            FieldDefinition field = fields.get(target(value));
            candidates.add(new Candidate(field, Math.max(1, (int) number(value, "weight", 1)),
                    TimeOfDay.valueOf(text(value, "timeOfDay", "ANY").toUpperCase(Locale.ROOT))));
        }
        JsonObject limits = object(row, "spawnLimit");
        int limit = Math.max(1, (int) number(limits, "maxAlivePerSpawner", 8));
        return new Spawner(Math.max(1d, number(row, "radiusMeters", 16)), ground, List.copyOf(candidates), times,
                Math.max(20, (int) number(row, "spawnIntervalTicks", 100)),
                Math.clamp(number(row, "spawnChancePercent", 100), 0, 100), limit,
                Math.max(limit, (int) number(limits, "maxNearbyMobs", 18)),
                Math.max(0, (int) number(limits, "maxAlivePerMob", 0)),
                Math.max(1, (int) number(limits, "spawnPerPlayer", 1)));
    }

    record ChallengeDefinition(Definition mob, JsonObject source) {
        double scale() {
            if (source.get("variant") instanceof JsonObject variant && variant.get("scale") instanceof JsonPrimitive scale) {
                double value = scale.getAsDouble();
                if (Double.isFinite(value) && value > 0)
                    return Math.clamp(value, Attribute.SCALE.minValue(), Attribute.SCALE.maxValue());
            }
            return 1;
        }
    }

    static ChallengeDefinition challenge(JsonObject root, int level) throws IOException {
        String id = text(root, "id", "");
        var definitions = levels(id, root, (definition, source) -> definition);
        var definition = definitions.getOrDefault(level, definitions.values().iterator().next());
        JsonObject source = root;
        for (JsonElement row : array(root, "levels")) {
            if (row instanceof JsonObject profile && number(profile, "level", 0) == definition.level()) {
                source = merge(root, profile);
                break;
            }
        }
        if (definition.offense().interval() <= 0 && definition.offense().power() > 0) {
            var offense = definition.offense();
            definition = new Definition(id, definition.level(), definition.type(), definition.name(), definition.health(),
                    definition.defense(), definition.behavior(), new Offense(offense.kind(), offense.power(),
                            offense.accuracy(), offense.criticalRate(), offense.criticalMultiplier(), offense.range(), 24,
                            offense.preferredRange()), definition.stats(), definition.historyName());
        }
        return new ChallengeDefinition(definition, source);
    }

    private static String mobReference(JsonObject entry) {
        JsonElement raw = entry.get("mobId");
        String id = (raw instanceof JsonObject reference ? text(reference, "ref", "")
                : text(entry, "mobId", "")).replaceFirst("^mob:", "");
        if (!id.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException("Mob IDが不正です　" + id);
        return id;
    }

    static FieldDefinition lowestLevel(String id, MasterData.Source source) throws IOException {
        return consistentRead(source, () -> {
            var profile = fieldLevels(id, source).values().iterator().next();
            return profile.resolve(profile.tableId() == null ? null : ChallengeLoot.loadFieldTables(source));
        });
    }

    private static Map<Integer, FieldProfile> fieldLevels(String id, MasterData.Source source) throws IOException {
        return levels(id, source.get("Mob/" + id).getAsJsonObject(), FieldProfile::parse);
    }

    private record FieldProfile(Definition mob, String category, JsonObject drops, String tableId,
                                MobEquipment equipment) {
        static FieldProfile parse(Definition mob, JsonObject source) {
            JsonObject drops = object(source, "drops").deepCopy();
            String table = null;
            try {
                table = ChallengeLoot.tableId(drops);
            } catch (IllegalArgumentException invalid) {
                LOG.log(System.Logger.Level.WARNING, "Mob {0} Lv.{1} の戦利品表の参照が不正です　{2}",
                        mob.id(), mob.level(), drops.get("lootTable"));
            }
            return new FieldProfile(mob, text(source, "category", "ENEMY"), drops, table, MobEquipment.from(source));
        }

        FieldDefinition resolve(ChallengeLoot loot) {
            String owner = mob.id() + " Lv." + mob.level();
            boolean awaitingLoot = tableId != null && loot == null;
            var table = tableId == null || awaitingLoot ? null : loot.fieldTable(tableId);
            if (tableId != null && !awaitingLoot && table == null) {
                LOG.log(System.Logger.Level.WARNING, "Mob {0} のルートテーブルが未定義です　{1}", owner, tableId);
            }
            long experience = 0, min = 0, max = 0;
            if (drops.has("exp")) {
                try {
                    experience = rewardAmount(drops.get("exp"));
                } catch (IllegalArgumentException | ArithmeticException invalid) {
                    LOG.log(System.Logger.Level.WARNING, "Mob {0} の経験値が不正です　{1}", owner, drops.get("exp"));
                }
            }
            var moneyValue = drops.get("money");
            // APIは未設定を省略ではなく明示的なJSON nullとして返す。
            if (moneyValue != null && !moneyValue.isJsonNull()) {
                try {
                    JsonObject money = object(drops, "money");
                    long first = rewardAmount(money.get("min"));
                    long last = rewardAmount(money.get("max"));
                    min = Math.min(first, last);
                    max = Math.max(first, last);
                } catch (IllegalArgumentException | ArithmeticException invalid) {
                    LOG.log(System.Logger.Level.WARNING, "Mob {0} のゴールド範囲が不正です　{1}", owner, drops.get("money"));
                }
            }
            return new FieldDefinition(mob, category, experience, drops,
                    new FieldDrops(ChallengeLoot.fieldItems(drops, owner), table, min, max), tableId, awaitingLoot, equipment);
        }
    }

    private static long rewardAmount(JsonElement value) {
        if (!(value instanceof JsonPrimitive number) || number.isBoolean()) throw new IllegalArgumentException();
        long amount = number.getAsBigDecimal().longValueExact();
        if (amount < 0) throw new IllegalArgumentException();
        return amount;
    }

    private static <T> Map<Integer, T> levels(String id, JsonObject root, BiFunction<Definition, JsonObject, T> create)
            throws IOException {
        String category = text(root, "category", "");
        if (!id.equals(text(root, "id", "")) ||
                !("ENEMY".equalsIgnoreCase(category) || "BOSS".equalsIgnoreCase(category))) {
            throw new IOException("戦闘MobのIDまたは種別が一致しません　" + id);
        }
        String type = text(root, "entityType", "");
        EntityType entityType = "PLAYER".equalsIgnoreCase(type) ? EntityType.ZOMBIE : EntityType.fromKey(registryKey(type));
        if (entityType == null) throw new IOException("Mobの種類を読み込めません　" + id + " " + type);
        var levels = new TreeMap<Integer, T>();
        for (JsonElement entry : array(root, "levels")) {
            var profile = entry.getAsJsonObject();
            int level = (int) number(profile, "level", 0);
            if (level > 0 && !levels.containsKey(level)) {
                JsonObject merged = merge(root, profile);
                levels.put(level, create.apply(definition(id, level, entityType, merged), merged));
            }
        }
        if (levels.isEmpty()) {
            int level = Math.max(1, (int) number(root, "level", 1));
            levels.put(level, create.apply(definition(id, level, entityType, root), root));
        }
        return new LinkedHashMap<>(levels);
    }

    private static Definition definition(String id, int level, EntityType type, JsonObject row) {
        Component name = displayName(row, id);
        Map<String, Double> stats = new HashMap<>();
        for (JsonElement entry : array(row, "baseStats")) {
            var value = entry.getAsJsonObject();
            stats.put(text(value, "status", "").toUpperCase(Locale.ROOT), number(value, "value", 0));
        }
        var defense = new CombatDefense(stats.getOrDefault("EVASION", 0d), stats.getOrDefault("DEFENSE", 0d),
                stats.getOrDefault("MELEE_DEFENSE", 0d), stats.getOrDefault("RANGED_DEFENSE", 0d),
                stats.getOrDefault("MAGIC_DEFENSE", 0d));
        JsonObject ai = object(row, "ai");
        JsonObject targeting = object(ai, "targeting");
        double aggro = Math.max(0, number(targeting, "aggroRange", 0));
        JsonObject idle = object(ai, "idle");
        double wanderRadius = "WANDER".equalsIgnoreCase(text(idle, "behavior", ""))
                ? Math.max(0, number(idle, "wanderRadius", 10)) : 0;
        var behavior = new Behavior(aggro, Math.max(aggro, number(targeting, "deaggroRange", aggro)),
                Math.max(aggro, number(targeting, "leashRange", 30)),
                bool(targeting, "retaliateOnly", false), Math.max(0, stats.getOrDefault("MOVEMENT_SPEED", 100d)),
                wanderRadius, Math.max(0, number(idle, "speed", 1)));
        JsonObject combat = object(ai, "combat");
        JsonObject attack = object(combat, "normalAttack");
        var kind = switch (text(combat, "style", "").toUpperCase(Locale.ROOT)) {
            case "RANGED" -> NormalAttack.Kind.RANGED;
            case "MAGIC" -> NormalAttack.Kind.MAGIC;
            default -> NormalAttack.Kind.MELEE;
        };
        double accuracy = stats.getOrDefault("ACCURACY", 0d);
        double criticalDamage = stats.getOrDefault("CRITICAL_DAMAGE", 150d);
        var offense = new Offense(kind, stats.getOrDefault("ATTACK", 0d) + stats.getOrDefault(kind.name() + "_ATTACK", 0d),
                accuracy > 0d ? accuracy : 95d, Math.clamp(stats.getOrDefault("CRITICAL_RATE", 0d), 0, 100),
                criticalDamage > 0d ? criticalDamage / 100 : 1.5d,
                number(attack, "range", number(combat, "preferredRange", 1)),
                (int) number(attack, "intervalTicks", number(combat, "attackIntervalTicks", 0)),
                Math.max(0, number(combat, "preferredRange", 1)));
        JsonObject scriptParams = new JsonObject();
        if (row.get("scriptParams") instanceof JsonObject sp) scriptParams = sp.deepCopy();
        else if (row.get("params") instanceof JsonObject p) scriptParams = p.deepCopy();
        return new Definition(id, level, type, name, Math.max(1d, stats.getOrDefault("MAX_HEALTH", 20d)),
                defense, behavior, offense, Map.copyOf(stats), text(row, "name", id), MobBowSkill.from(combat), MobHexSkill.from(combat),
                MobEmberSkill.from(combat), MobGroveSkill.from(combat), MobWebSkill.from(combat), scriptParams);
    }

    private static Component displayName(JsonObject row, String id) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(text(row, "name", id).replace('§', '&'));
    }

    private static JsonObject merge(JsonObject base, JsonObject override) {
        JsonObject target = base.deepCopy();
        override.entrySet().forEach(entry -> {
            JsonElement old = target.get(entry.getKey());
            JsonElement added = entry.getValue();
            target.add(entry.getKey(), old instanceof JsonObject oldObject && added instanceof JsonObject newObject
                    ? merge(oldObject, newObject) : added.deepCopy());
        });
        return target;
    }

    private static String registryKey(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return key.contains(":") ? key : "minecraft:" + key;
    }

    private static JsonObject object(JsonObject row, String key) {
        return row.get(key) instanceof JsonObject value ? value : new JsonObject();
    }

    private static JsonArray array(JsonObject row, String key) {
        return row.get(key) instanceof JsonArray value ? value : new JsonArray();
    }

    private static String text(JsonObject row, String key, String fallback) {
        return row.get(key) instanceof JsonPrimitive value ? value.getAsString() : fallback;
    }

    private static double number(JsonObject row, String key, double fallback) {
        if (!(row.get(key) instanceof JsonPrimitive value)) return fallback;
        double result = value.getAsDouble();
        if (!Double.isFinite(result)) throw new IllegalArgumentException("有限の数値が必要です　" + key);
        return result;
    }

    private static boolean bool(JsonObject row, String key, boolean fallback) {
        return row.get(key) instanceof JsonPrimitive value ? value.getAsBoolean() : fallback;
    }
}
