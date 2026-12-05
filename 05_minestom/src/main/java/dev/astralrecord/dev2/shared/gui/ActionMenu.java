package dev.astralrecord.dev2.shared.gui;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.Inventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;

/** プレイヤーごとに開く読み取り専用メニュー。表示用アイテムの移動を禁止する。 */
public final class ActionMenu extends Inventory {
    private final Map<Integer, Runnable> buttons = new HashMap<>();
    private final Map<Integer, Runnable> dropButtons = new HashMap<>();
    private final Map<Integer, Consumer<Click>> clickButtons = new HashMap<>();

    public ActionMenu(InventoryType type, Component title) {
        super(type, title);
    }

    public void button(int slot, ItemStack item, Runnable action) {
        setItemStack(slot, item);
        buttons.put(slot, action);
    }

    public void onDrop(int slot, Runnable action) {
        dropButtons.put(slot, action);
    }

    public void buttonClick(int slot, ItemStack item, Consumer<Click> action) {
        setItemStack(slot, item);
        clickButtons.put(slot, action);
    }

    /** 同じ型・タイトルを表示したまま、クリック処理と変化した表示枠を更新する。 */
    public boolean refreshFrom(ActionMenu content) {
        if (getInventoryType() != content.getInventoryType() || !getTitle().equals(content.getTitle())) return false;
        if (this == content) return true;
        buttons.clear();
        buttons.putAll(content.buttons);
        dropButtons.clear();
        dropButtons.putAll(content.dropButtons);
        clickButtons.clear();
        clickButtons.putAll(content.clickButtons);
        for (int slot = 0; slot < getSize(); slot++) {
            ItemStack item = content.getItemStack(slot);
            if (!item.equals(getItemStack(slot))) setItemStack(slot, item);
        }
        return true;
    }

    public static void click(InventoryPreClickEvent event) {
        if (!(event.getPlayer().getOpenInventory() instanceof ActionMenu menu)) return;
        event.setCancelled(true);
        if (event.getInventory() != menu) return;
        menu = BedrockInventoryBridge.logical(menu);
        Click click = event.getClick();
        var withClick = menu.clickButtons.get(event.getSlot());
        if (withClick != null && (click instanceof Click.Left || click instanceof Click.Right
                || click instanceof Click.LeftShift || click instanceof Click.RightShift)) {
            withClick.accept(click);
            return;
        }
        Runnable action;
        if (event.getClick() instanceof Click.DropSlot) {
            action = menu.dropButtons.get(event.getSlot());
        } else if (event.getClick() instanceof Click.Left || event.getClick() instanceof Click.Right) {
            action = menu.buttons.get(event.getSlot());
        } else return;
        if (action != null) action.run();
    }
}
