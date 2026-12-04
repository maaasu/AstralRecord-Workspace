package dev.astralrecord.dev2.shared.gui;

import java.util.HashMap;
import java.util.Map;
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

    public static void click(InventoryPreClickEvent event) {
        if (!(event.getPlayer().getOpenInventory() instanceof ActionMenu menu)) return;
        event.setCancelled(true);
        if (event.getInventory() != menu) return;
        menu = BedrockInventoryBridge.logical(menu);
        Runnable action;
        if (event.getClick() instanceof Click.DropSlot) {
            action = menu.dropButtons.get(event.getSlot());
        } else if (event.getClick() instanceof Click.Left || event.getClick() instanceof Click.Right) {
            action = menu.buttons.get(event.getSlot());
        } else return;
        if (action != null) action.run();
    }
}
