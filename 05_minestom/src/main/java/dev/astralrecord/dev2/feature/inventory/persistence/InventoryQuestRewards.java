package dev.astralrecord.dev2.feature.inventory.persistence;

import static dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.quest.service.QuestCatalog;
import dev.astralrecord.dev2.feature.quest.service.QuestRewardProgress;
import dev.astralrecord.dev2.feature.quest.service.QuestService.RewardUnavailable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** 保存前の所持欄に、定義済みの報酬を全量配置できるか調べる。 */
public final class InventoryQuestRewards {
    private static final List<String> GOLD_IDS = List.of(
            "99a00001", "99a00002", "99a00003", "99a00004", "99a00005", "99a00006", "99a00007");
    private static final String EXP_POINT_ITEM = "99a00017";
    private static final String REBIRTH_ORB = "40a00006";

    private InventoryQuestRewards() {}

    public static View plan(View baseline, QuestCatalog.Quest quest, QuestRewardProgress progress, UUID operation)
            throws IOException {
        var result = baseline;
        long gold = quest.gold();
        long denomination = 1_000_000;
        for (int index = GOLD_IDS.size() - 1; index >= 0 && gold > 0; index--, denomination /= 10) {
            long units = gold / denomination;
            if (units > 0) result = add(result, GOLD_IDS.get(index), units, operation);
            gold %= denomination;
        }
        if (progress != null && progress.expPoints() > 0)
            result = add(result, EXP_POINT_ITEM, progress.expPoints(), operation);
        for (var item : quest.rewards())
            result = add(result, item.id(), item.amount(), operation);
        if (progress != null && progress.rebirthCompleted())
            result = add(result, REBIRTH_ORB, 1, operation);
        return result;
    }

    private static View add(View view, String item, long amount, UUID operation) throws IOException {
        var definition = view.master.apply(item);
        if (definition == null) throw new RewardUnavailable("reward_pending");
        String category = text(definition, "category");
        if (category == null || definition.get("equipment") instanceof JsonObject)
            throw new RewardUnavailable("reward_pending");
        category = category.toLowerCase(Locale.ROOT);
        if ("equipment".equals(category) || "pet".equals(category) || "pet_egg".equals(category))
            throw new RewardUnavailable("reward_pending");

        boolean currency = category.equals("currency");
        String type = currency ? "CURRENCY" : "BAG";
        Container container = view.container(type);
        if (container == null) {
            UUID id = stable("astralrecord:inventory:v1:" + view.accountId() + ":GAME:" + type);
            container = new Container(id, type, null, null, null, List.of());
        }
        if (!container.enabled()) throw new RewardUnavailable("reward_pending");

        var rows = new ArrayList<>(container.rows());
        long max = currency ? Long.MAX_VALUE : Math.max(1, definition.get("maxStack").getAsLong());
        return currency
                ? addCurrency(view, container, rows, item, category, amount, operation)
                : addBag(view, container, rows, item, category, amount, max, operation);
    }

    private static View addCurrency(View view, Container holder, List<Entry> rows, String item,
                                    String category, long amount, UUID operation) throws IOException {
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            if (!sameStack(row, item, category)) continue;
            if (amount > Long.MAX_VALUE - row.quantity()) throw new RewardUnavailable("reward_no_space");
            rows.set(index, withQuantity(row, row.quantity() + amount));
            return view.withContainers(Map.of(holder.type(), holder.withRows(rows)));
        }
        rows.add(newRow(holder.type(), null, item, category, amount, operation));
        return view.withContainers(Map.of(holder.type(), holder.withRows(rows)));
    }

    private static View addBag(View view, Container holder, List<Entry> rows, String item, String category,
                               long remaining, long maxStack, UUID operation) throws IOException {
        var used = new HashSet<Integer>();
        int unlocked = holder.capacity() == null ? view.unlockedBagSlots()
                : Math.min(view.unlockedBagSlots(), holder.capacity());
        int unassigned = 0;
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            Integer slot = row.slot();
            if (slot == null) unassigned++;
            else if (slot > 0 && slot <= unlocked) {
                used.add(slot);
                if (remaining > 0 && sameStack(row, item, category) && row.quantity() < maxStack) {
                    long added = Math.min(remaining, maxStack - row.quantity());
                    rows.set(index, withQuantity(row, row.quantity() + added));
                    remaining -= added;
                }
            }
        }
        int free = unlocked - used.size() - unassigned;
        for (int slot = 1; remaining > 0 && free > 0 && slot <= unlocked; slot++) {
            if (used.contains(slot)) continue;
            long added = Math.min(remaining, maxStack);
            rows.add(newRow(holder.type(), slot, item, category, added, operation));
            remaining -= added;
            free--;
        }
        if (remaining > 0) throw new RewardUnavailable("reward_no_space");
        return view.withContainers(Map.of(holder.type(), holder.withRows(rows)));
    }

    private static boolean sameStack(Entry row, String item, String category) {
        return row.instanceId() == null && (row.instanceType() == null || row.instanceType().isBlank())
                && (row.metadata() == null || row.metadata().isBlank())
                && item.equalsIgnoreCase(row.itemId()) && category.equalsIgnoreCase(row.category());
    }

    private static Entry withQuantity(Entry row, long amount) {
        return new Entry(row.id(), row.container(), row.slot(), row.itemId(), row.category(), row.instanceId(),
                row.instanceType(), amount, row.metadata(), row.updatedAt(), row.createdAt());
    }

    private static Entry newRow(String type, Integer slot, String item, String category, long amount, UUID operation) {
        UUID id = stable(operation + ":" + type + ":" + slot + ":" + item);
        return new Entry(id, type, slot, item, category, null, null, amount, null, null);
    }

    private static UUID stable(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }
}
