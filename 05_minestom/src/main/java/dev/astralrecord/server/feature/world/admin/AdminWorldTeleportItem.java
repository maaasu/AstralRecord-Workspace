package dev.astralrecord.server.feature.world.admin;

import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.List;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;

/** 旧 Paper と同じ目印のネザースターを、管理者が使える独立したホットバーアイテムにする。 */
public final class AdminWorldTeleportItem {
    private static final Tag<Byte> MARKER =
            Tag.Byte("astralrecord:admin_world_teleport_item").path("PublicBukkitValues");
    private static final Tag<Boolean> BAG_DISPLAY = Tag.Boolean("astralrecord.bag_display");
    private static final Tag<String> PROJECTED = Tag.String("astralrecord.projected_item");

    private AdminWorldTeleportItem() {}

    public static boolean matches(ItemStack stack) {
        if (stack.material() != Material.NETHER_STAR) return false;
        Byte marker = stack.getTag(MARKER);
        return marker != null && marker != 0;
    }

    public static int give(Player player, MessageCatalog messages, String language) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < 9; slot++) {
            if (matches(inventory.getItemStack(slot))) return slot;
        }
        var item = ItemStack.of(Material.NETHER_STAR)
                .withCustomName(messages.component(language, "world_admin_item").decoration(TextDecoration.ITALIC, false))
                .withLore(List.of(messages.component(language, "world_admin_item_action"),
                        messages.component(language, "world_admin_item_permission")))
                .withTag(MARKER, (byte) 1)
                .withTag(PROJECTED, "admin_world_teleport_item");
        int held = player.getHeldSlot();
        for (int offset = 0; offset < 9; offset++) {
            int slot = (held + offset) % 9;
            ItemStack previous = inventory.getItemStack(slot);
            if (previous.isAir() || Boolean.TRUE.equals(previous.getTag(BAG_DISPLAY))) {
                inventory.setItemStack(slot, item);
                return slot;
            }
        }
        return -1;
    }
}
