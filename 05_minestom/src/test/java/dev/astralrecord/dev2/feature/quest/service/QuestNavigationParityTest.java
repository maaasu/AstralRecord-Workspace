package dev.astralrecord.dev2.feature.quest.service;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.quest.gui.QuestMenus;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import net.kyori.adventure.text.Component;
import net.minestom.server.inventory.InventoryType;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.CloseWindowPacket;
import net.minestom.server.network.packet.server.play.OpenWindowPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

/** Packet-level quest UI parity without a live Geyser instance or player API. */
public class QuestNavigationParityTest {
    @BeforeClass
    public static void init() {
        MinecraftServer.init();
    }

    private record Client(Player player, List<SendablePacket> packets) {}

    private static Client client(boolean bedrock) {
        var packets = new ArrayList<SendablePacket>();
        var connection = new PlayerConnection() {
            @Override
            public void sendPacket(SendablePacket packet) {
                packets.add(packet);
            }

            @Override
            public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        var profile = bedrock
                ? new GameProfile(new UUID(0, 757), ".QuestFixture")
                : new GameProfile(UUID.randomUUID(), "QuestFixture");
        return new Client(new Player(connection, profile), packets);
    }

    private static QuestMenus menus() throws Exception {
        return menus(Runnable::run);
    }

    private static QuestMenus menus(java.util.function.Consumer<Runnable> complete) throws Exception {
        var quests = new java.util.LinkedHashMap<String, JsonObject>();
        var active = new JsonArray();
        for (int i = 0; i < 29; i++) {
            String id = "quest_" + i;
            quests.put(id, JsonParser.parseString("""
                    {"objectives":[{"id":"herb","type":"GATHERING","targetId":"herb","amount":2}]}
                    """).getAsJsonObject());
            var row = new JsonObject();
            row.addProperty("questId", id);
            row.addProperty("readyToTurnIn", false);
            row.add("objectiveProgress", new JsonArray());
            active.add(row);
        }
        var account = UUID.randomUUID();
        var catalog = new QuestCatalog(quests, Map.of(), (p, b) -> false, id -> null);
        var service = new QuestService(() -> catalog, new QuestService.Store() {
            @Override
            public JsonObject load(UUID requestedAccount) {
                assertEquals(account, requestedAccount);
                var state = new JsonObject();
                state.addProperty("accountId", account.toString());
                state.addProperty("version", 0);
                state.add("activeQuests", active);
                state.add("completions", new JsonArray());
                state.add("cooldowns", new JsonArray());
                return state;
            }

            @Override
            public void save(UUID owner, UUID a, UUID lease, UUID op, JsonObject section) {
                fail("Navigating quest screens must not persist changes");
            }
        });
        return new QuestMenus(Path.of("."), service, (player, work) -> {
            try {
                complete.accept(work.run(player.getUuid(), account, null, 29, "ja"));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
    }

    private static void click(Player player, int slot) {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(slot));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }

    @Test
    public void javaBackRestoresSecondPageAndNativeDetailSize() throws Exception {
        var player = client(false).player();
        menus().openList(player);
        click(player, 53);
        var pageTwoCard = player.getOpenInventory().getItemStack(10);
        assertFalse(pageTwoCard.isAir());
        click(player, 10);
        assertEquals(27, player.getOpenInventory().getSize());
        click(player, 18);
        assertEquals(54, player.getOpenInventory().getSize());
        assertEquals(pageTwoCard, player.getOpenInventory().getItemStack(10));
        assertFalse(player.getOpenInventory().getItemStack(45).isAir());
    }

    @Test
    public void questListKeepsTheCallerAcrossPagingAndDetailNavigation() throws Exception {
        for (boolean bedrock : List.of(false, true)) {
            var player = client(bedrock).player();
            var origin = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("前の画面"));
            var physicalOrigin = BedrockInventoryBridge.open(player, origin);
            menus().openList(player, () -> BedrockInventoryBridge.open(player, origin));
            click(player, 53);
            click(player, 10);
            click(player, 18);
            assertFalse(player.getOpenInventory().getItemStack(45).isAir());
            click(player, 49);
            assertSame(physicalOrigin, player.getOpenInventory());
            assertSame(origin, BedrockInventoryBridge.page(player.getOpenInventory()));
        }
    }

    @Test
    public void bedrockLateLoadCannotResetPageInSamePhysicalWindow() throws Exception {
        var player = client(true).player();
        var completions = new java.util.ArrayDeque<Runnable>();
        var quests = menus(completions::add);
        quests.openList(player);
        completions.removeFirst().run();
        var window = player.getOpenInventory();

        quests.openList(player);
        click(player, 53);
        var secondPageCard = window.getItemStack(10);
        assertFalse(window.getItemStack(45).isAir());
        completions.removeFirst().run();

        assertSame(window, player.getOpenInventory());
        assertEquals(secondPageCard, window.getItemStack(10));
        assertFalse(window.getItemStack(45).isAir());
    }

    @Test
    public void bedrockBackRestoresSecondPageWithoutReplacingWindow() throws Exception {
        var client = client(true);
        var player = client.player();
        menus().openList(player);
        var window = player.getOpenInventory();
        client.packets().clear();
        click(player, 53);
        assertSame("Pagination must keep the proxy inventory window", window, player.getOpenInventory());
        var pageTwoCard = window.getItemStack(10);
        assertFalse(pageTwoCard.isAir());
        click(player, 10);
        assertSame("Details must keep the proxy inventory window", window, player.getOpenInventory());
        assertEquals(pageTwoCard, window.getItemStack(13));
        click(player, 18);
        assertSame("Back must keep the proxy inventory window", window, player.getOpenInventory());
        assertEquals(pageTwoCard, window.getItemStack(10));
        assertFalse(window.getItemStack(45).isAir());
        assertFalse(client.packets().stream().anyMatch(p ->
                p instanceof OpenWindowPacket || p instanceof CloseWindowPacket));
    }
}
