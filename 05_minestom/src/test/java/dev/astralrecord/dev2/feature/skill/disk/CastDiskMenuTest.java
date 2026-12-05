package dev.astralrecord.dev2.feature.skill.disk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.shared.gui.ActionMenu;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public final class CastDiskMenuTest {
    @BeforeClass
    public static void initialize() { MinecraftServer.init(); }

    @Test
    public void selectsAnUnlockedExtraActionAndAllNineWeaponSlotsOnBothEditions() {
        for (String name : List.of("DiskJava", ".DiskBedrock")) {
            var player = new Player(new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) {}
                @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            }, new GameProfile(UUID.randomUUID(), name));
            var confirmed = new ArrayList<CastDiskSettings>();
            var initial = new CastDiskSettings(2, 6);
            player.getInventory().setItemStack(8, ItemStack.of(Material.IRON_SWORD));
            var menu = CastDiskMenu.open(player, initial, 10, index -> ItemStack.of(Material.PAPER), confirmed::add);
            assertSame(menu, player.getOpenInventory());
            assertEquals(Material.GRAY_DYE, menu.getItemStack(10).material());
            assertEquals(Material.IRON_SWORD, menu.getItemStack(26).material());
            click(player, menu, 11);
            click(player, menu, 9);
            click(player, menu, 26);
            assertEquals(List.of(new CastDiskSettings(9, 6), new CastDiskSettings(2, 8)), confirmed);
            assertEquals(ItemStack.of(Material.IRON_SWORD), player.getInventory().getItemStack(8));
            if (name.startsWith(".")) {
                var next = CastDiskMenu.open(player, confirmed.getFirst(), 10, index -> ItemStack.AIR, confirmed::add);
                assertSame(menu, next);
            }
        }
    }

    private static void click(Player player, ActionMenu menu, int slot) {
        var event = new InventoryPreClickEvent(menu, player, new Click.Left(slot));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }
}
