package dev.astralrecord.server.feature.life.gathering;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.challenge.ChallengeLoot;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;

/** Immutable reward draw. An identical character+node event never rerolls after a retry. */
final class GatheringRewardPlan {
    record Drops(long experience, int minMoney, int maxMoney, List<ChallengeLoot.Entry> items, String tableId) {
        static Drops parse(JsonObject drops, String source) {
            var rawMoney = drops.get("money");
            var money = rawMoney != null && rawMoney.isJsonObject() ? rawMoney.getAsJsonObject() : new JsonObject();
            int min = Math.toIntExact(amount(money, "min"));
            int max = Math.toIntExact(amount(money, "max"));
            return new Drops(amount(drops, "exp"), Math.min(min, max), Math.max(min, max),
                    ChallengeLoot.fieldItems(drops, source), ChallengeLoot.tableId(drops));
        }

        private static long amount(JsonObject row, String name) {
            var value = row.get(name);
            return value == null || value.isJsonNull() ? 0L : Math.max(0L, value.getAsLong());
        }
    }

    record Award(UUID operation, UUID player, UUID account, UUID connection, long generation, UUID tool,
                 List<ChallengeLoot.Reward> items, long experience, long money, boolean wearTool) {}

    static Award freeze(Gatherings.HarvestCompletion harvest, Gatherings.CapturedContributor actor,
                        Drops drops, ChallengeLoot.Table table, double experienceRate, double luck, double dropRate) {
        if (!harvest.contributors().contains(actor)) throw new IllegalArgumentException("Not a confirmed contributor");
        if (drops.tableId() != null && table == null) throw new IllegalArgumentException("Unknown gathering loot table");
        var operation = operation(actor.account(), harvest.nodeId());
        var random = new SplittableRandom(operation.getMostSignificantBits() ^ operation.getLeastSignificantBits());
        var items = ChallengeLoot.rollField(drops.items(), table, luck, () -> percent(dropRate, 100d), random);
        long money = drops.minMoney() == drops.maxMoney() ? drops.minMoney()
                : random.nextLong(drops.minMoney(), (long) drops.maxMoney() + 1);
        long xp = Math.min(Integer.MAX_VALUE, Math.round(drops.experience() * (percent(experienceRate, 100d) / 100d)));
        return new Award(operation, actor.player(), actor.account(), actor.connection(), actor.generation(), actor.equipment(),
                items, xp, money, actor.equipment() != null && random.nextDouble() < .5d);
    }

    static UUID operation(UUID account, UUID node) {
        return UUID.nameUUIDFromBytes(("astralrecord:gathering:v1:" + account + ":" + node)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static double percent(double value, double fallback) {
        return Double.isFinite(value) ? Math.max(0d, value) : fallback;
    }
}
