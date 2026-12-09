package dev.astralrecord.server.shared.item;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.object.PlayerHeadObjectContents;
import net.minestom.server.item.Material;

/** アイテム名を参照する箇所で、Java 版に表示用の画像を添える。 */
public final class ItemLoreReference {
    private static final Pattern ITEM_TOKEN = Pattern.compile("\\{item:([a-zA-Z0-9_.-]+)\\}", Pattern.CASE_INSENSITIVE);
    private static final Key ITEMS = Key.key("minecraft:items");
    private static final Key BLOCKS = Key.key("minecraft:blocks");
    private static final Map<Integer, CustomSprite> CUSTOM_SPRITES = loadCustomSprites();

    private ItemLoreReference() {}

    /** マスター外観を名前の前に置く。マスターが未解決の場合や統合版には名前だけを返す。 */
    public static Component name(JsonObject master, Component label, boolean javaPack, boolean bedrock) {
        if (master == null || bedrock) return label;
        var icon = icon(ItemAppearance.from(master), javaPack);
        return icon == null ? label : Component.empty().append(icon.color(NamedTextColor.WHITE))
                .append(Component.space()).append(label);
    }

    static Component resolveText(Component text, Function<String, JsonObject> lookup, boolean javaPack, boolean bedrock) {
        return text.replaceText(builder -> builder.match(ITEM_TOKEN).replacement((match, unused) -> {
            var item = lookup == null ? null : lookup.apply(match.group(1));
            var value = item == null ? null : item.get("name");
            String label = value != null && value.isJsonPrimitive() ? value.getAsString() : "";
            if (label.isBlank() || label.equalsIgnoreCase(match.group(1))) label = "未登録のアイテム";
            return name(item, ItemTooltip.text(label), javaPack, bedrock);
        }));
    }

    private static Component icon(ItemAppearance appearance, boolean javaPack) {
        Material material = ItemAppearance.material(appearance.icon());
        if (material == null || material == Material.AIR) return null;
        var model = CUSTOM_SPRITES.get(appearance.customModelData());
        if (javaPack && model != null && model.material().equals(material.key().asString())) {
            return Component.object(ObjectContents.sprite(ITEMS, model.sprite()));
        }

        String path = material.key().value();
        switch (path) {
            case "player_head": {
                String texture = ItemAppearance.headTexture(appearance.iconTexture());
                if (texture == null) return null;
                return Component.object(ObjectContents.playerHead()
                        .id(UUID.nameUUIDFromBytes(texture.getBytes(StandardCharsets.UTF_8)))
                        .profileProperty(PlayerHeadObjectContents.property("textures", texture)).hat(true).build());
            }
            case "wither_skeleton_skull":
                return Component.object(ObjectContents.playerHead()
                        .texture(Key.key("minecraft:entity/skeleton/wither_skeleton")).build());
            case "shield":
                return Component.object(ObjectContents.sprite(Key.key("minecraft:gui"), Key.key("minecraft:container/slot/shield")));
            case "chest", "ender_chest", "copper_chest", "exposed_copper_chest", "weathered_copper_chest",
                    "oxidized_copper_chest":
                return javaPack ? Component.translatable("astralrecord.item_lore.chest_sprite", "",
                        Component.object(ObjectContents.sprite(ITEMS, Key.key("astralrecord", "item/lore/" + path)))) : null;
            default:
                if (path.endsWith("_chest")) return null;
        }
        String sprite = switch (path) {
            case "compass", "recovery_compass", "clock" -> "item/" + path + "_00";
            case "crossbow" -> "item/crossbow_standby";
            case "bow", "bell", "warped_hanging_sign" -> "item/" + path;
            case "hay_block", "bone_block", "barrel", "lodestone" -> "block/" + path + "_side";
            case "crimson_hyphae" -> "block/crimson_stem";
            case "pointed_dripstone" -> "block/pointed_dripstone_up_tip";
            case "stone_brick_wall" -> "block/stone_bricks";
            case "sunflower" -> "block/sunflower_front";
            case "waxed_copper_block" -> "block/copper_block";
            case "azalea" -> "block/azalea_plant";
            default -> (material.block() == null ? "item/" : "block/") + path;
        };
        return Component.object(ObjectContents.sprite(sprite.startsWith("block/") ? BLOCKS : ITEMS, Key.key(sprite)));
    }

    private static Map<Integer, CustomSprite> loadCustomSprites() {
        try (var stream = ItemLoreReference.class.getResourceAsStream("item-models.json")) {
            if (stream == null) throw new IllegalStateException("JAR にアイテムモデル台帳がありません。");
            var root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.get("format_version").getAsInt() != 1)
                throw new IllegalStateException("アイテムモデル台帳の形式に対応していません。");

            Map<Integer, CustomSprite> result = new HashMap<>();
            for (var element : root.getAsJsonArray("items")) {
                var item = element.getAsJsonObject();
                String id = item.get("id").getAsString();
                if (item.has("java_gui_sprite") && item.get("java_gui_sprite").getAsBoolean()) id += "_gui";
                var sprite = new CustomSprite(item.get("base_item").getAsString(), Key.key("astralrecord", "item/custom/" + id));
                result.put(item.get("custom_model_data").getAsInt(), sprite);
            }
            return Map.copyOf(result);
        } catch (IOException error) {
            throw new IllegalStateException("アイテムモデル台帳を読み込めません。", error);
        }
    }

    private record CustomSprite(String material, Key sprite) {}
}
