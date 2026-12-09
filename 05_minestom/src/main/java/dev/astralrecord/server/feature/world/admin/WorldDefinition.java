package dev.astralrecord.server.feature.world.admin;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Collections;
import java.util.TreeMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.item.Material;

/** 共有 API のワールド定義。ID に紐づくスポーンと管理画面の表示項目を保持する。 */
public record WorldDefinition(
        String id, String displayName, Category category, String baseWorldPath, String instanceRootPath,
        boolean autoLoad, boolean instanceEnabled, int maxPlayers, boolean allowBlockBreak,
        boolean allowBlockPlace, boolean allowMobSpawn, boolean daylightCycleEnabled, Pos spawn,
        String description, Material icon) {
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]+");
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();

    public enum Category {
        BASE(Material.OAK_DOOR), HUB(Material.BEACON), OVERWORLD(Material.MAP),
        BOSS_FIELD(Material.GOLDEN_SWORD), DUNGEON(Material.IRON_SWORD), TEMP(Material.CLOCK);

        public final Material material;

        Category(Material material) {
            this.material = material;
        }

        public String labelKey() {
            return "world_category_" + name().toLowerCase(Locale.ROOT);
        }
    }

    public static Map<String, WorldDefinition> catalog(JsonArray definitions) {
        Map<String, WorldDefinition> result = new TreeMap<>();
        for (var raw : definitions) {
            var world = raw.getAsJsonObject();
            String id = text(world, "id");
            if (!ID.matcher(id).matches()) throw new IllegalArgumentException("ワールド ID が不正です");
            Category category = Category.valueOf(text(world, "worldType").toUpperCase(Locale.ROOT));
            var row = new WorldDefinition(
                    id, text(world, "displayName"), category, text(world, "baseWorldPath"),
                    text(world, "instanceRootPath"), flag(world, "autoLoad"), flag(world, "instanceEnabled"),
                    world.get("maxPlayers").getAsInt(), flag(world, "allowBlockBreak"), flag(world, "allowBlockPlace"),
                    flag(world, "allowMobSpawn"), flag(world, "daylightCycleEnabled"),
                    position(world.getAsJsonObject("spawnLocation")), text(world, "description"),
                    icon(text(world, "guiIconMaterial"), category.material));
            if (result.putIfAbsent(id, row) != null) throw new IllegalArgumentException("ワールド ID が重複しています");
        }
        return Collections.unmodifiableMap(result);
    }

    public Component display() {
        return colored(displayName.isBlank() ? id : displayName);
    }

    public static Component colored(String text) {
        return COLORS.deserialize(text.replace('§', '&'));
    }

    private static Pos position(JsonObject spawn) {
        double x = spawn.get("x").getAsDouble();
        double y = spawn.get("y").getAsDouble();
        double z = spawn.get("z").getAsDouble();
        float yaw = spawn.get("yaw").getAsFloat();
        float pitch = spawn.get("pitch").getAsFloat();
        if (!Double.isFinite(x) || Math.abs(x) > 30_000_000 || !Double.isFinite(y)
                || !Double.isFinite(z) || Math.abs(z) > 30_000_000
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("スポーン地点の座標が不正です");
        }
        return new Pos(x, y, z, yaw, pitch);
    }

    private static String text(JsonObject object, String field) {
        var value = object.get(field);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }

    private static boolean flag(JsonObject object, String field) {
        var value = object.get(field);
        return value != null && !value.isJsonNull() && value.getAsBoolean();
    }

    private static Material icon(String material, Material fallback) {
        if (material.isBlank()) return fallback;
        Material resolved = Material.fromKey(material.toLowerCase(Locale.ROOT));
        return resolved == null || resolved == Material.AIR ? fallback : resolved;
    }
}
