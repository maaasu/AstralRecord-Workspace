package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.infrastructure.master.RuntimeFilebaseCategory;
import net.minestom.server.coordinate.Pos;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static dev.astralrecord.dev2.feature.challenge.ChallengeMasterValues.*;

/** 1回の読み込みで確定した挑戦用マスター。進行中の挑戦は取得した版を保持する。 */
public final class ChallengeCatalog {
    public record Entrance(String world, Pos position, double radius) {}

    public record Definition(ChallengeType type, String id, String name, Entrance entrance, String fieldWorld,
                             Pos playerSpawn, Pos bossSpawn, int minimumPlayers, int maximumPlayers,
                             int timeLimitSeconds, int deathLimit, int reviveDelaySeconds, int recommendedLevel,
                             JsonObject raw) {
        public Definition {
            raw = raw.deepCopy();
        }

        @Override
        public JsonObject raw() {
            return raw.deepCopy();
        }
    }

    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private static final String DUNGEON_FOLDER = RuntimeFilebaseCategory.DUNGEON.directory() + "/";
    private final Map<ChallengeType, Map<String, Definition>> definitions;
    private final Map<String, JsonObject> mobs;
    private final Set<String> defenseIds;
    private final ChallengeLoot loot;

    private ChallengeCatalog(Map<ChallengeType, Map<String, Definition>> definitions, Map<String, JsonObject> mobs,
                             Set<String> defenseIds, ChallengeLoot loot) {
        this.definitions = Map.copyOf(definitions);
        this.mobs = Map.copyOf(mobs);
        this.defenseIds = Set.copyOf(defenseIds);
        this.loot = loot;
    }

    public static ChallengeCatalog empty() {
        return new ChallengeCatalog(Map.of(), Map.of(), Set.of(), new ChallengeLoot(Map.of()));
    }

    public static ChallengeCatalog load(AstralApi api) throws IOException {
        return load(api, null);
    }

    public static ChallengeCatalog load(AstralApi api, String expectedRevision) throws IOException {
        return load(api::readMaster, expectedRevision);
    }

    static ChallengeCatalog load(MasterData.Source source, String expectedRevision) throws IOException {
        try {
            String revision = seedRevision(source);
            if (expectedRevision != null && !expectedRevision.equals(revision)) {
                throw new IOException("挑戦マスターと共有マスターの版が一致しません");
            }

            Map<String, Definition> dungeons = loadDungeons(source);
            Map<String, JsonObject> mobs = new LinkedHashMap<>();
            Map<String, Definition> bosses = new LinkedHashMap<>();
            for (JsonElement summary : source.get("Mob?category=BOSS").getAsJsonArray()) {
                String id = ref(summary.getAsJsonObject().get("id"), "mob");
                if (mobs.containsKey(id)) throw new IllegalArgumentException("ボスIDが重複しています: " + id);
                JsonObject mob = loadMob(source, mobs, id, "BOSS");
                if (value(mob, "challenge") != null) bosses.put(id, boss(mob));
            }
            for (Definition dungeon : dungeons.values()) {
                JsonObject encounter = object(dungeon.raw, "encounter");
                loadMob(source, mobs, ref(encounter.get("bossMobId"), "mob"), "BOSS");
                for (JsonElement entry : array(encounter, "normalMobPool")) {
                    loadMob(source, mobs, ref(entry.getAsJsonObject().get("mobId"), "mob"), "ENEMY");
                }
            }

            Set<String> defenseIds = new LinkedHashSet<>();
            for (JsonElement summary : source.get("Mob?category=ENEMY").getAsJsonArray()) {
                JsonObject enemy = summary.getAsJsonObject();
                if (!defenseEligible(enemy)) continue;
                String id = ref(enemy.get("id"), "mob");
                if (!defenseEligible(loadMob(source, mobs, id, "ENEMY")) || !defenseIds.add(id)) {
                    throw new IllegalArgumentException("防衛戦の敵候補が一致しません: " + id);
                }
            }

            ChallengeLoot loot = loadLoot(source);
            for (JsonObject mob : mobs.values()) {
                loot.validate(object(mob, "drops"));
                for (JsonElement level : array(mob, "levels")) {
                    loot.validate(object(level.getAsJsonObject(), "drops"));
                }
            }
            for (Definition dungeon : dungeons.values()) loot.validate(object(dungeon.raw, "clearRewards"));

            if (!revision.equals(seedRevision(source))) {
                throw new IOException("読み込み中に挑戦マスターの版が変わりました");
            }
            var definitions = new EnumMap<ChallengeType, Map<String, Definition>>(ChallengeType.class);
            definitions.put(ChallengeType.BOSS, Map.copyOf(bosses));
            definitions.put(ChallengeType.DUNGEON, Map.copyOf(dungeons));
            return new ChallengeCatalog(definitions, mobs, defenseIds, loot);
        } catch (RuntimeException invalid) {
            throw new IOException("挑戦マスターの形式が不正です: " + invalid.getMessage(), invalid);
        }
    }

    public Optional<Definition> find(ChallengeType type, String id) {
        return Optional.ofNullable(definitions.getOrDefault(type, Map.of()).get(id));
    }

    public List<Definition> definitions(ChallengeType type) {
        return definitions.getOrDefault(type, Map.of()).values().stream()
                .sorted(java.util.Comparator.comparing(Definition::id)).toList();
    }

    public Optional<JsonObject> mob(String id) {
        return Optional.ofNullable(mobs.get(id)).map(JsonObject::deepCopy);
    }

    public List<JsonObject> defenseMobs() {
        return defenseIds.stream().sorted().map(id -> mobs.get(id).deepCopy()).toList();
    }

    public List<ChallengeLoot.Reward> roll(JsonObject drops, RandomGenerator random) {
        return roll(drops, 0, 100, random);
    }

    public List<ChallengeLoot.Reward> roll(JsonObject drops, double luck, double dropRatePercent, RandomGenerator random) {
        return loot.roll(drops == null ? new JsonObject() : drops, luck, dropRatePercent, random);
    }

    /** 戦利品表を参照せず、直接指定されたアイテムだけを抽選する。 */
    public List<ChallengeLoot.Reward> rollDirect(JsonObject drops, double luck, double dropRatePercent, RandomGenerator random) {
        return loot.rollDirect(drops == null ? new JsonObject() : drops, luck, dropRatePercent, random);
    }

    public List<ChallengeLoot.Reward> rewardsFor(Definition definition, RandomGenerator random) {
        return rewardsFor(definition, 0, 100, random);
    }

    public List<ChallengeLoot.Reward> rewardsFor(Definition definition, double luck, double dropRatePercent,
                                                  RandomGenerator random) {
        return switch (definition.type()) {
            case BOSS -> roll(object(definition.raw, "drops"), luck, dropRatePercent, random);
            case DUNGEON -> roll(object(definition.raw, "clearRewards"), luck, dropRatePercent, random);
            case DEFENSE -> List.of();
        };
    }

    private static String seedRevision(MasterData.Source source) throws IOException {
        JsonObject health = source.get("master-data/health").getAsJsonObject();
        if (!"SUCCEEDED".equals(text(health, "lastSeedRunStatus")) || value(health, "lastSucceededAt") == null) {
            throw new IOException("挑戦マスターの成功済みマスター版を確認できません");
        }
        return UUID.fromString(text(health, "lastSeedRunId")).toString();
    }

    private static Map<String, Definition> loadDungeons(MasterData.Source source) throws IOException {
        JsonObject runtime = source.get("master-data/runtime-filebase").getAsJsonObject();
        requireV1(runtime);
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        Yaml yaml = new Yaml(new SafeConstructor(options));
        Map<String, Definition> result = new LinkedHashMap<>();
        Set<String> paths = new LinkedHashSet<>();
        for (JsonElement entry : runtime.getAsJsonArray("files")) {
            JsonObject file = entry.getAsJsonObject();
            String path = text(file, "path");
            if (!path.startsWith(DUNGEON_FOLDER) || !path.endsWith(".yml") || path.endsWith("定義.yml")
                    || path.indexOf('/', DUNGEON_FOLDER.length()) >= 0) continue;
            try {
                if (!paths.add(path)) throw new IllegalArgumentException("同じパスのダンジョンが重複しています");
                JsonObject raw = GSON.toJsonTree(yaml.load(text(file, "content"))).getAsJsonObject();
                requireV1(raw);
                var dungeon = dungeon(raw);
                if (result.putIfAbsent(dungeon.id(), dungeon) != null) {
                    throw new IllegalArgumentException("ダンジョンIDが重複しています: " + dungeon.id());
                }
            } catch (RuntimeException invalid) {
                throw new IOException("ダンジョンマスターが不正です: " + path + " (" + invalid.getMessage() + ")", invalid);
            }
        }
        return result;
    }

    private static JsonObject loadMob(MasterData.Source source, Map<String, JsonObject> mobs,
                                      String id, String category) throws IOException {
        JsonObject mob = mobs.get(id);
        if (mob == null) {
            mob = source.get("Mob/" + id).getAsJsonObject();
            requireV1(mob);
            if (!id.equals(text(mob, "id")) || !"MOB".equals(text(mob, "type"))) {
                throw new IllegalArgumentException("Mob の識別子または種別が不一致です: " + id);
            }
            text(mob, "entityType");
            mobs.put(id, mob.deepCopy());
        }
        if (!category.equals(text(mob, "category"))) {
            throw new IllegalArgumentException("Mob のカテゴリが不一致です: " + id + " (" + category + ")");
        }
        return mob;
    }

    private static boolean defenseEligible(JsonObject mob) {
        var eligible = value(mob, "defenseEligible");
        if (eligible == null) return false;
        if (!eligible.isJsonPrimitive() || !eligible.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("defenseEligible は真偽値が必要です");
        }
        return eligible.getAsBoolean();
    }

    private static ChallengeLoot loadLoot(MasterData.Source source) throws IOException {
        Map<String, ChallengeLoot.Pool> pools = new LinkedHashMap<>();
        for (JsonElement row : source.get("Loot/pool").getAsJsonArray()) {
            JsonObject raw = row.getAsJsonObject();
            requireV1(raw);
            String id = ref(raw.get("id"), "loot_pool");
            if (!"LOOT_POOL".equals(text(raw, "type")) || pools.containsKey(id)) {
                throw new IllegalArgumentException("ルートプールのIDまたは種別が不正です: " + id);
            }
            pools.put(id, new ChallengeLoot.Pool(ChallengeLoot.range(raw, "pick"), ChallengeLoot.entries(raw, "contents")));
        }
        Map<String, ChallengeLoot.Table> tables = new LinkedHashMap<>();
        for (JsonElement row : source.get("Loot/table").getAsJsonArray()) {
            JsonObject raw = row.getAsJsonObject();
            requireV1(raw);
            String id = ref(raw.get("id"), "loot_table");
            if (!"LOOT_TABLE".equals(text(raw, "type")) || tables.containsKey(id)) {
                throw new IllegalArgumentException("ルートテーブルのIDまたは種別が不正です: " + id);
            }
            var entries = new ArrayList<ChallengeLoot.Pool>();
            for (JsonElement entry : array(raw, "pools")) {
                String poolId = ref(entry, "loot_pool");
                ChallengeLoot.Pool pool = pools.get(poolId);
                if (pool == null) throw new IllegalArgumentException("未定義のルートプール: " + poolId);
                entries.add(pool);
            }
            tables.put(id, new ChallengeLoot.Table(ChallengeLoot.range(raw, "rolls"), List.copyOf(entries)));
        }
        return new ChallengeLoot(tables);
    }

    private static Definition boss(JsonObject raw) {
        JsonObject c = object(raw, "challenge");
        JsonObject entry = object(c, "entryLocation");
        int min = Math.max(1, integer(c, "partyMin", 1));
        var entrance = new Entrance(ref(entry.get("worldId"), "world"), position(entry),
                Math.max(0.5, number(c, "entryRadius", 3)));
        return new Definition(ChallengeType.BOSS, ref(raw.get("id"), "mob"), text(raw, "name"), entrance,
                ref(c.get("fieldWorldId"), "world"), position(object(c, "playerSpawnLocation")),
                position(object(c, "bossSpawnLocation")), min, Math.max(min, integer(c, "partyMax", 6)),
                Math.max(30, integer(c, "timeLimitSeconds", 600)), Math.max(0, integer(c, "deathLimit", 5)),
                Math.max(1, integer(c, "reviveDelaySeconds", 5)), integer(c, "recommendedPlayerLevel", 0), raw);
    }

    private static Definition dungeon(JsonObject raw) {
        JsonObject c = object(raw, "challenge");
        JsonObject entry = object(raw, "entry");
        JsonObject party = object(raw, "party");
        int min = Math.max(1, integer(party, "min", 1));
        var entrance = new Entrance(ref(entry.get("worldRef"), "world"), position(entry),
                Math.max(0.5, number(entry, "radius", 2)));
        int time = c.has("timeLimitSeconds") && c.get("timeLimitSeconds").isJsonNull()
                ? 0 : Math.max(30, integer(c, "timeLimitSeconds", 600));
        int level = integer(raw, "recommendedLevel", 0);
        if (level < 1) throw new IllegalArgumentException("recommendedLevel が不正です");
        return new Definition(ChallengeType.DUNGEON, ref(raw.get("id"), "dungeon"), text(raw, "displayName"),
                entrance, null, null, null, min, Math.max(min, integer(party, "max", 4)), time,
                Math.max(0, integer(c, "deathLimit", 5)), Math.max(1, integer(c, "reviveDelaySeconds", 5)), level, raw);
    }

    private static Pos position(JsonObject raw) {
        return new Pos(number(raw, "x"), number(raw, "y"), number(raw, "z"),
                (float) number(raw, "yaw", 0), (float) number(raw, "pitch", 0));
    }
}
