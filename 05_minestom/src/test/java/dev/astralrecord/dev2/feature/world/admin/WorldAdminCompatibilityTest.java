package dev.astralrecord.dev2.feature.world.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.tag.Tag;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class WorldAdminCompatibilityTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @BeforeClass
    public static void registries() {
        MinecraftServer.init();
    }

    @Test
    public void acceptsPaperTimePresetsAndRoundsToTheFirstTickOfTheRequestedMinute() {
        assertEquals(1000, WorldTimeArgument.parse("DAY").orElseThrow());
        assertEquals(18000, WorldTimeArgument.parse("00:00").orElseThrow());
        assertEquals(12500, WorldTimeArgument.parse("18:30").orElseThrow());
        assertEquals(17, WorldTimeArgument.parse("6:01").orElseThrow());
        assertEquals(23999, WorldTimeArgument.parse("23999").orElseThrow());
        assertFalse(WorldTimeArgument.parse("24:00").isPresent());
        assertFalse(WorldTimeArgument.parse("6:60").isPresent());
        assertFalse(WorldTimeArgument.parse("-1").isPresent());
        assertFalse(WorldTimeArgument.parse("24000").isPresent());
        assertFalse(WorldTimeArgument.parse("9223372036854775807").isPresent());
    }

    @Test
    public void adminItemReplacesOnlyAnEmptyHotbarProjectionAndRecognizesPaperMarker() throws Exception {
        var tags = Tag.Boolean("astralrecord.bag_display");
        var legacy = Tag.Byte("astralrecord:admin_world_teleport_item").path("PublicBukkitValues");
        assertTrue(AdminWorldTeleportItem.matches(ItemStack.of(Material.NETHER_STAR).withTag(legacy, (byte) 1)));
        assertFalse(AdminWorldTeleportItem.matches(ItemStack.of(Material.DIAMOND).withTag(legacy, (byte) 1)));
        assertFalse(AdminWorldTeleportItem.matches(ItemStack.of(Material.NETHER_STAR)));

        var root = temp.getRoot().toPath();
        Files.createDirectories(root.resolve("config/lang"));
        Files.writeString(root.resolve("config/lang/ja.json"), """
                {"world_admin_item":"ワールドテレポート","world_admin_item_action":"右クリック",
                "world_admin_item_permission":"管理者専用"}
                """);
        var messages = MessageCatalog.load(root, "");
        Player player = player();
        ItemStack owned = ItemStack.of(Material.DIAMOND);
        var inventory = player.getInventory();
        for (int slot = 0; slot < 9; slot++) inventory.setItemStack(slot, owned);
        assertEquals(-1, AdminWorldTeleportItem.give(player, messages, "ja"));

        inventory.setItemStack(3, ItemStack.of(Material.STONE_BUTTON).withTag(tags, true));
        assertEquals(3, AdminWorldTeleportItem.give(player, messages, "ja"));
        var granted = inventory.getItemStack(3);
        assertTrue(AdminWorldTeleportItem.matches(granted));
        assertTrue(CharacterState.isProjected(granted));
        assertSame(owned, inventory.getItemStack(0));

        inventory.setItemStack(1, ItemStack.AIR);
        assertEquals(3, AdminWorldTeleportItem.give(player, messages, "ja"));
        assertTrue(inventory.getItemStack(1).isAir());
    }

    private static Player player() {
        return new Player(new PlayerConnection() {
            @Override
            public void sendPacket(SendablePacket packet) {}

            @Override
            public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        }, new GameProfile(UUID.randomUUID(), "WorldFixture"));
    }
}
