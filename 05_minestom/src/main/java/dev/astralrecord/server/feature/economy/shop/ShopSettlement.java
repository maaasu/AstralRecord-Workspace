package dev.astralrecord.server.feature.economy.shop;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.persistence.InventoryEquipmentCreation;
import dev.astralrecord.server.feature.inventory.persistence.InventoryItemGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService;
import dev.astralrecord.server.feature.world.stellaseed.StellaItemData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** 支払いと購入品を同じ所持品の保存差分にまとめる。 */
public final class ShopSettlement {
    private static final List<String> NORMAL = List.of("BAG", "HOTBAR");
    private static final List<String> REMOTE_NORMAL = List.of("BAG", "HOTBAR", "STORAGE");
    private static final List<String> CURRENCY = List.of("CURRENCY");
    private static final List<String> REMOTE_CURRENCY = List.of("CURRENCY", "STORAGE");
    private static final Comparator<Entry> CONSUMPTION = Comparator
            .comparing(Entry::slot, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Entry::id);

    public record Requirement(String itemId, long required, long owned) {}
    public record Quote(long amount, long gold, long ownedGold, List<Requirement> costs,
                        boolean available, boolean inventoryFull) {
        public boolean hasFunds() {
            return ownedGold >= gold && costs.stream().allMatch(cost -> cost.owned() >= cost.required());
        }
    }

    public static final class Rejected extends IOException {
        private static final long serialVersionUID = 1L;
        private final String key;

        Rejected(String key) {
            super(key);
            this.key = key;
        }

        public String key() { return key; }
    }

    private record Plan(Quote quote, View afterEquipment, Map<UUID, Long> spent, boolean equipment) {}

    private ShopSettlement() {}

    public static Quote preview(View view, ShopCatalog.Product product, JsonObject item, int quantity)
            throws IOException {
        return plan(view, product, item, quantity).quote();
    }

    public static View purchase(View view, ShopCatalog.Product product, JsonObject item, int quantity, UUID operation)
            throws IOException {
        Plan plan = plan(view, product, item, quantity);
        Quote quote = plan.quote();
        if (!quote.available()) throw new Rejected("shop_item_unavailable");
        if (!quote.hasFunds()) throw new Rejected("P_5931");
        if (quote.inventoryFull()) throw new Rejected("P_5935");

        var paid = spendStacks(plan.afterEquipment(), plan.spent());
        if (quote.gold() != 0) paid = GoldCurrency.change(paid, -quote.gold(), operation);
        return give(paid, product, item, quote.amount(), plan.equipment(), operation);
    }

    private static Plan plan(View view, ShopCatalog.Product product, JsonObject item, int quantity)
            throws IOException {
        boolean equipment = "equipment".equals(product.category());
        StellaItemData.Kind stellaKind = StellaItemData.Kind.fromItemId(product.itemId());
        boolean unsupportedStella = stellaKind != null
                && stellaKind != StellaItemData.Kind.OBSERVATION_DISC
                && stellaKind != StellaItemData.Kind.STELLA_SEED;
        long amount = Math.multiplyExact((long) product.amount(), quantity);
        long gold = Math.multiplyExact(product.gold(), quantity);
        long ownedGold = GoldCurrency.balance(view);
        if (quantity < 1 || !product.available() || item == null || unsupportedStella
                || !product.category().equalsIgnoreCase(ShopCatalog.text(item, "category"))
                || equipment && !(item.get("equipment") instanceof JsonObject)) {
            return new Plan(new Quote(amount, gold, ownedGold, List.of(), false, false), view, Map.of(), equipment);
        }

        boolean remote = StorageService.hasStorageRemoteAccessToken(view);
        var spent = new HashMap<UUID, Long>();
        var spentEquipment = new HashMap<UUID, Long>();
        var individualIds = new HashSet<UUID>();
        var requirements = new ArrayList<Requirement>();
        for (var cost : product.costs()) {
            long needed = Math.multiplyExact(cost.amount(), quantity);
            boolean currency = cost.category().equals("currency");
            if (currency && GoldCurrency.denomination(cost.itemId()) == GoldCurrency.Denomination.NUGGET) {
                gold = Math.addExact(gold, needed);
                continue;
            }

            boolean individual = cost.category().equals("equipment");
            List<String> sources = currency ? (remote ? REMOTE_CURRENCY : CURRENCY) : (remote ? REMOTE_NORMAL : NORMAL);
            long owned = 0L;
            Set<UUID> counted = individual ? new HashSet<>() : Set.of();
            for (String source : sources) {
                for (Entry row : rows(view, source).stream().sorted(CONSUMPTION).toList()) {
                    if (!sameItem(cost.itemId(), row.itemId())) continue;
                    if (individual) {
                        if (!spendableEquipment(view, row) || individualIds.contains(row.instanceId())
                                || !counted.add(row.instanceId())) continue;
                        if (owned < needed) {
                            spentEquipment.put(row.id(), 1L);
                            individualIds.add(row.instanceId());
                        }
                        owned++;
                    } else if (ordinary(row) && currency == "currency".equalsIgnoreCase(row.category())) {
                        long available = row.quantity() - spent.getOrDefault(row.id(), 0L);
                        if (available <= 0) continue;
                        if (owned < needed) spent.merge(row.id(), Math.min(needed - owned, available), Math::addExact);
                        owned += Math.min(Long.MAX_VALUE - owned, available);
                    }
                }
            }
            requirements.add(new Requirement(cost.itemId(), needed, owned));
        }

        // Paper と同じく、装備素材の消費で空く枠を納品先の容量に含める。
        var afterEquipment = InventoryStore.discard(view, spentEquipment, remote);
        boolean full = !fits(afterEquipment, product, item, amount, equipment);
        var quote = new Quote(amount, gold, ownedGold, List.copyOf(requirements), true, full);
        return new Plan(quote, afterEquipment, spent, equipment);
    }

    private static boolean spendableEquipment(View view, Entry row) {
        if (row.instanceId() == null || !"EQUIPMENT".equals(row.instanceType()) || row.quantity() != 1
                || !validSlot(row)) return false;
        var instance = view.equipmentInstance(row.instanceId());
        return instance != null && view.accountId().toString().equalsIgnoreCase(ShopCatalog.text(instance, "accountId"))
                && !Boolean.parseBoolean(ShopCatalog.text(instance, "isProtected"))
                && !(instance.get("nexusRegisteredBooks") instanceof JsonArray books && !books.isEmpty())
                && (!"20a00474".equalsIgnoreCase(row.itemId())
                    || instance.get("nexusOrigins") instanceof JsonArray origins && !origins.isEmpty());
    }

    private static boolean validSlot(Entry row) {
        return row.slot() != null && row.slot() > 0 && (!"HOTBAR".equals(row.container()) || row.slot() <= 9);
    }

    private static boolean ordinary(Entry row) {
        return row.instanceId() == null && (row.instanceType() == null || row.instanceType().isBlank());
    }

    private static boolean sameItem(String first, String second) {
        return first != null && second != null && canonical(first).equalsIgnoreCase(canonical(second));
    }

    private static String canonical(String item) {
        return "astrald".equalsIgnoreCase(item) ? "99a00008" : item;
    }

    private static List<Entry> rows(View view, String type) {
        var holder = view.container(type);
        return holder == null || !holder.enabled() ? List.of() : holder.rows();
    }

    private static View spendStacks(View view, Map<UUID, Long> amounts) throws IOException {
        var changed = new HashMap<String, Container>();
        for (String type : List.of("CURRENCY", "BAG", "HOTBAR", "STORAGE")) {
            var holder = view.container(type);
            if (holder == null || !holder.enabled()) continue;
            var rows = new ArrayList<Entry>();
            boolean touched = false;
            boolean removed = false;
            for (var row : holder.rows()) {
                long used = amounts.getOrDefault(row.id(), 0L);
                if (used == 0) rows.add(row);
                else if (used < row.quantity()) rows.add(row.withQuantity(row.quantity() - used));
                else removed = true;
                touched |= used > 0;
            }
            if (touched) changed.put(type, holder.withRows(removed && type.equals("BAG") ? InventoryStore.compactBag(rows) : rows));
        }
        return view.withContainers(changed);
    }

    private static boolean fits(View view, ShopCatalog.Product product, JsonObject item, long amount, boolean equipment) {
        if (StellaItemData.Kind.fromItemId(product.itemId()) != null) {
            return amount <= InventoryItemGrant.freeBagSlots(view);
        }
        boolean currency = "currency".equals(product.category());
        if (!currency && !equipment && "orb".equalsIgnoreCase(product.category())
                && StorageService.canStoreAcquiredOrb(view, product.itemId(), amount)) {
            return true;
        }
        String type = currency ? "CURRENCY" : "BAG";
        var holder = view.container(type);
        if (holder != null && !holder.enabled()) return false;
        var rows = rows(view, type);
        if (currency) {
            for (var row : rows) {
                if (ordinary(row) && sameItem(product.itemId(), row.itemId()) && row.metadata() == null)
                    return amount <= Long.MAX_VALUE - row.quantity();
            }
            return currencySlot(holder, rows) != null;
        }

        var reserved = new HashSet<Integer>();
        int stack = stackSize(item, equipment);
        for (var row : rows) {
            if (row.slot() == null || row.slot() < 1 || row.slot() > view.unlockedBagSlots()) continue;
            reserved.add(row.slot());
            if (mergeable(row, product, stack))
                amount -= Math.min(amount, stack - row.quantity());
        }
        return amount <= (long) (view.unlockedBagSlots() - reserved.size()) * stack;
    }

    private static View give(View view, ShopCatalog.Product product, JsonObject item, long amount, boolean equipment,
                             UUID operation) throws IOException {
        StellaItemData.Kind stellaKind = StellaItemData.Kind.fromItemId(product.itemId());
        if (stellaKind != null) {
            if (!fits(view, product, item, amount, equipment)) throw new Rejected("P_5935");
            View granted = view;
            var rng = ThreadLocalRandom.current();
            for (long i = 0; i < amount; i++) {
                StellaItemData.Instance created = switch (stellaKind) {
                    case OBSERVATION_DISC -> StellaItemData.createPlainDisc();
                    case STELLA_SEED -> StellaItemData.rollSeedFromGoldShop(rng);
                    default -> throw new Rejected("shop_item_unavailable");
                };
                granted = InventoryItemGrant.grantStellaItem(
                        granted, created.instanceId(), created.kind().itemId,
                        created.toDetailsJson(), created.toSnapshotPayload(), operation);
            }
            return granted;
        }
        boolean currency = "currency".equals(product.category());
        if (!currency && !equipment && "orb".equalsIgnoreCase(product.category())) {
            var stored = StorageService.storeAcquiredOrb(view, product.itemId(), amount, operation);
            if (stored != view) return stored;
        }
        String type = currency ? "CURRENCY" : "BAG";
        var holder = view.container(type);
        if (!fits(view, product, item, amount, equipment)) throw new Rejected("P_5935");
        List<Entry> rows = new ArrayList<>(rows(view, type));
        if (holder == null) holder = newHolder(view, type);
        if (currency) {
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.get(i);
                if (ordinary(row) && sameItem(product.itemId(), row.itemId()) && row.metadata() == null) {
                    rows.set(i, row.withQuantity(Math.addExact(row.quantity(), amount)));
                    return view.withContainers(Map.of(type, holder.withRows(rows)));
                }
            }
            rows.add(row(type, currencySlot(holder, rows), product, null, amount));
            return view.withContainers(Map.of(type, holder.withRows(rows)));
        }

        int maxStack = stackSize(item, equipment);
        var occupied = new HashSet<Integer>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (row.slot() == null || row.slot() < 1 || row.slot() > view.unlockedBagSlots()) continue;
            occupied.add(row.slot());
            if (amount > 0 && mergeable(row, product, maxStack)) {
                long count = Math.min(amount, maxStack - row.quantity());
                rows.set(i, row.withQuantity(row.quantity() + count));
                amount -= count;
            }
        }
        var created = new ArrayList<UUID>();
        for (int slot = 1; amount > 0 && slot <= view.unlockedBagSlots(); slot++) {
            if (occupied.contains(slot)) continue;
            UUID instance = equipment ? UUID.randomUUID() : null;
            if (instance != null) created.add(instance);
            long count = Math.min(amount, maxStack);
            rows.add(row(type, slot, product, instance, count));
            amount -= count;
        }
        var granted = view.withContainers(Map.of(type, holder.withRows(rows)));
        for (var id : created) {
            var data = InventoryEquipmentCreation.create(item, id, view.accountId(), Instant.now().toString());
            granted = granted.withNewEquipment(id, data);
        }
        return granted;
    }

    private static Integer currencySlot(Container holder, List<Entry> rows) {
        int limit = holder == null ? Integer.MAX_VALUE : Objects.requireNonNullElse(holder.capacity(), Integer.MAX_VALUE);
        var occupied = new HashSet<Integer>();
        for (var row : rows) if (row.slot() != null && row.slot() > 0) occupied.add(row.slot());
        int slot = 1;
        while (slot < limit && occupied.contains(slot)) slot++;
        return slot <= limit && !occupied.contains(slot) ? slot : null;
    }

    private static int stackSize(JsonObject item, boolean equipment) {
        return equipment ? 1 : Math.max(1, ShopCatalog.number(item, "maxStack", 1));
    }

    private static boolean mergeable(Entry row, ShopCatalog.Product product, int maxStack) {
        return maxStack > 1 && ordinary(row) && row.metadata() == null && row.quantity() < maxStack
                && sameItem(product.itemId(), row.itemId()) && product.category().equalsIgnoreCase(row.category());
    }

    private static Entry row(String type, Integer slot, ShopCatalog.Product product, UUID instance, long amount) {
        return new Entry(UUID.randomUUID(), type, slot, product.itemId(), product.category(), instance,
                instance == null ? null : "EQUIPMENT", amount, null, null);
    }

    private static Container newHolder(View view, String type) {
        UUID id = UUID.nameUUIDFromBytes(("astralrecord:inventory:v1:" + view.accountId() + ":GAME:" + type)
                .getBytes(StandardCharsets.UTF_8));
        return new Container(id, type, null, null, null, List.of());
    }
}
