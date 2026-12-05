package dev.astralrecord.dev2.feature.item;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.item.AdminItemCatalog.Entry;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Test;

public class ItemAdminMenuTest {
    private Player player;
    private final List<Grant> grants = new ArrayList<>();

    private record Grant(String id, int amount) {}

    @After
    public void close() {
        if (player != null) player.remove();
    }

    @Test
    public void bedrockPageNavigationAndClickAmountsUseTheDisplayedEntries() throws Exception {
        var items = IntStream.rangeClosed(1, 46).mapToObj(i -> item(String.format(Locale.ROOT, "item%02d", i),
                "material", "素材", "common", "IRON_INGOT", 5)).toList();
        open(".AdminMenu", items);
        var display = player.getOpenInventory();
        click(new Click.Left(0));
        click(new Click.Right(0));
        click(new Click.LeftShift(0));
        click(new Click.RightShift(0));

        var bottom = new InventoryPreClickEvent(player.getInventory(), player, new Click.Left(0));
        assertTrue(ItemAdminMenu.click(bottom));
        assertTrue(bottom.isCancelled());

        click(new Click.Left(53));
        assertSame(display, player.getOpenInventory());
        click(new Click.Left(0));
        click(new Click.Left(1));
        assertEquals(List.of(new Grant("item01", 1), new Grant("item01", 3), new Grant("item01", 5),
                new Grant("item46", 1)), grants);
    }

    @Test
    public void categoryRarityAndTagCombineAndCanBeClearedIndependently() throws Exception {
        open("AdminMenu", List.of(
                item("blade", "equipment", "装備", "rare", "IRON_SWORD", 1, "repair"),
                item("armor", "equipment", "装備", "common", "IRON_CHESTPLATE", 1, "repair"),
                item("shield", "equipment", "装備", "rare", "SHIELD", 1),
                item("ore", "material", "素材", "rare", "IRON_INGOT", 64, "repair")));

        click(new Click.Left(46));
        click(new Click.Left(1));
        click(new Click.Left(47));
        click(new Click.Left(2));
        click(new Click.Left(48));
        click(new Click.Left(1));
        assertEquals(Material.IRON_SWORD, player.getOpenInventory().getItemStack(0).material());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, player.getOpenInventory().getItemStack(1).material());
        click(new Click.Left(0));
        assertEquals(List.of(new Grant("blade", 1)), grants);

        click(new Click.Left(47));
        click(new Click.Left(0));
        assertEquals(Material.IRON_CHESTPLATE, player.getOpenInventory().getItemStack(0).material());
        assertEquals(Material.IRON_SWORD, player.getOpenInventory().getItemStack(1).material());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, player.getOpenInventory().getItemStack(2).material());
    }

    private void open(String name, List<Entry> items) throws Exception {
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(UUID.randomUUID(), name));
        ItemAdminMenu.open(player, MessageCatalog.load(Path.of("."), ""), "ja", items,
                (entry, count) -> grants.add(new Grant(entry.id(), count)));
        assertNotNull(player.getOpenInventory());
    }

    private void click(Click click) {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, click);
        assertTrue(ItemAdminMenu.click(event));
        assertTrue(event.isCancelled());
    }

    private static Entry item(String id, String category, String label, String rarity, String icon, int stack,
                              String... tags) {
        var model = new JsonObject();
        model.addProperty("category", category);
        model.addProperty("rarity", rarity);
        model.addProperty("icon", icon);
        model.addProperty("maxStack", stack);
        var values = new JsonArray();
        for (String tag : tags) values.add(tag);
        model.add("tags", values);
        return new Entry(id, id, category, label, model);
    }
}
