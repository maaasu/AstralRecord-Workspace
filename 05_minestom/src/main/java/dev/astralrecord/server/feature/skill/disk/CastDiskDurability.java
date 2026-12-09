package dev.astralrecord.server.feature.skill.disk;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** 一個体の耐久だけを変更する、再送可能な装備保存要求。 */
public final class CastDiskDurability {
    @FunctionalInterface
    public interface Transport {
        JsonObject save(JsonObject sections) throws IOException;
    }

    private static final List<String> STAT_FIELDS = List.of("statRollId", "status", "min", "max", "sortOrder");
    private static final List<String> ENCHANT_FIELDS = List.of("enchantId", "slotIndex", "enchantMasterId", "effectId",
            "status", "type", "isLocked", "value");
    private static final List<String> RUNE_FIELDS = List.of("runeId", "slotIndex", "itemId");

    private final UUID account;
    private final UUID instance;
    private final String version;
    private final int remaining;
    private final JsonObject sections;

    private CastDiskDurability(UUID account, UUID instance, String version, int remaining, JsonObject sections) {
        this.account = account;
        this.instance = instance;
        this.version = version;
        this.remaining = remaining;
        this.sections = sections;
    }

    /** 保存時点で読み直した個体状態から、すべての既存補正を含む更新要求を作る。 */
    public static CastDiskDurability prepare(UUID account, InventoryStore.Entry disk, JsonObject item,
                                            JsonObject itemMaster) throws IOException {
        if (account == null || disk == null || disk.id() == null || disk.instanceId() == null
                || !"HOTBAR".equals(disk.container()) || !"EQUIPMENT".equals(disk.instanceType())
                || !"equipment".equalsIgnoreCase(disk.category()) || disk.quantity() != 1
                || disk.slot() == null || disk.slot() < 1 || disk.slot() > CastDiskSettings.WEAPON_SLOTS
                || !CastDiskSettings.isSkillDisk(itemMaster) || disk.itemId() == null
                || !disk.itemId().equalsIgnoreCase(CastDiskSettings.text(itemMaster, "id"))) {
            throw new IOException("主手ホットバーのディスクを確認できません");
        }
        if (item == null || !account.equals(uuid(item, "accountId"))
                || !disk.instanceId().equals(uuid(item, "equipmentInstanceId"))
                || !disk.itemId().equalsIgnoreCase(CastDiskSettings.text(item, "itemId"))) {
            throw new IOException("ディスク個体の識別子または所有者が一致しません");
        }

        String version = CastDiskSettings.text(item, "updatedAt");
        if (time(version) == null) throw new IOException("ディスク個体の保存版がありません");
        int max = integer(item, "durabilityMax");
        int current = integer(item, "durabilityValue");
        if (max <= 0 || current <= 0 || current > max) throw new IOException("ディスクの耐久がありません");
        var gear = itemMaster.getAsJsonObject("equipment");
        int consume = gear.get("durability") instanceof JsonObject durability && durability.has("consume")
                ? Math.max(1, integer(durability, "consume")) : 1;
        int remaining = Math.max(0, current - consume);

        var update = new JsonObject();
        update.addProperty("equipmentInstanceId", disk.instanceId().toString());
        update.addProperty("expectedUpdatedAt", version);
        for (String field : List.of("enhanceLevel", "runeMaxSlots", "transcendenceRank")) {
            update.addProperty(field, integer(item, field));
        }
        update.addProperty("durabilityMax", max);
        update.addProperty("durabilityValue", remaining);
        JsonElement protection = item.get("isProtected");
        if (protection != null && !protection.isJsonNull()) {
            if (!protection.isJsonPrimitive() || !protection.getAsJsonPrimitive().isBoolean()) {
                throw new IOException("ディスクの保護状態が不正です");
            }
            update.add("isProtected", protection.deepCopy());
        }
        update.add("statRolls", children(item, "statRolls", STAT_FIELDS, disk.instanceId()));
        update.add("enchants", children(item, "enchants", ENCHANT_FIELDS, disk.instanceId()));
        update.add("runes", children(item, "runes", RUNE_FIELDS, disk.instanceId()));

        var snapshots = new JsonArray();
        snapshots.add(update);
        var sections = new JsonObject();
        sections.add("equipment", snapshots);
        return new CastDiskDurability(account, disk.instanceId(), version, remaining, sections);
    }

    public JsonObject body() { return sections.deepCopy(); }

    public int remaining() { return remaining; }

    public int save(Transport transport) throws IOException {
        requireAcknowledgement(transport.save(body()));
        return remaining;
    }

    public void requireAcknowledgement(JsonObject ack) throws IOException {
        if (ack == null || !account.equals(uuid(ack, "accountId"))
                || !(ack.get("equipment") instanceof JsonArray saved) || saved.size() != 1
                || !(saved.get(0) instanceof JsonObject row)
                || !instance.equals(uuid(row, "equipmentInstanceId"))
                || !advanced(version, CastDiskSettings.text(row, "updatedAt"))) {
            throw new IOException("ディスク耐久の確定応答が一致しません");
        }
    }

    public static boolean advanced(String before, String after) {
        Instant old = time(before);
        Instant saved = time(after);
        return old != null && saved != null && saved.isAfter(old);
    }

    private static Instant time(String version) {
        if (version == null || version.isBlank()) return null;
        try {
            return Instant.parse(version);
        } catch (DateTimeParseException offsetMissing) {
            try {
                return LocalDateTime.parse(version).toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException invalid) {
                return null;
            }
        }
    }

    private static JsonArray children(JsonObject item, String field, List<String> fields, UUID instance) throws IOException {
        if (!(item.get(field) instanceof JsonArray source)) throw new IOException("ディスクの既存補正を確認できません");
        var result = new JsonArray();
        var ids = new HashSet<UUID>();
        for (var element : source) {
            if (!(element instanceof JsonObject row)) throw new IOException("ディスクの既存補正が不正です");
            UUID id = uuid(row, fields.getFirst());
            if (id == null || !ids.add(id)
                    || row.has("equipmentInstanceId") && !instance.equals(uuid(row, "equipmentInstanceId"))) {
                throw new IOException("ディスクの既存補正の識別子が一致しません");
            }
            var copied = new JsonObject();
            for (String key : fields) {
                JsonElement value = row.get(key);
                if (value == null || !value.isJsonPrimitive()) throw new IOException("ディスクの既存補正が不足しています");
                copied.add(key, value.deepCopy());
            }
            result.add(copied);
        }
        return result;
    }

    private static int integer(JsonObject row, String field) throws IOException {
        JsonElement value = row.get(field);
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            try {
                return value.getAsBigDecimal().intValueExact();
            } catch (ArithmeticException invalid) {
                throw new IOException("ディスク個体の数値が不正です", invalid);
            }
        }
        throw new IOException("ディスク個体の数値がありません");
    }

    private static UUID uuid(JsonObject row, String field) {
        String id = CastDiskSettings.text(row, field);
        if (id == null) return null;
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
