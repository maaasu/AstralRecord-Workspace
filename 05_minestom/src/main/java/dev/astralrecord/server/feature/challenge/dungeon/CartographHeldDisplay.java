package dev.astralrecord.server.feature.challenge.dungeon;

import dev.astralrecord.server.feature.challenge.dungeon.CartographMapRaster.Marker;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.HeldMapLayout;
import dev.astralrecord.server.feature.skill.input.HotbarProjection;
import java.util.List;
import java.util.UUID;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.MapDataPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;

/** 装備データを変更せず、本人にだけカルトグラフを同じスロットの地図として送る。 */
public final class CartographHeldDisplay {
    private static final int MAP_ID = 1_900_000_000;
    private static final Tag<Frame> FRAME = Tag.Transient("astralrecord:cartograph_held_display");
    private record Frame(int slot, UUID equipment, ItemStack original, ItemStack map, CartographMapRaster raster,
                         Marker marker) {}

    private CartographHeldDisplay() {}

    public static void update(Player player, int slot, UUID equipment, HeldMapLayout layout) {
        var before = player.getTag(FRAME);
        if (before != null && (before.slot() != slot || !before.equipment().equals(equipment))) {
            clear(player, true);
            before = null;
        }
        var original = player.getInventory().getItemStack(slot);
        var map = ItemStack.of(Material.FILLED_MAP).with(DataComponents.MAP_ID, MAP_ID);
        var name = original.get(DataComponents.CUSTOM_NAME);
        if (name != null) map = map.withCustomName(name);
        boolean redraw = before == null || !before.raster().matches(layout.layout(), layout.states(), layout.currentRoom());
        var raster = redraw ? new CartographMapRaster(layout.layout(), layout.states(), layout.currentRoom()) : before.raster();
        var position = player.getPosition();
        var marker = raster.marker(position.x(), position.z(), position.yaw());
        boolean refreshSlot = before == null || !original.equals(before.original());
        if (!redraw && !refreshSlot && marker.equals(before.marker())) return;
        player.setTag(FRAME, new Frame(slot, equipment, original, map, raster, marker));
        if (refreshSlot) setSlot(player, slot, map);
        if (redraw || !marker.equals(before.marker())) {
            int x = redraw ? 0 : Math.min(marker.left(), before.marker().left());
            int z = redraw ? 0 : Math.min(marker.top(), before.marker().top());
            int endX = redraw ? 128 : Math.max(marker.left(), before.marker().left()) + 11;
            int endZ = redraw ? 128 : Math.max(marker.top(), before.marker().top()) + 11;
            var patch = marker.paintedPatch(raster.background());
            var colors = new byte[(endX - x) * (endZ - z)];
            for (int row = z, i = 0; row < endZ; row++) for (int col = x; col < endX; col++, i++) {
                int px = col - marker.left(), pz = row - marker.top();
                boolean covers = px >= 0 && px < patch.getWidth() && pz >= 0 && pz < patch.getHeight();
                colors[i] = palette(covers ? patch.getRGB(px, pz) : raster.background().getRGB(col, row));
            }
            player.sendPacket(new MapDataPacket(MAP_ID, (byte) 0, true, false, List.of(),
                    new MapDataPacket.ColorContent((byte) (endX - x), (byte) (endZ - z), (byte) x, (byte) z, colors)));
        }
    }

    public static ServerPacket project(Player player, ServerPacket packet) {
        var frame = player.getTag(FRAME);
        if (frame == null || frame.slot() != player.getHeldSlot() || player.getOpenInventory() != null
                || !frame.original().equals(player.getInventory().getItemStack(frame.slot()))) return packet;
        return HotbarProjection.projectSlot(packet, frame.slot(), frame.map());
    }

    public static void clear(Player player, boolean restore) {
        var frame = player.getTag(FRAME);
        if (frame == null) return;
        player.removeTag(FRAME);
        if (restore && player.isOnline()) setSlot(player, frame.slot(), player.getInventory().getItemStack(frame.slot()));
    }

    private static void setSlot(Player player, int slot, ItemStack item) {
        player.sendPacket(new SetPlayerInventorySlotPacket(PlayerInventoryUtils.convertMinestomSlotToPlayerInventorySlot(slot), item));
    }

    // 旧Paper 1.21.11のMapPaletteで、ラスタに使う10色を同じパレット番号に解決済み。
    public static byte palette(int rgb) {
        return (byte) switch (rgb & 0xffffff) {
            case 0xd5c98c -> 9;
            case 0xaea473 -> 8;
            case 0x827b56 -> 11;
            case 0x0b4246 -> 223;
            case 0x7fa796 -> 246;
            case 0xf7e9a3 -> 10;
            case 0x835d19 -> 160;
            case 0xba8524 -> 162;
            case 0x0f585e -> 220;
            case 0xffffff -> 34;
            default -> throw new IllegalArgumentException("Unsupported cartograph color");
        };
    }
}
