package dev.astralrecord.server.feature.inventory.gui;

import dev.astralrecord.server.shared.gui.GuiResourcePackIcons;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;

/** 共通パックの GUI コントロールを標準データコンポーネントで表示する。 */
public final class InventoryMenusPaperArt {
    private static final Color EMPTY_ARMOR = new Color(48, 48, 48);
    private static final Set<Material> LEATHER = Set.of(Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE,
            Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS);
    private static final Map<String, String> HEADS = readHeads();

    private InventoryMenusPaperArt() {}

    public static ItemStack icon(String role, ItemStack base) {
        if ("placeholder".equals(role)) return placeholder(base);
        return GuiResourcePackIcons.apply(role, base);
    }

    /** 装備中の実物ではなく、装備枠を示すプレースホルダーを渡す。 */
    static ItemStack placeholder(ItemStack base) {
        return LEATHER.contains(base.material()) ? base.with(DataComponents.DYED_COLOR, EMPTY_ARMOR) : base;
    }

    /** パック未適用時の木製矢印・戻るボタンにも、Paper の元のテクスチャを使う。 */
    public static ItemStack navigation(String role, ItemStack base) {
        String texture = HEADS.get(role);
        if (texture == null || base.material() != Material.PLAYER_HEAD) return icon(role, base);
        ItemStack modeled = icon(role, base);
        CustomModelData data = modeled.get(DataComponents.CUSTOM_MODEL_DATA);
        Integer expected = GuiResourcePackIcons.modelId(role, base.material());
        if (base.has(DataComponents.PROFILE) || expected == null || data == null || data.floats().isEmpty()
                || data.floats().getFirst() != expected.floatValue()) return modeled;
        UUID uuid = UUID.nameUUIDFromBytes(texture.getBytes(StandardCharsets.UTF_8));
        GameProfile profile = new GameProfile(uuid, "GuiIcon", List.of(new GameProfile.Property("textures", texture, null)));
        return modeled.with(DataComponents.PROFILE, new ResolvableProfile(profile));
    }

    /** ログイン済みの本人のプロフィールを使い、APIや外部スキンサービスへは接続しない。 */
    public static ItemStack head(Player player, ItemStack base) {
        return head(player.getUuid(), player.getUsername(), player.getSkin(), base);
    }

    static ItemStack head(UUID uuid, String username, PlayerSkin skin, ItemStack base) {
        if (base.material() != Material.PLAYER_HEAD) return base;
        ResolvableProfile profile;
        if (skin == null || skin.textures() == null || skin.textures().isBlank()) {
            profile = new ResolvableProfile(new ResolvableProfile.Partial(username, uuid, List.of()));
        } else {
            GameProfile.Property texture = new GameProfile.Property("textures", skin.textures(), skin.signature());
            profile = new ResolvableProfile(new GameProfile(uuid, username, List.of(texture)));
        }
        return base.with(DataComponents.PROFILE, profile);
    }

    private static Map<String, String> readHeads() {
        Map<String, String> result = new HashMap<>();
        for (String[] row : rows("inventory-navigation-heads.tsv")) {
            if (row.length != 2 || result.putIfAbsent(row[0], row[1]) != null)
                throw new IllegalStateException("画面移動用のヘッド定義が不正です。");
        }
        return Map.copyOf(result);
    }

    private static List<String[]> rows(String resource) {
        try (var reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(InventoryMenusPaperArt.class.getResourceAsStream(resource), resource), StandardCharsets.UTF_8))) {
            return reader.lines().map(line -> line.split("\\t")).toList();
        } catch (IOException error) {
            throw new IllegalStateException(resource, error);
        }
    }
}
