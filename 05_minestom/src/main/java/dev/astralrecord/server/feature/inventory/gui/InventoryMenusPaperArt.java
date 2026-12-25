package dev.astralrecord.server.feature.inventory.gui;

import dev.astralrecord.server.shared.gui.GuiChrome;
import dev.astralrecord.server.shared.gui.GuiResourcePackIcons;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;

/** 共通パックの GUI コントロールを標準データコンポーネントで表示する。 */
public final class InventoryMenusPaperArt {
    private static final Color EMPTY_ARMOR = new Color(48, 48, 48);
    private static final Set<Material> LEATHER = Set.of(Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE,
            Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS);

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
        return GuiChrome.navigation(role, base);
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
}
