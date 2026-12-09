package dev.astralrecord.server.feature.inventory.storage.service;

import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService.Entry;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService.Kind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 入出庫で変更する所持欄のコピー。全欄の更新に成功した場合にだけ接続側へ返す。 */
final class StorageSnapshot {
    private final InventoryStore.View inventory;
    private final UUID operation;
    private final Map<Kind, Edit> changes = new EnumMap<>(Kind.class);

    StorageSnapshot(InventoryStore.View inventory, UUID operation) {
        this.inventory = inventory;
        this.operation = operation;
    }

    Edit edit(Kind kind) {
        return changes.computeIfAbsent(kind, key -> new Edit(
                StorageService.entries(inventory, key)));
    }

    UUID newRowId(Kind kind, Integer slot) {
        return stableId("astralrecord:storage-entry:v1:" + operation + ":" + kind + ":" + slot);
    }

    InventoryStore.View apply() throws IOException {
        var replacements = new HashMap<String, Container>();
        for (var change : changes.entrySet()) {
            String type = change.getKey().name();
            Container previous = inventory.container(type);
            List<InventoryStore.Entry> rows = change.getValue().rows().stream().map(Entry::inventoryRow).toList();
            if (previous == null) {
                UUID id = stableId("astralrecord:inventory:v1:" + inventory.accountId() + ":GAME:" + type);
                replacements.put(type, new Container(id, type, null, null, null, rows));
            } else {
                replacements.put(type, new Container(previous.id(), type, previous.capacity(), previous.metadata(),
                        previous.version(), rows, previous.enabled()));
            }
        }
        return inventory.withContainers(replacements);
    }

    private static UUID stableId(String identity) {
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }

    static final class Edit {
        private final Map<UUID, Entry> rows = new LinkedHashMap<>();

        Edit(List<Entry> original) {
            for (var entry : original) put(entry);
        }

        List<Entry> rows() { return List.copyOf(rows.values()); }

        void put(Entry row) { rows.put(row.id(), row); }

        void remove(Entry row) { rows.remove(row.id()); }

        void compactBag() {
            var compacted = InventoryStore.compactBag(rows.values().stream().map(Entry::inventoryRow).toList());
            rows.clear();
            for (var entry : compacted) put(Entry.fromInventoryRow(entry, Kind.BAG));
        }
    }
}
