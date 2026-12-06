package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.dev2.feature.inventory.persistence.SkillTreeRelockSettlement;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 再起動後の照会用。所持品本文・参加トークン・再送に必要な内容を保持しない。 */
record SkillTreeRelockReceipt(UUID account, UUID operation, int targetVersion, long revision,
                             Set<UUID> inventories, Map<UUID, Boolean> removedRows) {
    SkillTreeRelockReceipt {
        Objects.requireNonNull(account);
        Objects.requireNonNull(operation);
        if (targetVersion < 2 || revision < 1) throw new IllegalArgumentException("invalid relock receipt expectation");
        inventories = Set.copyOf(inventories);
        removedRows = Map.copyOf(removedRows);
    }

    static SkillTreeRelockReceipt from(SkillTreeRelockSettlement.Plan plan) {
        var sections = plan.sections();
        var tree = sections.getAsJsonObject("skillTree");
        var ids = new HashSet<UUID>();
        var rows = new HashMap<UUID,Boolean>();
        for (var raw : array(sections,"inventories")) {
            var inventory = raw.getAsJsonObject();
            // 再計算時に何を消したか曖昧になる差分方式は、ゴールド解除では使わない。
            if (inventory.has("entryMode") || !ids.add(id(inventory,"inventoryId")))
                throw new IllegalArgumentException("invalid relock currency inventory plan");
            for (var changed : array(inventory,"expectedEntries"))
                rows.put(id(changed.getAsJsonObject(),"inventoryEntryId"),true);
            for (var changed : array(inventory,"entries"))
                rows.put(id(changed.getAsJsonObject(),"inventoryEntryId"),false);
        }
        return new SkillTreeRelockReceipt(plan.baseline().accountId(),plan.operation(),integer(tree,"targetVersion").intValueExact(),
                integer(tree,"clientRevision").longValueExact(),ids,rows);
    }

    boolean matches(JsonObject ack) {
        try {
            if (!account.equals(id(ack,"accountId")) || !operation.equals(id(ack,"snapshotId"))) return false;
            var tree = ack.getAsJsonObject("skillTree");
            if (integer(tree,"version").intValueExact()!=targetVersion
                    || integer(tree,"clientRevision").longValueExact()!=revision) return false;
            var wantedInventories = new HashSet<>(inventories);
            for (var raw : array(ack,"inventories")) {
                var inventory = raw.getAsJsonObject();
                if (!wantedInventories.remove(id(inventory,"inventoryId")) || !version(inventory)) return false;
            }
            if (!wantedInventories.isEmpty()) return false;
            var wantedRows = new HashMap<>(removedRows);
            for (var raw : array(ack,"entries")) {
                var row = raw.getAsJsonObject();
                if (!(row.get("isDeleted") instanceof JsonPrimitive deleted) || !deleted.isBoolean()
                        || !Objects.equals(wantedRows.remove(id(row,"inventoryEntryId")),deleted.getAsBoolean())
                        || !version(row)) return false;
            }
            return wantedRows.isEmpty();
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    private static JsonArray array(JsonObject object,String name) {
        var value = object.get(name);
        return value == null || value.isJsonNull() ? new JsonArray() : value.getAsJsonArray();
    }

    private static UUID id(JsonObject object,String key) { return UUID.fromString(object.get(key).getAsString()); }

    private static java.math.BigDecimal integer(JsonObject object,String name) {
        if (!(object.get(name) instanceof JsonPrimitive value) || !value.isNumber())
            throw new IllegalArgumentException("missing integer " + name);
        return value.getAsBigDecimal();
    }

    private static boolean version(JsonObject row) {
        return row.get("updatedAt") instanceof JsonPrimitive value && value.isString() && !value.getAsString().isBlank();
    }
}
