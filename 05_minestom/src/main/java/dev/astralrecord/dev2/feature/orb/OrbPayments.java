package dev.astralrecord.dev2.feature.orb;

import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** オーブ・ゴールド・素材の減算と装備更新を一つの所持品 View にまとめる。 */
public final class OrbPayments {
    private static final Comparator<Entry> CONSUMPTION_ORDER = Comparator
            .comparing(Entry::container)
            .thenComparing(Entry::slot, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Entry::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Entry::id);
    private static final List<String> GOLD_IDS = List.of(
            "99a00001", "99a00002", "99a00003", "99a00004", "99a00005", "99a00006", "99a00007");
    private static final List<String> LEGACY_GOLD_IDS = List.of(
            "gold", "gold_coin", "gold_ingot", "gold_block", "gold_diamond", "gold_diamond_block", "yggdrasil_star_core");
    private static final long[] DENOMINATIONS = {1, 10, 100, 1_000, 10_000, 100_000, 1_000_000};

    private OrbPayments() {}

    public static final class Rejected extends IOException {
        private final String key;
        private final long gold;

        Rejected(String key, long gold) {
            super(key);
            this.key = key;
            this.gold = gold;
        }

        public String key() { return key; }
        public long gold() { return gold; }
    }

    public static boolean isNormal(Entry row) {
        return row.itemId() != null && row.instanceId() == null
                && (row.instanceType() == null || row.instanceType().isBlank());
    }

    public static long owned(View view, String item) {
        return view.entries().stream().filter(OrbPayments::isNormal)
                .filter(row -> item.equalsIgnoreCase(row.itemId())).mapToLong(Entry::quantity)
                .reduce(0L, OrbPayments::saturatedAdd);
    }

    public static boolean hasRemoteToken(View view) {
        return currency(view).stream().anyMatch(row -> isNormal(row) && row.quantity() > 0
                && OrbRules.REMOTE_TOKEN.equalsIgnoreCase(row.itemId()));
    }

    public static long gold(View view) {
        long total = 0;
        for (var row : currency(view)) {
            int index = goldIndex(row);
            if (index < 0) continue;
            long value = DENOMINATIONS[index];
            total = saturatedAdd(total, row.quantity() > Long.MAX_VALUE / value ? Long.MAX_VALUE : row.quantity() * value);
        }
        return total;
    }

    public static long saturatedAdd(long left, long right) {
        return right > Long.MAX_VALUE - left ? Long.MAX_VALUE : left + right;
    }

    public static View apply(View view, OrbRules.Plan plan, OrbRules.RuneChoice rune, OrbRules.Mutation mutation)
            throws IOException {
        String orb = plan.orb().id();
        if (owned(view, orb) < 1) throw new Rejected("P_5289", 0);
        if (gold(view) < plan.gold()) throw new Rejected("P_5299", plan.gold());
        var needed = new LinkedHashMap<>(plan.materials());
        needed.merge(orb, 1L, Math::addExact);
        if (plan.boosts() > 0) needed.merge(OrbRules.BOOST_ITEM, (long) plan.boosts(), Math::addExact);
        if (rune != null && rune.slot() == null) needed.merge(rune.itemId(), 1L, Math::addExact);
        var changed = consumeNormal(view, needed, plan.orb().type() == OrbRules.Type.TRANSCENDENCE ? "P_5291" : "P_5289");
        if (plan.gold() > 0) changed = spendGold(changed, plan.gold());
        if (mutation.returnedRune() != null) changed = returnRune(changed, rune);
        return changed.withEquipment(plan.target().id(), mutation.equipment());
    }

    private static View consumeNormal(View view, Map<String, Long> needed, String missing) throws IOException {
        var available = view.entries().stream().filter(OrbPayments::isNormal).sorted(CONSUMPTION_ORDER).toList();
        var amounts = new HashMap<UUID, Long>();
        for (var requirement : needed.entrySet()) {
            long remaining = requirement.getValue();
            for (var row : available) {
                if (remaining == 0) break;
                if (!requirement.getKey().equalsIgnoreCase(row.itemId())) continue;
                long taken = Math.min(row.quantity() - amounts.getOrDefault(row.id(), 0L), remaining);
                if (taken > 0) amounts.merge(row.id(), taken, Math::addExact);
                remaining -= taken;
            }
            if (remaining != 0) throw new Rejected(missing, 0);
        }
        var changed = new HashMap<String, Container>();
        for (String type : List.of("BAG", "HOTBAR")) {
            Container holder = view.container(type);
            if (holder == null || !holder.enabled()) continue;
            var rows = new ArrayList<Entry>();
            boolean touched = false;
            boolean removed = false;
            for (var row : holder.rows()) {
                long used = amounts.getOrDefault(row.id(), 0L);
                touched |= used > 0;
                if (used == row.quantity()) removed = true;
                else rows.add(used == 0 ? row : withQuantity(row, row.quantity() - used));
            }
            if (touched) changed.put(type, withRows(holder, removed && type.equals("BAG")
                    ? InventoryStore.compactBag(rows) : rows));
        }
        return view.withContainers(changed);
    }

    private static View spendGold(View view, long cost) throws IOException {
        long[] amounts = new long[DENOMINATIONS.length];
        var rows = new ArrayList<Entry>();
        var original = new HashMap<Integer, Entry>();
        for (var row : currency(view)) {
            int index = goldIndex(row);
            if (index < 0) {
                rows.add(row);
            } else {
                amounts[index] = Math.addExact(amounts[index], row.quantity());
                if (GOLD_IDS.get(index).equalsIgnoreCase(row.itemId())) original.putIfAbsent(index, row);
            }
        }
        for (int index = 0; index < DENOMINATIONS.length && cost > 0; index++) {
            long value = DENOMINATIONS[index];
            long units = Math.min(amounts[index], cost / value);
            amounts[index] -= units;
            cost -= units * value;
            if (cost == 0 || amounts[index] == 0) continue;
            // 使う額面を必要最小限だけ崩し、釣りは上位額面から戻す。
            amounts[index]--;
            long change = value - cost;
            for (int smaller = index - 1; smaller >= 0; smaller--) {
                amounts[smaller] = Math.addExact(amounts[smaller], change / DENOMINATIONS[smaller]);
                change %= DENOMINATIONS[smaller];
            }
            cost = 0;
        }
        if (cost != 0) throw new Rejected("P_5299", cost);
        for (int index = 0; index < amounts.length; index++) {
            if (amounts[index] == 0) continue;
            Entry row = original.get(index);
            rows.add(row == null ? newEntry("CURRENCY", null, GOLD_IDS.get(index), "currency", amounts[index])
                    : withQuantity(row, amounts[index]));
        }
        return view.withContainers(Map.of("CURRENCY", withRows(view.container("CURRENCY"), rows)));
    }

    private static View returnRune(View view, OrbRules.RuneChoice rune) throws IOException {
        var holder = view.container("BAG");
        if (holder != null && !holder.enabled()) throw new Rejected("P_5992", 0);
        var rows = new ArrayList<>(holder == null ? List.<Entry>of() : holder.rows());
        int maxStack = Math.max(1, OrbRules.number(rune.master(), "maxStack"));
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            if (isNormal(row) && rune.itemId().equals(row.itemId()) && row.quantity() < maxStack
                    && row.slot() != null && row.slot() > 0 && row.slot() <= view.unlockedBagSlots()) {
                rows.set(index, withQuantity(row, row.quantity() + 1));
                return view.withContainers(Map.of("BAG", withRows(holder, rows)));
            }
        }
        var occupied = new HashSet<Integer>();
        for (var row : rows) occupied.add(row.slot());
        int slot = 1;
        while (slot <= view.unlockedBagSlots() && occupied.contains(slot)) slot++;
        if (slot > view.unlockedBagSlots()) throw new Rejected("P_5992", 0);
        rows.add(newEntry("BAG", slot, rune.itemId(), OrbRules.text(rune.master(), "category"), 1));
        if (holder == null) {
            UUID id = UUID.nameUUIDFromBytes(("astralrecord:inventory:v1:" + view.accountId() + ":GAME:BAG")
                    .getBytes(StandardCharsets.UTF_8));
            holder = new Container(id, "BAG", null, null, null, List.of());
        }
        return view.withContainers(Map.of("BAG", withRows(holder, rows)));
    }

    private static List<Entry> currency(View view) {
        Container holder = view.container("CURRENCY");
        return holder == null || !holder.enabled() ? List.of() : holder.rows();
    }

    private static int goldIndex(Entry row) {
        if (!isNormal(row) || !"currency".equalsIgnoreCase(row.category())) return -1;
        String id = row.itemId().toLowerCase(Locale.ROOT);
        if (id.equals("ast_gold")) return 0;
        int index = GOLD_IDS.indexOf(id);
        return index >= 0 ? index : LEGACY_GOLD_IDS.indexOf(id);
    }

    private static Container withRows(Container holder, List<Entry> rows) {
        return new Container(holder.id(), holder.type(), holder.capacity(), holder.metadata(),
                holder.version(), rows, holder.enabled());
    }

    private static Entry withQuantity(Entry row, long quantity) {
        return new Entry(row.id(), row.container(), row.slot(), row.itemId(), row.category(),
                row.instanceId(), row.instanceType(), quantity, row.metadata(), row.updatedAt(), row.createdAt());
    }

    private static Entry newEntry(String type, Integer slot, String itemId, String category, long quantity) {
        return new Entry(UUID.randomUUID(), type, slot, itemId, category, null, null, quantity, null, null,
                Instant.now().toString());
    }
}
