package dev.astralrecord.server.feature.inventory.item;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.persistence.InventoryRewardGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** バンドルの消費と確定報酬を一つの新しい所持品状態として作る。保存は呼び出し側に任せる。 */
public final class BundleSettlement {
    public record Reward(String itemId, int amount) {}
    public record Definition(long waitTicks, long gold, List<Reward> rewards) {
        public Definition {
            rewards = List.copyOf(rewards);
        }
    }

    private BundleSettlement() {}

    /** 抽選表付きは、表を解決するハンドラがつながるまでは開封しない。 */
    public static Definition fixedDefinition(JsonObject item) throws IOException {
        if (!"bundle".equalsIgnoreCase(text(item, "category"))
                || !(item.get("bundle") instanceof JsonObject bundle)
                || !text(bundle, "lootTableId").isBlank()) throw unavailable();
        long gold = number(bundle, "gold");
        long wait = bundle.has("openTimeTicks") ? number(bundle, "openTimeTicks") : 20L;
        var rewards = new LinkedHashMap<String, Integer>();
        var entries = bundle.get("items");
        if (entries != null && !entries.isJsonNull()) {
            if (!entries.isJsonArray()) throw unavailable();
            for (var element : entries.getAsJsonArray()) {
                if (!(element instanceof JsonObject row)) throw unavailable();
                String id = text(row, "itemId");
                long amount = row.has("amount") ? number(row, "amount") : 1L;
                if (id.isBlank() || amount <= 0 || amount > Integer.MAX_VALUE) throw unavailable();
                var existing = (long) rewards.getOrDefault(id, 0) + amount;
                if (existing > Integer.MAX_VALUE) throw unavailable();
                rewards.put(id, (int) existing);
            }
        }
        if (gold < 0 || wait < 1 || (gold == 0 && rewards.isEmpty())) throw unavailable();
        return new Definition(wait, gold, rewards.entrySet().stream().map(r -> new Reward(r.getKey(), r.getValue())).toList());
    }

    /** 途中の計算が失敗した場合は元の状態を返さず、差分も呼び出し元へ渡さない。 */
    public static View apply(View before, Entry expected, Definition definition, UUID operation) throws IOException {
        if (expected == null || !"HOTBAR".equals(expected.container()) || expected.instanceId() != null
                || expected.instanceType() != null && !expected.instanceType().isBlank()
                || !"bundle".equalsIgnoreCase(expected.category()) || expected.quantity() < 1
                || !Objects.equals(before.row(expected.id()), expected))
            throw new IOException("開封するバンドルが変わりました");
        var after = InventoryStore.discard(before, Map.of(expected.id(), 1L));
        for (var reward : definition.rewards()) {
            var grant = InventoryRewardGrant.add(after, reward.itemId(), reward.amount());
            if (grant.amount() != reward.amount()) throw new IOException("報酬を入れる空きがありません");
            after = grant.view();
        }
        return definition.gold() == 0 ? after : GoldCurrency.change(after, definition.gold(), operation);
    }

    private static String text(JsonObject source, String key) {
        return source != null && source.get(key) instanceof JsonPrimitive field && field.isString()
                ? field.getAsString().strip() : "";
    }

    private static long number(JsonObject source, String key) throws IOException {
        if (!(source.get(key) instanceof JsonPrimitive field) || !(field.isNumber() || field.isString()))
            throw unavailable();
        try {
            return field.getAsBigDecimal().longValueExact();
        } catch (NumberFormatException | ArithmeticException invalid) {
            throw unavailable();
        }
    }

    private static IOException unavailable() {
        return new IOException("バンドル報酬のマスターを確認できません");
    }
}
