package dev.astralrecord.dev2.feature.mob;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** 配信済みの配置・スポナー定義・Mobのレベルプロファイルを出現条件へ変換する。 */
final class MobMaster {
    private static final String SPAWNER_PATH = "41.features.mob.spawner/";
    private static final int DAY_LENGTH = 24_000;
    private static final int NIGHT_START = 12_000;
    private static final Gson GSON = new Gson();

    record Placement(String id, Instance instance, Pos origin, Spawner spawner) {}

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

    record Candidate(Definition mob, int weight, TimeOfDay time) {}

    record Definition(String id, int level, EntityType type, Component name, double health, CombatDefense defense,
                      Behavior behavior, Offense offense) {}

    record Behavior(double aggro, double deaggro, double leash, boolean retaliateOnly, double speed) {}

    record Offense(NormalAttack.Kind kind, double power, double accuracy, double criticalRate, double criticalMultiplier,
                   double range, int interval) {}

    private MobMaster() {}

    static List<Placement> load(JsonArray placements, Function<String, Instance> worlds, MasterData.Source source)
            throws IOException {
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
        if (locations.isEmpty()) return List.of();

        Set<String> requested = locations.stream().map(PlacementRow::template).collect(Collectors.toSet());
        Map<String, JsonObject> filebase = spawnerFilebase(source, requested);
        Map<String, Spawner> spawners = new HashMap<>();
        Map<String, Map<Integer, Definition>> mobs = new HashMap<>();
        List<Placement> result = new ArrayList<>();
        for (PlacementRow location : locations) {
            Spawner spawner = spawners.get(location.template());
            if (spawner == null) {
                JsonObject definition = filebase.get(location.template());
                if (definition == null) throw new IOException("スポナーの定義がありません　" + location.template());
                try {
                    spawner = spawner(definition, source, mobs);
                } catch (RuntimeException invalid) {
                    throw new IOException("スポナーの定義が不正です　" + location.template(), invalid);
                }
                spawners.put(location.template(), spawner);
            }
            result.add(new Placement(location.id(), location.instance(), location.origin(), spawner));
        }
        return List.copyOf(result);
    }

    private record PlacementRow(String id, String template, Instance instance, Pos origin) {}

    private static Map<String, JsonObject> spawnerFilebase(MasterData.Source source, Set<String> requested)
            throws IOException {
        JsonObject snapshot = source.get("master-data/runtime-filebase").getAsJsonObject();
        if (number(snapshot, "schemaVersion", 0) != 1) throw new IOException("定義配信の版が一致しません");
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        var yaml = new Yaml(new SafeConstructor(options));
        Set<String> paths = requested.stream().map(id -> SPAWNER_PATH + "v1." + id + ".yml").collect(Collectors.toSet());
        Map<String, JsonObject> spawners = new HashMap<>();
        for (JsonElement row : array(snapshot, "files")) {
            var file = row.getAsJsonObject();
            String path = text(file, "path", "");
            if (!paths.contains(path)) continue;
            JsonObject master;
            try {
                master = GSON.toJsonTree(yaml.load(text(file, "content", ""))).getAsJsonObject();
            } catch (RuntimeException invalid) {
                throw new IOException("スポナー定義を読み込めません　" + path, invalid);
            }
            String id = text(master, "id", "");
            if (!requested.contains(id)) continue;
            if (number(master, "schemaVersion", 0) != 1 || !"MOB_SPAWNER".equals(text(master, "type", "MOB_SPAWNER"))
                    || spawners.putIfAbsent(id, master) != null) {
                throw new IOException("スポナー定義の版・種別・IDを確認してください　" + path);
            }
        }
        return spawners;
    }

    private static Spawner spawner(JsonObject row, MasterData.Source source, Map<String, Map<Integer, Definition>> mobs)
            throws IOException {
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
            JsonElement raw = value.get("mobId");
            String id = (raw.isJsonObject() ? text(raw.getAsJsonObject(), "ref", "") : raw.getAsString())
                    .replaceFirst("^mob:", "");
            if (!id.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException("Mob IDが不正です　" + id);
            Map<Integer, Definition> levels = mobs.get(id);
            if (levels == null) {
                levels = levels(id, source.get("Mob/" + id).getAsJsonObject());
                mobs.put(id, levels);
            }
            int level = (int) number(value, "level", 0);
            Definition mob = levels.get(level);
            if (mob == null) mob = levels.values().iterator().next();
            candidates.add(new Candidate(mob, Math.max(1, (int) number(value, "weight", 1)),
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
        var definitions = levels(id, root);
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
                            offense.accuracy(), offense.criticalRate(), offense.criticalMultiplier(), offense.range(), 24));
        }
        return new ChallengeDefinition(definition, source);
    }

    private static Map<Integer, Definition> levels(String id, JsonObject root) throws IOException {
        if (!id.equals(text(root, "id", "")) || "NPC".equals(text(root, "category", ""))) {
            throw new IOException("戦闘MobのIDまたは種別が一致しません　" + id);
        }
        String type = text(root, "entityType", "");
        EntityType entityType = "PLAYER".equalsIgnoreCase(type) ? EntityType.ZOMBIE : EntityType.fromKey(registryKey(type));
        if (entityType == null) throw new IOException("Mobの種類を読み込めません　" + id + " " + type);
        var levels = new TreeMap<Integer, Definition>();
        for (JsonElement entry : array(root, "levels")) {
            var profile = entry.getAsJsonObject();
            int level = (int) number(profile, "level", 0);
            if (level > 0 && !levels.containsKey(level)) levels.put(level, definition(id, level, entityType, merge(root, profile)));
        }
        if (levels.isEmpty()) {
            int level = Math.max(1, (int) number(root, "level", 1));
            levels.put(level, definition(id, level, entityType, root));
        }
        return new LinkedHashMap<>(levels);
    }

    private static Definition definition(String id, int level, EntityType type, JsonObject row) {
        Component name = LegacyComponentSerializer.legacyAmpersand().deserialize(text(row, "name", id).replace('§', '&'));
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
        var behavior = new Behavior(aggro, Math.max(aggro, number(targeting, "deaggroRange", aggro)),
                Math.max(aggro, number(targeting, "leashRange", 30)),
                bool(targeting, "retaliateOnly", false), Math.max(0, stats.getOrDefault("MOVEMENT_SPEED", 100d)));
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
                defense, behavior, offense);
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
