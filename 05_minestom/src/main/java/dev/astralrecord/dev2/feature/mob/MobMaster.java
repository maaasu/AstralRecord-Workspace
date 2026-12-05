package dev.astralrecord.dev2.feature.mob;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.infrastructure.master.RuntimeFilebaseCategory;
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
    private static final Gson GSON = new Gson();

    record Placement(String id, Instance instance, Pos origin, String template, Spawner spawner) {
        Placement(String id, Instance instance, Pos origin, Spawner spawner) {
            this(id, instance, origin, id, spawner);
        }
    }

    record Summary(String id, String name, boolean spawnable) {
        String combinedName() { return id + "（" + name + "）"; }
    }

    record Tool(Material material, String label, String region, double radius, int interval,
                List<String> targets, int siteLimit, int nearbyLimit, int playerLimit) {}

    record Snapshot(Map<String, Summary> mobs, Map<String, Tool> tools, List<Placement> locations) {
        static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of(), List.of());
    }

    record Spawner(double radius, Set<Block> ground, List<Candidate> candidates, List<Window> times,
                   int interval, double chance, int limit, int nearbyLimit, int typeLimit, int perPlayer) {
        List<Candidate> candidatesAt(long time, boolean overworld) {
            if (times.stream().noneMatch(window -> window.contains(time))) return List.of();
            TimeOfDay now = Math.floorMod(time, DAY_LENGTH) < NIGHT_START ? TimeOfDay.DAY : TimeOfDay.NIGHT;
            return candidates.stream().filter(entry -> !overworld || entry.time == TimeOfDay.ANY || entry.time == now).toList();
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

    record FieldDefinition(Definition mob, String category, long experience, JsonObject drops, ChallengeLoot loot) {}

    record Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                      Behavior behavior, Offense offense, Map<String, Double> stats, String historyName) {
        Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                   Behavior behavior, Offense offense) {
            this(id, level, type, name, health, defense, behavior, offense, Map.of(),
                    LegacyComponentSerializer.legacyAmpersand().serialize(name));
        }
    }

    record Behavior(double aggro, double deaggro, double leash, boolean retaliateOnly, double speed,
                    double wanderRadius, double wanderSpeed) {
        Behavior(double aggro, double deaggro, double leash, boolean retaliateOnly, double speed) {
            this(aggro, deaggro, leash, retaliateOnly, speed, 0, 1);
        }
    }

    record Offense(NormalAttack.Kind kind, double power, double accuracy, double criticalRate, double criticalMultiplier,
                   double range, int interval) {}

    private MobMaster() {}

    static Snapshot load(JsonArray placements, Function<String, Instance> worlds, MasterData.Source source)
            throws IOException {
        var mobs = summaries(source);
        var filebase = spawnerFilebase(source);
        var loot = ChallengeLoot.load(source);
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
        Map<String, Spawner> spawners = new HashMap<>();
        Map<String, Map<Integer, FieldDefinition>> profiles = new HashMap<>();
        List<Placement> result = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (PlacementRow location : locations) {
            if (!seen.add(location.id())) throw new IOException("スポナー配置 ID が重複しています　" + location.id());
            Spawner spawner = spawners.get(location.template());
            if (spawner == null) {
                JsonObject definition = filebase.get(location.template());
                if (definition == null) throw new IOException("スポナーの定義がありません　" + location.template());
                try {
                    spawner = spawner(definition, source, profiles, loot);
                } catch (RuntimeException invalid) {
                    throw new IOException("スポナーの定義が不正です　" + location.template(), invalid);
                }
                spawners.put(location.template(), spawner);
            }
            result.add(new Placement(location.id(), location.instance(), location.origin(), location.template(), spawner));
        }
        return new Snapshot(mobs, Collections.unmodifiableMap(tools), List.copyOf(result));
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

    private static Spawner spawner(JsonObject row, MasterData.Source source,
                                   Map<String, Map<Integer, FieldDefinition>> mobs, ChallengeLoot loot) throws IOException {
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
            String id = mobReference(value);
            Map<Integer, FieldDefinition> levels = mobs.get(id);
            if (levels == null) {
                levels = fieldLevels(id, source, loot);
                mobs.put(id, levels);
            }
            int level = (int) number(value, "level", 0);
            FieldDefinition field = levels.getOrDefault(level, levels.values().iterator().next());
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

    record ChallengeDefinition(Definition mob, JsonObject source) {}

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
                            offense.accuracy(), offense.criticalRate(), offense.criticalMultiplier(), offense.range(), 24),
                    Map.of(), definition.historyName());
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
        return fieldLevels(id, source, ChallengeLoot.load(source)).values().iterator().next();
    }

    private static Map<Integer, FieldDefinition> fieldLevels(String id, MasterData.Source source, ChallengeLoot loot)
            throws IOException {
        return levels(id, source.get("Mob/" + id).getAsJsonObject(), (definition, profile) -> field(definition, profile, loot));
    }

    private static FieldDefinition field(Definition definition, JsonObject source, ChallengeLoot loot) {
        JsonObject drops = object(source, "drops").deepCopy();
        long experience = drops.get("exp") instanceof JsonPrimitive exp ? Math.max(0, exp.getAsLong()) : 0;
        String missingTable = loot.missingTable(drops);
        if (missingTable != null) {
            LOG.log(System.Logger.Level.WARNING, "Mob {0} Lv.{1} のルートテーブルが未定義です　{2}",
                    definition.id(), definition.level(), missingTable);
        }
        return new FieldDefinition(definition, text(source, "category", "ENEMY"), experience, drops, loot);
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
                (int) number(attack, "intervalTicks", number(combat, "attackIntervalTicks", 0)));
        return new Definition(id, level, type, name, Math.max(1d, stats.getOrDefault("MAX_HEALTH", 20d)),
                defense, behavior, offense, Map.copyOf(stats), text(row, "name", id));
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
