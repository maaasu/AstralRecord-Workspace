package dev.astralrecord.server.shared.gui;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.tag.Tag;

/** パック適用済みのJavaだけに、旧版と同じ見出し用フォントと段数の絵を送る。 */
public final class ChestGuiTitle {
    private static final Tag<Boolean> APPLIED = Tag.Boolean("astralrecord:gui_theme_applied").defaultValue(false);
    private static final Key FONT = Key.key("astralrecord:gui");
    // 赤い帯の上に置く見出し。キー操作メニューの見出しと同じ色にする。
    private static final TextColor GOLD = TextColor.color(0xffe9a0);

    private ChestGuiTitle() {}

    public static boolean isApplied(Player player) {
        return player.getTag(APPLIED);
    }

    public static void applied(Player player, boolean active) {
        if (BedrockInventoryBridge.isBedrock(player) || isApplied(player) == active) return;
        player.setTag(APPLIED, active);
        if (player.getOpenInventory() instanceof ActionMenu menu) menu.refreshTitle(player);
    }

    static boolean supports(InventoryType type) {
        return switch (type) {
            case CHEST_1_ROW, CHEST_2_ROW, CHEST_3_ROW, CHEST_4_ROW, CHEST_5_ROW, CHEST_6_ROW -> true;
            default -> false;
        };
    }

    /** 従来から標準の背景に濃灰色で表示しているタイトル。 */
    public static Component plain(Component title) {
        return recolor(title, NamedTextColor.DARK_GRAY).font(Key.key("minecraft:default"));
    }

    static Component decorate(InventoryType type, Component title) {
        int rows = type.getSize() / 9;
        String glyphs = "\uea00" + (char) (0xea10 + rows - 1) + "\uea01";
        Component panel = Component.text(glyphs, NamedTextColor.WHITE).font(FONT)
                .decoration(TextDecoration.BOLD, false).decoration(TextDecoration.ITALIC, false);
        return Component.empty().append(panel).append(recolor(title, GOLD));
    }

    private static Component recolor(Component component, TextColor color) {
        return component.color(color).children(component.children().stream()
                .map(child -> recolor(child, color)).toList());
    }
}
