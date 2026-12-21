package dev.astralrecord.server.feature.inventory.storage.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** 倉庫とバッグを同じ接続内の所持品状態で移動する。 */
public final class StorageService {
    private static final int PAGE_SIZE = 45;
    private static final int BASE_PAGES = 5;
    public static final String EXPANSION_TOKEN = "99a00009";
    public static final String STORAGE_REMOTE_ACCESS_TOKEN = "99a00010";
    public static final String ORB_REMOTE_ACCESS_TOKEN = "99a00023";
    private static final String ACQUIRED_AT = "acquiredAt";
    private static final Comparator<Entry> CONSUMPTION_ORDER = Comparator
            .comparing(Entry::kind)
            .thenComparing(Entry::slot, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Entry::id);

    private StorageService() {}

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
                    count, metadata, id.equals(newId) ? createdAt : Instant.now().toString(),
                    id.equals(newId) ? updatedAt : null);
        }

        Entry withQuantity(long count) {
            return at(id, kind, slot, count, metadataJson);
        }

        static Entry fromInventoryRow(InventoryStore.Entry row, Kind kind) {
            return new Entry(row.id(), kind, row.slot(), row.itemId(), row.category(), row.instanceId(),
                    row.instanceType(), row.quantity(), row.metadata(), row.createdAt(), row.updatedAt());
        }

        InventoryStore.Entry inventoryRow() {
            return new InventoryStore.Entry(id, kind.name(), slot, itemId, category, instanceId,
                    instanceType, quantity, metadataJson, updatedAt, createdAt);
        }
    }

    public static final class View {
        private final MasterData.Snapshot masters;
        private final InventoryStore.View inventory;
        private final Set<UUID> equipped;
        private final int maxPages;

        private View(InventoryStore.View inventory, MasterData.Snapshot masters) {
            this.masters = masters;
            this.inventory = inventory;
            var active = new HashSet<UUID>();
            for (var equipment : inventory.equipped()) active.add(equipment.instanceId());
            var pet = inventory.equippedPet();
            if (pet != null && pet.instanceId() != null) active.add(pet.instanceId());
            equipped = Set.copyOf(active);
            maxPages = storagePages(inventory);
        }

        public UUID accountId() { return inventory.accountId(); }

        public InventoryStore.View inventory() { return inventory; }

        public List<Entry> entries(Kind kind) {
            return StorageService.entries(inventory, kind);
        }

        public JsonObject item(String id) { return id == null ? null : masters.item(id); }

        public JsonObject characterClass(String id) { return masters.characterClass(id); }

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
        public int entryLimit() { return StorageService.entryLimit(maxPages); }

        private void requireDestination(Kind kind) throws MoveRejected {
            var parent = inventory.container(kind.name());
            if (parent != null && !parent.enabled()) throw rejected(Reason.ITEM_UNAVAILABLE);
        }
    }

    public record TransferResult(InventoryStore.View inventory, long moved) {}

    public static View view(InventoryStore.View inventory, MasterData.Snapshot masters) {
        return new View(inventory, masters);
    }

    static List<Entry> entries(InventoryStore.View inventory, Kind kind) {
        var parent = inventory.container(kind.name());
        return parent == null || !parent.enabled() ? List.of()
                : parent.rows().stream().map(row -> Entry.fromInventoryRow(row, kind)).toList();
    }

    private static int storagePages(InventoryStore.View inventory) {
        long pages = BASE_PAGES;
        for (var token : entries(inventory, Kind.CURRENCY)) {
            if (token.stack() && token.quantity() > 0 && EXPANSION_TOKEN.equalsIgnoreCase(token.itemId()))
                pages = Math.min(Integer.MAX_VALUE, pages + Math.min(Integer.MAX_VALUE, token.quantity()));
        }
        return (int) pages;
    }

    private static int entryLimit(int pages) {
        return (int) Math.min(Integer.MAX_VALUE, (long) pages * PAGE_SIZE);
    }

    /** CURRENCY にストレージ遠隔アクセストークンを1個以上所持しているか返す。 */
    public static boolean hasStorageRemoteAccessToken(InventoryStore.View inventory) {
        return hasCurrencyToken(inventory, STORAGE_REMOTE_ACCESS_TOKEN);
    }

    /** CURRENCY にオーブ遠隔アクセストークンを1個以上所持しているか返す。 */
    public static boolean hasOrbRemoteAccessToken(InventoryStore.View inventory) {
        return hasCurrencyToken(inventory, ORB_REMOTE_ACCESS_TOKEN);
    }

    private static boolean hasCurrencyToken(InventoryStore.View inventory, String itemId) {
        return inventory != null && entries(inventory, Kind.CURRENCY).stream()
                .anyMatch(row -> row.stack() && row.quantity() > 0 && itemId.equalsIgnoreCase(row.itemId()));
    }

    /** 遠隔トークンで新規獲得オーブを全量収納できるか調べる。状態は変更しない。 */
    public static boolean canStoreAcquiredOrb(InventoryStore.View inventory, String itemId, long amount) {
        if (inventory == null || itemId == null || itemId.isBlank() || amount <= 0) return false;
        var parent = inventory.container(Kind.STORAGE.name());
        if (parent != null && !parent.enabled() || !hasOrbRemoteAccessToken(inventory)) return false;
        var rows = entries(inventory, Kind.STORAGE);
        var existing = rows.stream().filter(row -> row.stack() && itemId.equalsIgnoreCase(row.itemId())
                && "orb".equalsIgnoreCase(row.category())).findFirst().orElse(null);
        if (existing != null) return amount <= Long.MAX_VALUE - existing.quantity();
        return rows.size() < entryLimit(storagePages(inventory));
    }

    /** 遠隔トークンで新規獲得オーブを全量収納する。収納できない場合は元の状態を返す。 */
    public static InventoryStore.View storeAcquiredOrb(InventoryStore.View inventory, String itemId, int amount)
            throws IOException {
        return storeAcquiredOrb(inventory, itemId, (long) amount, UUID.randomUUID());
    }

    /** 遠隔トークンで新規獲得オーブを全量収納する。収納できない場合は元の状態を返す。 */
    public static InventoryStore.View storeAcquiredOrb(InventoryStore.View inventory, String itemId, long amount,
                                                       UUID operation) throws IOException {
        if (!canStoreAcquiredOrb(inventory, itemId, amount)) return inventory;
        var snapshot = new StorageSnapshot(inventory, operation == null ? UUID.randomUUID() : operation);
        var storage = snapshot.edit(Kind.STORAGE);
        var rows = storage.rows();
        var existing = rows.stream().filter(row -> row.stack() && itemId.equalsIgnoreCase(row.itemId())
                && "orb".equalsIgnoreCase(row.category())).findFirst().orElse(null);
        if (existing != null) {
            storage.put(existing.withQuantity(existing.quantity() + amount));
        } else {
            int slot = nextStorageSlot(rows);
            var row = new Entry(snapshot.newRowId(Kind.STORAGE, slot), Kind.STORAGE, slot, itemId, "orb",
                    null, null, amount, null, Instant.now().toString(), null);
            storage.put(row.at(row.id(), Kind.STORAGE, slot, amount, storageMetadata(row)));
        }
        return snapshot.apply();
    }

    /** 一部の報酬は、遠隔トークンがなくても既にある同じオーブに合算できる。 */
    public static InventoryStore.View mergeRewardOrbIntoExistingStack(
            InventoryStore.View inventory, String itemId, int amount) throws IOException {
        if (amount <= 0) return inventory;
        var existing = entries(inventory, Kind.STORAGE).stream()
                .filter(row -> row.stack() && itemId.equalsIgnoreCase(row.itemId())
                        && "orb".equalsIgnoreCase(row.category())).findFirst().orElse(null);
        if (existing == null) return inventory;
        if (amount > Long.MAX_VALUE - existing.quantity()) throw new IOException("オーブの収納数が上限です");
        var snapshot = new StorageSnapshot(inventory, UUID.randomUUID());
        snapshot.edit(Kind.STORAGE).put(existing.withQuantity(existing.quantity() + amount));
        return snapshot.apply();
    }

    public static TransferResult transfer(View shown, UUID operation, Kind source, UUID entry, Amount amount)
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
        var snapshot = new StorageSnapshot(shown.inventory(), operation);
        long moved = source == Kind.STORAGE
                ? withdraw(shown, snapshot, selected, amount, maxStack)
                : deposit(shown, snapshot, selected, amount, maxStack);
        return new TransferResult(snapshot.apply(), moved);
    }

    private static boolean visibleSource(Entry row) {
        return row.slot() != null && row.slot() > 0 && (row.kind() != Kind.HOTBAR || row.slot() <= 9);
    }

    private static long deposit(View shown, StorageSnapshot snapshot, Entry selected, Amount amount, long maxStack)
            throws MoveRejected {
        shown.requireDestination(Kind.STORAGE);
        var storage = snapshot.edit(Kind.STORAGE);
        var stored = storage.rows();
        var existing = stored.stream().filter(row -> sameStack(row, selected)).findFirst().orElse(null);
        if (existing == null && stored.size() >= shown.entryLimit()) throw rejected(Reason.NO_SPACE);

        if (!selected.stack()) {
            var source = snapshot.edit(selected.kind());
            source.remove(selected);
            if (selected.kind() == Kind.BAG) source.compactBag();
            storage.put(selected.at(selected.id(), Kind.STORAGE,
                    nextStorageSlot(stored), 1, storageMetadata(selected)));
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
        for (var row : batch) {
            if (moved == requested) break;
            long take = Math.min(row.quantity(), requested - moved);
            deduct(snapshot.edit(row.kind()), row, take);
            removedBagRow |= row.kind() == Kind.BAG && take == row.quantity();
            moved += take;
        }
        if (removedBagRow) snapshot.edit(Kind.BAG).compactBag();
        if (existing != null) {
            storage.put(existing.withQuantity(add(existing.quantity(), moved)));
        } else {
            int slot = nextStorageSlot(stored);
            storage.put(selected.at(snapshot.newRowId(Kind.STORAGE, slot), Kind.STORAGE,
                    slot, moved, storageMetadata(selected)));
        }
        return moved;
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
        shown.requireDestination(destination);
        var target = snapshot.edit(destination);
        long moved = destination == Kind.CURRENCY
                ? withdrawCurrency(snapshot, target, row, requested)
                : withdrawBag(shown, snapshot, target, row, requested, maxStack);
        if (moved == 0) throw rejected(Reason.NO_SPACE);
        deduct(snapshot.edit(Kind.STORAGE), row, moved);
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
        int bagSlots = shown.inventory.unlockedBagSlots();
        long remaining = requested;
        for (var row : rows) {
            if (remaining == 0) break;
            if (!sameStack(row, source) || row.slot() == null || row.slot() < 1 || row.slot() > bagSlots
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
            else if (existing >= 1 && existing <= bagSlots) occupied.add(existing);
        }
        // 旧データの未配置行は枠を使い、明示的な容量外の退避行は枠を使わない。
        int free = bagSlots - occupied.size() - unassigned;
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
        String acquiredAt = paperTime(source.createdAt() == null ? source.updatedAt() : source.createdAt());
        try {
            var metadata = metadataObject(source.metadataJson());
            if (metadata == null) return source.metadataJson();
            metadata.addProperty(ACQUIRED_AT, acquiredAt);
            return metadata.toString();
        } catch (JsonParseException invalid) {
            // Paper は旧データの壊れた項目を取得日の記録に置き換える。
            var metadata = new JsonObject();
            metadata.addProperty(ACQUIRED_AT, acquiredAt);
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
            // 壊れた旧メタデータは破棄する。
            return null;
        }
    }

    private static JsonObject metadataObject(String json) {
        if (json == null || json.isBlank()) return new JsonObject();
        var parsed = JsonParser.parseString(json);
        return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
    }

    private static String paperTime(String time) {
        if (time == null) return LocalDateTime.now(ZoneOffset.UTC).toString();
        try {
            return OffsetDateTime.parse(time).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime().toString();
        } catch (DateTimeParseException localTime) {
            return time;
        }
    }

    private static MoveRejected rejected(Reason reason) { return new MoveRejected(reason); }
}
