package dev.astralrecord.dev2.shared.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.item.component.PotionContents;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.potion.PotionType;

/** マスターが指定する基礎素材・パック用モデル・外観。名前、Lore、DB識別子は各表示側で付ける。 */
public record ItemAppearance(String icon, String iconTexture, int maxStack, int customModelData, boolean glint,
                             String color, String potionType, String equipmentAsset) {
    private static final Pattern HEAD_URL = Pattern.compile("https?://(?i:textures\\.minecraft\\.net)/texture/[a-fA-F0-9]{1,64}");
    private static final Pattern ASSET = Pattern.compile("astralrecord:[a-z0-9_]+(?:/[a-z0-9_]+)*");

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
        return item.withAmount((int) Math.clamp(quantity, 1L, (long)limit));
    }

    private static Material material(String value) {
        String key = registryName(value);
        return key == null ? null : Material.fromKey(key);
    }

    private static String registryName(String value) {
        if (value == null) return null;
        String key = value.trim().toLowerCase(Locale.ROOT);
        return key.matches("(?:minecraft:)?[a-z0-9_]+") ? key : null;
    }

    private static ResolvableProfile head(String value) {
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
        UUID id = UUID.nameUUIDFromBytes(texture.getBytes(StandardCharsets.UTF_8));
        return new ResolvableProfile(new GameProfile(id, "AstralItem", List.of(new GameProfile.Property("textures", texture, null))));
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
