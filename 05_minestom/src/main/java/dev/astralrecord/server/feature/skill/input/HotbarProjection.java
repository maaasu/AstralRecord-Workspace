package dev.astralrecord.server.feature.skill.input;

import java.util.ArrayList;
import java.util.Objects;
import net.minestom.server.tag.Tag;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.network.packet.server.play.SetSlotPacket;
import net.minestom.server.network.packet.server.play.WindowItemsPacket;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;

/** 所持品を更新せず、本人へ送るホットバーの一部または全体を差し替える。 */
public final class HotbarProjection {
    private static final int HOTBAR_SIZE = 9;
    private static final Tag<ItemStack[]> ITEMS = Tag.Transient("astralrecord.projected_hotbar");

    void show(Player player, ItemStack[] items) {
        ItemStack[] previous = player.getTag(ITEMS);
        player.setTag(ITEMS, items.clone());
        for (int slot = 0; slot < HOTBAR_SIZE; slot++) {
            ItemStack projected = items[slot];
            if (Objects.equals(previous == null ? null : previous[slot], projected)) continue;
            int wireSlot = PlayerInventoryUtils.convertMinestomSlotToPlayerInventorySlot(slot);
            ItemStack item = projected == null ? player.getInventory().getItemStack(slot) : projected;
            player.sendPacket(new SetPlayerInventorySlotPacket(wireSlot, item));
        }
    }

    void clear(Player player, boolean restore) {
        if (!player.hasTag(ITEMS)) return;
        player.removeTag(ITEMS);
        if (restore) player.getInventory().update(player);
    }

    public static ServerPacket project(Player player, ServerPacket packet) {
        var items = player.getTag(ITEMS);
        return items == null ? packet : rewrite(packet, items);
    }

    /** 死亡待ち視点切替など、別機能が所有するホットバー表示差し替えを同じ変換規則で適用する。 */
    public static ServerPacket projectItems(ServerPacket packet, ItemStack[] items) {
        return items == null ? packet : rewrite(packet, items);
    }

    /** A single view-only overlay using the same player inventory slot mapping as the action ring. */
    public static ServerPacket projectSlot(ServerPacket packet, int slot, ItemStack item) {
        if (slot < 0 || slot >= HOTBAR_SIZE) return packet;
        if (!(packet instanceof SetPlayerInventorySlotPacket || packet instanceof SetSlotPacket
                || packet instanceof WindowItemsPacket)) return packet;
        var items = new ItemStack[HOTBAR_SIZE];
        items[slot] = item;
        return rewrite(packet, items);
    }

    static ServerPacket rewrite(ServerPacket packet, ItemStack[] items) {
        if (packet instanceof SetPlayerInventorySlotPacket set) {
            int slot = PlayerInventoryUtils.convertPlayerInventorySlotToMinestomSlot(set.slot());
            ItemStack replacement = hotbarItem(items, slot);
            if (replacement != null && !replacement.equals(set.itemStack())) {
                return new SetPlayerInventorySlotPacket(set.slot(), replacement);
            }
        } else if (packet instanceof SetSlotPacket set && set.windowId() == 0) {
            int slot = PlayerInventoryUtils.convertWindow0SlotToMinestomSlot(set.slot());
            ItemStack replacement = hotbarItem(items, slot);
            if (replacement != null && !replacement.equals(set.itemStack())) {
                return new SetSlotPacket(set.windowId(), set.stateId(), set.slot(), replacement);
            }
        } else if (packet instanceof WindowItemsPacket window && window.windowId() == 0) {
            ArrayList<ItemStack> replacement = null;
            for (int slot = 0; slot < HOTBAR_SIZE; slot++) {
                int index = PlayerInventoryUtils.convertMinestomSlotToWindowSlot(slot);
                ItemStack item = items[slot];
                if (item == null || index >= window.items().size() || item.equals(window.items().get(index))) continue;
                if (replacement == null) replacement = new ArrayList<>(window.items());
                replacement.set(index, item);
            }
            if (replacement != null) {
                return new WindowItemsPacket(window.windowId(), window.stateId(), replacement, window.carriedItem());
            }
        }
        return packet;
    }

    private static ItemStack hotbarItem(ItemStack[] items, int slot) {
        return slot >= 0 && slot < HOTBAR_SIZE ? items[slot] : null;
    }
}
