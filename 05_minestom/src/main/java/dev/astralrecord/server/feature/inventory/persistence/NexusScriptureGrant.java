package dev.astralrecord.server.feature.inventory.persistence;

import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.array;
import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.text;
import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.uuid;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 討伐報酬と管理コマンドから、起源付きの聖典とバッグ所持行を同じ保存で作成する。 */
public final class NexusScriptureGrant {
    public static final String ITEM_ID = "20a00474";
    public static final String ORB_ID = "40a00044";
    public static final int MAX_ORIGINS = 3;
    public static final int MAX_ORIGIN_LENGTH = 30;
    public static final List<String> DUNGEON_ORIGINS = List.of("morgras");

    public enum Origin {
        MORGRAS("morgras"), TEST_A("test_a"), TEST_B("test_b");

        final String id;
        Origin(String id) { this.id = id; }
        public String id() { return id; }
    }

    private NexusScriptureGrant() {}

    public static String normalizeOrigin(String origin) {
        if (origin == null) return null;
        String trimmed = origin.strip().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty() || trimmed.length() > MAX_ORIGIN_LENGTH) return null;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) return null;
        }
        if (encodedOriginsJsonLength(List.of(trimmed)) > 100) return null;
        return trimmed;
    }

    /** API側(System.Text.Json 既定エンコーダ + NVARCHAR(100))と一致するJSON長を計算する。 */
    public static int encodedOriginsJsonLength(List<String> origins) {
        int total = 2; // '[' と ']'
        for (int i = 0; i < origins.size(); i++) {
            if (i > 0) total += 1; // ','
            total += 2; // '"' と '"'
            String value = origins.get(i);
            for (int j = 0; j < value.length(); j++) {
                char c = value.charAt(j);
                if (c < 0x20 || c >= 0x7F || c == '"' || c == '\\' || c == '<' || c == '>'
                        || c == '&' || c == '+' || c == '\'') {
                    total += (c == '"' ? 6 : c == '\\' ? 2 : 6);
                } else {
                    total += 1;
                }
            }
        }
        return total;
    }

    public static String originName(String origin) {
        if (origin == null) return "";
        return switch (origin) {
            case "morgras" -> "苔骸の墓守 モルグラス";
            case "test_a" -> "A";
            case "test_b" -> "B";
            default -> origin;
        };
    }

    public static InventoryStore.View plan(InventoryStore.View view, UUID operation, Origin origin) throws IOException {
        return plan(view, operation, Objects.requireNonNull(origin).id);
    }

    public static InventoryStore.View plan(InventoryStore.View view, UUID operation, String rawOrigin)
            throws IOException {
        String originId = normalizeOrigin(rawOrigin);
        if (originId == null) throw new IOException("ネクサスの聖典の起源が不正です");
        var model = view.master.apply(ITEM_ID);
        if (model == null || !ITEM_ID.equals(text(model, "id")) || !"equipment".equalsIgnoreCase(text(model, "category")))
            throw new IOException("ネクサスの聖典の定義を確認できません");
        var bag = InventoryItemGrant.container(view, "BAG");
        if (!bag.enabled()) throw new IOException("ネクサスの聖典をバッグに保存できません");

        var instanceId = instanceId(operation);
        var entryId = entryId(operation);
        if (view.equipmentInstances.containsKey(instanceId) || view.containers.values().stream()
                .flatMap(container -> container.rows().stream())
                .anyMatch(row -> row.id().equals(entryId) || instanceId.equals(row.instanceId())))
            throw new IOException("ネクサスの聖典の個体または所持行が既にあります");
        int slot = bagSlot(view, bag);

        var createdAt = Instant.now().toString();
        var gear = InventoryEquipmentCreation.create(model, instanceId, view.accountId(), createdAt);
        gear.getAsJsonArray("nexusOrigins").add(originId);
        var instances = new HashMap<>(view.equipmentInstances);
        instances.put(instanceId, gear);
        var rows = new ArrayList<>(bag.rows());
        rows.add(new InventoryStore.Entry(entryId, "BAG", slot, ITEM_ID, "equipment", instanceId,
                "EQUIPMENT", 1, null, null, createdAt));
        return view.withContainers(Map.of("BAG", bag.withRows(rows))).withInstances(instances);
    }

    static String creationOrigin(JsonObject gear) throws IOException {
        if (!(gear.get("nexusOrigins") instanceof JsonArray origins)
                || origins.size() != 1 || !origins.get(0).isJsonPrimitive()
                || !origins.get(0).getAsJsonPrimitive().isString())
            throw new IOException("新規のネクサスの聖典に有効な起源がありません");
        String id = normalizeOrigin(origins.get(0).getAsString());
        if (id != null) return id;
        throw new IOException("新規のネクサスの聖典の起源が不正です");
    }

    /** 再開時も同じ操作が個体と BAG 所持行を同時に確定したことを検証する。 */
    public static void confirmReceipt(JsonObject receipt, UUID account, UUID operation) throws IOException {
        try {
            if (account.equals(uuid(receipt, "accountId")) && operation.equals(uuid(receipt, "snapshotId"))
                    && hasVersion(receipt, "equipment", "equipmentInstanceId", instanceId(operation), false)
                    && hasVersion(receipt, "entries", "inventoryEntryId", entryId(operation), true)) return;
        } catch (RuntimeException invalid) {
            throw new IOException("ネクサスの聖典の確定応答が不正です", invalid);
        }
        throw new IOException("ネクサスの聖典の確定応答が一致しません");
    }

    private static boolean hasVersion(JsonObject receipt, String section, String key, UUID id, boolean entry) {
        int matches = 0;
        for (var value : array(receipt, section)) {
            if (!(value instanceof JsonObject row) || !id.equals(uuid(row, key))) continue;
            String version = text(row, "updatedAt");
            if (version == null || version.isBlank()
                    || (entry && !(row.get("isDeleted") instanceof com.google.gson.JsonPrimitive deleted
                            && deleted.isBoolean() && !deleted.getAsBoolean()))) return false;
            matches++;
        }
        return matches == 1;
    }

    private static int bagSlot(InventoryStore.View view, InventoryStore.Container bag) throws IOException {
        int limit = view.unlockedBagSlots(bag);
        var used = new HashSet<Integer>();
        int overflow = limit;
        int unassigned = 0;
        for (var row : bag.rows()) {
            Integer slot = row.slot();
            if (slot == null) unassigned++;
            else if (slot > 0) {
                used.add(slot);
                overflow = Math.max(overflow, slot);
            }
        }
        // 未割当行の枠を確保しつつ、Paper と同じく満杯時もバッグ末尾へ受け取る。
        for (int slot = 1; slot <= limit && slot > 0; slot++) {
            if (!used.contains(slot) && unassigned-- <= 0) return slot;
        }
        if (overflow == Integer.MAX_VALUE) throw new IOException("バッグ溢れ枠の上限に達しました");
        return overflow + 1;
    }

    public record ReturnSlot(UUID inventoryId, int slotIndex) {}

    public static ReturnSlot firstEmptyBagSlot(InventoryStore.View view) {
        var bag = view.container("BAG");
        if (bag == null || !bag.enabled()) return null;
        int limit = view.unlockedBagSlots(bag);
        if (bag.capacity() != null) limit = Math.min(limit, bag.capacity());
        var used = new HashSet<Integer>();
        for (var row : bag.rows()) {
            if (row.slot() != null && row.slot() > 0) used.add(row.slot());
        }
        for (int slot = 1; slot <= limit; slot++) {
            if (!used.contains(slot)) return new ReturnSlot(bag.id(), slot);
        }
        return null;
    }

    static UUID instanceId(UUID operation) { return derived(operation, "equipment"); }
    static UUID entryId(UUID operation) { return derived(operation, "bag-entry"); }

    private static UUID derived(UUID operation, String kind) {
        return UUID.nameUUIDFromBytes(("astralrecord:morgras:v1:" + Objects.requireNonNull(operation) + ":" + kind)
                .getBytes(StandardCharsets.UTF_8));
    }
}
