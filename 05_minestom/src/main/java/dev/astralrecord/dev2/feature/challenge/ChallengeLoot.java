package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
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
        table(drops);
    }

    List<Reward> roll(JsonObject drops, double luck, double dropRatePercent, RandomGenerator random) {
        var rewards = new ArrayList<Reward>();
        rollDirect(drops, luck, dropRatePercent, random, rewards);
        Table table = table(drops);
        if (table != null) rollTable(table, safePercent(dropRatePercent), random, rewards);
        return List.copyOf(rewards);
    }

    List<Reward> rollDirect(JsonObject drops, double luck, double dropRatePercent, RandomGenerator random) {
        var rewards = new ArrayList<Reward>();
        rollDirect(drops, luck, dropRatePercent, random, rewards);
        return List.copyOf(rewards);
    }

    private static void rollDirect(JsonObject drops, double luck, double dropRatePercent, RandomGenerator random,
                                   List<Reward> rewards) {
        for (Entry entry : entries(drops, "items")) {
            double luckMultiplier = entry.luckAffected() && Double.isFinite(luck) ? 1 + Math.max(0, luck) / 100 : 1;
            if (hit(entry, safePercent(dropRatePercent) * luckMultiplier, random)) add(rewards, entry, random);
        }
    }

    private Table table(JsonObject drops) {
        if (value(drops, "lootTable") == null) return null;
        String id = ref(drops.get("lootTable"), "loot_table");
        Table table = tables.get(id);
        if (table == null) throw new IllegalArgumentException("未定義のルートテーブル: " + id);
        return table;
    }

    private static void rollTable(Table table, double dropRatePercent, RandomGenerator random, List<Reward> rewards) {
        int rolls = table.rolls().roll(random);
        for (int i = 0; i < rolls; i++) {
            for (Pool pool : table.pools()) {
                int pick = Math.min(pool.entries().size(), pool.pick().roll(random));
                if (pick == 0) continue;
                List<Entry> successes = new ArrayList<>();
                for (Entry entry : pool.entries()) {
                    if (hit(entry, dropRatePercent, random)) successes.add(entry);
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
