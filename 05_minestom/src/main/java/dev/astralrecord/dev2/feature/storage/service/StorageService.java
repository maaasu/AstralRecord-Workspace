package dev.astralrecord.dev2.feature.storage.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** 表示時点の本人の所持行から、一度の版付き保存で個人倉庫へ入出庫する。 */
public final class StorageService {
    private static final int PAGE_SIZE = 45;
    private static final int BASE_PAGES = 5;
    private static final String EXPANSION_TOKEN = "99a00009";
    private static final String ACQUIRED_AT = "acquiredAt";
    private static final Comparator<Entry> CONSUMPTION_ORDER = Comparator
            .comparing(Entry::kind)
            .thenComparing(Entry::slot, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Entry::id);

    public enum Kind { BAG, HOTBAR, STORAGE, CURRENCY }
    public enum Amount { ONE, HALF, STACK, ALL }
    public enum Reason { NO_SPACE, ITEM_UNAVAILABLE, PROTECTED }

    public static final class MoveRejected extends IOException {
        private final Reason reason;

        private MoveRejected(Reason reason) {
            super(switch (reason) {
                case NO_SPACE -> "移動先に空きがありません";
                case ITEM_UNAVAILABLE -> "指定のアイテムは移動できません";
                case PROTECTED -> "装備中のアイテムは移動できません";
            });
            this.reason = reason;
        }

        public Reason reason() { return reason; }
    }

    public record Entry(UUID id, Kind kind, Integer slot, String itemId, String category,
                        UUID instanceId, String instanceType, long quantity, String metadataJson,
                        String createdAt, String updatedAt) {
        public boolean legacyPet() {
            return itemId == null && instanceId != null
                    && ("PET".equalsIgnoreCase(instanceType) || "PET_EGG".equalsIgnoreCase(instanceType));
        }

        boolean stack() {
            return instanceId == null && (instanceType == null || instanceType.isBlank());
        }

        Entry at(UUID newId, Kind destination, Integer newSlot, long count, String metadata) {
            return new Entry(newId, destination, newSlot, itemId, category, instanceId, instanceType,
                    count, metadata, createdAt, id.equals(newId) ? updatedAt : null);
        }

        Entry withQuantity(long count) {
            return at(id, kind, slot, count, metadataJson);
        }
    }

    public static final class View {
        private final UUID playerId, accountId;
        private final MasterData.Snapshot masters;
        private final Map<Kind, StorageSnapshot.Parent> inventories;
        private final int bagSlots;
        private final Set<UUID> equipped;
        private final List<Entry> expansionTokens;
        private final int maxPages;

        private View(UUID playerId, UUID accountId, MasterData.Snapshot masters,
                     Map<Kind, StorageSnapshot.Parent> inventories, InventoryStore.View inventory) {
            this.playerId = playerId;
            this.accountId = accountId;
            this.masters = masters;
            this.inventories = Map.copyOf(inventories);
            bagSlots = inventory.unlockedBagSlots();
            var active = new HashSet<UUID>();
            for (var equipment : inventory.equipped()) active.add(equipment.instanceId());
            var pet = inventory.equippedPet();
            if (pet != null && pet.instanceId() != null) active.add(pet.instanceId());
            equipped = Set.copyOf(active);
            expansionTokens = entries(Kind.CURRENCY).stream()
                    .filter(row -> row.stack() && EXPANSION_TOKEN.equalsIgnoreCase(row.itemId())).toList();
            long pages = BASE_PAGES;
            for (var token : expansionTokens)
                pages = Math.min(Integer.MAX_VALUE, pages + Math.min(Integer.MAX_VALUE, token.quantity()));
            maxPages = (int) pages;
        }

        public UUID accountId() { return accountId; }

        public List<Entry> entries(Kind kind) {
            var parent = inventories.get(kind);
            return parent == null || !parent.enabled() ? List.of() : parent.rows();
        }

        public JsonObject item(String id) { return id == null ? null : masters.item(id); }

        public List<String> tags() {
            var ids = new TreeSet<String>();
            for (var item : masters.items().values()) {
                var tags = item.get("tags");
                if (tags == null || !tags.isJsonArray()) continue;
                for (var tag : tags.getAsJsonArray())
                    if (tag.isJsonPrimitive() && tag.getAsJsonPrimitive().isString()) ids.add(tag.getAsString());
            }
            return List.copyOf(ids);
        }

        public int maxPages() { return maxPages; }
        public int entryLimit() { return (int) Math.min(Integer.MAX_VALUE, (long) maxPages * PAGE_SIZE); }

        private StorageSnapshot.Parent destination(Kind kind) throws MoveRejected {
            var parent = inventories.get(kind);
            if (parent == null) return StorageSnapshot.Parent.empty(accountId, kind);
            if (!parent.enabled()) throw rejected(Reason.ITEM_UNAVAILABLE);
            return parent;
        }
    }

    private final AstralApi api;

    public StorageService(AstralApi api) {
        this.api = Objects.requireNonNull(api);
    }

    public View load(UUID player, UUID account, MasterData.Snapshot masters, InventoryStore.View inventory)
            throws IOException {
        api.inventoryAccount(player, account);
        return new View(player, account, masters, StorageSnapshot.load(api, account), inventory);
    }

    public long transfer(View shown, UUID lease, UUID operation, Kind source, UUID entry, Amount amount)
            throws IOException {
        if (source == null || source == Kind.CURRENCY || entry == null || amount == null)
            throw rejected(Reason.ITEM_UNAVAILABLE);
        var selected = shown.entries(source).stream().filter(candidate -> entry.equals(candidate.id()))
                .findFirst().orElseThrow(() -> rejected(Reason.ITEM_UNAVAILABLE));
        if (source != Kind.STORAGE && !visibleSource(selected)) throw rejected(Reason.ITEM_UNAVAILABLE);
        if (selected.instanceId() != null && shown.equipped.contains(selected.instanceId()))
            throw rejected(Reason.PROTECTED);
        var item = shown.item(selected.itemId());
        if ((item == null && !selected.legacyPet()) || (!selected.stack() && selected.quantity() != 1))
            throw rejected(Reason.ITEM_UNAVAILABLE);
        long maxStack = selected.stack() ? Math.max(1, item.get("maxStack").getAsLong()) : 1;
        var snapshot = new StorageSnapshot(operation);
        long moved = source == Kind.STORAGE
                ? withdraw(shown, snapshot, selected, amount, maxStack)
                : deposit(shown, snapshot, selected, amount, maxStack);
        snapshot.submit(api, shown.playerId, shown.accountId, lease);
        return moved;
    }

    private static boolean visibleSource(Entry row) {
        return row.slot() != null && row.slot() > 0 && (row.kind() != Kind.HOTBAR || row.slot() <= 9);
    }

    private static long deposit(View shown, StorageSnapshot snapshot, Entry selected, Amount amount, long maxStack)
            throws MoveRejected {
        var storage = shown.destination(Kind.STORAGE);
        var existing = storage.rows().stream().filter(row -> sameStack(row, selected)).findFirst().orElse(null);
        if (existing == null && storage.rows().size() >= shown.entryLimit()) throw rejected(Reason.NO_SPACE);

        if (!selected.stack()) {
            var source = snapshot.edit(shown.inventories.get(selected.kind()));
            source.remove(selected);
            if (selected.kind() == Kind.BAG) compactBag(source);
            snapshot.edit(storage).replaceAll().put(selected.at(selected.id(), Kind.STORAGE,
                    nextStorageSlot(storage.rows()), 1, storageMetadata(selected)));
            guardExpansion(shown, snapshot, storage);
            return 1;
        }

        var batch = new ArrayList<Entry>();
        shown.entries(Kind.BAG).stream().filter(row -> sameStack(row, selected)).forEach(batch::add);
        shown.entries(Kind.HOTBAR).stream().filter(StorageService::visibleSource)
                .filter(row -> sameStack(row, selected)).forEach(batch::add);
        batch.sort(CONSUMPTION_ORDER);
        long requested = switch (amount) {
            case ONE -> 1;
            case HALF -> half(maxStack);
            case STACK -> maxStack;
            case ALL -> total(batch);
        };
        long moved = 0;
        boolean removedBagRow = false;
        // クリック元と消費順で先行する所持行が異なる場合も、表示時点の版を照合する。
        snapshot.edit(shown.inventories.get(selected.kind())).expect(selected);
        for (var row : batch) {
            if (moved == requested) break;
            long take = Math.min(row.quantity(), requested - moved);
            deduct(snapshot.edit(shown.inventories.get(row.kind())), row, take);
            removedBagRow |= row.kind() == Kind.BAG && take == row.quantity();
            moved += take;
        }
        if (removedBagRow) compactBag(snapshot.edit(shown.inventories.get(Kind.BAG)));
        var change = snapshot.edit(storage);
        if (existing != null) {
            change.put(existing.withQuantity(add(existing.quantity(), moved)));
        } else {
            int slot = nextStorageSlot(storage.rows());
            change.replaceAll().put(selected.at(snapshot.newRowId(Kind.STORAGE, slot), Kind.STORAGE,
                    slot, moved, storageMetadata(selected)));
            guardExpansion(shown, snapshot, storage);
        }
        return moved;
    }

    // Paper と同様、バッグの行が消えたときだけ残っている行を順番に詰める。
    // ホットバーはショートカット位置を保ち、移動したバッグ行は同じ版付き保存に含める。
    private static void compactBag(StorageSnapshot.Edit bag) {
        var rows = bag.rows().stream().sorted(Comparator
                .comparing(Entry::slot, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Entry::createdAt)
                .thenComparing(Entry::id)).toList();
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            int slot = index + 1;
            if (!Objects.equals(row.slot(), slot))
                bag.put(row.at(row.id(), Kind.BAG, slot, row.quantity(), row.metadataJson()));
        }
    }

    private static void guardExpansion(View shown, StorageSnapshot snapshot, StorageSnapshot.Parent storage) {
        if (storage.rows().size() < PAGE_SIZE * BASE_PAGES) return;
        var currency = snapshot.edit(shown.inventories.get(Kind.CURRENCY));
        shown.expansionTokens.forEach(currency::expect);
    }

    private static long withdraw(View shown, StorageSnapshot snapshot, Entry row, Amount amount, long maxStack)
            throws MoveRejected {
        long requested = switch (amount) {
            case ONE -> 1;
            case HALF -> half(row.quantity());
            case STACK -> Math.min(row.quantity(), maxStack);
            case ALL -> row.quantity();
        };
        Kind destination = row.stack() && "currency".equalsIgnoreCase(row.category()) ? Kind.CURRENCY : Kind.BAG;
        var target = snapshot.edit(shown.destination(destination)).replaceAll();
        long moved = destination == Kind.CURRENCY
                ? withdrawCurrency(snapshot, target, row, requested)
                : withdrawBag(shown, snapshot, target, row, requested, maxStack);
        if (moved == 0) throw rejected(Reason.NO_SPACE);
        deduct(snapshot.edit(shown.inventories.get(Kind.STORAGE)), row, moved);
        return moved;
    }

    private static long withdrawCurrency(StorageSnapshot snapshot, StorageSnapshot.Edit target, Entry source,
                                         long requested) throws MoveRejected {
        var old = target.rows().stream().filter(row -> sameStack(row, source))
                .sorted(Comparator.comparing(Entry::slot, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        long stored = total(old);
        long moved = Math.min(requested, Long.MAX_VALUE - stored);
        if (moved == 0) return 0;
        if (old.isEmpty()) {
            target.put(source.at(snapshot.newRowId(Kind.CURRENCY, null), Kind.CURRENCY, null, moved,
                    withoutAcquiredAt(source.metadataJson())));
        } else {
            var first = old.getFirst();
            old.forEach(target::remove);
            target.put(first.at(first.id(), Kind.CURRENCY, null, stored + moved, first.metadataJson()));
        }
        return moved;
    }

    private static long withdrawBag(View shown, StorageSnapshot snapshot, StorageSnapshot.Edit target,
                                    Entry source, long requested, long maxStack) {
        var rows = target.rows();
        long remaining = requested;
        for (var row : rows) {
            if (remaining == 0) break;
            if (!sameStack(row, source) || row.slot() == null || row.slot() < 1 || row.slot() > shown.bagSlots
                    || row.quantity() >= maxStack) continue;
            long moved = Math.min(remaining, maxStack - row.quantity());
            target.put(row.withQuantity(row.quantity() + moved));
            remaining -= moved;
        }
        var occupied = new HashSet<Integer>();
        int unassigned = 0;
        for (var row : rows) {
            Integer existing = row.slot();
            if (existing == null) unassigned++;
            else if (existing >= 1 && existing <= shown.bagSlots) occupied.add(existing);
        }
        // 旧データの未配置行は枠を使い、明示的な容量外の退避行は枠を使わない。
        int free = shown.bagSlots - occupied.size() - unassigned;
        int slot = 1;
        String metadata = source.stack() ? withoutAcquiredAt(source.metadataJson()) : source.metadataJson();
        while (remaining > 0 && free-- > 0) {
            while (occupied.contains(slot)) slot++;
            long moved = Math.min(remaining, maxStack);
            UUID id = source.stack() ? snapshot.newRowId(Kind.BAG, slot) : source.id();
            target.put(source.at(id, Kind.BAG, slot, moved, metadata));
            remaining -= moved;
            if (slot == Integer.MAX_VALUE) break;
            slot++;
        }
        return requested - remaining;
    }

    private static boolean sameStack(Entry a, Entry b) {
        return a.stack() && b.stack() && Objects.equals(a.itemId(), b.itemId())
                && a.category().equalsIgnoreCase(b.category());
    }

    private static void deduct(StorageSnapshot.Edit change, Entry row, long amount) {
        if (amount == row.quantity()) change.remove(row);
        else change.put(row.withQuantity(row.quantity() - amount));
    }

    private static long half(long quantity) { return 1 + (quantity - 1) / 2; }

    private static long total(List<Entry> rows) throws MoveRejected {
        long total = 0;
        for (var row : rows) total = add(total, row.quantity());
        return total;
    }

    private static long add(long left, long right) throws MoveRejected {
        if (right > Long.MAX_VALUE - left) throw rejected(Reason.NO_SPACE);
        return left + right;
    }

    private static int nextStorageSlot(List<Entry> rows) {
        var slots = new HashSet<Integer>();
        int highest = 0;
        for (var row : rows) {
            if (row.slot() == null) continue;
            slots.add(row.slot());
            highest = Math.max(highest, row.slot());
        }
        if (highest < Integer.MAX_VALUE) return highest + 1;
        int free = 1;
        while (slots.contains(free)) free++;
        return free;
    }

    private static String storageMetadata(Entry source) {
        try {
            var metadata = metadataObject(source.metadataJson());
            if (metadata == null) return source.metadataJson();
            metadata.addProperty(ACQUIRED_AT, paperTime(source.createdAt()));
            return metadata.toString();
        } catch (JsonParseException invalid) {
            // Paper は旧データの壊れた項目を取得日の記録に置き換える。
            var metadata = new JsonObject();
            metadata.addProperty(ACQUIRED_AT, paperTime(source.createdAt()));
            return metadata.toString();
        }
    }

    private static String withoutAcquiredAt(String metadataJson) {
        try {
            var metadata = metadataObject(metadataJson);
            if (metadata == null || !metadata.has(ACQUIRED_AT)) return metadataJson;
            metadata.remove(ACQUIRED_AT);
            return metadata.isEmpty() ? null : metadata.toString();
        } catch (JsonParseException invalid) {
            return null;
        }
    }

    private static JsonObject metadataObject(String json) {
        if (json == null || json.isBlank()) return new JsonObject();
        var parsed = JsonParser.parseString(json);
        return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
    }

    private static String paperTime(String time) {
        try {
            return OffsetDateTime.parse(time).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime().toString();
        } catch (DateTimeParseException localTime) {
            return time;
        }
    }

    private static MoveRejected rejected(Reason reason) { return new MoveRejected(reason); }
}
