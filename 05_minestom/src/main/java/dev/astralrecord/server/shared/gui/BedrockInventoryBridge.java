package dev.astralrecord.server.shared.gui;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryCloseEvent;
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
    private static final Tag<Runnable> OVERLAY_REPLACED = Tag.Transient("astralrecord.overlay_replaced");

    private static final Tag<Object> PAGE_REQUEST = Tag.Transient("astralrecord.menu_page_request");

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

    /** 後から開く画面が、要求時の同じ訪問に属する場合だけ表示する。ゲームスレッドで使う。 */
    public static BooleanSupplier watchPageRequest(Player player) {
        AbstractInventory source = page(player.getOpenInventory());
        var request = new Object();
        player.setTag(PAGE_REQUEST, request);
        return () -> player.getTag(PAGE_REQUEST) == request && page(player.getOpenInventory()) == source;
    }

    /** 見えている画面が同じでも、前のキャラクター状態で始めた遷移要求は破棄する。 */
    public static void discardPageRequest(Player player) {
        player.removeTag(PAGE_REQUEST);
    }

    public static void inventoryClosed(InventoryCloseEvent event) {
        var player = event.getPlayer();
        var open = player.getOpenInventory();
        if (open == event.getInventory() || open == null && event.getInventory() == player.getInventory()) {
            player.removeTag(PAGE_REQUEST);
        }
    }

    /** 閉じるイベントを経由せず別のメニューへ移ったときの通知。 */
    public static void onReplace(ActionMenu page, Runnable action) {
        page.setTag(REPLACED, action);
    }

    /** 画面本体の {@link #onReplace} と干渉せずにオーバーレイ解除を登録する。 */
    static void onOverlayReplace(ActionMenu page, Runnable action) {
        page.setTag(OVERLAY_REPLACED, action);
    }

    public static boolean ownsReplaceLifecycle(ActionMenu page) {
        return page.hasTag(REPLACED);
    }

    /** サーバースレッドから呼ぶ。開けた物理インベントリを返し、遷移がキャンセルされた時はnullを返す。 */
    public static ActionMenu open(Player player, ActionMenu target) {
        if (!isBedrock(player)) return openWindow(player, target);
        boolean shared = chest(target.getInventoryType());
        AbstractInventory current = player.getOpenInventory();
        boolean fromGui = current instanceof ActionMenu || DialogMenus.isOpen(player);
        if (shared && current instanceof ActionMenu display && display.hasTag(PAGE)) {
            ActionMenu previous = logical(display);
            // Redrawing the same read-only page doesn't move the item held on the cursor.
            // Preserve this visit and the window ID even while the cursor is occupied.
            if (previous == target) {
                GuiSound.recordOpen(player, true);
                displayPage(display, target);
                return display;
            }
            if (player.getInventory().getCursorItem().isAir()) {
                player.removeTag(PAGE_REQUEST);
                GuiSound.recordOpen(player, true);
                displayPage(display, target);
                replaced(previous, target);
                return display;
            }
        }
        // 読み取り専用メニュー間の移動は、カーソルを処分する通常の終了とは別。
        // 物理ウィンドウはGeyser向けに閉じ、新しい表示を開いてから同じアイテムを戻す。
        var inventory = player.getInventory();
        ItemStack cursor = current instanceof ActionMenu ? inventory.getCursorItem() : ItemStack.AIR;
        if (!cursor.isAir()) inventory.setCursorItem(ItemStack.AIR);
        try {
            if (current != null) {
                GuiSound.runWithoutCloseSound(player, player::closeInventory);
                if (!player.isOnline() || player.getOpenInventory() != null) return null;
            }
            if (!shared) return openWindow(player, target, fromGui);
            var display = new ActionMenu(InventoryType.CHEST_6_ROW, TITLE);
            displayPage(display, target);
            return openWindow(player, display, fromGui);
        } finally {
            if (!cursor.isAir()) inventory.setCursorItem(cursor);
        }
    }

    public static ActionMenu openWindow(Player player, ActionMenu menu) {
        boolean fromGui = player.getOpenInventory() instanceof ActionMenu || DialogMenus.isOpen(player);
        return openWindow(player, menu, fromGui);
    }

    private static ActionMenu openWindow(Player player, ActionMenu menu, boolean fromGui) {
        var previousWindow = player.getOpenInventory();
        var previous = page(previousWindow);
        GuiSound.recordOpen(player, fromGui);
        if (fromGui) GuiSound.runWithoutCloseSound(player, () -> player.openInventory(menu));
        else player.openInventory(menu);
        var current = player.getOpenInventory();
        if (current != previousWindow) player.removeTag(PAGE_REQUEST);
        if (current != menu) return null;
        if (previous instanceof ActionMenu old) replaced(old, logical(menu));
        return menu;
    }

    private static void replaced(ActionMenu previous, ActionMenu next) {
        if (previous == next) return;
        try {
            if (previous.hasTag(REPLACED)) previous.getTag(REPLACED).run();
        } finally {
            if (previous.hasTag(OVERLAY_REPLACED)) previous.getTag(OVERLAY_REPLACED).run();
        }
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
