package dev.astralrecord.server.feature.inventory.orb;

import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** オーブ・ゴールド・素材の減算と装備更新を一つの所持品 View にまとめる。 */
public final class OrbPayments {
    private static final Comparator<Entry> CONSUMPTION_ORDER = Comparator
            .comparingInt((Entry row) -> containerOrder(row.container()))
            .thenComparing(Entry::slot, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Entry::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Entry::id);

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

    public static boolean isOrbRow(Entry row) {
        return isNormal(row) && "orb".equalsIgnoreCase(row.category());
    }

    public static long inventoryOwned(View view, String item) {
        return view.entries().stream().filter(OrbPayments::isNormal)
                .filter(row -> item.equalsIgnoreCase(row.itemId())).mapToLong(Entry::quantity)
                .reduce(0L, OrbPayments::saturatedAdd);
    }

    public static long storageOwned(View view, String item) {
        if (!hasRemoteToken(view)) return 0L;
        var storage = view.container("STORAGE");
        if (storage == null || !storage.enabled()) return 0L;
        return storage.rows().stream().filter(OrbPayments::isOrbRow)
                .filter(row -> item.equalsIgnoreCase(row.itemId())).mapToLong(Entry::quantity)
                .reduce(0L, OrbPayments::saturatedAdd);
    }

    public static long owned(View view, String item) {
        return saturatedAdd(inventoryOwned(view, item), storageOwned(view, item));
    }

    public static boolean hasRemoteToken(View view) {
        return StorageService.hasOrbRemoteAccessToken(view);
    }

    public static long gold(View view) {
        return GoldCurrency.balance(view);
    }

    public static long saturatedAdd(long left, long right) {
        return right > Long.MAX_VALUE - left ? Long.MAX_VALUE : left + right;
    }

    public static View apply(View view, OrbRules.Plan plan, OrbRules.RuneChoice rune, OrbRules.Mutation mutation)
            throws IOException {
        boolean includeStorage = hasRemoteToken(view);
        var changed = consumeNormal(view, paymentAllocation(view, plan, rune, includeStorage), includeStorage);
        if (plan.gold() > 0) changed = GoldCurrency.change(changed, -plan.gold(), UUID.randomUUID());
        if (mutation.returnedRune() != null) changed = returnRune(changed, rune);
        return changed.withEquipment(plan.target().id(), mutation.equipment());
    }

    /** 実行時と同じ所持数・素材条件で、状態変化の決済エラーを表示用に調べる。 */
    public static Rejected transitionPaymentDenial(View view, OrbRules.Plan plan) {
        try {
            paymentAllocation(view, plan, null, hasRemoteToken(view));
            return null;
        } catch (Rejected failure) {
            return failure;
        }
    }

    private static Map<UUID, Long> paymentAllocation(View view, OrbRules.Plan plan, OrbRules.RuneChoice rune,
                                                     boolean includeStorage) throws Rejected {
        String orb = plan.orb().id();
        if (owned(view, orb) < 1) throw new Rejected("P_5289", 0);
        if (gold(view) < plan.gold()) throw new Rejected("P_5299", plan.gold());
        var needed = new LinkedHashMap<>(plan.materials());
        needed.merge(orb, 1L, Math::addExact);
        if (plan.boosts() > 0) needed.merge(OrbRules.BOOST_ITEM, (long) plan.boosts(), Math::addExact);
        if (rune != null && rune.slot() == null) needed.merge(rune.itemId(), 1L, Math::addExact);
        String missing = plan.orb().type() == OrbRules.Type.TRANSCENDENCE ? "P_5291" : "P_5289";
        var sourceRows = new ArrayList<>(view.entries().stream().filter(OrbPayments::isNormal).toList());
        if (includeStorage) {
            var storage = view.container("STORAGE");
            if (storage != null && storage.enabled()) {
                storage.rows().stream().filter(OrbPayments::isOrbRow).forEach(sourceRows::add);
            }
        }
        sourceRows.sort(CONSUMPTION_ORDER);
        var amounts = new HashMap<UUID, Long>();
        for (var requirement : needed.entrySet()) {
            long remaining = requirement.getValue();
            for (var row : sourceRows) {
                if (remaining == 0) break;
                if (!requirement.getKey().equalsIgnoreCase(row.itemId())) continue;
                long taken = Math.min(row.quantity() - amounts.getOrDefault(row.id(), 0L), remaining);
                if (taken > 0) amounts.merge(row.id(), taken, Math::addExact);
                remaining -= taken;
            }
            if (remaining != 0) throw new Rejected(missing, 0);
        }
        return amounts;
    }

    private static View consumeNormal(View view, Map<UUID, Long> amounts, boolean includeStorage) throws IOException {
        var changed = new HashMap<String, Container>();
        var containers = includeStorage ? List.of("BAG", "HOTBAR", "STORAGE") : List.of("BAG", "HOTBAR");
        for (String type : containers) {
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

    private static int containerOrder(String container) {
        if (container == null) return 3;
        return switch (container) {
            case "BAG" -> 0;
            case "HOTBAR" -> 1;
            case "STORAGE" -> 2;
            default -> 3;
        };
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
