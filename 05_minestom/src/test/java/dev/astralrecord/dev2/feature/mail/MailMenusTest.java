package dev.astralrecord.dev2.feature.mail;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public class MailMenusTest {
    @BeforeClass
    public static void start() {
        MinecraftServer.init();
    }

    private final MailTestApi api = new MailTestApi();
    private final UUID account = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final AtomicBoolean current = new AtomicBoolean(true);
    private final AtomicInteger backs = new AtomicInteger();
    private final ArrayDeque<MailMenus.Work> requests = new ArrayDeque<>();

    @Test
    public void longLineKeepsAllUnicodeCharactersAndColor() {
        String body = "🪶文".repeat(2000);
        List<Component> lines = MailText.lines("&a" + body);
        var restored = new StringBuilder();
        for (Component line : lines) {
            String plainLine = plain(line);
            assertTrue(plainLine.codePointCount(0, plainLine.length()) <= 24);
            assertEquals(NamedTextColor.GREEN, line.children().getFirst().color());
            restored.append(plainLine);
        }
        assertEquals(body, restored.toString());
    }

    @Test
    public void delayedBedrockResponseCannotReplaceAnotherLogicalPage() throws Exception {
        Player player = player(new UUID(0, 42), ".Bedrock");
        api.deliver(account, "mail", false);
        menus().openList(player, context(), backs::incrementAndGet);
        finish();
        var physical = player.getOpenInventory();
        click(player, 0);
        Runnable result = requests.removeFirst().run();
        var intervening = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("別画面"));
        BedrockInventoryBridge.open(player, intervening);
        result.run();
        assertSame(physical, player.getOpenInventory());
        assertSame(intervening, BedrockInventoryBridge.page(physical));
        assertTrue(requests.isEmpty());
        assertTrue(api.writes.isEmpty());
    }

    @Test
    public void closingOrSwitchingCharacterDuringLookupDoesNotMarkRead() throws Exception {
        Player player = player(user, "Java");
        api.deliver(account, "mail", false);
        var menus = menus();
        menus.openList(player, context(), backs::incrementAndGet);
        finish();
        click(player, 0);
        Runnable closed = requests.removeFirst().run();
        player.closeInventory();
        closed.run();
        assertNull(player.getOpenInventory());
        assertTrue(requests.isEmpty());
        assertTrue(api.writes.isEmpty());

        menus.openList(player, context(), backs::incrementAndGet);
        finish();
        click(player, 0);
        Runnable switched = requests.removeFirst().run();
        var list = player.getOpenInventory();
        current.set(false);
        switched.run();
        assertSame(list, player.getOpenInventory());
        assertTrue(requests.isEmpty());
        assertTrue(api.writes.isEmpty());
    }

    @Test
    public void readingDispatchDoesNotBlockBodyPagesOrReturn() throws Exception {
        Player player = player(new UUID(0, 100), ".Bedrock");
        api.deliver(account, "mail", false).addProperty("body", "前半\n".repeat(10) + "末尾");
        menus().openList(player, context(), backs::incrementAndGet);
        finish();
        click(player, 0);
        finish();
        assertEquals("mail", name(player, 22));
        assertEquals(1, requests.size());
        click(player, 53);
        assertTrue(lore(player, 22).contains("末尾"));
        click(player, 49);
        assertEquals(2, requests.size());
        Runnable readResult = requests.removeFirst().run();
        finish();
        var currentList = BedrockInventoryBridge.page(player.getOpenInventory());
        readResult.run();
        assertSame(currentList, BedrockInventoryBridge.page(player.getOpenInventory()));
        assertEquals("mail", name(player, 0));
        assertTrue(lore(player, 0).contains("状態　既読"));
        assertEquals(1, api.writes.size());
    }

    @Test
    public void expiredCharacterContextRejectsClickAndInFlightDisplay() throws Exception {
        Player player = player(user, "Java");
        api.deliver(account, "mail", false);
        var menus = menus();
        menus.openList(player, context(), backs::incrementAndGet);
        Runnable loaded = requests.removeFirst().run();
        current.set(false);
        loaded.run();
        assertNull(player.getOpenInventory());
        current.set(true);
        menus.openList(player, context(), backs::incrementAndGet);
        finish();
        current.set(false);
        click(player, 0);
        click(player, 49);
        assertTrue(requests.isEmpty());
        assertTrue(api.writes.isEmpty());
        assertEquals(0, backs.get());
    }

    private MailMenus menus() throws Exception {
        return new MailMenus(Path.of("."), new MailService(api), (player, work) -> requests.offer(work));
    }

    private MailMenus.Context context() {
        return new MailMenus.Context(account, user, "ja", current::get);
    }

    private void finish() {
        requests.removeFirst().run().run();
    }

    private static void click(Player player, int slot) {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(slot));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }

    private static String name(Player player, int slot) {
        return plain(player.getOpenInventory().getItemStack(slot).get(DataComponents.CUSTOM_NAME));
    }

    private static List<String> lore(Player player, int slot) {
        return player.getOpenInventory().getItemStack(slot).get(DataComponents.LORE).stream()
                .map(MailMenusTest::plain).toList();
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static Player player(UUID id, String name) {
        var connection = new PlayerConnection() {
            @Override
            public void sendPacket(SendablePacket packet) {}

            @Override
            public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        return new Player(connection, new GameProfile(id, name));
    }
}
