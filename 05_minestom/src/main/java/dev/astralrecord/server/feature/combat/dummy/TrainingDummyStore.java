package dev.astralrecord.server.feature.combat.dummy;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import net.minestom.server.coordinate.Pos;

/** WorldPlacementApi の配置スナップショットと訓練用カカシ定義を相互変換する。 */
final class TrainingDummyStore {
    static final double MAX_HEALTH = Integer.MAX_VALUE;
    private static final int MAX_ID_LENGTH = 128;

    record Definition(String placementId, String id, String worldId, String world, Pos position,
                      boolean enabled, double defense, double magicDefense,
                      boolean shield, double shieldMax, long recoveryTicks) {
        Definition {
            defense = Math.max(0d, defense);
            magicDefense = Math.max(0d, magicDefense);
            shieldMax = Math.max(0d, shieldMax);
            recoveryTicks = Math.max(20L, recoveryTicks);
        }
    }

    private TrainingDummyStore() {}

    static long revision(JsonObject snapshot) throws IOException {
        if (snapshot == null || !(snapshot.get("revision") instanceof com.google.gson.JsonPrimitive rev)) {
            throw new IOException("配置スナップショットに revision がありません");
        }
        try {
            long value = Long.parseLong(rev.getAsString());
            if (value >= 0L) return value;
        } catch (RuntimeException ignored) {
        }
        throw new IOException("配置スナップショットの revision が不正です");
    }

    static Map<String, Definition> fromSnapshot(JsonObject snapshot) throws IOException {
        if (snapshot == null || !(snapshot.get("placements") instanceof com.google.gson.JsonArray placements)) {
            throw new IOException("配置スナップショットに placements がありません");
        }
        Map<String, Definition> definitions = new LinkedHashMap<>();
        for (JsonElement element : placements) {
            if (!(element instanceof JsonObject row)) continue;
            if (!"dummy".equals(text(row, "kind"))) continue;
            boolean enabled = !(row.get("enabled") instanceof com.google.gson.JsonPrimitive flag
                    && flag.isBoolean()) || flag.getAsBoolean();
            if (!(row.get("dummy") instanceof JsonObject dummy)) {
                throw new IOException("カカシ配置に dummy メタデータがありません");
            }
            String placementId = text(row, "placementId");
            String worldId = text(row, "worldId");
            String worldName = text(row, "worldName");
            String rawId = text(dummy, "id");
            if (placementId.isEmpty() || rawId.isEmpty() || (worldId.isEmpty() && worldName.isEmpty())) {
                throw new IOException("カカシ配置の必須項目が不足しています");
            }
            String id = normalize(rawId);
            var position = new Pos(numeric(row, "x", 0d), numeric(row, "y", 0d),
                    numeric(row, "z", 0d), (float) numeric(row, "yaw", 0d), 0);
            if (!validId(id) || !Float.isFinite(position.yaw())) {
                throw new IOException("カカシ配置の ID または角度が不正です");
            }
            var definition = new Definition(placementId, id, worldId, worldName, position, enabled,
                    numeric(dummy, "defense", 0d),
                    numeric(dummy, "magicDefense", 0d),
                    bool(dummy, "shieldEnabled"),
                    numeric(dummy, "shieldMax", 10d),
                    (long) numeric(dummy, "recoveryIntervalTicks", 40d));
            if (definitions.putIfAbsent(id, definition) != null) {
                throw new IOException("カカシ配置の ID が重複しています " + id);
            }
        }
        return Collections.unmodifiableMap(definitions);
    }

    static JsonObject toPlacement(Definition definition) {
        Pos pos = definition.position();
        var dummy = new JsonObject();
        dummy.addProperty("id", definition.id());
        dummy.addProperty("defense", definition.defense());
        dummy.addProperty("magicDefense", definition.magicDefense());
        dummy.addProperty("shieldEnabled", definition.shield());
        dummy.addProperty("shieldMax", definition.shieldMax());
        dummy.addProperty("recoveryIntervalTicks", definition.recoveryTicks());

        var placement = new JsonObject();
        placement.addProperty("placementId", definition.placementId());
        placement.addProperty("kind", "dummy");
        placement.addProperty("worldId", definition.worldId());
        placement.addProperty("worldName", definition.world());
        placement.add("templateId", JsonNull.INSTANCE);
        placement.addProperty("x", pos.x());
        placement.addProperty("y", pos.y());
        placement.addProperty("z", pos.z());
        placement.addProperty("yaw", pos.yaw());
        placement.addProperty("pitch", 0f);
        placement.addProperty("enabled", definition.enabled());
        placement.add("waystone", JsonNull.INSTANCE);
        placement.add("dummy", dummy);
        return placement;
    }

    static String normalize(String id) {
        return id.strip().toLowerCase(Locale.ROOT);
    }

    static boolean validId(String id) {
        return !id.isEmpty() && id.length() <= MAX_ID_LENGTH
                && id.codePoints().noneMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c));
    }

    private static String text(JsonObject row, String key) {
        JsonElement value = row.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString().strip() : "";
    }

    private static boolean bool(JsonObject row, String key) {
        JsonElement value = row.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                && value.getAsBoolean();
    }

    private static double numeric(JsonObject row, String key, double fallback) throws IOException {
        JsonElement value = row.get(key);
        if (value == null || value.isJsonNull()) return fallback;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            double number = value.getAsDouble();
            if (Double.isFinite(number)) return number;
        }
        throw new IOException("カカシ配置の " + key + " が数値ではありません");
    }
}
