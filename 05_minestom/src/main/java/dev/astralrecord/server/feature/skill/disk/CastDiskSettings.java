package dev.astralrecord.server.feature.skill.disk;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import java.io.IOException;

/** Paper と同じ所持行メタデータに、ディスクごとのアクティブ枠と武器枠を保存する。 */
public record CastDiskSettings(int actionSlotIndex, int weaponHotbarSlot) {
    public static final int ACTION_SLOTS = SkillLoadout.ACTIVE_SLOTS;
    public static final int WEAPON_SLOTS = 9;
    private static final String ROOT = "castDisk";
    private static final String ACTION = "actionSlot";
    private static final String WEAPON = "weaponHotbarSlot";
    private static final CastDiskSettings UNSET = new CastDiskSettings(-1, -1);

    public CastDiskSettings {
        if (actionSlotIndex < -1 || actionSlotIndex >= ACTION_SLOTS
                || weaponHotbarSlot < -1 || weaponHotbarSlot >= WEAPON_SLOTS) {
            throw new IllegalArgumentException("スキルキャストディスクの設定枠が不正です");
        }
    }

    public boolean complete(int unlockedActionSlots) {
        return actionSlotIndex >= 0 && actionSlotIndex < unlockedActionSlots && weaponHotbarSlot >= 0;
    }

    public static CastDiskSettings read(String metadata) {
        try {
            if (object(metadata).get(ROOT) instanceof JsonObject disk) {
                return new CastDiskSettings(readSlot(disk, ACTION, ACTION_SLOTS), readSlot(disk, WEAPON, WEAPON_SLOTS));
            }
        } catch (RuntimeException | IOException invalid) {
            // メタデータ書式不正時は未設定として扱う。
            return UNSET;
        }
        return UNSET;
    }

    /** 他の所持行メタデータと、将来追加されるディスク設定の項目を維持する。 */
    public String write(String metadata) throws IOException {
        JsonObject root = object(metadata);
        JsonObject disk = root.get(ROOT) instanceof JsonObject previous ? previous : new JsonObject();
        writeSlot(disk, ACTION, actionSlotIndex);
        writeSlot(disk, WEAPON, weaponHotbarSlot);
        if (disk.isEmpty()) root.remove(ROOT);
        else root.add(ROOT, disk);
        return root.isEmpty() ? null : root.toString();
    }

    public static boolean isSkillDisk(JsonObject master) {
        return master != null && "equipment".equalsIgnoreCase(text(master, "category"))
                && master.get("equipment") instanceof JsonObject equipment
                && "TOOL".equalsIgnoreCase(text(equipment, "slot"))
                && "SKILL_CAST_DISK".equalsIgnoreCase(text(equipment, "tag"));
    }

    static String text(JsonObject row, String field) {
        JsonElement value = row.get(field);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private static JsonObject object(String metadata) throws IOException {
        if (metadata == null || metadata.isBlank()) return new JsonObject();
        try {
            if (JsonParser.parseString(metadata) instanceof JsonObject object) return object;
        } catch (RuntimeException invalid) {
            throw new IOException("ディスクの既存メタデータを読み出せません", invalid);
        }
        throw new IOException("ディスクの既存メタデータの形式が不正です");
    }

    private static int readSlot(JsonObject disk, String field, int count) {
        JsonElement stored = disk.get(field);
        if (stored == null || !stored.isJsonPrimitive() || !stored.getAsJsonPrimitive().isNumber()) return -1;
        try {
            int slot = stored.getAsBigDecimal().intValueExact();
            return slot >= 0 && slot < count ? slot : -1;
        } catch (ArithmeticException invalid) {
            return -1;
        }
    }

    private static void writeSlot(JsonObject disk, String field, int index) {
        if (index < 0) disk.remove(field);
        else disk.addProperty(field, index);
    }
}
