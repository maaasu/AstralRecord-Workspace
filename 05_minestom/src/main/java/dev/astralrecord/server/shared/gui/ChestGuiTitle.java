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
    private static final Tag<Boolean> ORB_REMOTE_PANEL = Tag.Boolean("astralrecord:orb_remote_panel_applied").defaultValue(false);
    private static final Tag<Boolean> STATUS_SHEET_PANEL = Tag.Boolean("astralrecord:status_sheet_panel_applied").defaultValue(false);
    private static final Tag<Boolean> EQUIPMENT_PANEL = Tag.Boolean("astralrecord:equipment_panel_applied").defaultValue(false);
    private static final Tag<Boolean> SKILL_AND_BESTIARY_PANELS = Tag.Boolean("astralrecord:skill_and_bestiary_panels_applied").defaultValue(false);
    private static final Tag<Boolean> MENU_LAYOUT_PANELS = Tag.Boolean("astralrecord:menu_layout_panels_applied").defaultValue(false);
    private static final Key FONT = Key.key("astralrecord:gui");
    // 赤い帯の上に置く見出し。キー操作メニューの見出しと同じ色にする。
    private static final TextColor GOLD = TextColor.color(0xffe9a0);
    private static final String ORB_REMOTE_GLYPH = "\uea26";
    public static final String STELLA_RITUAL_GLYPH = "\uea27";
    public static final String EQUIPMENT_GLYPH = "\uea28";
    static final String SKILL_MANAGER_GLYPH = "\uea29";
    static final String BESTIARY_GLYPH = "\uea2a";
    static final String LIST_ACTION_GLYPH = "\uea40";
    static final String TRASH_GLYPH = "\uea41";
    static final String QUEST_BOARD_GLYPH = "\uea42";
    static final String QUEST_DETAIL_GLYPH = "\uea43";
    static final String GUIDE_LIST_GLYPH = "\uea44";
    static final String GUIDE_CHAPTER_GLYPH = "\uea45";
    static final String MAIL_DETAIL_GLYPH = "\uea46";
    static final String LIST_PAGED_GLYPH = "\uea47";

    private ChestGuiTitle() {}

    public static boolean isApplied(Player player) {
        return player.getTag(APPLIED);
    }

    public static void applied(Player player, boolean active) {
        applied(player, active, false, false);
    }

    public static void applied(Player player, boolean active, boolean orbRemote) {
        applied(player, active, orbRemote, false);
    }

    public static void applied(Player player, boolean active, boolean orbRemote, boolean statusSheet) {
        applied(player, active, orbRemote, statusSheet, false, false);
    }

    public static void applied(Player player, boolean active, boolean orbRemote, boolean statusSheet,
                               boolean equipment, boolean skillAndBestiary) {
        applied(player, active, orbRemote, statusSheet, equipment, skillAndBestiary, false);
    }

    public static void applied(Player player, boolean active, boolean orbRemote, boolean statusSheet,
                               boolean equipment, boolean skillAndBestiary, boolean menuLayoutPanels) {
        if (BedrockInventoryBridge.isBedrock(player)) return;
        boolean changed = isApplied(player) != active
                || player.getTag(ORB_REMOTE_PANEL) != orbRemote
                || player.getTag(STATUS_SHEET_PANEL) != statusSheet
                || player.getTag(EQUIPMENT_PANEL) != equipment
                || player.getTag(SKILL_AND_BESTIARY_PANELS) != skillAndBestiary
                || player.getTag(MENU_LAYOUT_PANELS) != menuLayoutPanels;
        if (!changed) return;
        player.setTag(APPLIED, active);
        player.setTag(ORB_REMOTE_PANEL, orbRemote);
        player.setTag(STATUS_SHEET_PANEL, statusSheet);
        player.setTag(EQUIPMENT_PANEL, equipment);
        player.setTag(SKILL_AND_BESTIARY_PANELS, skillAndBestiary);
        player.setTag(MENU_LAYOUT_PANELS, menuLayoutPanels);
        if (player.getOpenInventory() instanceof ActionMenu menu) menu.refreshTitle(player);
    }

    public static boolean isOrbRemotePanelApplied(Player player) {
        return isApplied(player) && player.getTag(ORB_REMOTE_PANEL);
    }

    public static boolean isStatusSheetPanelApplied(Player player) {
        return isApplied(player) && player.getTag(STATUS_SHEET_PANEL);
    }

    /** 装備画面の専用背景を含む配布物を適用済みの Java 接続。 */
    public static boolean isEquipmentPanelApplied(Player player) {
        return isApplied(player) && player.getTag(EQUIPMENT_PANEL);
    }

    static boolean isSkillAndBestiaryPanelsApplied(Player player) {
        return isApplied(player) && player.getTag(SKILL_AND_BESTIARY_PANELS);
    }

    static boolean isMenuLayoutPanelsApplied(Player player) {
        return isApplied(player) && player.getTag(MENU_LAYOUT_PANELS);
    }

    public static String statusSheetGlyph(boolean adventure, int tabIndex) {
        int clamped = Math.clamp(tabIndex, 0, 6);
        return String.valueOf((char) ((adventure ? 0xea38 : 0xea30) + clamped));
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
        return decorate(type, title, null);
    }

    static Component decorate(InventoryType type, Component title, boolean orbRemote) {
        return decorate(type, title, orbRemote && type == InventoryType.CHEST_6_ROW ? ORB_REMOTE_GLYPH : null);
    }

    static Component decorate(InventoryType type, Component title, String customPanelGlyph) {
        int rows = type.getSize() / 9;
        String panelGlyph = customPanelGlyph != null ? customPanelGlyph : String.valueOf((char) (0xea10 + rows - 1));
        String glyphs = "\uea00" + panelGlyph + "\uea01";
        Component panel = Component.text(glyphs, NamedTextColor.WHITE).font(FONT)
                .decoration(TextDecoration.BOLD, false).decoration(TextDecoration.ITALIC, false);
        return Component.empty().append(panel).append(recolor(title, GOLD));
    }

    private static Component recolor(Component component, TextColor color) {
        return component.color(color).children(component.children().stream()
                .map(child -> recolor(child, color)).toList());
    }
}
