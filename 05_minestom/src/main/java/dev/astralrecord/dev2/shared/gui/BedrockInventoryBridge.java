package dev.astralrecord.dev2.shared.gui;

import java.util.Arrays;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.tag.Tag;

/** PaperのBedrockMenuInventoryと同様、Geyserに一つの54枠チェストを開いたままページを表示する。 */
public final class BedrockInventoryBridge {
    private static final int SIZE = 54;
    private static final Component TITLE =
            Component.text("AstralRecord メニュー", NamedTextColor.DARK_AQUA);
    // 物理インベントリだけに保持する。クライアントへの送信や静的なプレイヤー参照は発生しない。
    private static final Tag<ActionMenu> PAGE = Tag.Transient("astralrecord.bedrock_menu_page");
    private static final Tag<Runnable> REPLACED = Tag.Transient("astralrecord.menu_replaced");

    private BedrockInventoryBridge() {}

    public static boolean isBedrock(Player player) {
        String name = player.getUsername();
        return player.getUuid().getMostSignificantBits() == 0
                || name.startsWith(".")
                || name.startsWith("*");
    }

    public static ActionMenu logical(ActionMenu display) {
        ActionMenu target = display.getTag(PAGE);
        return target == null ? display : target;
    }

    public static AbstractInventory page(AbstractInventory display) {
        return display instanceof ActionMenu menu ? logical(menu) : display;
    }

    /** 閉じるイベントを経由せず別のメニューへ移ったときの通知。 */
    public static void onReplace(ActionMenu page, Runnable action) {
        page.setTag(REPLACED, action);
    }

    /** サーバースレッドから呼ぶ。開けた物理インベントリを返し、遷移がキャンセルされた時はnullを返す。 */
    public static ActionMenu open(Player player, ActionMenu target) {
        if (!isBedrock(player)) return openWindow(player, target);
        boolean shared = chest(target.getInventoryType());
        AbstractInventory current = player.getOpenInventory();
        if (shared
                && current instanceof ActionMenu display
                && display.hasTag(PAGE)
                && player.getInventory().getCursorItem().isAir()) {
            ActionMenu previous = logical(display);
            displayPage(display, target);
            replaced(previous, target);
            return display;
        }
        // 別コンテナへの遷移は明示的に閉じ、Geyserのコンテナ終了処理を通す。
        if (current != null) {
            player.closeInventory();
            if (!player.isOnline() || player.getOpenInventory() != null) return null;
        }
        if (!shared) return openWindow(player, target);
        var display = new ActionMenu(InventoryType.CHEST_6_ROW, TITLE);
        displayPage(display, target);
        return openWindow(player, display);
    }

    public static ActionMenu openWindow(Player player, ActionMenu menu) {
        var previous = page(player.getOpenInventory());
        player.openInventory(menu);
        if (player.getOpenInventory() != menu) return null;
        if (previous instanceof ActionMenu old) replaced(old, logical(menu));
        return menu;
    }

    private static void replaced(ActionMenu previous, ActionMenu next) {
        if (previous != next && previous.hasTag(REPLACED)) previous.getTag(REPLACED).run();
    }

    private static boolean chest(InventoryType type) {
        return switch (type) {
            case CHEST_1_ROW, CHEST_2_ROW, CHEST_3_ROW, CHEST_4_ROW, CHEST_5_ROW, CHEST_6_ROW ->
                    true;
            default -> false;
        };
    }

    public static void refresh(Player player, ActionMenu target) {
        if (player.getOpenInventory() instanceof ActionMenu display && display.getTag(PAGE) == target)
            displayPage(display, target);
    }

    private static void displayPage(ActionMenu display, ActionMenu target) {
        var items = Arrays.copyOf(target.getItemStacks(), SIZE);
        Arrays.fill(items, target.getSize(), SIZE, ItemStack.AIR);
        display.setTag(PAGE, target);
        display.copyContents(items);
    }
}
