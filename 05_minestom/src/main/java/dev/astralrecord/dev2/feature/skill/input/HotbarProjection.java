package dev.astralrecord.dev2.feature.skill.input;

import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerPacketOutEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.network.packet.server.play.SetSlotPacket;
import net.minestom.server.network.packet.server.play.WindowItemsPacket;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;

/** 所持品を更新せず、本人へ送るホットバーの一部または全体を差し替える。 */
final class HotbarProjection {
    private static final int HOTBAR_SIZE = 9;
    private final Map<Player, View> views = new ConcurrentHashMap<>();

    private static final class View {
        ItemStack[] items = new ItemStack[HOTBAR_SIZE];
    }

    void show(Player player, ItemStack[] items) {
        View view = views.computeIfAbsent(player, ignored -> new View());
        synchronized (view) {
            ItemStack[] previous = view.items;
            view.items = items.clone();
            for (int slot = 0; slot < HOTBAR_SIZE; slot++) {
                ItemStack projected = items[slot];
                if (Objects.equals(previous[slot], projected)) continue;
                int wireSlot = PlayerInventoryUtils.convertMinestomSlotToPlayerInventorySlot(slot);
                ItemStack item = projected == null ? player.getInventory().getItemStack(slot) : projected;
                player.sendPacket(new SetPlayerInventorySlotPacket(wireSlot, item));
            }
        }
    }

    void clear(Player player, boolean restore) {
        View view = views.get(player);
        if (view == null) return;
        synchronized (view) {
            if (views.remove(player, view) && restore) player.getInventory().update(player);
        }
    }

    void outgoing(PlayerPacketOutEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        View view = views.get(player);
        if (view == null) return;
        synchronized (view) {
            if (views.get(player) != view) return;
            ServerPacket actual = event.getPacket();
            ServerPacket replacement = rewrite(actual, view.items);
            if (replacement == actual) return;
            event.setCancelled(true);
            player.sendPacket(replacement);
        }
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
