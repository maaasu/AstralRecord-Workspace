package dev.astralrecord.server.feature.inventory.persistence;

import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.util.*;

/** セッションの変更を、最後に確定した版を基準とする単一の保存要求へ変換する。 */
final class InventoryStoreSnapshot {
    private static final JsonPrimitive NO_DURABILITY = new JsonPrimitive(0);

    private InventoryStoreSnapshot() {}

    static JsonObject payload(View baseline, View working) throws IOException {
        if (!baseline.account.equals(working.account) || !baseline.player.equals(working.player))
            throw new IOException("所持品の所有者が一致しません");
        var before = rows(baseline);
        var after = rows(working);
        var inventories = new JsonArray();
        boolean requiresCurrencyGuard = rowCount(working, "STORAGE") > rowCount(baseline, "STORAGE");
        for (String type : new TreeSet<>(working.containers.keySet())) {
            var old = baseline.container(type);
            var current = working.container(type);
            boolean changed = !sameContents(old, current);
            boolean guard = requiresCurrencyGuard && type.equals("CURRENCY") && old != null && old.enabled();
            if (changed || guard) inventories.add(inventory(old, current, before, after.keySet(), !changed));
        }
        var loadouts = new JsonArray();
        for (var id : new TreeSet<>(working.loadouts.keySet())) {
            var current = working.loadouts.get(id);
            var old = baseline.loadouts.get(id);
            if (old == null || !old.slots().equals(current.slots()))
                loadouts.add(loadout(old, current));
        }
        var equipment = new JsonArray();
        for (var id : new TreeSet<>(working.equipmentInstances.keySet())) {
            var current = working.equipmentInstances.get(id);
            var old = baseline.equipmentInstances.get(id);
            if (working.discardedEquipment.contains(id) || Objects.equals(old, current)) continue;
            var updated = equipmentContent(current);
            if (old != null && equipmentContent(old).equals(updated)) continue;
            updated.addProperty("equipmentInstanceId", id.toString());
            if (old == null) {
                var itemId = text(current, "itemId");
                if (!working.account.equals(uuid(current, "accountId"))
                        || !id.equals(uuid(current, "equipmentInstanceId"))
                        || itemId == null || text(current, "updatedAt") != null
                        || after.values().stream().noneMatch(row -> id.equals(row.instanceId())
                                && "EQUIPMENT".equals(row.instanceType()) && itemId.equalsIgnoreCase(row.itemId())))
                    throw new IOException("新規装備個体と所持行が一致しません");
                updated.addProperty("isNew", true);
                updated.addProperty("itemId", itemId);
                if (NexusScriptureGrant.ITEM_ID.equalsIgnoreCase(itemId))
                    updated.addProperty("nexusOrigin", NexusScriptureGrant.creationOrigin(current));
                updated.add("statRolls", equipmentRows(current, "statRolls",
                        List.of("statRollId", "status", "min", "max", "sortOrder")));
            } else {
                updated.addProperty("expectedUpdatedAt", requiredVersion(old));
            }
            equipment.add(updated);
        }
        var beforeStellaIds = new HashSet<UUID>();
        for (var row : before.values()) {
            if (row.instanceId() != null && "STELLA_ITEM".equalsIgnoreCase(row.instanceType()))
                beforeStellaIds.add(row.instanceId());
        }
        var stellaItems = new JsonArray();
        for (var id : new TreeSet<>(working.newStellaItems.keySet())) {
            if (baseline.newStellaItems.containsKey(id) || beforeStellaIds.contains(id)
                    || working.discardedStellaItems.contains(id)) continue;
            var payload = working.newStellaItems.get(id);
            var itemId = text(payload, "itemId");
            if (itemId == null || after.values().stream().noneMatch(row -> id.equals(row.instanceId())
                    && "STELLA_ITEM".equalsIgnoreCase(row.instanceType()) && itemId.equalsIgnoreCase(row.itemId())))
                throw new IOException("新規ステラアイテム個体と所持行が一致しません");
            stellaItems.add(payload.deepCopy());
        }
        var body = new JsonObject();
        if (!inventories.isEmpty()) body.add("inventories", inventories);
        if (!loadouts.isEmpty()) body.add("loadouts", loadouts);
        if (!equipment.isEmpty()) body.add("equipment", equipment);
        if (!stellaItems.isEmpty()) body.add("stellaItems", stellaItems);
        var discardedEquipment = new HashSet<>(working.discardedEquipment);
        discardedEquipment.retainAll(baseline.equipmentInstances.keySet());
        addDiscards(body, "deletedEquipmentInstanceIds", baseline.discardedEquipment, discardedEquipment);
        addDiscards(body, "deletedPetInstanceIds", baseline.discardedPets, working.discardedPets);
        var discardedStella = new HashSet<>(working.discardedStellaItems);
        discardedStella.retainAll(beforeStellaIds);
        addDiscards(body, "deletedStellaItemInstanceIds", baseline.discardedStellaItems, discardedStella);
        return body;
    }

    private static Map<UUID, Entry> rows(View view) throws IOException {
        var rows = new HashMap<UUID, Entry>();
        for (var container : view.containers.values()) {
            for (var row : container.rows()) {
                if (!container.type().equals(row.container()) || rows.put(row.id(), row) != null)
                    throw new IOException("同じ所持行を複数の枠へ保存できません");
            }
        }
        return rows;
    }

    private static int rowCount(View view, String type) {
        var holder = view.container(type);
        return holder == null ? 0 : holder.rows().size();
    }

    private static boolean sameContents(Container old, Container current) {
        if (old == null) return current.rows().isEmpty() && current.metadata() == null
                && !current.type().equals("BAG") && !current.type().equals("CURRENCY");
        if (!old.id().equals(current.id()) || old.enabled() != current.enabled()
                || !Objects.equals(old.metadata(), current.metadata())
                || old.rows().size() != current.rows().size()) return false;
        var previousRows = new HashMap<UUID, Entry>();
        old.rows().forEach(e -> previousRows.put(e.id(), e));
        for (var row : current.rows()) {
            var previous = previousRows.get(row.id());
            if (!Entry.sameContents(previous, row)) return false;
        }
        return true;
    }

    private static JsonObject inventory(Container old, Container current, Map<UUID, Entry> rows,
                                        Set<UUID> remaining, boolean checkOnly) throws IOException {
        if (!current.enabled() || old != null && (!old.enabled() || !old.id().equals(current.id())))
            throw new IOException("所持欄の保存先が変わりました");
        var snapshot = new JsonObject();
        snapshot.addProperty("inventoryId", current.id().toString());
        if (old == null) {
            snapshot.addProperty("isNew", true);
            snapshot.addProperty("inventoryType", current.type());
            snapshot.addProperty("inventoryProfile", "GAME");
            snapshot.addProperty("slotCapacity", current.capacity());
            snapshot.addProperty("isEnabled", true);
        } else {
            // 親の有効状態とメタデータを読込時の版に固定する。
            snapshot.addProperty("expectedUpdatedAt", old.version());
            snapshot.addProperty("metadataDirty", true);
            snapshot.addProperty("metadataJson", current.metadata());
        }
        // 外部経路が親の更新日時を変えずに行を追加し得るため、新規行が増えるときと倉庫の増加時は完全集合を照合する。
        // 既存行の更新・移動・削除のみなら DELTA とし、全行の事前削除・再書込を避ける。
        boolean storageGrowing = old != null && current.type().equals("STORAGE")
                && current.rows().size() > old.rows().size();
        boolean hasNewRow = false;
        if (old != null && !checkOnly && !storageGrowing) {
            for (var row : current.rows()) {
                if (!rows.containsKey(row.id())) {
                    hasNewRow = true;
                    break;
                }
            }
        }
        boolean delta = checkOnly || old != null && !storageGrowing && !hasNewRow;
        if (delta) snapshot.addProperty("entryMode", "DELTA");
        var expected = new JsonArray();
        var deleted = new JsonArray();
        if (old != null)
            for (var row : old.rows().stream().sorted(Comparator.comparing(Entry::id)).toList()) {
                // 未変更行の並行更新・削除も検知できるよう、expectedEntries には全既存行を残す。
                var entry = new JsonObject();
                entry.addProperty("inventoryEntryId", row.id().toString());
                entry.addProperty("updatedAt", row.updatedAt());
                expected.add(entry);
                if (delta && !remaining.contains(row.id())) deleted.add(row.id().toString());
            }
        snapshot.add("expectedEntries", expected);
        if (!deleted.isEmpty()) snapshot.add("deletedEntryIds", deleted);
        var next = new JsonArray();
        if (!checkOnly)
            for (var row : current.rows().stream().sorted(Comparator.comparing(Entry::id)).toList()) {
                var previous = rows.get(row.id());
                if (!delta || !Entry.sameContents(previous, row))
                    next.add(entryPayload(row, previous));
            }
        snapshot.add("entries", next);
        return snapshot;
    }

    private static JsonObject entryPayload(Entry row, Entry before) {
        var entry = new JsonObject();
        entry.addProperty("inventoryEntryId", row.id().toString());
        entry.addProperty("expectedUpdatedAt", before == null ? null : before.updatedAt());
        entry.addProperty("slotIndex", row.slot());
        entry.addProperty("itemCategory", row.category());
        entry.addProperty("itemId", row.itemId());
        entry.addProperty("instanceType", row.instanceType());
        entry.addProperty("instanceId", row.instanceId() == null ? null : row.instanceId().toString());
        entry.addProperty("quantity", row.quantity());
        entry.addProperty("metadataJson", row.metadata());
        return entry;
    }

    private static JsonObject loadout(Loadout before, Loadout current) {
        var snapshot = new JsonObject();
        var preset = current.preset();
        snapshot.addProperty("equipmentLoadoutId", preset.id().toString());
        if (before == null) {
            snapshot.addProperty("isNew", true);
            snapshot.addProperty("loadoutProfile", "GAME");
            snapshot.addProperty("loadoutName", preset.name());
            snapshot.addProperty("sortOrder", 0);
            snapshot.addProperty("isActive", preset.active());
        } else snapshot.addProperty("expectedUpdatedAt", before.version());
        var slots = new JsonArray();
        for (var entry : current.slots().entrySet().stream().sorted(Map.Entry.comparingByKey(
                Comparator.comparing(Slot::type).thenComparingInt(Slot::index))).toList()) {
            var slot = new JsonObject();
            slot.addProperty("slotType", entry.getKey().type());
            slot.addProperty("slotIndex", entry.getKey().index());
            slot.addProperty("equipmentInstanceId", entry.getValue().toString());
            slots.add(slot);
        }
        snapshot.add("slots", slots);
        return snapshot;
    }

    private static void addDiscards(JsonObject payload, String key, Set<UUID> previous, Set<UUID> next) {
        var ids = new JsonArray();
        next.stream().filter(id -> !previous.contains(id)).sorted().forEach(id -> ids.add(id.toString()));
        if (!ids.isEmpty()) payload.add(key, ids);
    }

    private static JsonObject equipmentContent(JsonObject source) {
        var result = new JsonObject();
        // 基礎ロールは個体作成時の情報。既存個体の版付き更新では送信しない。
        for (var field : List.of("enhanceLevel", "runeMaxSlots", "transcendenceRank", "durabilityMax",
                "durabilityValue", "isProtected")) {
            var value = source.get(field);
            if (value != null) result.add(field, value.deepCopy());
        }
        normalizeDurability(result);
        result.add("enchants", equipmentRows(source, "enchants",
                List.of("enchantId", "slotIndex", "enchantMasterId", "effectId", "status", "type", "isLocked", "value")));
        result.add("runes", equipmentRows(source, "runes", List.of("runeId", "slotIndex", "itemId")));
        return result;
    }

    /** Paper と同じく、耐久を持たない装備は保存 API の null/null に揃える。 */
    static void normalizeDurability(JsonObject equipment) {
        if (NO_DURABILITY.equals(equipment.get("durabilityMax"))
                && NO_DURABILITY.equals(equipment.get("durabilityValue"))) {
            equipment.add("durabilityMax", JsonNull.INSTANCE);
            equipment.add("durabilityValue", JsonNull.INSTANCE);
        }
    }

    private static JsonArray equipmentRows(JsonObject source, String name, List<String> fields) {
        var rows = new JsonArray();
        for (var raw : array(source, name)) {
            var entry = raw.getAsJsonObject();
            var snapshot = new JsonObject();
            for (var field : fields) {
                var value = entry.get(field);
                if (value != null) snapshot.add(field, value.deepCopy());
            }
            rows.add(snapshot);
        }
        return rows;
    }

    static View acknowledge(View baseline, View working, JsonObject body, JsonObject ack) throws IOException {
        try {
            var inventories = versions(body, ack, "inventories", "inventoryId");
            var loadouts = versions(body, ack, "loadouts", "equipmentLoadoutId");
            var equipment = versions(body, ack, "equipment", "equipmentInstanceId");
            var remaining = rows(working).keySet();
            var expected = new HashSet<UUID>();
            for (var section : array(body, "inventories"))
                for (var type : List.of("expectedEntries", "entries"))
                    for (var row : array(section.getAsJsonObject(), type))
                        expected.add(uuid(row.getAsJsonObject(), "inventoryEntryId"));
            var rowVersions = new HashMap<UUID, String>();
            for (var raw : array(ack, "entries")) {
                var row = raw.getAsJsonObject();
                UUID id = uuid(row, "inventoryEntryId");
                if (!expected.remove(id) || row.get("isDeleted").getAsBoolean() == remaining.contains(id))
                    throw new IOException("所持行の確定応答が一致しません");
                rowVersions.put(id, requiredVersion(row));
            }
            if (!expected.isEmpty()) throw new IOException("所持行の確定応答がありません");
            var confirmedRows = rows(baseline);
            var next = new HashMap<String, Container>();
            for (var current : working.containers.values()) {
                var old = baseline.container(current.type());
                String version = inventories.getOrDefault(current.id(), old == null ? null : old.version());
                if (version == null && old == null && !inventories.containsKey(current.id())) continue;
                var updated = new ArrayList<Entry>();
                for (var row : current.rows()) {
                    var previous = confirmedRows.get(row.id());
                    updated.add(row.withVersion(rowVersions.getOrDefault(row.id(),
                            previous == null ? null : previous.updatedAt())));
                }
                next.put(current.type(), new Container(current.id(), current.type(), current.capacity(),
                        current.metadata(), version, updated, current.enabled()));
            }
            var sets = new HashMap<UUID, Loadout>();
            for (var current : working.loadouts.values()) {
                UUID id = current.preset().id();
                var old = baseline.loadouts.get(id);
                sets.put(id, new Loadout(current.preset(),
                        loadouts.getOrDefault(id, old == null ? null : old.version()), current.slots()));
            }
            var instances = new HashMap<UUID, JsonObject>();
            for (var pair : working.equipmentInstances.entrySet()) {
                var row = pair.getValue();
                String version = equipment.get(pair.getKey());
                var previous = baseline.equipmentInstances.get(pair.getKey());
                if (previous == null && working.discardedEquipment.contains(pair.getKey())) continue;
                if (version == null && previous != null) version = text(previous, "updatedAt");
                if (version != null && !version.equals(text(row, "updatedAt"))) {
                    row = row.deepCopy();
                    row.addProperty("updatedAt", version);
                }
                instances.put(pair.getKey(), row);
            }
            return working.withState(next, sets, working.discardedEquipment, working.discardedPets, working.discardedStellaItems)
                    .withInstances(instances)
                    .withoutPendingStellaItems();
        } catch (RuntimeException invalid) {
            throw new IOException("所持品の確定応答が不正です", invalid);
        }
    }

    private static Map<UUID, String> versions(JsonObject body, JsonObject ack, String section, String identity)
            throws IOException {
        var expected = new HashSet<UUID>();
        for (var raw : array(body, section)) expected.add(uuid(raw.getAsJsonObject(), identity));
        var result = new HashMap<UUID, String>();
        for (var raw : array(ack, section)) {
            var row = raw.getAsJsonObject();
            UUID id = uuid(row, identity);
            if (!expected.remove(id)) throw new IOException("所持品の保存先が確定応答と一致しません");
            result.put(id, requiredVersion(row));
        }
        if (!expected.isEmpty()) throw new IOException("所持品の保存先の確定応答がありません");
        return result;
    }

    private static String requiredVersion(JsonObject row) throws IOException {
        String version = text(row, "updatedAt");
        if (version == null || version.isBlank()) throw new IOException("所持品の確定版がありません");
        return version;
    }
}
