package dev.astralrecord.server.shared.gui;

import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/**
 * 統合版でも左クリックだけで操作量を切り替えられる共通の数量モード。
 * Java 版の右クリック・Shift+クリックは補助ショートカットとして併用する。
 */
public enum GuiQuantityMode {
    ONE("gui_qty_one"),
    HALF("gui_qty_half"),
    STACK("gui_qty_stack"),
    ALL("gui_qty_all");

    private final String labelKey;

    GuiQuantityMode(String labelKey) {
        this.labelKey = labelKey;
    }

    public String labelKey() {
        return labelKey;
    }

    public GuiQuantityMode next() {
        return next(true);
    }

    /** @param allowAll false の場合は ONE -> HALF -> STACK で循環する。 */
    public GuiQuantityMode next(boolean allowAll) {
        return switch (this) {
            case ONE -> HALF;
            case HALF -> STACK;
            case STACK -> allowAll ? ALL : ONE;
            case ALL -> ONE;
        };
    }

    /** モードに応じた数量を返す。 */
    public long resolve(long available, int stackLimit) {
        if (available <= 0) return 0;
        int limit = Math.max(1, stackLimit);
        return switch (this) {
            case ONE -> 1;
            case HALF -> 1 + (available - 1) / 2;
            case STACK -> Math.min(available, limit);
            case ALL -> available;
        };
    }

    /**
     * 左クリック時は現在選択中のモードを使い、Java 版の補助クリック
     * （右クリック・Shift+左・Shift+右）は従来のショートカット量へ解決する。
     */
    public long resolve(Click click, long available, int stackLimit) {
        if (available <= 0) return 0;
        int limit = Math.max(1, stackLimit);
        return switch (ActionMenu.normalizeClick(click)) {
            case Click.Left ignored -> resolve(available, limit);
            case Click.Right ignored -> HALF.resolve(available, limit);
            case Click.LeftShift ignored -> STACK.resolve(available, limit);
            case Click.RightShift ignored -> ALL.resolve(available, limit);
            default -> 0;
        };
    }

    /** クリックの種類が数量操作の対象か（右クリック・Shift 補助を含む）を返す。 */
    public static boolean isActionClick(Click click) {
        Click normalized = ActionMenu.normalizeClick(click);
        return normalized instanceof Click.Left || normalized instanceof Click.Right
                || normalized instanceof Click.LeftShift || normalized instanceof Click.RightShift;
    }

    /**
     * 左クリックで数量モードを切り替える共通ボタンを生成する。
     * （登録済みの {@code (settings, comparator)} ロールを使用）
     */
    public ItemStack button(MessageCatalog messages, String language, boolean allowAll) {
        Component current = messages.component(language, labelKey)
                .color(NamedTextColor.YELLOW)
                .decoration(TextDecoration.ITALIC, false);
        Component name = messages.component(language, "gui_qty_mode_title", current)
                .color(NamedTextColor.GOLD)
                .decorate(TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false);
        Component cycle = messages.component(language, allowAll ? "gui_qty_mode_cycle" : "gui_qty_mode_cycle_no_all")
                .color(NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false);
        Component shortcuts = messages.component(language, "gui_qty_mode_shortcuts")
                .color(NamedTextColor.DARK_GRAY)
                .decoration(TextDecoration.ITALIC, false);
        ItemStack icon = GuiResourcePackIcons.apply("settings",
                ItemAppearance.hideVanillaTooltip(ItemStack.of(Material.COMPARATOR)
                        .withCustomName(name)
                        .withLore(List.of(cycle, shortcuts))));
        return this == ONE ? icon : icon.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
    }

    /** 日本語固定画面向けの簡易ラベル。 */
    public String japaneseLabel() {
        return switch (this) {
            case ONE -> "1個";
            case HALF -> "半分";
            case STACK -> "1スタック";
            case ALL -> "全部";
        };
    }
}
