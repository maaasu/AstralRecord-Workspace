package dev.astralrecord.server.feature.economy.currency;

import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** ゴールド通貨をルーンの金片（99a00001）へ統一し、キャラクターの通貨欄で扱う。旧額面 ID は読込時に等価換算して統合する。 */
public final class GoldCurrency {
    public static final String GOLD_ITEM_ID = "99a00001";
    public static final String ASTRALD_ITEM_ID = "99a00008";

    private static final Map<String, Long> GOLD_VALUES = Map.ofEntries(
            Map.entry(GOLD_ITEM_ID, 1L),
            Map.entry("gold", 1L),
            Map.entry("ast_gold", 1L),
            Map.entry("99a00002", 10L),
            Map.entry("gold_coin", 10L),
            Map.entry("99a00003", 100L),
            Map.entry("gold_ingot", 100L),
            Map.entry("99a00004", 1_000L),
            Map.entry("gold_block", 1_000L),
            Map.entry("99a00005", 10_000L),
            Map.entry("gold_diamond", 10_000L),
            Map.entry("99a00006", 100_000L),
            Map.entry("gold_diamond_block", 100_000L),
            Map.entry("99a00007", 1_000_000L),
            Map.entry("yggdrasil_star_core", 1_000_000L));

    private GoldCurrency() {}

    public static boolean isGold(String id) {
        return unitValue(id) > 0L;
    }

    /** ゴールド系 ID の換算倍率を返す（対象外は 0）。 */
    public static long unitValue(String id) {
        if (id == null) return 0L;
        return GOLD_VALUES.getOrDefault(id.toLowerCase(Locale.ROOT), 0L);
    }

    public static String canonicalId(String id) {
        String normalized = id.toLowerCase(Locale.ROOT);
        if (isGold(normalized)) return GOLD_ITEM_ID;
        return normalized.equals("astrald") ? ASTRALD_ITEM_ID : normalized;
    }

    public static List<Entry> rows(View view) {
        var holder = view.container("CURRENCY");
        return holder == null || !holder.enabled() ? List.of() : holder.rows();
    }

    public static long balance(View view) {
        long total = 0;
        for (var row : rows(view)) {
            long value = unitValue(row);
            if (value == 0L) continue;
            total = saturatedAdd(total, row.quantity() > Long.MAX_VALUE / value ? Long.MAX_VALUE : row.quantity() * value);
        }
        return total;
    }

    public static View change(View view, long signedAmount, UUID operation) throws IOException {
        if (signedAmount == 0) return view;
        if (signedAmount == Long.MIN_VALUE) throw new IOException("取引額が上限を超えています");
        var holder = holder(view);
        long current = balance(view);
        long target;
        if (signedAmount > 0) {
            if (current > Long.MAX_VALUE - signedAmount) throw new IOException("ゴールド残高が上限を超えます");
            target = current + signedAmount;
        } else {
            long cost = -signedAmount;
            if (current < cost) throw new IOException("ゴールドが不足しています");
            target = current - cost;
        }
        var rows = new ArrayList<>(holder.rows());
        rewriteGold(rows, target, operation);
        return view.withContainers(Map.of("CURRENCY", holder.withRows(rows)));
    }

    /** 既存の所持行から通貨欄へ移し、取り出した数量と預けた数量を一緒に確定する。 */
    public static View deposit(View view, UUID sourceId, long amount, boolean all, UUID operation) throws IOException {
        Entry source = view.row(sourceId);
        if (!depositable(source)
                || !all && (amount <= 0 || amount > source.quantity())) {
            throw new IOException("対象の通貨または数量が変わりました");
        }
        String id = canonicalId(source.itemId());
        boolean gold = GOLD_ITEM_ID.equals(id);
        var debits = new HashMap<UUID, Long>();
        if (all) {
            for (Entry row : view.entries()) {
                if (depositable(row) && sameCurrency(row, id)) debits.put(row.id(), row.quantity());
            }
        } else {
            debits.put(sourceId, amount);
        }
        View reduced = InventoryStore.discard(view, debits);
        Container currency = holder(view);
        var rows = new ArrayList<>(currency.rows());
        long total = 0;
        try {
            if (gold) {
                for (var entry : debits.entrySet()) {
                    long value = unitValue(view.row(entry.getKey()).itemId());
                    total = Math.addExact(total, Math.multiplyExact(entry.getValue(), value));
                }
                total = Math.addExact(balance(view), total);
            } else {
                for (long debit : debits.values()) total = Math.addExact(total, debit);
                for (Entry row : rows) {
                    if (sameCurrency(row, id)) total = Math.addExact(total, row.quantity());
                }
            }
        } catch (ArithmeticException overflow) {
            throw new IOException("通貨の残高が上限を超えます", overflow);
        }
        if (gold) {
            rewriteGold(rows, total, operation);
        } else {
            var existing = rows.stream().filter(row -> sameCurrency(row, id) && id.equalsIgnoreCase(row.itemId()))
                    .findFirst().orElse(null);
            rows.removeIf(row -> sameCurrency(row, id));
            if (existing == null) {
                UUID rowId = UUID.nameUUIDFromBytes((operation + "/currency/" + id).getBytes(StandardCharsets.UTF_8));
                rows.add(new Entry(rowId, "CURRENCY", null, id, "currency", null, null, total, null, null));
            } else {
                rows.add(existing.withQuantity(total));
            }
        }
        return reduced.withContainers(Map.of("CURRENCY", currency.withRows(rows)));
    }

    private static boolean sameCurrency(Entry row, String canonical) {
        return plainCurrency(row) && canonical.equals(canonicalId(row.itemId()));
    }

    private static boolean plainCurrency(Entry row) {
        return row != null && row.itemId() != null && !row.itemId().isBlank() && row.quantity() > 0
                && row.instanceId() == null && (row.instanceType() == null || row.instanceType().isBlank())
                && (row.metadata() == null || row.metadata().isBlank()) && "currency".equalsIgnoreCase(row.category());
    }

    private static boolean depositable(Entry row) {
        return plainCurrency(row) && row.slot() != null && row.slot() > 0
                && ("BAG".equals(row.container()) || "HOTBAR".equals(row.container()) && row.slot() <= 9);
    }

    private static long unitValue(Entry row) {
        return row.instanceId() == null && (row.instanceType() == null || row.instanceType().isBlank())
                && "currency".equalsIgnoreCase(row.category()) ? unitValue(row.itemId()) : 0L;
    }

    private static Container holder(View view) throws IOException {
        var holder = view.container("CURRENCY");
        if (holder != null) {
            if (!holder.enabled()) throw new IOException("通貨欄を利用できません");
            return holder;
        }
        UUID id = UUID.nameUUIDFromBytes(("astralrecord:inventory:v1:" + view.accountId() + ":GAME:CURRENCY")
                .getBytes(StandardCharsets.UTF_8));
        return new Container(id, "CURRENCY", null, null, null, List.of());
    }

    private static void rewriteGold(List<Entry> rows, long target, UUID operation) {
        Entry canonical = null;
        for (Entry row : rows) {
            if (unitValue(row) > 0L && GOLD_ITEM_ID.equalsIgnoreCase(row.itemId())) {
                canonical = row;
                break;
            }
        }
        rows.removeIf(row -> unitValue(row) > 0L);
        if (target <= 0L) return;
        if (canonical != null) {
            rows.add(canonical.withQuantity(target));
        } else {
            UUID id = UUID.nameUUIDFromBytes((operation + "/gold/" + GOLD_ITEM_ID).getBytes(StandardCharsets.UTF_8));
            rows.add(new Entry(id, "CURRENCY", null, GOLD_ITEM_ID, "currency", null, null, target, null, null));
        }
    }

    private static long saturatedAdd(long left, long right) {
        return right > Long.MAX_VALUE - left ? Long.MAX_VALUE : left + right;
    }
}
