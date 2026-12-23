package dev.astralrecord.server.feature.challenge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.infrastructure.master.MasterData;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.random.RandomGenerator;

import static dev.astralrecord.server.feature.challenge.ChallengeMasterValues.*;

public final class ChallengeLoot {
    private static final System.Logger LOG = System.getLogger(ChallengeLoot.class.getName());
    public record Reward(String itemId, int amount, Double rate) {
        public Reward(String itemId, int amount) { this(itemId, amount, null); }

        public boolean rare(String category) {
            return rate != null && rate >= 0 && ("BOSS".equals(category) && rate <= 5
                    || "ENEMY".equals(category) && rate <= .1);
        }
    }

    public record Table(Range rolls, List<Pool> pools) {}
    public record Pool(Range pick, List<Entry> entries) {}
    public record Entry(String itemId, double rate, Range quantity, boolean luckAffected) {}

    public record Range(int min, int max) {
        public int roll(RandomGenerator random) {
            return min == max ? min : (int) random.nextLong(min, (long) max + 1);
        }
    }

    private final Map<String, Table> tables;

    public ChallengeLoot(Map<String, Table> tables) {
        this.tables = Map.copyOf(tables);
    }

    public Table table(String id) {
        return id == null ? null : tables.get(id);
    }

    public static ChallengeLoot load(MasterData.Source source) throws IOException {
        return load(source, false);
    }

    public static ChallengeLoot loadFieldTables(MasterData.Source source) throws IOException {
        return load(path -> {
            JsonElement rows = source.get(path);
            if (rows == null || !rows.isJsonArray()) throw new IOException(path + " の応答には配列が必要です");
            return rows;
        }, true);
    }

    private static ChallengeLoot load(MasterData.Source source, boolean field) throws IOException {
        Map<String, Pool> pools = new LinkedHashMap<>();
        readRows(source.get("Loot/pool"), "Loot/pool", field, row -> {
            JsonObject raw = row.getAsJsonObject();
            requireV1(raw);
            String id = ref(raw.get("id"), "loot_pool");
            if (!"LOOT_POOL".equals(text(raw, "type")) || pools.containsKey(id)) {
                throw new IllegalArgumentException("ルートプールのIDまたは種別が不正です: " + id);
            }
            pools.put(id, new Pool(range(raw, "pick"), entries(raw, "contents", id, field)));
        });
        Map<String, Table> tables = new LinkedHashMap<>();
        readRows(source.get("Loot/table"), "Loot/table", field, row -> {
            JsonObject raw = row.getAsJsonObject();
            requireV1(raw);
            String id = ref(raw.get("id"), "loot_table");
            if (!"LOOT_TABLE".equals(text(raw, "type")) || tables.containsKey(id)) {
                throw new IllegalArgumentException("ルートテーブルのIDまたは種別が不正です: " + id);
            }
            var entries = new ArrayList<Pool>();
            var references = array(raw, "pools");
            readRows(references, id + "/pools", field, entry -> {
                String poolId = ref(entry, "loot_pool");
                Pool pool = pools.get(poolId);
                if (pool == null) throw new IllegalArgumentException("未定義のルートプール: " + poolId);
                entries.add(pool);
            });
            if (!references.isEmpty() && entries.isEmpty()) {
                throw new IllegalArgumentException("有効なルートプールがありません: " + id);
            }
            tables.put(id, new Table(range(raw, "rolls"), List.copyOf(entries)));
        });
        return new ChallengeLoot(tables);
    }

    // 通常フィールドでは不正な行を除外する。挑戦では最初の解析エラーを呼び出し元へ返す。
    private static void readRows(JsonElement rows, String context, boolean field, Consumer<JsonElement> parse) {
        for (JsonElement row : rows.getAsJsonArray()) {
            try {
                parse.accept(row);
            } catch (RuntimeException invalid) {
                if (!field) throw invalid;
                LOG.log(System.Logger.Level.WARNING, "{0} の不正な行を除外します　{1}　{2}", context, row, invalid.getMessage());
            }
        }
    }

    public static List<Entry> fieldItems(JsonObject drops, String mob) {
        var items = value(drops, "items");
        if (items != null && !items.isJsonArray()) {
            LOG.log(System.Logger.Level.WARNING, "{0} の直接ドロップの一覧が不正です", mob);
            return List.of();
        }
        return entries(drops, "items", mob, true);
    }

    private static List<Entry> entries(JsonObject object, String key, String owner, boolean field) {
        List<Entry> result = new ArrayList<>();
        readRows(array(object, key), owner + "/" + key, field, element -> result.add(parseEntry(element.getAsJsonObject())));
        return List.copyOf(result);
    }

    public static Entry parseEntry(JsonObject entry) {
        JsonElement luck = value(entry, "luckAffected");
        if (luck != null && (!luck.isJsonPrimitive() || !luck.getAsJsonPrimitive().isBoolean())) {
            throw new IllegalArgumentException("luckAffected は真偽値が必要です");
        }
        return new Entry(ref(entry.get("itemId"), "item"), number(entry, "rate"),
                range(entry, "amount"), luck == null || luck.getAsBoolean());
    }

    public static Range range(JsonObject object, String field) {
        var value = value(object, field);
        if (value == null) return new Range(1, 1);
        if (!value.isJsonPrimitive()) throw new IllegalArgumentException(field + " の範囲が不正です");
        String source = value.getAsString().trim();
        if (!source.matches("[0-9]+(?:\\s*~\\s*[0-9]+)?")) {
            throw new IllegalArgumentException(field + " の範囲が不正です: " + source);
        }
        String[] limits = source.split("~", 2);
        int first = Integer.parseInt(limits[0].trim());
        int last = limits.length == 1 ? first : Integer.parseInt(limits[1].trim());
        return new Range(Math.min(first, last), Math.max(first, last));
    }

    public void validate(JsonObject drops) {
        entries(drops, "items", "", false);
        requiredTable(drops);
    }

    public List<Reward> roll(JsonObject drops, double luck, DoubleSupplier dropRatePercent, RandomGenerator random) {
        var rewards = new ArrayList<Reward>();
        rollDirect(entries(drops, "items", "", false), luck, dropRatePercent, random, rewards);
        Table table = requiredTable(drops);
        if (table != null) rollTable(table, dropRatePercent, random, rewards);
        return List.copyOf(rewards);
    }

    /** 抽出済みの直接ドロップ候補リストをそのまま抽選する。 */
    public static List<Reward> rollEntries(List<Entry> items, double luck, DoubleSupplier dropRatePercent,
                                           RandomGenerator random) {
        var rewards = new ArrayList<Reward>();
        rollDirect(items, luck, dropRatePercent, random, rewards);
        return List.copyOf(rewards);
    }

    /** 通常Mobでは候補ごとにドロップ率を抽選し、未定義の表を飛ばす。 */
    public static List<Reward> rollField(List<Entry> items, Table table, double luck,
                                         DoubleSupplier dropRatePercent, RandomGenerator random) {
        var rewards = new ArrayList<Reward>();
        rollDirect(items, luck, dropRatePercent, random, rewards);
        if (table != null) rollTable(table, dropRatePercent, random, rewards);
        return List.copyOf(rewards);
    }

    private static void rollDirect(List<Entry> items, double luck, DoubleSupplier dropRatePercent, RandomGenerator random,
                                   List<Reward> rewards) {
        for (Entry entry : items) {
            double luckMultiplier = entry.luckAffected() && Double.isFinite(luck) ? 1 + Math.max(0, luck) / 100 : 1;
            if (hit(entry, safePercent(dropRatePercent.getAsDouble()) * luckMultiplier, random)) add(rewards, entry, random);
        }
    }

    public static String tableId(JsonObject drops) {
        return value(drops, "lootTable") == null ? null : ref(drops.get("lootTable"), "loot_table");
    }

    public Table fieldTable(String id) {
        return tables.get(id);
    }

    private Table requiredTable(JsonObject drops) {
        String id = tableId(drops);
        if (id == null) return null;
        Table table = tables.get(id);
        if (table == null) throw new IllegalArgumentException("未定義のルートテーブル: " + id);
        return table;
    }

    private static void rollTable(Table table, DoubleSupplier dropRatePercent, RandomGenerator random, List<Reward> rewards) {
        int rolls = table.rolls().roll(random);
        for (int i = 0; i < rolls; i++) {
            for (Pool pool : table.pools()) {
                int pick = Math.min(pool.entries().size(), pool.pick().roll(random));
                if (pick == 0) continue;
                List<Entry> successes = new ArrayList<>();
                for (Entry entry : pool.entries()) {
                    if (hit(entry, safePercent(dropRatePercent.getAsDouble()), random)) successes.add(entry);
                }
                boolean choose = successes.size() > pick;
                int limit = Math.min(pick, successes.size());
                for (int index = 0; index < limit; index++) {
                    if (choose) Collections.swap(successes, index, random.nextInt(index, successes.size()));
                    add(rewards, successes.get(index), random);
                }
            }
        }
    }

    private static boolean hit(Entry entry, double multiplierPercent, RandomGenerator random) {
        double rate = Math.clamp(entry.rate() * (multiplierPercent / 100), 0, 100);
        return rate >= 100 || (rate > 0 && random.nextDouble(100) < rate);
    }

    private static double safePercent(double percent) {
        return Double.isFinite(percent) ? Math.max(0, percent) : 100;
    }

    private static void add(List<Reward> rewards, Entry entry, RandomGenerator random) {
        int amount = entry.quantity().roll(random);
        if (amount > 0) rewards.add(new Reward(entry.itemId(), amount, entry.rate()));
    }
}
