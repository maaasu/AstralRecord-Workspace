package dev.astralrecord.dev2.shared.gui;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.CloseWindowPacket;
import net.minestom.server.network.packet.server.play.OpenWindowPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public class BedrockInventoryBridgeTest {
    @BeforeClass
    public static void start() {
        MinecraftServer.init();
    }

    private record Fixture(Player player, List<SendablePacket> sent) {}

    private static Fixture fixture(UUID id, String name) {
        var sent = new ArrayList<SendablePacket>();
        var connection =
                new PlayerConnection() {
                    @Override
                    public void sendPacket(SendablePacket packet) {
                        sent.add(packet);
                    }

                    @Override
                    public SocketAddress getRemoteAddress() {
                        return new InetSocketAddress("127.0.0.1", 0);
                    }
                };
        return new Fixture(new Player(connection, new GameProfile(id, name)), sent);
    }

    @Test
    public void floodgateChestUsesOneWindowAndPreservesItemDataAndBottomInventory() {
        Fixture fixture = fixture(new UUID(0, 300), ".Fixture");
        Player player = fixture.player();
        var equipment = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("装備"));
        var icon =
                ItemStack.of(Material.PAPER)
                        .withCustomName(Component.text("バッグ"))
                        .with(
                                DataComponents.CUSTOM_MODEL_DATA,
                                new CustomModelData(
                                        List.of(301f), List.of(), List.of(), List.of()));
        equipment.setItemStack(53, icon);
        player.getInventory().setItemStack(10, ItemStack.of(Material.DIAMOND));
        var physical = BedrockInventoryBridge.open(player, equipment);
        assertNotSame(equipment, physical);
        assertSame(physical, player.getOpenInventory());
        assertEquals(
                Component.text("AstralRecord メニュー", NamedTextColor.DARK_AQUA), physical.getTitle());
        assertEquals(icon, physical.getItemStack(53));
        assertSame(equipment, BedrockInventoryBridge.page(physical));

        var confirm = new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("確認"));
        confirm.setItemStack(11, icon);
        fixture.sent().clear();
        assertSame(physical, BedrockInventoryBridge.open(player, confirm));
        assertSame(confirm, BedrockInventoryBridge.logical(physical));
        assertEquals(54, physical.getSize());
        assertEquals(icon, physical.getItemStack(11));
        assertTrue(physical.getItemStack(53).isAir());
        assertEquals(Material.DIAMOND, player.getInventory().getItemStack(10).material());
        assertFalse(
                fixture.sent().stream()
                        .anyMatch(
                                p ->
                                        p instanceof OpenWindowPacket
                                                || p instanceof CloseWindowPacket));
    }

    @Test
    public void sameBedrockPageRefreshKeepsHeldCursorAndPhysicalWindow() {
        var f = fixture(new UUID(0, 301), ".CursorFixture");
        var player = f.player();
        var page = new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("倉庫"));
        var display = BedrockInventoryBridge.open(player, page);
        var cursor = ItemStack.of(Material.DIAMOND, 2);
        player.getInventory().setCursorItem(cursor);
        var pending = BedrockInventoryBridge.watchPageRequest(player);
        var icon = ItemStack.of(Material.PAPER).withCustomName(Component.text("更新"));
        page.setItemStack(4, icon);
        f.sent().clear();

        assertSame(display, BedrockInventoryBridge.open(player, page));
        assertSame(display, player.getOpenInventory());
        assertSame(page, BedrockInventoryBridge.page(display));
        assertEquals(icon, display.getItemStack(4));
        assertEquals(cursor, player.getInventory().getCursorItem());
        assertTrue(pending.getAsBoolean());
        assertFalse(f.sent().stream().anyMatch(p -> p instanceof OpenWindowPacket || p instanceof CloseWindowPacket));
    }

    @Test
    public void javaRetainsNativeSizesAndViewsAreIndependent() {
        var java = fixture(UUID.randomUUID(), "JavaFixture").player();
        var shortPage = new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("確認"));
        assertFalse(BedrockInventoryBridge.isBedrock(java));
        assertSame(shortPage, BedrockInventoryBridge.open(java, shortPage));
        assertEquals(27, java.getOpenInventory().getSize());
        assertSame(shortPage, BedrockInventoryBridge.logical(shortPage));
        var dot = fixture(UUID.randomUUID(), ".Linked").player();
        var star = fixture(UUID.randomUUID(), "*Linked").player();
        assertTrue(BedrockInventoryBridge.isBedrock(dot));
        assertTrue(BedrockInventoryBridge.isBedrock(star));
        assertTrue(BedrockInventoryBridge.isBedrock(fixture(new UUID(0, 9), "Xbox").player()));
        var a = BedrockInventoryBridge.open(dot, shortPage);
        var b = BedrockInventoryBridge.open(star, shortPage);
        assertNotSame(a, b);
        var next = new ActionMenu(InventoryType.CHEST_1_ROW, Component.text("次"));
        BedrockInventoryBridge.open(dot, next);
        assertSame(shortPage, BedrockInventoryBridge.page(b));
        assertSame(next, BedrockInventoryBridge.page(a));
    }
    @Test
    public void selectedBottomSlotIsCancelledAndUsesCurrentLogicalHandlerAcrossEditions() {
        for (String name : List.of("JavaFixture", ".BedrockFixture")) {
            Player player = fixture(UUID.randomUUID(), name).player();
            player.getInventory().setItemStack(10, ItemStack.of(Material.DIAMOND));
            var title = Component.text("売却");
            var initial = new ActionMenu(InventoryType.CHEST_6_ROW, title);
            var slots = new ArrayList<Integer>();
            initial.onPlayerInventoryClick((slot, click) -> slots.add(slot));
            BedrockInventoryBridge.open(player, initial);
            var event = new net.minestom.server.event.inventory.InventoryPreClickEvent(
                    player.getInventory(), player, new net.minestom.server.inventory.click.Click.Left(10));
            ActionMenu.click(event);
            assertTrue(event.isCancelled());
            assertEquals(List.of(10), slots);
            assertEquals(Material.DIAMOND, player.getInventory().getItemStack(10).material());

            var changed = new ActionMenu(InventoryType.CHEST_6_ROW, title);
            changed.onPlayerInventoryClick((slot, click) -> slots.add(slot + 100));
            assertTrue(initial.refreshFrom(changed));
            BedrockInventoryBridge.refresh(player, initial);
            ActionMenu.click(event);
            assertEquals(List.of(10, 110), slots);

            BedrockInventoryBridge.open(player, new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("確認")));
            ActionMenu.click(event);
            assertEquals(List.of(10, 110), slots);
            player.closeInventory();
        }
    }
}
