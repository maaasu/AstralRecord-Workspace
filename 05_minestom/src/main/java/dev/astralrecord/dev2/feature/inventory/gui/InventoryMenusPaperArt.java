package dev.astralrecord.dev2.feature.inventory.gui;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;

/** Paper の六段チェスト用背景と、共通パックの GUI コントロールを標準データコンポーネントで表示する。 */
public final class InventoryMenusPaperArt {
    private static final Key FONT = Key.key("astralrecord:gui");
    private static final TextColor GOLD = TextColor.color(0xf7dea0);
    private static final Color EMPTY_ARMOR = new Color(48, 48, 48);
    private static final Set<Material> LEATHER = Set.of(Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE,
            Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS);
    private static final Map<String, Integer> MODELS = readModels();
    private static final Set<Float> GUI_IDS = MODELS.values().stream().map(Integer::floatValue)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final Map<String, String> HEADS = readHeads();

    private InventoryMenusPaperArt() {}

    public static Component title(boolean equipment, boolean javaPack, Component original) {
        // バッグ／装備は両方とも六段。Paper の GuiResourcePackTitle と同じ共通パネルを使う。
        if (!javaPack) return original;
        Component panel = Component.text("\uea00\uea15\uea01", NamedTextColor.WHITE).font(FONT)
                .decoration(TextDecoration.BOLD, false).decoration(TextDecoration.ITALIC, false);
        return Component.empty().append(panel).append(readable(original));
    }

    private static Component readable(Component part) {
        return part.color(GOLD).children(part.children().stream().map(InventoryMenusPaperArt::readable).toList());
    }

    public static ItemStack icon(String role, ItemStack base) {
        if ("placeholder".equals(role)) return placeholder(base);
        Integer model = MODELS.get(role + "/" + base.material().key().asString());
        if (model == null) return base;
        CustomModelData current = base.get(DataComponents.CUSTOM_MODEL_DATA);
        List<Float> values = current == null ? List.of() : current.floats();
        if (!values.isEmpty() && values.getFirst() != 0.0f && !GUI_IDS.contains(values.getFirst())) return base;
        var floats = new ArrayList<>(values);
        if (floats.isEmpty()) floats.add(model.floatValue());
        else floats.set(0, model.floatValue());
        return base.with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(floats,
                current == null ? List.of() : current.flags(), current == null ? List.of() : current.strings(),
                current == null ? List.of() : current.colors()));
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
        Integer expected = MODELS.get(role + "/" + base.material().key().asString());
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

    private static Map<String, Integer> readModels() {
        Map<String, Integer> result = new HashMap<>();
        for (String[] row : rows("inventory-menu-icons.tsv")) {
            if (row.length != 4 || result.putIfAbsent(row[0]+"/"+row[1], Integer.parseInt(row[2])) != null)
                throw new IllegalStateException("バッグ・装備 GUI のアイコン定義が不正です。");
        }
        return Map.copyOf(result);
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
