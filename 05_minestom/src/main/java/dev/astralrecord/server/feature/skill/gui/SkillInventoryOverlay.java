package dev.astralrecord.server.feature.skill.gui;

import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.List;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.SetSlotPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.network.packet.server.play.WindowItemsPacket;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;

/** 開いている操作画面の下36枠を描画だけ差し替え、手持ちの正本を変更しない。 */
public final class SkillInventoryOverlay {
    private static final int BOTTOM = 36;
    private static final Tag<Projection> PROJECTION = Tag.Transient("astralrecord:skill_inventory_overlay");
    private record Projection(AbstractInventory physical, ActionMenu logical, List<ItemStack> items) {}

    private SkillInventoryOverlay() {}

    public static boolean active(Player player) {
        return current(player) != null;
    }

    public static void show(Player player, ActionMenu logical, List<ItemStack> items) {
        if (items.size() != BOTTOM || BedrockInventoryBridge.page(player.getOpenInventory()) != logical) return;
        var physical = player.getOpenInventory();
        var next = new Projection(physical, logical, List.copyOf(items));
        player.setTag(PROJECTION, next);
        BedrockInventoryBridge.onReplace(logical, () -> clear(player, logical));
        player.sendPacket(project(player, new WindowItemsPacket(physical.getWindowId(), 0,
                List.of(physical.getItemStacks()), player.getInventory().getCursorItem())));
    }

    public static void closed(Player player, AbstractInventory physical) {
        var current = player.getTag(PROJECTION);
        if (current != null && current.physical() == physical) clear(player, current.logical());
    }

    private static void clear(Player player, ActionMenu logical) {
        var current = player.getTag(PROJECTION);
        if (current == null || current.logical() != logical) return;
        player.removeTag(PROJECTION);
        player.getInventory().update(player);
        var open = player.getOpenInventory();
        // 統合版で物理窓を開き直さない遷移も、下36枠を正本の表示に戻す。
        if (open == current.physical() && BedrockInventoryBridge.page(open) != current.logical()) {
            int top = open.getSize();
            var items = new ArrayList<>(List.of(open.getItemStacks()));
            for (int index = 0; index < BOTTOM; index++) items.add(player.getInventory().getItemStack(
                    PlayerInventoryUtils.convertWindowSlotToMinestomSlot(top + index, top)));
            player.sendPacket(new WindowItemsPacket(open.getWindowId(), 0, items,
                    player.getInventory().getCursorItem()));
        }
    }

    public static ServerPacket project(Player player, ServerPacket packet) {
        var projection = current(player);
        if (projection == null) return packet;
        int id = projection.physical().getWindowId();
        int top = projection.physical().getSize();
        if (packet instanceof WindowItemsPacket window && window.windowId() == id
                && window.items().size() >= top) {
            var items = new ArrayList<>(window.items().subList(0, top));
            for (int index = 0; index < BOTTOM; index++)
                items.add(projection.items().get(PlayerInventoryUtils.convertWindowSlotToMinestomSlot(top + index, top)));
            if (items.equals(window.items())) return packet;
            return new WindowItemsPacket(id, window.stateId(), items, window.carriedItem());
        }
        if (packet instanceof SetSlotPacket slot && slot.windowId() == id
                && slot.slot() >= top && slot.slot() < top + BOTTOM) {
            var item = projection.items().get(PlayerInventoryUtils.convertWindowSlotToMinestomSlot(slot.slot(), top));
            return item.equals(slot.itemStack()) ? slot : new SetSlotPacket(id, slot.stateId(), slot.slot(), item);
        }
        if (packet instanceof SetPlayerInventorySlotPacket slot) {
            int index = PlayerInventoryUtils.convertPlayerInventorySlotToMinestomSlot(slot.slot());
            if (index >= 0 && index < BOTTOM) {
                var item = projection.items().get(index);
                return item.equals(slot.itemStack()) ? slot : new SetPlayerInventorySlotPacket(slot.slot(), item);
            }
        } else if (packet instanceof SetSlotPacket slot && slot.windowId() == 0) {
            int index = PlayerInventoryUtils.convertWindow0SlotToMinestomSlot(slot.slot());
            if (index >= 0 && index < BOTTOM) {
                var item = projection.items().get(index);
                return item.equals(slot.itemStack()) ? slot : new SetSlotPacket(0, slot.stateId(), slot.slot(), item);
            }
        } else if (packet instanceof WindowItemsPacket window && window.windowId() == 0) {
            var updated = new ArrayList<>(window.items());
            for (int index = 0; index < BOTTOM; index++) {
                int wire = PlayerInventoryUtils.convertMinestomSlotToWindowSlot(index);
                if (wire >= 0 && wire < updated.size()) updated.set(wire, projection.items().get(index));
            }
            if (!updated.equals(window.items()))
                return new WindowItemsPacket(0, window.stateId(), updated, window.carriedItem());
        }
        return packet;
    }

    private static Projection current(Player player) {
        var view = player.getTag(PROJECTION);
        return view != null && player.getOpenInventory() == view.physical()
                && BedrockInventoryBridge.page(view.physical()) == view.logical() ? view : null;
    }
}
