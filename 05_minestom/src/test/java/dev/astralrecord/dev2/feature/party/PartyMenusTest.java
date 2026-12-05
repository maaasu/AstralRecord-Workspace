package dev.astralrecord.dev2.feature.party;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PartyMenusTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @BeforeClass
    public static void start() {
        MinecraftServer.init();
    }

    @Test
    public void homeCreatesPartyAndBoardReturnsToHomeInTheSameBedrockContainer() throws Exception {
        var api = new StorageTransportFixture().connect(temporary.getRoot().toPath());
        var feature = new PartyFeature(api, player -> "ja", player -> true, player -> false);
        var player = player(new UUID(0, 221), ".Party");
        var back = new AtomicInteger();
        feature.open(player, back::incrementAndGet);
        var window = player.getOpenInventory();

        assertEquals(Material.EMERALD, window.getItemStack(22).material());
        assertEquals("パーティーを作成", name(player, 22));
        assertEquals("メニュー画面へ戻る", name(player, 49));
        assertNotNull(window.getItemStack(49).get(DataComponents.PROFILE));

        click(player, 45);
        assertSame(window, player.getOpenInventory());
        assertEquals("パーティー画面へ戻る", name(player, 49));
        assertEquals(Material.IRON_CHAIN, window.getItemStack(49).material());
        click(player, 49);

        assertEquals("パーティーを作成", name(player, 22));
        click(player, 22);
        assertSame(window, player.getOpenInventory());
        assertEquals(Material.NETHER_STAR, window.getItemStack(4).material());
        assertEquals(Material.LIGHT_GRAY_STAINED_GLASS_PANE, window.getItemStack(31).material());
        assertEquals(Material.WRITABLE_BOOK, window.getItemStack(15).material());
        assertEquals(Material.LECTERN, window.getItemStack(47).material());
        assertEquals(Material.TNT, window.getItemStack(51).material());

        click(player, 49);
        assertEquals(1, back.get());
    }

    private static String name(Player player, int slot) {
        Component name = player.getOpenInventory().getItemStack(slot).get(DataComponents.CUSTOM_NAME);
        return PlainTextComponentSerializer.plainText().serialize(name);
    }

    private static void click(Player player, int slot) {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(slot));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }

    private static Player player(UUID id, String name) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        return new Player(connection, new GameProfile(id, name)) {
            @Override public boolean isOnline() { return true; }
        };
    }
}
