package dev.astralrecord.server.shared.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.AttributeList;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.item.component.PotionContents;
import net.minestom.server.item.component.TooltipDisplay;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.potion.PotionType;
import net.minestom.server.utils.Unit;

/** マスターが指定する素材・モデル・外観と、表示用ツールチップの入口。 */
public record ItemAppearance(String icon, String iconTexture, int maxStack, int customModelData, boolean glint,
                             String color, String potionType, String equipmentAsset) {
    private static final Pattern HEAD_URL = Pattern.compile("https?://(?i:textures\\.minecraft\\.net)/texture/[a-fA-F0-9]{1,64}");
    private static final Pattern ASSET = Pattern.compile("astralrecord:[a-z0-9_]+(?:/[a-z0-9_]+)*");

    private static final TooltipDisplay ASTRAL_TOOLTIP = new TooltipDisplay(false, Set.of(
            DataComponents.ATTRIBUTE_MODIFIERS, DataComponents.ENCHANTMENTS, DataComponents.STORED_ENCHANTMENTS,
            DataComponents.UNBREAKABLE, DataComponents.CAN_BREAK, DataComponents.CAN_PLACE_ON,
            DataComponents.DAMAGE, DataComponents.MAX_DAMAGE, DataComponents.DYED_COLOR,
            DataComponents.TRIM, DataComponents.POTION_CONTENTS, DataComponents.OMINOUS_BOTTLE_AMPLIFIER,
            DataComponents.WRITTEN_BOOK_CONTENT, DataComponents.BUNDLE_CONTENTS, DataComponents.CHARGED_PROJECTILES,
            DataComponents.BANNER_PATTERNS, DataComponents.CONTAINER, DataComponents.CONTAINER_LOOT,
            DataComponents.BLOCK_ENTITY_DATA, DataComponents.BLOCK_STATE, DataComponents.BEES,
            DataComponents.FIREWORKS, DataComponents.FIREWORK_EXPLOSION, DataComponents.INSTRUMENT,
            DataComponents.JUKEBOX_PLAYABLE, DataComponents.MAP_ID, DataComponents.MAP_DECORATIONS,
            DataComponents.POT_DECORATIONS, DataComponents.PAINTING_VARIANT, DataComponents.EQUIPPABLE));

    public static ItemAppearance from(JsonObject master) {
        JsonObject appearance = master != null && master.get("appearance") instanceof JsonObject a ? a : null;
        return new ItemAppearance(text(master,"icon"), text(master,"iconTexture"), integer(master,"maxStack"),
                integer(master,"customModelData"), master != null && Boolean.parseBoolean(text(master,"iconGlint")),
                text(appearance,"color"), text(appearance,"potionType"), text(appearance,"equipmentAsset"));
    }

    public ItemStack stack(long quantity, boolean individual) {
        Material material = material(icon);
        if (material == null || material == Material.AIR) material = Material.PAPER;
        // Paper は鍛冶型だけ紙を基礎素材にして、モデルで本来のアイコンを表示する。
        ItemStack item = material.key().value().endsWith("_smithing_template")
                ? ItemStack.of(Material.PAPER).withItemModel(material.key().asString()) : ItemStack.of(material);
        // バニラ素材の攻撃速度等の属性修飾子を無効化し、全アイテムで構え速度を統一する。
        item = item.with(DataComponents.ATTRIBUTE_MODIFIERS, AttributeList.EMPTY);
        int limit = maxStack <= 0 ? material.maxStackSize() : Math.min(maxStack, 99);
        if (individual) limit = 1;
        if (limit != item.maxStackSize()) {
            // バニラの耐久アイテムは MAX_DAMAGE と複数スタック上限を併用できない。
            if (limit > 1 && item.has(DataComponents.MAX_DAMAGE))
                item = item.without(DataComponents.MAX_DAMAGE).without(DataComponents.DAMAGE);
            item = item.with(DataComponents.MAX_STACK_SIZE, limit);
        }
        if (customModelData > 0) item = item.with(DataComponents.CUSTOM_MODEL_DATA,
                new CustomModelData(List.of((float)customModelData), List.of(), List.of(), List.of()));
        if (glint) item = item.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        if (material == Material.PLAYER_HEAD) {
            ResolvableProfile profile = head(iconTexture);
            if (profile != null) item = item.with(DataComponents.PROFILE, profile);
        }
        Color tint = color(color);
        if (material == Material.POTION || material == Material.SPLASH_POTION || material == Material.LINGERING_POTION ||
                material == Material.TIPPED_ARROW) {
            String key = registryName(potionType);
            PotionType type = key == null ? null : PotionType.fromKey(key);
            if (type != null || tint != null) item = item.with(DataComponents.POTION_CONTENTS, new PotionContents(type, tint));
        } else if (tint != null && material.key().value().startsWith("leather_")) {
            item = item.with(DataComponents.DYED_COLOR, tint);
        }
        var equippable = item.get(DataComponents.EQUIPPABLE);
        if (equippable != null && equipmentAsset != null && equipmentAsset.length() <= 160 && ASSET.matcher(equipmentAsset).matches())
            item = item.with(DataComponents.EQUIPPABLE,equippable.withAssetId(equipmentAsset));
        return hideVanillaTooltip(item.withAmount((int) Math.clamp(quantity, 1L, (long)limit)));
    }

    /** 表示コピーの耐久ゲージだけをゲーム内の値に合わせる。保存値は変更しない。 */
    static ItemStack durabilityVisual(ItemStack item, JsonObject instance) {
        Integer visualMax = item.get(DataComponents.MAX_DAMAGE);
        if (visualMax == null || visualMax <= 0 || instance == null
                || !(instance.get("durabilityMax") instanceof JsonPrimitive maximum) || !maximum.isNumber()
                || !(instance.get("durabilityValue") instanceof JsonPrimitive current) || !current.isNumber()) return item;
        double max = maximum.getAsDouble();
        double value = current.getAsDouble();
        if (!Double.isFinite(max) || !Double.isFinite(value) || max <= 0) return item;
        double remaining = Math.clamp(value / max, 0, 1);
        int damage = Math.clamp((int) Math.round(visualMax * (1 - remaining)), 0, visualMax - 1);
        return item.with(DataComponents.DAMAGE, damage).with(DataComponents.UNBREAKABLE, Unit.INSTANCE);
    }

    /** 個体に保存された強化段階を、手持ちと各GUIに共通の名前表示として付ける。 */
    public static Component enhancedTitle(Component name, JsonObject instance) {
        int level = integer(instance, "enhanceLevel");
        if (level <= 0) return name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
        return Component.empty().decoration(TextDecoration.ITALIC, false).append(name).append(
                net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand()
                        .deserialize(" &7[ &e+ &f&l" + level + "&r&7 ]"));
    }

    public static ItemStack hideVanillaTooltip(ItemStack item) {
        var current = item.get(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.EMPTY);
        if (current.equals(TooltipDisplay.EMPTY)) return item.with(DataComponents.TOOLTIP_DISPLAY, ASTRAL_TOOLTIP);
        if (current.hideTooltip() || current.hiddenComponents().containsAll(ASTRAL_TOOLTIP.hiddenComponents())) return item;
        var hidden = new HashSet<>(current.hiddenComponents());
        hidden.addAll(ASTRAL_TOOLTIP.hiddenComponents());
        return item.with(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(false, hidden));
    }

    /** コマンド入力に使う、装飾を除いたアイテム表示名を返す。 */
    public static String plainName(JsonObject master, String itemId, String name, JsonObject instance) {
        return ItemTooltip.plainName(master, itemId, name, instance);
    }

    public static ItemStack shopDisplayStack(JsonObject master, String itemId, String name, long quantity,
                                             boolean individual, boolean javaPack, boolean bedrock,
                                             Function<String, JsonObject> itemMaster, Function<String, JsonObject> classMaster) {
        return ItemTooltip.decorate(ItemAppearance.from(master).stack(quantity, individual), master, itemId, name,
                javaPack && !bedrock, bedrock, null, itemMaster, classMaster, true);
    }

    public static ItemStack displayStack(JsonObject master, String itemId, String name, long quantity,
                                         boolean individual, boolean javaPack, boolean bedrock) {
        return displayStack(master, itemId, name, quantity, individual, javaPack, bedrock, null);
    }

    public static ItemStack displayStack(JsonObject master, String itemId, String name, long quantity,
                                         boolean individual, boolean javaPack, boolean bedrock, JsonObject instance) {
        return displayStack(master, itemId, name, quantity, individual, javaPack, bedrock, instance, ignored -> null);
    }

    public static ItemStack displayStack(JsonObject master, String itemId, String name, long quantity,
                                         boolean individual, boolean javaPack, boolean bedrock, JsonObject instance,
                                         Function<String, JsonObject> itemMaster) {
        ItemStack item = from(master).stack(quantity, individual);
        return ItemTooltip.decorate(item, master, itemId, name, javaPack && !bedrock, bedrock, instance, itemMaster);
    }

    public static ItemStack withTooltip(ItemStack item, JsonObject master, String itemId, String name,
                                        boolean javaPack, boolean bedrock, JsonObject instance) {
        return withTooltip(item, master, itemId, name, javaPack, bedrock, instance, ignored -> null);
    }

    public static ItemStack withTooltip(ItemStack item, JsonObject master, String itemId, String name,
                                        boolean javaPack, boolean bedrock, JsonObject instance,
                                        Function<String, JsonObject> itemMaster) {
        return ItemTooltip.decorate(hideVanillaTooltip(item), master, itemId, name, javaPack && !bedrock, bedrock,
                instance, itemMaster);
    }

    public static ItemStack displayStack(JsonObject master, String itemId, String name, long quantity,
                                         boolean individual, boolean javaPack, boolean bedrock, JsonObject instance,
                                         Function<String, JsonObject> itemMaster, Function<String, JsonObject> classMaster) {
        return ItemTooltip.decorate(from(master).stack(quantity, individual), master, itemId, name,
                javaPack && !bedrock, bedrock, instance, itemMaster, classMaster);
    }

    public static ItemStack withTooltip(ItemStack item, JsonObject master, String itemId, String name,
                                        boolean javaPack, boolean bedrock, JsonObject instance,
                                        Function<String, JsonObject> itemMaster, Function<String, JsonObject> classMaster) {
        return ItemTooltip.decorate(hideVanillaTooltip(item), master, itemId, name,
                javaPack && !bedrock, bedrock, instance, itemMaster, classMaster);
    }

    public static ItemStack unavailable(ItemStack visible, JsonObject master, Component reason, boolean broken) {
        return ItemTooltip.unavailable(visible, master, reason, broken);
    }

    public static boolean broken(JsonObject instance) {
        return integer(instance, "durabilityMax") > 0 && integer(instance, "durabilityValue") <= 0;
    }

    static Material material(String value) {
        String key = registryName(value);
        return key == null ? null : Material.fromKey(key);
    }

    private static String registryName(String value) {
        if (value == null) return null;
        String key = value.trim().toLowerCase(Locale.ROOT);
        return key.matches("(?:minecraft:)?[a-z0-9_]+") ? key : null;
    }

    private static ResolvableProfile head(String value) {
        String texture = headTexture(value);
        if (texture == null) return null;
        UUID id = UUID.nameUUIDFromBytes(texture.getBytes(StandardCharsets.UTF_8));
        return new ResolvableProfile(new GameProfile(id, "AstralItem", List.of(new GameProfile.Property("textures", texture, null))));
    }

    static String headTexture(String value) {
        if (value == null || value.isBlank()) return null;
        String texture = value.trim();
        if (texture.length() > 16384) return null;
        try {
            String json = new String(Base64.getDecoder().decode(texture), StandardCharsets.UTF_8);
            var parsed = JsonParser.parseString(json);
            if (!(parsed instanceof JsonObject root) || !(root.get("textures") instanceof JsonObject textures) ||
                    !(textures.get("SKIN") instanceof JsonObject skin)) return null;
            String url = text(skin, "url");
            if (url == null || !HEAD_URL.matcher(url).matches()) return null;
        } catch (IllegalArgumentException | com.google.gson.JsonParseException invalid) { return null; }
        return texture;
    }

    private static Color color(String value) {
        if (value == null || value.isBlank()) return null;
        String raw = value.trim();
        if (raw.startsWith("#")) raw = raw.substring(1);
        try {
            if (raw.matches("[a-fA-F0-9]{6}")) return new Color(Integer.parseInt(raw, 16));
            String[] rgb = raw.split(",");
            if (rgb.length == 3) return new Color(channel(rgb[0]), channel(rgb[1]), channel(rgb[2]));
        } catch (NumberFormatException invalid) { return null; }
        return null;
    }

    private static int channel(String value) { return Math.clamp(Integer.parseInt(value.trim()), 0, 255); }
    private static String text(JsonObject obj, String key) {
        JsonElement field = obj == null ? null : obj.get(key);
        return field != null && field.isJsonPrimitive() ? field.getAsString() : null;
    }
    private static int integer(JsonObject obj, String key) {
        JsonElement field = obj == null ? null : obj.get(key);
        return field == null || field.isJsonNull() ? 0 : field.getAsInt();
    }
}
