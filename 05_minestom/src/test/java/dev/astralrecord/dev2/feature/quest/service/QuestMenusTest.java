package dev.astralrecord.dev2.feature.quest.service;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.quest.gui.QuestMenus;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public final class QuestMenusTest {
    record Scope(UUID player, UUID account, UUID lease, String board, String npc) {}

    @BeforeClass
    public static void start() {
        MinecraftServer.init();
    }

    private final Scope scope = QuestServiceFixture.menusScope();
    private final QuestService service = QuestServiceFixture.menusService(new QuestServiceFixture.Memory());
    private final ArrayDeque<QuestMenus.Work> work = new ArrayDeque<>();

    @Test
    public void boardUsesOnlyConfiguredSlotsAndAcceptsTheDisplayedQuest() throws Exception {
        var player = player("Java");
        var menus = menus();
        menus.openBoard(player, scope.board(), scope.npc(), () -> true);
        complete();
        assertEquals("村長の依頼 (1/2)", title((ActionMenu) player.getOpenInventory()));
        assertEquals(Material.BLACK_STAINED_GLASS_PANE, player.getOpenInventory().getItemStack(0).material());
        assertTrue(player.getOpenInventory().getItemStack(10).isAir());
        assertTrue(player.getOpenInventory().getItemStack(11).isAir());
        assertEquals("討伐依頼", name(player, 21));
        assertEquals("閉じる", name(player, 49));
        assertEquals("操作できません", name(player, 45));
        assertEquals(List.of(910004f), player.getOpenInventory().getItemStack(53)
                .get(DataComponents.CUSTOM_MODEL_DATA).floats());

        click(player, 10);
        assertTrue(work.isEmpty());
        click(player, 21);
        complete();
        var state = service.load(scope.account(), 3);
        assertNotNull(state.active("hunt"));
        assertNull(state.active("overwritten"));
        click(player, 53);
        assertTrue(player.getOpenInventory().getItemStack(21).isAir());
        assertEquals("討伐依頼", name(player, 43));
        click(player, 49);
        assertNull(player.getOpenInventory());
    }

    @Test
    public void bedrockListPreservesActiveCapacityAndReturnsToItsLogicalOrigin() throws Exception {
        var player = player(".Bedrock");
        var origin = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("メニュー"));
        var physical = BedrockInventoryBridge.open(player, origin);
        service.accept(scope.player(), scope.account(), scope.lease(), 3, 0,
                scope.board(), scope.npc(), "hunt");
        menus(true).openList(player, () -> BedrockInventoryBridge.open(player, origin));
        complete();
        assertSame(physical, player.getOpenInventory());
        assertEquals("受領中のクエスト", title((ActionMenu) BedrockInventoryBridge.page(physical)));
        assertEquals("討伐依頼", name(player, 10));
        var tooltip = physical.getItemStack(10).get(DataComponents.TOOLTIP_DISPLAY);
        assertFalse(tooltip.hideTooltip());
        assertTrue(tooltip.hiddenComponents().contains(DataComponents.ATTRIBUTE_MODIFIERS));
        assertTrue(physical.getItemStack(11).isAir());
        assertTrue(physical.getItemStack(12).isAir());
        assertEquals("クエスト受領枠を増やすには", name(player, 13));
        assertEquals("クエスト受領枠を増やすには", name(player, 43));
        assertEquals("メニュー画面へ戻る", name(player, 49));

        click(player, 10);
        assertSame(physical, player.getOpenInventory());
        assertEquals("クエスト画面へ戻る", name(player, 49));
        click(player, 49);
        click(player, 49);
        assertSame(origin, BedrockInventoryBridge.page(player.getOpenInventory()));
    }

    @Test
    public void delayedBoardCannotReplaceAnotherLogicalPage() throws Exception {
        var player = player(".Bedrock");
        var origin = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("元の画面"));
        var physical = BedrockInventoryBridge.open(player, origin);
        menus().openBoard(player, scope.board(), scope.npc(), () -> true);
        var other = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("移動先"));
        BedrockInventoryBridge.open(player, other);
        complete();
        assertSame(physical, player.getOpenInventory());
        assertSame(other, BedrockInventoryBridge.page(physical));
    }

    @Test
    public void javaPackUsesTheSixRowPanelForListAndBoard() throws Exception {
        var player = player("Java");
        var menus = menus(true);
        menus.openList(player);
        complete();
        assertEquals("\uea00\uea15\uea01受領中のクエスト", title((ActionMenu) player.getOpenInventory()));
        menus.openBoard(player, scope.board(), scope.npc(), () -> true);
        complete();
        assertEquals("\uea00\uea15\uea01村長の依頼 (1/2)", title((ActionMenu) player.getOpenInventory()));
    }

    private QuestMenus menus() throws Exception {
        return menus(false);
    }

    private QuestMenus menus(boolean pack) throws Exception {
        return new QuestMenus(Path.of("."), service, (player, action) -> work.addLast(action),
                (player, page) -> {}, player -> null, player -> pack);
    }

    private void complete() throws Exception {
        work.removeFirst().run(scope.player(), scope.account(), scope.lease(), 3, "ja").run();
    }

    private static String name(Player player, int slot) {
        return PlainTextComponentSerializer.plainText()
                .serialize(player.getOpenInventory().getItemStack(slot).get(DataComponents.CUSTOM_NAME));
    }

    private static String title(ActionMenu menu) {
        return PlainTextComponentSerializer.plainText().serialize(menu.getTitle());
    }

    private static void click(Player player, int slot) {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(slot));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }

    private Player player(String name) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        return new Player(connection, new GameProfile(scope.player(), name));
    }
}
