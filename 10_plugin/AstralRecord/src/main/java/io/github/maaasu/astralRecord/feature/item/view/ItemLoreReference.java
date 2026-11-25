package io.github.maaasu.astralRecord.feature.item.view;

import com.google.gson.JsonParser;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.shared.gui.HeadTextureItemStackSupport;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.object.PlayerHeadObjectContents;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

/** ロアに参照元のアイテムIDを保持し、Java版への送信時だけ名前の前に画像を置く。 */
public final class ItemLoreReference {
    private static final Pattern ITEM_TOKEN = Pattern.compile("\\{item:([a-zA-Z0-9_.-]+)\\}", Pattern.CASE_INSENSITIVE);
    private static final String PREFIX = "astralrecord:item_ref:";
    private static final String MATERIAL_PREFIX = "astralrecord:skill_material:";
    private static final Key ITEMS = Key.key("minecraft:items");
    private static final Key BLOCKS = Key.key("minecraft:blocks");
    private static final Map<Integer, CustomSprite> CUSTOM_SPRITES = readCustomSprites();

    private record CustomSprite(String material, Key key) { }

    private ItemLoreReference() { }

    public static Component name(@Nullable String itemId, Component displayName) {
        return itemId == null || itemId.isBlank() ? displayName : displayName.insertion(PREFIX + itemId);
    }

    /** マスター本文の明示的な参照を読みやすい名前にして、送信用のIDを残す。 */
    public static Component resolveText(Component text, Function<String, ItemModel> lookup) {
        return text.replaceText(builder -> builder.match(ITEM_TOKEN).replacement((match, unused) -> {
            String id = match.group(1);
            ItemModel item = lookup.apply(id);
            return name(id, ColorCodeUtil.toComponent(item == null ? null : item.getName(), "未登録のアイテム"));
        }));
    }

    /** 参照を含まない場合は元のリストを返す。パケット送信スレッドでマスターを取得しに行かない。 */
    static List<Component> render(List<Component> lines, Function<String, ItemModel> lookup, boolean javaEdition, boolean pack) {
        List<Component> changed = null;
        for (int i = 0; i < lines.size(); i++) {
            Component source = lines.get(i);
            Component next = render(source, lookup, javaEdition, pack);
            if (next == source) continue;
            if (changed == null) changed = new ArrayList<>(lines);
            changed.set(i, next);
        }
        return changed == null ? lines : changed;
    }

    private static Component render(Component line, Function<String, ItemModel> lookup, boolean javaEdition, boolean pack) {
        String tag = line.insertion();
        boolean bullet = tag != null && tag.startsWith(MATERIAL_PREFIX);
        if (tag != null && (bullet || tag.startsWith(PREFIX))) {
            if (!javaEdition) return line;
            ItemModel model = lookup.apply(tag.substring(bullet ? MATERIAL_PREFIX.length() : PREFIX.length()));
            Component icon = model == null ? null : icon(model, pack);
            if (icon != null && bullet) return Component.space().append(icon.color(NamedTextColor.WHITE)).append(Component.space());
            if (icon != null) return Component.empty().append(icon.color(NamedTextColor.WHITE))
                .append(Component.space()).append(line.insertion(null));
        }
        // 保存済みスタックや個別 GUI が持つ本文にも同じ明示参照を適用する。
        if (tag == null && line instanceof TextComponent text && text.content().indexOf('{') >= 0) {
            Component resolved = resolveText(line, lookup);
            if (resolved.insertion() != null && resolved.insertion().startsWith(PREFIX)) {
                return render(resolved, lookup, javaEdition, pack);
            }
            line = resolved;
        }
        if (line.children().isEmpty()) return line;
        List<Component> children = line.children();
        List<Component> next = render(children, lookup, javaEdition, pack);
        return next == children ? line : line.children(next);
    }

    static @Nullable Component icon(ItemModel model, boolean pack) {
        Integer custom = model.getCustomModelData();
        CustomSprite customSprite = custom == null ? null : CUSTOM_SPRITES.get(custom);
        String material = model.getIcon().trim().toLowerCase(Locale.ROOT);
        if (material.startsWith("minecraft:")) material = material.substring("minecraft:".length());
        if (pack && customSprite != null && customSprite.material().equals("minecraft:" + material)) {
            return Component.object(ObjectContents.sprite(ITEMS, customSprite.key()));
        }
        if (material.equals("player_head")) {
            if (!HeadTextureItemStackSupport.isValid(model.getIconTexture())) return null;
            String texture = model.getIconTexture().trim();
            return Component.object(ObjectContents.playerHead()
                .id(UUID.nameUUIDFromBytes(texture.getBytes(StandardCharsets.UTF_8)))
                .profileProperty(PlayerHeadObjectContents.property("textures", texture))
                .hat(true).build());
        }
        if (material.equals("shield")) {
            // The GUI shield silhouette has the same atlas ID in 1.21.11 and 26.x.
            return Component.object(ObjectContents.sprite(Key.key("minecraft:gui"), Key.key("minecraft:container/slot/shield")));
        }
        if (material.equals("chest") || material.endsWith("_chest")) {
            return switch (material) {
                case "chest", "ender_chest", "copper_chest", "exposed_copper_chest",
                    "weathered_copper_chest", "oxidized_copper_chest" -> pack
                        ? Component.translatable("astralrecord.item_lore.chest_sprite", "",
                            Component.object(ObjectContents.sprite(ITEMS, Key.key("astralrecord", "item/lore/" + material))))
                        : null;
                default -> null;
            };
        }
        Material type = Material.matchMaterial(material);
        if (type == null || !type.isItem()) return null;
        if (type == Material.WITHER_SKELETON_SKULL) {
            return Component.object(ObjectContents.playerHead().texture(Key.key("minecraft:entity/skeleton/wither_skeleton")).build());
        }
        String sprite = switch (type) {
            case COMPASS, RECOVERY_COMPASS, CLOCK -> "item/" + material + "_00";
            case CROSSBOW -> "item/crossbow_standby";
            case BOW -> "item/bow";
            case BELL, WARPED_HANGING_SIGN -> "item/" + material;
            case HAY_BLOCK, BONE_BLOCK -> "block/" + material + "_side";
            case CRIMSON_HYPHAE -> "block/crimson_stem";
            case POINTED_DRIPSTONE -> "block/pointed_dripstone_up_tip";
            case STONE_BRICK_WALL -> "block/stone_bricks";
            case SUNFLOWER -> "block/sunflower_front";
            case WAXED_COPPER_BLOCK -> "block/copper_block";
            case BARREL, LODESTONE -> "block/" + material + "_side";
            case AZALEA -> "block/azalea_plant";
            default -> (type.isBlock() ? "block/" : "item/") + material;
        };
        return Component.object(ObjectContents.sprite(sprite.startsWith("block/") ? BLOCKS : ITEMS, Key.key(sprite)));
    }

    private static Map<Integer, CustomSprite> readCustomSprites() {
        var input = ItemLoreReference.class.getResourceAsStream("/item-models.json");
        if (input == null) return Map.of();
        try (var reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            Map<Integer, CustomSprite> result = new HashMap<>();
            for (var entry : JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("items")) {
                var item = entry.getAsJsonObject();
                String id = item.get("id").getAsString();
                if (item.has("java_gui_sprite") && item.get("java_gui_sprite").getAsBoolean()) id += "_gui";
                result.put(item.get("custom_model_data").getAsInt(), new CustomSprite(
                    item.get("base_item").getAsString(), Key.key("astralrecord", "item/custom/" + id)));
            }
            return Map.copyOf(result);
        } catch (java.io.IOException error) {
            throw new IllegalStateException("アイテムモデル台帳を読み込めません", error);
        }
    }
}
