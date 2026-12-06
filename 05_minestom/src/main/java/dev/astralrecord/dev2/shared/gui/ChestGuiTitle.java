package dev.astralrecord.dev2.shared.gui;

import net.kyori.adventure.key.Key;
import net.minestom.server.inventory.InventoryType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

/** パック適用済みのJavaだけに、旧版と同じ見出し用フォントと段数の絵を送る。 */
public final class ChestGuiTitle {
    private ChestGuiTitle() {}

    /** 共通の段数・文字位置はパックが適用されたJava画面だけで有効化する。 */
    public static ActionMenu menu(InventoryType type, int rows, Component title, boolean themed) {
        return new ActionMenu(type, themed ? chest(rows, title, true) : title);
    }

    public static Component chest(int rows, String title, boolean themed) {
        return chest(rows, Component.text(title), themed);
    }

    public static Component chest(int rows, Component title, boolean themed) {
        boolean panel = themed && rows >= 1 && rows <= 6;
        var text = recolor(title, panel ? TextColor.color(0xf7dea0) : NamedTextColor.DARK_GRAY)
                .font(Key.key("minecraft:default"));
        if (!panel) return text;
        var glyphs = "\uea00" + (char) (0xea10 + rows - 1) + "\uea01";
        return Component.empty().append(Component.text(glyphs, NamedTextColor.WHITE)
                .font(Key.key("astralrecord:gui"))
                .decoration(TextDecoration.BOLD, false).decoration(TextDecoration.ITALIC, false)).append(text);
    }
    private static Component recolor(Component component, TextColor color) {
        return component.color(color).children(component.children().stream()
                .map(child -> recolor(child, color)).toList());
    }
}
