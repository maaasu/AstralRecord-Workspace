package dev.astralrecord.server.feature.challenge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.master.RuntimeFilebaseCategory;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.item.Material;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.DoubleSupplier;
import java.util.random.RandomGenerator;

import static dev.astralrecord.server.feature.challenge.ChallengeMasterValues.*;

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

    /** ダンジョンの雑魚・エリートモブの直接ドロップから自動補完されたクリア報酬候補。 */
    public record DerivedReward(ChallengeLoot.Entry entry, boolean hidden) {}

    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    public static final Material DEFAULT_DUNGEON_ICON = Material.MOSSY_STONE_BRICKS;
    private static final String DUNGEON_FOLDER = RuntimeFilebaseCategory.DUNGEON.directory() + "/";
    private final Map<ChallengeType, Map<String, Definition>> definitions;
    private final Map<String, JsonObject> mobs;
    private final ChallengeLoot loot;
    private final Map<String, List<DerivedReward>> dungeonMobClearRewards;

    private ChallengeCatalog(Map<ChallengeType, Map<String, Definition>> definitions, Map<String, JsonObject> mobs,
                             ChallengeLoot loot, Map<String, List<DerivedReward>> dungeonMobClearRewards) {
        this.definitions = Map.copyOf(definitions);
        this.mobs = Map.copyOf(mobs);
        this.loot = loot;
        this.dungeonMobClearRewards = Map.copyOf(dungeonMobClearRewards);
    }

    public static ChallengeCatalog empty() {
        return new ChallengeCatalog(Map.of(), Map.of(), new ChallengeLoot(Map.of()), Map.of());
    }

    public static ChallengeCatalog load(AstralApi api) throws IOException {
        return load(api, null);
    }

    public static ChallengeCatalog load(AstralApi api, String expectedRevision) throws IOException {
        return load(api::readMaster, expectedRevision);
    }

    public static ChallengeCatalog load(MasterData.Source source, String expectedRevision) throws IOException {
        try {
            String revision = MasterData.seedRevision(source);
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
                for (JsonElement entry : array(encounter, "eliteMobPool")) {
                    loadMob(source, mobs, ref(entry.getAsJsonObject().get("mobId"), "mob"), "ENEMY");
                }
            }

            ChallengeLoot loot = ChallengeLoot.load(source);
            for (JsonObject mob : mobs.values()) {
                loot.validate(object(mob, "drops"));
                for (JsonElement level : array(mob, "levels")) {
                    loot.validate(object(level.getAsJsonObject(), "drops"));
                }
            }
            Map<String, List<DerivedReward>> dungeonMobClearRewards = new LinkedHashMap<>();
            for (Definition dungeon : dungeons.values()) {
                loot.validate(object(dungeon.raw, "clearRewards"));
                if (value(dungeon.raw, "treasureRewards") != null) {
                    loot.validate(object(dungeon.raw, "treasureRewards"));
                }
                dungeonMobClearRewards.put(dungeon.id(), deriveMobClearRewards(dungeon, mobs, loot));
            }

            if (!revision.equals(MasterData.seedRevision(source))) {
                throw new IOException("読み込み中に挑戦マスターの版が変わりました");
            }
            var definitions = new EnumMap<ChallengeType, Map<String, Definition>>(ChallengeType.class);
            definitions.put(ChallengeType.BOSS, Map.copyOf(bosses));
            definitions.put(ChallengeType.DUNGEON, Map.copyOf(dungeons));
            return new ChallengeCatalog(definitions, mobs, loot, dungeonMobClearRewards);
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

    public ChallengeLoot loot() {
        return loot;
    }

    public List<ChallengeLoot.Reward> roll(JsonObject drops, RandomGenerator random) {
        return roll(drops, 0, 100, random);
    }

    public List<ChallengeLoot.Reward> roll(JsonObject drops, double luck, double dropRatePercent, RandomGenerator random) {
        return roll(drops, luck, () -> dropRatePercent, random);
    }

    public List<ChallengeLoot.Reward> roll(JsonObject drops, double luck, DoubleSupplier dropRatePercent, RandomGenerator random) {
        return loot.roll(drops == null ? new JsonObject() : drops, luck, dropRatePercent, random);
    }

    public List<ChallengeLoot.Reward> rewardsFor(Definition definition, RandomGenerator random) {
        return rewardsFor(definition, 0, () -> 100, random);
    }

    /** ダンジョンの雑魚・エリートモブの直接ドロップからクリア報酬へ自動補完される候補。 */
    public List<DerivedReward> mobClearRewards(Definition definition) {
        if (definition == null || definition.type() != ChallengeType.DUNGEON) return List.of();
        return dungeonMobClearRewards.getOrDefault(definition.id(), List.of());
    }

    public List<ChallengeLoot.Reward> rewardsFor(Definition definition, double luck, DoubleSupplier dropRatePercent,
                                                  RandomGenerator random) {
        return switch (definition.type()) {
            case BOSS -> loot.roll(object(definition.raw, "drops"), luck, dropRatePercent, random);
            case DUNGEON -> {
                var derived = mobClearRewards(definition);
                var base = loot.roll(object(definition.raw, "clearRewards"), luck, dropRatePercent, random);
                if (derived.isEmpty()) yield base;
                var rewards = new ArrayList<>(base);
                rewards.addAll(ChallengeLoot.rollEntries(
                        derived.stream().map(DerivedReward::entry).toList(), luck, dropRatePercent, random));
                yield List.copyOf(rewards);
            }
        };
    }

    public List<ChallengeLoot.Reward> treasureRewardsFor(Definition definition, double luck,
                                                         DoubleSupplier dropRatePercent, RandomGenerator random) {
        if (definition.type() != ChallengeType.DUNGEON || value(definition.raw, "treasureRewards") == null) {
            return List.of();
        }
        return loot.roll(object(definition.raw, "treasureRewards"), luck, dropRatePercent, random);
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
        dungeonIcon(raw);
        return new Definition(ChallengeType.DUNGEON, ref(raw.get("id"), "dungeon"), text(raw, "displayName"),
                entrance, null, null, null, min, Math.max(min, integer(party, "max", 4)), time,
                Math.max(0, integer(c, "deathLimit", 5)), Math.max(1, integer(c, "reviveDelaySeconds", 5)), level, raw);
    }

    /** ダンジョン定義の icon（未指定時は既定素材）を解決し、明示された不正値は拒否する。 */
    public static Material dungeonIcon(JsonObject raw) {
        if (raw == null || !raw.has("icon")) return DEFAULT_DUNGEON_ICON;
        String key = text(raw, "icon").trim().toLowerCase(Locale.ROOT);
        Material material = Material.fromKey(key);
        if (material == null || material == Material.AIR) {
            throw new IllegalArgumentException("icon の素材が不正です: " + raw.get("icon").getAsString());
        }
        return material;
    }

    private static List<DerivedReward> deriveMobClearRewards(Definition dungeon, Map<String, JsonObject> mobs,
                                                             ChallengeLoot loot) {
        Set<String> excluded = new HashSet<>();
        JsonObject clearRewards = object(dungeon.raw, "clearRewards");
        for (JsonElement element : array(clearRewards, "items")) {
            if (element.isJsonObject()) excluded.add(ref(element.getAsJsonObject().get("itemId"), "item"));
        }
        String tableId = ChallengeLoot.tableId(clearRewards);
        ChallengeLoot.Table table = tableId == null ? null : loot.table(tableId);
        if (table != null) {
            for (ChallengeLoot.Pool pool : table.pools()) {
                for (ChallengeLoot.Entry entry : pool.entries()) excluded.add(entry.itemId());
            }
        }
        JsonObject encounter = object(dungeon.raw, "encounter");
        Map<String, DerivedReward> fromNormal = collectPoolDrops(array(encounter, "normalMobPool"), mobs, excluded);
        Set<String> eliteExcluded = new HashSet<>(excluded);
        eliteExcluded.addAll(fromNormal.keySet());
        Map<String, DerivedReward> fromElite = collectPoolDrops(array(encounter, "eliteMobPool"), mobs, eliteExcluded);
        if (fromNormal.isEmpty() && fromElite.isEmpty()) return List.of();
        List<DerivedReward> combined = new ArrayList<>(fromNormal.size() + fromElite.size());
        combined.addAll(fromNormal.values());
        combined.addAll(fromElite.values());
        return List.copyOf(combined);
    }

    private static Map<String, DerivedReward> collectPoolDrops(JsonArray pool, Map<String, JsonObject> mobs,
                                                               Set<String> excluded) {
        Map<String, DerivedReward> collected = new LinkedHashMap<>();
        for (JsonElement rowElement : pool) {
            JsonObject row = rowElement.getAsJsonObject();
            String mobId = ref(row.get("mobId"), "mob");
            JsonObject mob = mobs.get(mobId);
            if (mob == null) continue;
            JsonObject drops = resolveMobDrops(mob, integer(row, "level", 0));
            for (JsonElement itemElement : array(drops, "items")) {
                if (!itemElement.isJsonObject()) continue;
                JsonObject rawItem = itemElement.getAsJsonObject();
                ChallengeLoot.Entry entry = ChallengeLoot.parseEntry(rawItem);
                if (excluded.contains(entry.itemId())) continue;
                boolean hidden = rawItem.get("hidden") instanceof JsonPrimitive primitive
                        && primitive.isBoolean() && primitive.getAsBoolean();
                DerivedReward candidate = new DerivedReward(entry, hidden);
                collected.merge(entry.itemId(), candidate, ChallengeCatalog::preferDerivedReward);
            }
        }
        return collected;
    }

    private static DerivedReward preferDerivedReward(DerivedReward existing, DerivedReward candidate) {
        boolean hidden = existing.hidden() && candidate.hidden();
        double existingRate = existing.entry().rate();
        double candidateRate = candidate.entry().rate();
        if (candidateRate > existingRate) return new DerivedReward(candidate.entry(), hidden);
        if (candidateRate < existingRate) return new DerivedReward(existing.entry(), hidden);
        int existingMax = existing.entry().quantity().max();
        int candidateMax = candidate.entry().quantity().max();
        if (candidateMax < existingMax
                || candidateMax == existingMax && candidate.entry().quantity().min() < existing.entry().quantity().min()) {
            return new DerivedReward(candidate.entry(), hidden);
        }
        return new DerivedReward(existing.entry(), hidden);
    }

    private static JsonObject resolveMobDrops(JsonObject mob, int requestedLevel) {
        JsonObject baseDrops = object(mob, "drops");
        JsonArray levels = array(mob, "levels");
        if (levels.isEmpty()) return baseDrops;
        JsonObject selected = null;
        int selectedLevel = Integer.MAX_VALUE;
        for (JsonElement element : levels) {
            if (!element.isJsonObject()) continue;
            JsonObject profile = element.getAsJsonObject();
            int level = integer(profile, "level", 0);
            if (level <= 0) continue;
            if (requestedLevel > 0 && level == requestedLevel) {
                selected = profile;
                break;
            }
            if (level < selectedLevel) {
                selected = profile;
                selectedLevel = level;
            }
        }
        if (selected == null) return baseDrops;
        if (selected.has("drops") && selected.get("drops").isJsonNull()) return new JsonObject();
        if (value(selected, "drops") == null) return baseDrops;
        return mergeObjects(baseDrops, object(selected, "drops"));
    }

    private static JsonObject mergeObjects(JsonObject base, JsonObject override) {
        JsonObject merged = base.deepCopy();
        for (var entry : override.entrySet()) {
            JsonElement previous = merged.get(entry.getKey());
            JsonElement added = entry.getValue();
            merged.add(entry.getKey(), previous instanceof JsonObject oldObj && added instanceof JsonObject newObj
                    ? mergeObjects(oldObj, newObj) : added.deepCopy());
        }
        return merged;
    }

    private static Pos position(JsonObject raw) {
        return new Pos(number(raw, "x"), number(raw, "y"), number(raw, "z"),
                (float) number(raw, "yaw", 0), (float) number(raw, "pitch", 0));
    }
}
