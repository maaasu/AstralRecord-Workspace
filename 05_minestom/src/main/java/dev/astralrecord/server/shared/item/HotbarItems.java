package dev.astralrecord.server.shared.item;

import java.util.LinkedHashMap;
import net.minestom.server.inventory.PlayerInventory;
import net.minestom.server.item.ItemStack;
import net.minestom.server.tag.Tag;

/** 管理ツールを使える枠へ一括で配り、収容不足なら所持品を維持する。 */
public final class HotbarItems {
    private static final Tag<Boolean> BAG_DISPLAY = Tag.Boolean("astralrecord.bag_display");
    private static final int HOTBAR_SIZE = 9;

    private HotbarItems() {}

    public static boolean add(PlayerInventory inventory, ItemStack item, int amount) {
        if (amount <= 0) return false;
        synchronized (inventory) {
            // Dev2 では通常インベントリからのドラッグが抑止されるので、手持ちに切り替えられる枠だけを使う。
            var update = new LinkedHashMap<Integer, ItemStack>();
            int remaining = amount;
            for (int slot = 0; slot < HOTBAR_SIZE && remaining > 0; slot++) {
                var previous = inventory.getItemStack(slot);
                boolean empty = previous.isAir() || Boolean.TRUE.equals(previous.getTag(BAG_DISPLAY));
                if (!empty && !previous.isSimilar(item)) continue;
                int existing = empty ? 0 : previous.amount();
                int added = Math.min(remaining, item.maxStackSize() - existing);
                if (added <= 0) continue;
                update.put(slot, item.withAmount(existing + added));
                remaining -= added;
            }
            if (remaining > 0) return false;
            update.forEach(inventory::setItemStack);
            return true;
        }
    }
}
