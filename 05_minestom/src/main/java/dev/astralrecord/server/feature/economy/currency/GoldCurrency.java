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

/** Paper と共有 API が持つ正規・旧ゴールド ID を、キャラクターの通貨欄で扱う。 */
public final class GoldCurrency {
    public static final String ASTRALD_ITEM_ID = "99a00008";
    public enum Denomination {
        NUGGET("99a00001", 1, "gold", "ast_gold"),
        COIN("99a00002", 10, "gold_coin"),
        INGOT("99a00003", 100, "gold_ingot"),
        BLOCK("99a00004", 1_000, "gold_block"),
        DIAMOND("99a00005", 10_000, "gold_diamond"),
        CRYSTAL("99a00006", 100_000, "gold_diamond_block"),
        CORE("99a00007", 1_000_000, "yggdrasil_star_core");

        private final String itemId;
        private final long value;
        private final List<String> aliases;

        Denomination(String itemId, long value, String... aliases) {
            this.itemId = itemId;
            this.value = value;
            this.aliases = List.of(aliases);
        }

        public String itemId() { return itemId; }
        public long value() { return value; }
        public Denomination higher() { return this == CORE ? null : ORDER.get(ordinal() + 1); }
        public Denomination lower() { return this == NUGGET ? null : ORDER.get(ordinal() - 1); }
    }

    private static final List<Denomination> ORDER = List.of(Denomination.values());
    private static final Map<String, Denomination> DENOMINATIONS = denominationIds();

    private GoldCurrency() {}

    private static Map<String, Denomination> denominationIds() {
        var result = new HashMap<String, Denomination>();
        for (var denomination : ORDER) {
            result.put(denomination.itemId, denomination);
            for (String id : denomination.aliases) result.put(id, denomination);
        }
        return Map.copyOf(result);
    }

    public static Denomination denomination(String id) {
        return id == null ? null : DENOMINATIONS.get(id.toLowerCase(Locale.ROOT));
    }

    public static String canonicalId(String id) {
        String normalized = id.toLowerCase(Locale.ROOT);
        Denomination gold = denomination(normalized);
        if (gold != null) return gold.itemId();
        return normalized.equals("astrald") ? ASTRALD_ITEM_ID : normalized;
    }

    public static List<Entry> rows(View view) {
        var holder = view.container("CURRENCY");
        return holder == null || !holder.enabled() ? List.of() : holder.rows();
    }

    public static long count(View view, Denomination denomination) {
        long count = 0;
        for (var row : rows(view))
            if (denomination == denomination(row)) count = saturatedAdd(count, row.quantity());
        return count;
    }

    public static long balance(View view) {
        long total = 0;
        for (var row : rows(view)) {
            var denomination = denomination(row);
            if (denomination == null) continue;
            long value = denomination.value;
            total = saturatedAdd(total, row.quantity() > Long.MAX_VALUE / value ? Long.MAX_VALUE : row.quantity() * value);
        }
        return total;
    }

    public static View change(View view, long signedAmount, UUID operation) throws IOException {
        if (signedAmount == 0) return view;
        if (signedAmount == Long.MIN_VALUE) throw new IOException("取引額が上限を超えています");
        var holder = holder(view);
        var rows = new ArrayList<>(holder.rows());
        if (signedAmount > 0) {
            if (balance(view) > Long.MAX_VALUE - signedAmount) throw new IOException("ゴールド残高が上限を超えます");
            credit(rows, signedAmount, ORDER.size() - 1, operation);
        } else {
            long cost = -signedAmount;
            for (var denom : ORDER) {
                long consumed = take(rows, denom, cost / denom.value);
                cost -= consumed * denom.value;
                if (cost == 0) break;
                if (take(rows, denom, 1) == 0) continue;
                // 下位額面を使い切った後、額面を一枚だけ崩して釣りを戻す。
                credit(rows, denom.value - cost, denom.ordinal() - 1, operation);
                cost = 0;
                break;
            }
            if (cost != 0) throw new IOException("ゴールドが不足しています");
        }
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
            for (long debit : debits.values()) total = Math.addExact(total, debit);
            var denomination = denomination(id);
            if (denomination != null) Math.addExact(balance(view), Math.multiplyExact(total, denomination.value()));
            for (Entry row : rows) {
                if (sameCurrency(row, id)) total = Math.addExact(total, row.quantity());
            }
        } catch (ArithmeticException overflow) {
            throw new IOException("通貨の残高が上限を超えます", overflow);
        }
        var existing = rows.stream().filter(row -> sameCurrency(row, id) && id.equalsIgnoreCase(row.itemId()))
                .findFirst().orElse(null);
        rows.removeIf(row -> sameCurrency(row, id));
        if (existing == null) {
            UUID rowId = UUID.nameUUIDFromBytes((operation + "/currency/" + id).getBytes(StandardCharsets.UTF_8));
            rows.add(new Entry(rowId, "CURRENCY", null, id, "currency", null, null, total, null, null));
        } else {
            rows.add(existing.withQuantity(total));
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

    public static View exchange(View view, Denomination source, boolean up, boolean all, UUID operation)
            throws IOException {
        var target = up ? source.higher() : source.lower();
        if (target == null) throw new IOException("この額面は両替できません");
        var holder = holder(view);
        long sourceUnits = up ? target.value / source.value : 1;
        long targetUnits = up ? 1 : source.value / target.value;
        long available = count(view, source) / sourceUnits;
        long exchanges = all ? available : Math.min(1, available);
        if (exchanges == 0 || exchanges > Long.MAX_VALUE / targetUnits)
            throw new IOException("両替できる数量がありません");
        var rows = new ArrayList<>(holder.rows());
        long quantity = exchanges * sourceUnits;
        if (take(rows, source, quantity) != quantity) throw new IOException("両替する通貨が不足しています");
        add(rows, target, exchanges * targetUnits, operation);
        return view.withContainers(Map.of("CURRENCY", holder.withRows(rows)));
    }

    private static Denomination denomination(Entry row) {
        return row.instanceId() == null && (row.instanceType() == null || row.instanceType().isBlank())
                && "currency".equalsIgnoreCase(row.category()) ? denomination(row.itemId()) : null;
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

    private static long take(List<Entry> rows, Denomination from, long amount) {
        long left = amount;
        var cursor = rows.listIterator();
        while (left > 0 && cursor.hasNext()) {
            var row = cursor.next();
            if (denomination(row) != from) continue;
            long consumed = Math.min(left, row.quantity());
            if (consumed == row.quantity()) cursor.remove();
            else cursor.set(row.withQuantity(row.quantity() - consumed));
            left -= consumed;
        }
        return amount - left;
    }

    private static void credit(List<Entry> rows, long amount, int highest, UUID operation) {
        for (int index = highest; index >= 0 && amount > 0; index--) {
            var denom = ORDER.get(index);
            long quantity = amount / denom.value;
            if (quantity > 0) add(rows, denom, quantity, operation);
            amount %= denom.value;
        }
    }

    private static void add(List<Entry> rows, Denomination denom, long quantity, UUID operation) {
        var cursor = rows.listIterator();
        while (quantity > 0 && cursor.hasNext()) {
            var row = cursor.next();
            if (denomination(row) != denom || !denom.itemId.equalsIgnoreCase(row.itemId())) continue;
            long added = Math.min(quantity, Long.MAX_VALUE - row.quantity());
            if (added > 0) cursor.set(row.withQuantity(row.quantity() + added));
            quantity -= added;
        }
        if (quantity == 0) return;
        UUID id = UUID.nameUUIDFromBytes((operation + "/gold/" + denom.itemId).getBytes(StandardCharsets.UTF_8));
        rows.add(new Entry(id, "CURRENCY", null, denom.itemId, "currency", null, null, quantity, null, null));
    }

    private static long saturatedAdd(long left, long right) {
        return right > Long.MAX_VALUE - left ? Long.MAX_VALUE : left + right;
    }
}
