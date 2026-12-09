package dev.astralrecord.server.feature.inventory.persistence;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.feature.life.fishing.service.FishingReceipt;
import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 保存前に凍結したバッグ変更から、再接続後も同一の確定応答だけを受け入れる。 */
public record FishingInventorySnapshot(UUID operation, UUID player, UUID account, UUID lease, String item, long accepted, long discarded,
                                       int freeSlots, boolean usedSlot, String frozenBody) {
    public FishingInventorySnapshot {
        Objects.requireNonNull(operation);
        Objects.requireNonNull(player);
        Objects.requireNonNull(account);
        Objects.requireNonNull(lease);
        Objects.requireNonNull(item);
        Objects.requireNonNull(frozenBody);
        if (item.isBlank() || accepted <= 0 || discarded < 0 || freeSlots < 0)
            throw new IllegalArgumentException("釣果の保存計画が不正です");
    }

    public static FishingInventorySnapshot from(FishingInventoryPlan.Plan plan) throws IOException {
        var body = InventoryStoreSnapshot.payload(plan.baseline(), plan.working());
        if (plan.accepted() <= 0 || !body.keySet().equals(Set.of("inventories"))
                || body.getAsJsonArray("inventories").size() != 1)
            throw new IOException("釣果に保存対象となるバッグの変更がありません");
        return new FishingInventorySnapshot(plan.operation(), plan.baseline().player, plan.baseline().account, plan.lease(), plan.item(), plan.accepted(),
                plan.discarded(), plan.remainingBagSlots(), plan.consumedBagSlot(), body.toString());
    }

    public JsonObject body() {
        return JsonParser.parseString(frozenBody).getAsJsonObject();
    }

    public FishingReceipt confirm(JsonObject ack) throws IOException {
        try {
            var expectedBag = body().getAsJsonArray("inventories").get(0).getAsJsonObject();
            var bags = ack.getAsJsonArray("inventories");
            if (!operation.toString().equalsIgnoreCase(ack.get("snapshotId").getAsString())
                    || !account.toString().equalsIgnoreCase(ack.get("accountId").getAsString())
                    || bags.size() != 1)
                throw new IOException("釣果の確定応答が操作と一致しません");
            var savedBag = bags.get(0).getAsJsonObject();
            if (!id(expectedBag,"inventoryId").equals(id(savedBag,"inventoryId")) || !hasVersion(savedBag))
                throw new IOException("釣果の確定応答がバッグと一致しません");
            var expectedIds = new HashSet<UUID>();
            var liveIds = new HashSet<UUID>();
            for (var raw : expectedBag.getAsJsonArray("entries")) {
                var row = id(raw.getAsJsonObject(), "inventoryEntryId");
                expectedIds.add(row);
                liveIds.add(row);
            }
            var before = expectedBag.getAsJsonArray("expectedEntries");
            if (before != null)
                for (var raw : before)
                    expectedIds.add(id(raw.getAsJsonObject(),"inventoryEntryId"));
            // 釣果追加では既存行を削除しない。更新対象の全行を確認する。
            for (var raw : ack.getAsJsonArray("entries")) {
                var row = raw.getAsJsonObject();
                var rowId = id(row,"inventoryEntryId");
                if (!expectedIds.remove(rowId) || !liveIds.contains(rowId)
                        || row.get("isDeleted").getAsBoolean() || !hasVersion(row))
                    throw new IOException("釣果の確定応答が所持行と一致しません");
            }
            if (!expectedIds.isEmpty() || liveIds.isEmpty())
                throw new IOException("釣果の所持行の確定応答がありません");
            return new FishingReceipt(operation, Map.of(item, accepted),
                    discarded == 0 ? Map.of() : Map.of(item, discarded), freeSlots, usedSlot);
        } catch (RuntimeException malformed) {
            throw new IOException("釣果の確定応答が不正です", malformed);
        }
    }

    private static UUID id(JsonObject row, String field) {
        return UUID.fromString(row.get(field).getAsString());
    }

    private static boolean hasVersion(JsonObject row) {
        return row.has("updatedAt") && !row.get("updatedAt").isJsonNull()
                && !row.get("updatedAt").getAsString().isBlank();
    }
}
