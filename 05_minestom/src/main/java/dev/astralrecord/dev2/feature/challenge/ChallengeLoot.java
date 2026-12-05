package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.infrastructure.master.MasterData;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;
import java.util.random.RandomGenerator;

import static dev.astralrecord.dev2.feature.challenge.ChallengeMasterValues.*;

public final class ChallengeLoot {
    public record Reward(String itemId, int amount, Double rate) {
        public Reward(String itemId, int amount) { this(itemId, amount, null); }

        public boolean rare(String category) {
            return rate != null && rate >= 0 && ("BOSS".equals(category) && rate <= 5
                    || "ENEMY".equals(category) && rate <= .1);
        }
    }

    record Table(Range rolls, List<Pool> pools) {}
    record Pool(Range pick, List<Entry> entries) {}
    record Entry(String itemId, double rate, Range quantity, boolean luckAffected) {}

    record Range(int min, int max) {
        int roll(RandomGenerator random) {
            return min == max ? min : (int) random.nextLong(min, (long) max + 1);
        }
    }

    private final Map<String, Table> tables;

    ChallengeLoot(Map<String, Table> tables) {
        this.tables = Map.copyOf(tables);
    }

    public static ChallengeLoot load(MasterData.Source source) throws IOException {
        Map<String, Pool> pools = new LinkedHashMap<>();
        for (JsonElement row : source.get("Loot/pool").getAsJsonArray()) {
            JsonObject raw = row.getAsJsonObject();
            requireV1(raw);
            String id = ref(raw.get("id"), "loot_pool");
            if (!"LOOT_POOL".equals(text(raw, "type")) || pools.containsKey(id)) {
                throw new IllegalArgumentException("ルートプールのIDまたは種別が不正です: " + id);
            }
            pools.put(id, new Pool(range(raw, "pick"), entries(raw, "contents")));
        }
        Map<String, Table> tables = new LinkedHashMap<>();
        for (JsonElement row : source.get("Loot/table").getAsJsonArray()) {
            JsonObject raw = row.getAsJsonObject();
            requireV1(raw);
            String id = ref(raw.get("id"), "loot_table");
            if (!"LOOT_TABLE".equals(text(raw, "type")) || tables.containsKey(id)) {
                throw new IllegalArgumentException("ルートテーブルのIDまたは種別が不正です: " + id);
            }
            var entries = new ArrayList<Pool>();
            for (JsonElement entry : array(raw, "pools")) {
                String poolId = ref(entry, "loot_pool");
                Pool pool = pools.get(poolId);
                if (pool == null) throw new IllegalArgumentException("未定義のルートプール: " + poolId);
                entries.add(pool);
            }
            tables.put(id, new Table(range(raw, "rolls"), List.copyOf(entries)));
        }
        return new ChallengeLoot(tables);
    }

    static List<Entry> entries(JsonObject object, String key) {
        List<Entry> result = new ArrayList<>();
        for (JsonElement element : array(object, key)) {
            var entry = element.getAsJsonObject();
            JsonElement luck = value(entry, "luckAffected");
            if (luck != null && (!luck.isJsonPrimitive() || !luck.getAsJsonPrimitive().isBoolean())) {
                throw new IllegalArgumentException("luckAffected は真偽値が必要です");
            }
            result.add(new Entry(ref(entry.get("itemId"), "item"), number(entry, "rate"),
                    range(entry, "amount"), luck == null || luck.getAsBoolean()));
        }
        return List.copyOf(result);
    }

    static Range range(JsonObject object, String field) {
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

    void validate(JsonObject drops) {
        entries(drops, "items");
        table(drops, true);
    }

    List<Reward> roll(JsonObject drops, double luck, double dropRatePercent, RandomGenerator random) {
        return roll(drops, luck, () -> dropRatePercent, random, true);
    }

    /** 通常Mobでは候補ごとにドロップ率を抽選し、未定義の表を飛ばす。 */
    public List<Reward> rollField(JsonObject drops, double luck, DoubleSupplier dropRatePercent, RandomGenerator random) {
        return roll(drops, luck, dropRatePercent, random, false);
    }

    public String missingTable(JsonObject drops) {
        String id = tableId(drops);
        return id != null && !tables.containsKey(id) ? id : null;
    }

    private List<Reward> roll(JsonObject drops, double luck, DoubleSupplier dropRatePercent, RandomGenerator random,
                              boolean requireTable) {
        var rewards = new ArrayList<Reward>();
        rollDirect(drops, luck, dropRatePercent, random, rewards);
        Table table = table(drops, requireTable);
        if (table != null) rollTable(table, dropRatePercent, random, rewards);
        return List.copyOf(rewards);
    }

    private static void rollDirect(JsonObject drops, double luck, DoubleSupplier dropRatePercent, RandomGenerator random,
                                   List<Reward> rewards) {
        for (Entry entry : entries(drops, "items")) {
            double luckMultiplier = entry.luckAffected() && Double.isFinite(luck) ? 1 + Math.max(0, luck) / 100 : 1;
            if (hit(entry, safePercent(dropRatePercent.getAsDouble()) * luckMultiplier, random)) add(rewards, entry, random);
        }
    }

    private static String tableId(JsonObject drops) {
        return value(drops, "lootTable") == null ? null : ref(drops.get("lootTable"), "loot_table");
    }

    private Table table(JsonObject drops, boolean required) {
        String id = tableId(drops);
        if (id == null) return null;
        Table table = tables.get(id);
        if (table == null && required) throw new IllegalArgumentException("未定義のルートテーブル: " + id);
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
