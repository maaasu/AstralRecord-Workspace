package dev.astralrecord.server.feature.world.teleporter;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.item.Material;

/** 配置 ID とキャラクターの解放 ID を区別して、旧 Paper の配置データを保持する。 */
public record WaystoneDefinition(String placementId, String id, String name, String worldId, String worldName,
                                 Pos position, boolean enabled, boolean lockEnabled, long unlockGold, String icon) {
    public static final long MAX_EDITOR_UNLOCK_GOLD = 9_007_199_254_740_991L;

    public static Map<String, WaystoneDefinition> fromSnapshot(JsonObject snapshot) throws IOException {
        var result = new LinkedHashMap<String, WaystoneDefinition>();
        try {
            for (var entry : snapshot.getAsJsonArray("placements")) {
                var row = entry.getAsJsonObject();
                if (!"waystone".equals(row.get("kind").getAsString())) continue;

                var data = row.getAsJsonObject("waystone");
                String id = text(data, "id", 128);
                Pos position = new Pos(row.get("x").getAsDouble(), row.get("y").getAsDouble(),
                        row.get("z").getAsDouble(), row.get("yaw").getAsFloat(), row.get("pitch").getAsFloat());
                long unlockGold = data.get("unlockGold").getAsBigDecimal().longValueExact();
                if (!Double.isFinite(position.x()) || Math.abs(position.x()) > 30_000_000
                        || !Double.isFinite(position.y()) || Math.abs(position.y()) > 100_000
                        || !Double.isFinite(position.z()) || Math.abs(position.z()) > 30_000_000
                        || !Float.isFinite(position.yaw()) || !Float.isFinite(position.pitch())
                        || Math.abs(position.pitch()) > 90 || unlockGold < 0
                        || !data.getAsJsonPrimitive("lockEnabled").isBoolean())
                    throw new IllegalArgumentException("waystone location or lock");
                var icon = data.get("icon");
                var definition = new WaystoneDefinition(text(row, "placementId", 128), id, text(data, "name", 128),
                        text(row, "worldId", 512), text(row, "worldName", 512), position,
                        row.get("enabled").getAsBoolean(), data.get("lockEnabled").getAsBoolean(),
                        unlockGold, icon == null || icon.isJsonNull() ? null : icon.getAsString());
                if (result.putIfAbsent(definition.lookupId(), definition) != null)
                    throw new IllegalArgumentException("duplicate waystone ID");
            }
        } catch (RuntimeException invalid) {
            throw new IOException("ウェイストーン配置の形式が不正です", invalid);
        }
        return Map.copyOf(result);
    }

    private static String text(JsonObject object, String key, int maximumLength) {
        var value = object.getAsJsonPrimitive(key);
        if (value == null || !value.isString() || value.getAsString().isBlank()
                || value.getAsString().length() > maximumLength)
            throw new IllegalArgumentException(key);
        return value.getAsString();
    }

    public static WaystoneDefinition capture(String name, String worldId, String worldName, Pos here,
                                              boolean locked, long cost, Material icon) {
        return new WaystoneDefinition(UUID.randomUUID().toString(), "ws-" + UUID.randomUUID(),
                name, worldId, worldName, new Pos(here.blockX(), here.blockY(), here.blockZ(), here.yaw(), here.pitch()),
                true, locked, locked ? cost : 0, icon == null ? null : icon.key().value().toUpperCase(Locale.ROOT));
    }

    public JsonObject placement(UUID author) {
        var detail = new JsonObject();
        detail.addProperty("id", id);
        detail.addProperty("name", name);
        detail.addProperty("lockEnabled", lockEnabled);
        detail.addProperty("unlockGold", unlockGold);
        detail.addProperty("icon", icon);
        detail.addProperty("createdAt", Instant.now().toString());
        detail.addProperty("createdBy", author.toString());

        var result = new JsonObject();
        result.addProperty("placementId", placementId);
        result.addProperty("kind", "waystone");
        result.addProperty("worldId", worldId);
        result.addProperty("worldName", worldName);
        result.add("templateId", JsonNull.INSTANCE);
        result.addProperty("x", position.x());
        result.addProperty("y", position.y());
        result.addProperty("z", position.z());
        result.addProperty("yaw", position.yaw());
        result.addProperty("pitch", position.pitch());
        result.addProperty("enabled", enabled);
        result.add("waystone", detail);
        return result;
    }

    public String lookupId() {
        return id.toLowerCase(Locale.ROOT);
    }

    public boolean isUnlocked(Set<String> unlockedIds) {
        return !lockEnabled || unlockedIds.contains(lookupId());
    }

    public Pos center() {
        return position.add(0.5, 0.9, 0.5);
    }

    /** 保存済みの Bukkit Material 名と Minecraft のキーを受け付ける。 */
    public static Material material(String key) {
        if (key == null || key.isBlank()) return null;
        String normalized = key.toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) normalized = "minecraft:" + normalized;
        try {
            Material material = Material.fromKey(normalized);
            return material == Material.AIR ? null : material;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public Material displayIcon() {
        Material material = material(icon);
        return material == null ? Material.BEACON : material;
    }
}
