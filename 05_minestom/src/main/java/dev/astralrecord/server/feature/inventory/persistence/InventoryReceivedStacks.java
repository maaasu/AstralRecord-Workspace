package dev.astralrecord.server.feature.inventory.persistence;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 外部決済で増えたバッグの通常アイテムを、画面で扱えるスタックへ振り分ける。 */
public final class InventoryReceivedStacks {
    // 受取前から大きい数量を持つデータでも、1回の正規化で作る行数を抑える。
    private static final int MAX_NEW_STACKS = 256;

    private InventoryReceivedStacks() {}

    private record StackKey(String itemId, String category, String metadata) {
        static StackKey of(Entry row) {
            return new StackKey(row.itemId(), row.category(), row.metadata());
        }
    }

    private record Excess(int index, StackKey key, int stackLimit, long quantity) {}

    public static View split(View before, View after, UUID operation) throws IOException {
        if (!before.playerId().equals(after.playerId()) || !before.accountId().equals(after.accountId()))
            throw new IOException("受け取ったアイテムの所有者が一致しません");
        var bag = after.container("BAG");
        if (bag == null || !bag.enabled()) return after;
        var oldRows = previousStacks(before);
        var stackLimits = new HashMap<String, Integer>();
        var rows = new ArrayList<>(InventoryStore.compactBag(bag.rows()));
        var excess = new ArrayList<Excess>();
        var gaps = new HashMap<StackKey, ArrayDeque<Integer>>();
        for (int i = 0; i < rows.size(); i++) {
            Entry row = rows.get(i);
            if (!normalStack(row)) continue;
            StackKey key = StackKey.of(row);
            int limit = stackLimits.computeIfAbsent(key.itemId(), item -> maxStack(after.master.apply(item)));
            Entry previous = oldRows.get(row.id());
            long held = previous != null && key.equals(StackKey.of(previous)) ? previous.quantity() : 0;
            long retain = Math.max(limit, held);
            if (row.quantity() > retain) {
                excess.add(new Excess(i, key, limit, row.quantity() - retain));
                rows.set(i, row.withQuantity(retain));
            } else if (row.quantity() < limit) {
                gaps.computeIfAbsent(key, ignored -> new ArrayDeque<>()).addLast(i);
            }
        }
        if (excess.isEmpty()) return after;

        var occupied = new HashSet<UUID>();
        after.containers.values().forEach(container -> container.rows().forEach(row -> occupied.add(row.id())));
        int newStacks = 0;
        for (Excess over : excess) {
            var open = gaps.computeIfAbsent(over.key(), ignored -> new ArrayDeque<>());
            long remaining = fill(rows, open, over.stackLimit(), over.quantity());
            Entry source = rows.get(over.index());
            // 元の行はすでに詰めてあるため、新規行は末尾に続く枠へ追加する。
            for (int ordinal = 0; remaining > 0 && newStacks < MAX_NEW_STACKS; ordinal++, newStacks++) {
                long moved = Math.min(remaining, over.stackLimit());
                UUID id = stackId(after.accountId(), operation, source.id(), ordinal, occupied);
                rows.add(new Entry(id, "BAG", rows.size() + 1, source.itemId(), source.category(),
                        null, null, moved, source.metadata(), null, null));
                if (moved < over.stackLimit()) open.addLast(rows.size() - 1);
                remaining -= moved;
            }
            // 分割できなかった分は、すでに受領済みなので元の行に残す。
            if (remaining > 0) rows.set(over.index(), source.withQuantity(source.quantity() + remaining));
        }
        return after.withContainers(Map.of("BAG", bag.withRows(rows)));
    }

    private static Map<UUID, Entry> previousStacks(View before) {
        var bag = before.container("BAG");
        var result = new HashMap<UUID, Entry>();
        if (bag != null && bag.enabled()) {
            for (Entry row : bag.rows()) if (normalStack(row)) result.put(row.id(), row);
        }
        return result;
    }

    private static long fill(List<Entry> rows, ArrayDeque<Integer> gaps, int limit, long amount) {
        while (amount > 0 && !gaps.isEmpty()) {
            int index = gaps.getFirst();
            Entry target = rows.get(index);
            long moved = Math.min(amount, limit - target.quantity());
            rows.set(index, target.withQuantity(target.quantity() + moved));
            amount -= moved;
            if (target.quantity() + moved == limit) gaps.removeFirst();
        }
        return amount;
    }

    private static boolean normalStack(Entry row) {
        return row.itemId() != null && !row.itemId().isBlank() && row.category() != null && !row.category().isBlank()
                && !"currency".equalsIgnoreCase(row.category()) && row.quantity() > 0
                && row.instanceId() == null && (row.instanceType() == null || row.instanceType().isBlank());
    }

    private static int maxStack(JsonObject item) {
        if (item == null || !(item.get("maxStack") instanceof JsonPrimitive value)) return 1;
        try {
            return (int) Math.clamp(value.getAsLong(), 1L, 99L);
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    private static UUID stackId(UUID account, UUID operation, UUID source, int ordinal, Set<UUID> occupied) {
        String key = "astralrecord:received-stack:v1:" + account + ":" + operation + ":" + source + ":" + ordinal;
        UUID id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        for (int suffix = 1; !occupied.add(id); suffix++) {
            id = UUID.nameUUIDFromBytes((key + ":" + suffix).getBytes(StandardCharsets.UTF_8));
        }
        return id;
    }
}
