package dev.astralrecord.server.feature.life.fishing.service;

import com.google.gson.*;
import dev.astralrecord.server.feature.life.fishing.model.FishingMasters;
import dev.astralrecord.server.feature.life.fishing.model.FishingMasters.*;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.*;
import net.minestom.server.entity.EntityType;

/** Paper と同じ3一覧を検証し、開始時世代へ固定する釣りマスター。 */
public final class FishingCatalog {
    private static final Gson GSON = new Gson();
    private final Map<String, FishDefinition> fish;
    private final Map<String, Rules> rules;
    private final Map<String, Area> worlds;
    private final Map<String, JsonObject> rewardItems;

    public FishingCatalog(Collection<FishDefinition> fish, Collection<Rules> rules, Collection<Area> areas,
                          java.util.function.Function<String, JsonObject> items) {
        this.fish = index(fish, FishDefinition::id);
        this.rules = index(rules, Rules::id);
        Map<String, Area> worlds = new LinkedHashMap<>();
        index(areas, Area::id).values().forEach(area -> {
            require(this.rules.containsKey(area.rulesId()), "Missing fishing rules");
            for (var range : area.levelRanges()) for (var chance : range.fish())
                require(this.fish.containsKey(chance.fishId()), "Missing fishing fish");
            if (area.enabled()) require(worlds.putIfAbsent(area.worldId(), area) == null, "Duplicate fishing world");
        });
        this.worlds = Map.copyOf(worlds);
        Map<String, JsonObject> rewardItems = new LinkedHashMap<>();
        for (var value : this.fish.values()) {
            JsonObject item = items.apply(value.caughtItemId());
            rewardCategory(item, value.caughtItemId());
            validateStackLimit(item, value.caughtAmount());
            // 現行3魚には任意Lootなし。G7の世代固定Loot契約が接続されるまで黙って省略しない。
            require(value.lootTableId() == null, "Fishing loot bridge is not installed");
            rewardItems.put(value.caughtItemId(), item.deepCopy());
        }
        this.rewardItems = Map.copyOf(rewardItems);
    }

    /** 非同期の MasterData.prepare 内で呼び、後段の世代確認まで公開しない。 */
    public static FishingCatalog load(MasterData.Source source, java.util.function.Function<String, JsonObject> items) throws IOException {
        try {
            List<FishDefinition> fish = new ArrayList<>();
            for (var raw : source.get("fishing/fish").getAsJsonArray()) {
                var value = raw.getAsJsonObject();
                String species = value.get("entityType").getAsString();
                EntityType type = switch (species) {
                    case "COD" -> EntityType.COD; case "SALMON" -> EntityType.SALMON;
                    case "TROPICAL_FISH" -> EntityType.TROPICAL_FISH; case "PUFFERFISH" -> EntityType.PUFFERFISH;
                    default -> throw new IllegalArgumentException("Unsupported fishing entity");
                };
                fish.add(new FishDefinition(value.get("schemaVersion").getAsInt(), value.get("id").getAsString(),
                        value.get("name").getAsString(), type, value.get("maxHealth").getAsDouble(),
                        value.get("swimSpeed").getAsDouble(), value.get("fleeSpeed").getAsDouble(),
                        value.get("pullPerTick").getAsDouble(), value.get("biteChancePercent").getAsDouble(),
                        value.get("landFleeSpeed").getAsDouble(), value.get("hopSpeed").getAsDouble(),
                        value.get("caughtItemId").getAsString(), value.get("caughtAmount").getAsInt(),
                        value.has("lootTableId") && !value.get("lootTableId").isJsonNull() ? value.get("lootTableId").getAsString() : null));
            }
            List<Rules> rules = new ArrayList<>();
            for (var raw : source.get("fishing/rules").getAsJsonArray()) rules.add(GSON.fromJson(raw, Rules.class));
            List<Area> areas = new ArrayList<>();
            for (var raw : source.get("fishing/areas").getAsJsonArray()) areas.add(GSON.fromJson(raw, Area.class));
            return new FishingCatalog(fish, rules, areas, items);
        } catch (RuntimeException failure) { throw new IOException("釣りマスターの検証に失敗しました", failure); }
    }

    /** ワールドIDと竿単体のレベルから下位の最高定義を選ぶ。該当なしはnull。 */
    public Definition find(String worldId, int rodLevel) {
        Area area = worlds.get(FishingMasters.id(worldId));
        LevelRange range = area == null ? null : area.resolveLevelRange(rodLevel);
        return range == null ? null : new Definition(area.id(), rodLevel, rules.get(area.rulesId()), range, this);
    }

    public record Definition(String areaId, int rodLevel, Rules rules, LevelRange range, FishingCatalog catalog) {
        public FishDefinition draw(double percent) {
            require(Double.isFinite(percent) && percent >= 0 && percent < 100, "Invalid fishing draw");
            double sum = 0;
            for (var chance : range.fish()) {
                sum += chance.chancePercent();
                if (percent < sum) return catalog.fish.get(chance.fishId());
            }
            return catalog.fish.get(range.fish().getLast().fishId());
        }
    }

    /** 公開マスターと所持品の付与計画が、同じスタック品条件を使用する。 */
    public static String rewardCategory(JsonObject item, String expectedId) {
        require(item != null, "Missing caught item");
        var id = item.get("id");
        var category = item.get("category");
        require(id != null && id.isJsonPrimitive() && id.getAsJsonPrimitive().isString()
                && expectedId.equals(id.getAsString()), "Invalid caught item ID");
        require(category != null && category.isJsonPrimitive() && category.getAsJsonPrimitive().isString(),
                "Invalid caught item category");
        String normalized = category.getAsString().strip().toLowerCase(Locale.ROOT);
        require(!normalized.isBlank() && !Set.of("equipment", "pet", "pet_egg", "currency", "orb").contains(normalized),
                "Fish reward must be a stack item");
        return normalized;
    }

    static void validateStackLimit(JsonObject item, long requested) {
        var limit = item.get("maxStack");
        int maxStack = 0;
        if (limit != null && limit.isJsonPrimitive() && limit.getAsJsonPrimitive().isNumber()) {
            try { maxStack = limit.getAsBigDecimal().intValueExact(); }
            catch (ArithmeticException invalid) { /* 正の整数以外は公開しない。 */ }
        }
        require(requested > 0 && requested <= maxStack, "Caught amount exceeds maxStack");
    }

    public JsonObject rewardItem(String id) { var item = rewardItems.get(id); return item == null ? null : item.deepCopy(); }
    public FishDefinition fish(String id) { return fish.get(id); }
    public int size() { return fish.size() + rules.size() + worlds.size(); }
    private static <T> Map<String,T> index(Collection<T> values, java.util.function.Function<T,String> id) {
        Map<String,T> result = new LinkedHashMap<>();
        for (T value : values) require(result.putIfAbsent(id.apply(value), value) == null, "Duplicate fishing ID");
        return Map.copyOf(result);
    }
    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalArgumentException(reason);
    }
}
