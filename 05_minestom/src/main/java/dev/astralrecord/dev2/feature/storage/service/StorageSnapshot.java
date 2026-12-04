package dev.astralrecord.dev2.feature.storage.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Entry;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** GAME 所持品の DB 行を読み取り、既存 player-state API の版と確認応答を扱う。 */
final class StorageSnapshot {
    record Parent(UUID id, Kind kind, boolean enabled, String updatedAt, String metadataJson, List<Entry> rows) {
        static Parent empty(UUID account, Kind kind) {
            return new Parent(stableId("astralrecord:inventory:v1:" + account + ":GAME:" + kind),
                    kind, true, null, null, List.of());
        }
    }

    private final UUID operation;
    private final Map<Kind, Edit> changes = new EnumMap<>(Kind.class);

    StorageSnapshot(UUID operation) {
        this.operation = Objects.requireNonNull(operation);
    }

    static Map<Kind, Parent> load(AstralApi api, UUID account) throws IOException {
        var parents = new EnumMap<Kind, Parent>(Kind.class);
        var parentIds = new HashSet<UUID>();
        var rowIds = new HashSet<UUID>();
        Map<UUID, String> legacyItems = new HashMap<>();
        try {
            for (var raw : api.inventoryGet("Inventory?account_id=" + account).getAsJsonArray()) {
                var inventory = raw.getAsJsonObject();
                if (!account.equals(id(inventory, "accountId"))) throw new IOException("所持欄の所有者が一致しません");
                if (!"GAME".equals(text(inventory, "inventoryProfile")) || inventory.get("isDeleted").getAsBoolean())
                    continue;
                var kind = kind(text(inventory, "inventoryType"));
                if (kind == null) continue;
                UUID inventoryId = id(inventory, "inventoryId");
                if (!parentIds.add(inventoryId) || parents.containsKey(kind))
                    throw new IOException("同じ所持欄が複数あります");
                boolean enabled = inventory.get("isEnabled").getAsBoolean();
                parents.put(kind, new Parent(inventoryId, kind, enabled, required(inventory, "updatedAt"),
                        text(inventory, "metadataJson"),
                        enabled ? readRows(api, account, inventoryId, kind, legacyItems, rowIds) : List.of()));
            }
        } catch (RuntimeException invalid) {
            throw new IOException("倉庫の所持行データが不正です", invalid);
        }
        return parents;
    }

    private static List<Entry> readRows(AstralApi api, UUID account, UUID inventory, Kind kind,
                                        Map<UUID, String> legacyItems, Set<UUID> rowIds) throws IOException {
        var rows = new ArrayList<Entry>();
        var slots = new HashSet<Integer>();
        for (var raw : api.inventoryGet("Inventory/" + inventory + "/entries").getAsJsonArray()) {
            var entry = raw.getAsJsonObject();
            if (!inventory.equals(id(entry, "inventoryId"))) throw new IOException("所持行の所属が一致しません");
            if (entry.get("isDeleted").getAsBoolean()) continue;
            UUID id = id(entry, "inventoryEntryId");
            Integer slot = entry.has("slotIndex") && !entry.get("slotIndex").isJsonNull()
                    ? entry.get("slotIndex").getAsInt() : null;
            long quantity = entry.get("quantity").getAsLong();
            // 別々の親を読む間に移動して同じ行を二度読んだ場合も、画面を作り直す。
            if (!rowIds.add(id) || quantity < 1 || slot != null && (slot < 0 || !slots.add(slot)))
                throw new IOException("所持行の識別子、数量または枠が不正です");
            String itemId = text(entry, "itemId");
            UUID instanceId = text(entry, "instanceId") == null ? null : id(entry, "instanceId");
            String instanceType = text(entry, "instanceType");
            if (itemId == null && instanceId != null && "EQUIPMENT".equalsIgnoreCase(instanceType)) {
                itemId = legacyItems.get(instanceId);
                if (itemId == null) {
                    var item = api.inventoryGet("equipment/instances/" + instanceId).getAsJsonObject();
                    if (!account.equals(id(item, "accountId")) || !instanceId.equals(id(item, "equipmentInstanceId"))
                            || item.has("isDeleted") && item.get("isDeleted").getAsBoolean())
                        throw new IOException("装備個体の所有者が一致しません");
                    itemId = required(item, "itemId");
                    legacyItems.put(instanceId, itemId);
                }
            }
            String updatedAt = required(entry, "updatedAt");
            String createdAt = text(entry, "createdAt");
            rows.add(new Entry(id, kind, slot, itemId, required(entry, "itemCategory"), instanceId,
                    instanceType, quantity, text(entry, "metadataJson"),
                    createdAt == null ? updatedAt : createdAt, updatedAt));
        }
        return List.copyOf(rows);
    }

    Edit edit(Parent parent) {
        return changes.computeIfAbsent(parent.kind(), ignored -> new Edit(parent));
    }

    UUID newRowId(Kind kind, Integer slot) {
        return stableId("astralrecord:storage-entry:v1:" + operation + ":" + kind + ":" + slot);
    }

    void submit(AstralApi api, UUID player, UUID account, UUID lease) throws IOException {
        var finalIds = new HashSet<UUID>();
        for (var edit : changes.values()) finalIds.addAll(edit.rows.keySet());
        var inventories = new JsonArray();
        var expected = new HashMap<UUID, Boolean>();
        var parents = new HashSet<UUID>();
        for (var edit : changes.values()) {
            parents.add(edit.parent.id());
            inventories.add(edit.payload(finalIds, expected));
        }
        var sections = new JsonObject();
        sections.add("inventories", inventories);
        var ack = api.saveInventorySnapshot(player, account, lease, operation, sections);
        validateAck(ack, parents, expected);
    }

    private static void validateAck(JsonObject ack, Set<UUID> parents, Map<UUID, Boolean> expected)
            throws IOException {
        try {
            var confirmedParents = new HashSet<UUID>();
            for (var raw : ack.getAsJsonArray("inventories")) {
                var row = raw.getAsJsonObject();
                required(row, "updatedAt");
                confirmedParents.add(id(row, "inventoryId"));
            }
            var confirmedRows = new HashSet<UUID>();
            for (var raw : ack.getAsJsonArray("entries")) {
                var row = raw.getAsJsonObject();
                UUID id = id(row, "inventoryEntryId");
                required(row, "updatedAt");
                boolean active = !row.get("isDeleted").getAsBoolean();
                if (Objects.equals(expected.get(id), active)) confirmedRows.add(id);
            }
            if (!confirmedParents.containsAll(parents) || !confirmedRows.equals(expected.keySet()))
                throw new IOException("倉庫の保存対象と確定応答が一致しません");
        } catch (RuntimeException invalid) {
            throw new IOException("倉庫の確定応答が不正です", invalid);
        }
    }

    static final class Edit {
        private final Parent parent;
        private final Map<UUID, Entry> rows = new LinkedHashMap<>();
        private final Map<UUID, Entry> checked = new LinkedHashMap<>();
        private final Set<UUID> touched = new HashSet<>();
        private boolean full;

        private Edit(Parent parent) {
            this.parent = parent;
            for (var row : parent.rows()) rows.put(row.id(), row);
        }

        Edit replaceAll() {
            full = true;
            return this;
        }

        List<Entry> rows() { return List.copyOf(rows.values()); }

        void expect(Entry entry) { checked.putIfAbsent(entry.id(), entry); }

        void put(Entry row) {
            var previous = rows.put(row.id(), row);
            if (previous != null) expect(previous);
            touched.add(row.id());
        }

        void remove(Entry row) {
            expect(row);
            rows.remove(row.id());
            touched.add(row.id());
        }

        private JsonObject payload(Set<UUID> finalIds, Map<UUID, Boolean> expectedAck) {
            var snapshot = new JsonObject();
            snapshot.addProperty("inventoryId", parent.id().toString());
            if (parent.updatedAt() == null) {
                snapshot.addProperty("isNew", true);
                snapshot.addProperty("inventoryType", parent.kind().name());
                snapshot.addProperty("inventoryProfile", "GAME");
                snapshot.addProperty("isEnabled", true);
            } else {
                // 同一メタデータを渡し、親の有効状態・種別が読込後に変わっていないかも照合する。
                snapshot.addProperty("metadataDirty", true);
                snapshot.addProperty("expectedUpdatedAt", parent.updatedAt());
                snapshot.addProperty("metadataJson", parent.metadataJson());
            }
            if (!full) snapshot.addProperty("entryMode", "DELTA");
            var expected = new JsonArray();
            var deleted = new JsonArray();
            for (var row : full ? parent.rows() : checked.values()) {
                var baseline = new JsonObject();
                baseline.addProperty("inventoryEntryId", row.id().toString());
                baseline.addProperty("updatedAt", row.updatedAt());
                expected.add(baseline);
                boolean remains = finalIds.contains(row.id());
                expectedAck.put(row.id(), remains);
                if (!full && !remains) deleted.add(row.id().toString());
            }
            var entries = new JsonArray();
            for (var row : rows.values()) {
                if (!full && !touched.contains(row.id())) continue;
                entries.add(entryPayload(row));
                expectedAck.put(row.id(), true);
            }
            snapshot.add("expectedEntries", expected);
            snapshot.add("entries", entries);
            if (!deleted.isEmpty()) snapshot.add("deletedEntryIds", deleted);
            return snapshot;
        }
    }

    private static JsonObject entryPayload(Entry row) {
        var entry = new JsonObject();
        entry.addProperty("inventoryEntryId", row.id().toString());
        if (row.updatedAt() != null) entry.addProperty("expectedUpdatedAt", row.updatedAt());
        entry.addProperty("slotIndex", row.slot());
        entry.addProperty("itemId", row.itemId());
        entry.addProperty("itemCategory", row.category());
        entry.addProperty("instanceType", row.instanceType());
        entry.addProperty("instanceId", row.instanceId() == null ? null : row.instanceId().toString());
        entry.addProperty("quantity", row.quantity());
        entry.addProperty("metadataJson", row.metadataJson());
        return entry;
    }

    private static Kind kind(String type) {
        if (type == null) return null;
        return switch (type) {
            case "BAG" -> Kind.BAG;
            case "HOTBAR" -> Kind.HOTBAR;
            case "STORAGE" -> Kind.STORAGE;
            case "CURRENCY" -> Kind.CURRENCY;
            default -> null;
        };
    }

    private static UUID stableId(String identity) {
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }

    private static UUID id(JsonObject object, String property) throws IOException {
        UUID id = UUID.fromString(required(object, property));
        if (id.getMostSignificantBits() == 0 && id.getLeastSignificantBits() == 0)
            throw new IOException("所持行の識別子が空です");
        return id;
    }

    private static String required(JsonObject object, String property) throws IOException {
        String value = text(object, property);
        if (value == null || value.isBlank()) throw new IOException("所持行の必須項目がありません　" + property);
        return value;
    }

    private static String text(JsonObject object, String property) {
        var value = object.get(property);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }
}
