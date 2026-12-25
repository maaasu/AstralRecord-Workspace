package dev.astralrecord.server.shared.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.network.packet.server.play.SetSlotPacket;
import net.minestom.server.network.packet.server.play.WindowItemsPacket;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;

/**
 * 開いている操作画面の下36枠（プレイヤーインベントリ側）を描画だけ差し替え、手持ちの正本を変更しない共通基盤。
 *
 * <p>用途に応じて次の2モードを明示的に使い分ける。
 * <ul>
 *   <li>{@link #replace(Player, ActionMenu, List)}: 下段36枠を完全に独自UIへ置き換える（バッグのページングを無効化）。</li>
 *   <li>{@link #projectBag(Player, ActionMenu, Supplier)}: バッグ表示を維持しつつ選択中アイテム等の見た目だけ差し替える
 *       （バッグのページングを有効化し、スクロール時に同じ投影処理で自動再描画する）。</li>
 * </ul>
 */
public final class PlayerInventoryOverlay {
    private static final int BOTTOM = 36;
    private static final Tag<Projection> PROJECTION = Tag.Transient("astralrecord:player_inventory_overlay");

    private enum Mode {
        /** 下段36枠を完全に独自UIで置き換える。バッグのページングは行わない。 */
        REPLACE,
        /** 下段のバッグ表示を維持しつつ仮投影する。バッグのページングに追従して自動再投影する。 */
        PROJECT_BAG
    }

    private record Projection(
            AbstractInventory physical,
            ActionMenu logical,
            Mode mode,
            List<ItemStack> items,
            Supplier<List<ItemStack>> bagProjector) {}

    private PlayerInventoryOverlay() {}

    /** いずれかのオーバーレイが現在開いている画面に対して有効かどうかを返す。 */
    public static boolean active(Player player) {
        return current(player) != null;
    }

    /** 下段36枠を独自UIで完全に置き換えるオーバーレイが有効かどうかを返す。 */
    public static boolean replacesBag(Player player) {
        var view = current(player);
        return view != null && view.mode() == Mode.REPLACE;
    }

    /** バッグ表示を維持した仮投影オーバーレイが有効かどうかを返す。 */
    public static boolean projectsBag(Player player) {
        var view = current(player);
        return view != null && view.mode() == Mode.PROJECT_BAG;
    }

    /**
     * 下段36枠を完全に独自UIへ置き換える（例: スキル管理画面）。
     * バッグのページング（上下矢印）は無効化され、下段のクリックはすべて画面側ハンドラへ渡される。
     */
    public static void replace(Player player, ActionMenu logical, List<ItemStack> items) {
        apply(player, logical, Mode.REPLACE, items, null);
    }

    /**
     * 下段のバッグ表示を維持しつつ、アイテムの見た目だけを仮投影する（例: 売却画面・ステラの儀式画面）。
     * バッグの上下矢印によるページングが自動で機能し、スクロール直後に {@code projector} が再実行される。
     */
    public static void projectBag(Player player, ActionMenu logical, Supplier<List<ItemStack>> projector) {
        Objects.requireNonNull(projector, "projector");
        if (BedrockInventoryBridge.page(player.getOpenInventory()) != logical) return;
        apply(player, logical, Mode.PROJECT_BAG, projector.get(), projector);
    }

    /**
     * バッグの表示行が変更された直後に呼び出し、バッグ投影オーバーレイを最新ページの内容で再描画する。
     */
    public static void refreshBagProjection(Player player) {
        var view = current(player);
        if (view == null || view.mode() != Mode.PROJECT_BAG || view.bagProjector() == null) return;
        apply(player, view.logical(), Mode.PROJECT_BAG, view.bagProjector().get(), view.bagProjector());
    }

    private static void apply(
            Player player,
            ActionMenu logical,
            Mode mode,
            List<ItemStack> items,
            Supplier<List<ItemStack>> bagProjector) {
        if (items == null || items.size() != BOTTOM
                || BedrockInventoryBridge.page(player.getOpenInventory()) != logical) return;
        var physical = player.getOpenInventory();
        var next = new Projection(physical, logical, mode, List.copyOf(items), bagProjector);
        player.setTag(PROJECTION, next);
        BedrockInventoryBridge.onOverlayReplace(logical, () -> clear(player, logical));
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
