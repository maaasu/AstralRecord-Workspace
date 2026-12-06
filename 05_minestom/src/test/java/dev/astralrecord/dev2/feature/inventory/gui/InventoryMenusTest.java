package dev.astralrecord.dev2.feature.inventory.gui;

import static dev.astralrecord.dev2.feature.inventory.gui.InventoryMenusLayout.*;
import static dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Slot;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStoreFixtures;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class InventoryMenusTest {
    private static final Stack POTION = new Stack("potion", 6, false);
    private static final JsonObject CONSUMABLE =
            JsonParser.parseString("{\"category\":\"consumable\",\"maxStack\":16}")
                    .getAsJsonObject();

    @Test
    public void quickAssignPrefersExplicitThenFirstEmptyThenCompatibleStack() {
        Map<Slot, Stack> cells = new HashMap<>();
        cells.put(hotbar(1), new Stack("potion", 16, false));
        cells.put(hotbar(2), new Stack("potion", 1, false));
        cells.put(hotbar(3), new Stack("potion", 8, false));
        cells.put(hotbar(4), new Stack("potion", 1, true));
        assertEquals(hotbar(9), quickDestination(CONSUMABLE, POTION, cells, 9, s -> true));
        assertEquals(hotbar(5), quickDestination(CONSUMABLE, POTION, cells, 1, s -> true));
        assertEquals(hotbar(5), quickDestination(CONSUMABLE, POTION, cells, 0, s -> true));
        for (int i = 5; i <= 9; i++) cells.put(hotbar(i), new Stack("other", 1, false));
        // 空き枠がなければ、互換性をサービスで確認したスタックにまとめる。
        assertEquals(
                hotbar(3),
                quickDestination(CONSUMABLE, POTION, cells, 0, s -> s.equals(hotbar(3))));
        assertNull(quickDestination(CONSUMABLE, POTION, cells, 8, s -> false));
        assertNull(
                quickDestination(
                        JsonParser.parseString("{\"category\":\"material\"}").getAsJsonObject(),
                        POTION,
                        Map.of(),
                        0,
                        s -> true));
    }

    @Test
    public void accessoryTargetsKeepDifferentFamiliesAndUseFirstAvailableOfTheirOwnKind() {
        var equip =
                JsonParser.parseString(
                                "{\"category\":\"equipment\",\"equipment\":{\"slot\":\"ACCESSORY\",\"tag\":\"CHARM\"}}")
                        .getAsJsonObject();
        Map<Slot, Stack> cells = new HashMap<>();
        cells.put(accessory(4), new Stack("charm", 1, true));
        assertEquals(accessory(5), quickDestination(equip, POTION, cells, 1, s -> false));
        cells.put(accessory(5), POTION);
        cells.put(accessory(6), POTION);
        assertNull(quickDestination(equip, POTION, cells, 1, s -> false));
        var slots = new HashSet<Integer>();
        var types = new HashSet<Slot>();
        EQUIPMENT.forEach(
                cell -> {
                    assertTrue(slots.add(cell.gui()));
                    assertTrue(types.add(cell.slot()));
                });
        for (int i = 0; i <= 9; i++) assertTrue(types.contains(accessory(i)));
        assertTrue(types.contains(new Slot("SKILLBOOK", 0)));
        assertEquals(hotbar(10), offhand(Map.of(hotbar(10), POTION, accessory(0), POTION)));
        assertEquals(accessory(0), offhand(Map.of(accessory(0), POTION)));
    }

    @Test
    public void bagReturnFindsHolesAndDoesNotInventCapacity() {
        Map<Slot, Stack> bag = new HashMap<>();
        bag.put(bag(1), POTION);
        bag.put(bag(3), POTION);
        assertEquals(bag(2), firstEmptyBag(bag, 3));
        bag.put(bag(2), POTION);
        assertNull(firstEmptyBag(bag, 3));
        assertNull(firstEmptyBag(bag, 0));
    }

    /** 実Minestomの在庫とクリックイベントを使う。通信ポートもDBも開かない。 */
    @Test
    public void paperInventoryRefreshMainEquipmentReturnAndExplicitSetConfirmation()
            throws Exception {
        MinecraftServer.init();
        UUID playerId = UUID.randomUUID(), active = UUID.randomUUID(), other = UUID.randomUUID();
        Player p = fixturePlayer(playerId, "UiFixture");
        var view = InventoryStoreFixtures.menu(playerId, active, other);
        var data = new InventoryMenus.Data(view, null, "en");
        var writes = new ArrayList<InventoryMenus.Change>();
        var nav = new ArrayList<String>();
        InventoryMenus menus =
                new InventoryMenus(
                        Path.of("."),
                        (who, previous, shown, op, selection, render) -> {
                            if (op == null) render.accept(data);
                            else {
                                assertSame(view, shown);
                                assertSame(who.getOpenInventory(), previous);
                                writes.add(op);
                            }
                        },
                        (player, slot) -> true,
                        player -> true,
                        (player, role) -> nav.add(role));
        menus.refreshInventory(p);
        assertNull(p.getOpenInventory());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, p.getInventory().getItemStack(9).material());
        assertEquals(Material.CHEST, p.getInventory().getItemStack(26).material());
        assertEquals(Material.PLAYER_HEAD, p.getInventory().getItemStack(17).material());
        assertEquals(Material.PLAYER_HEAD, p.getInventory().getItemStack(35).material());
        assertEquals(Material.STONE_BUTTON, p.getInventory().getItemStack(0).material());
        assertTrue(menus.clickNative(p, 26));
        assertEquals(List.of("orb_list"), nav);
        assertNull(p.getOpenInventory());
        assertTrue(menus.clickNative(p, 36)); // PaperのEクラフト結果 → /menu と同じ画面。
        var main = p.getOpenInventory();
        assertEquals(54, main.getSize());
        assertEquals(Material.NETHERITE_CHESTPLATE, main.getItemStack(12).material());
        var slots = Set.of(10, 12, 13, 14, 16, 20, 22, 24, 30, 32, 37, 39, 41, 43, 49);
        for (int slot = 0; slot < 54; slot++)
            assertEquals(slots.contains(slot), !main.getItemStack(slot).isAir());
        menus.projectBag(p, data);
        assertSame(main, p.getOpenInventory());
        click(p, 24, false);
        assertEquals(List.of("orb_list", "quest"), nav);
        click(p, 13, false);
        assertEquals(List.of("orb_list", "quest", "skill"), nav);
        click(p, 43, false);
        assertEquals(List.of("orb_list", "quest", "skill", "trash"), nav);
        click(p, 12, false);
        var gear = p.getOpenInventory();
        assertEquals(54, gear.getSize());
        assertEquals(Material.BLACK_STAINED_GLASS_PANE, gear.getItemStack(1).material());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, gear.getItemStack(13).material());
        assertEquals(Material.PLAYER_HEAD, gear.getItemStack(0).material());
        assertEquals(Material.PLAYER_HEAD, gear.getItemStack(49).material());
        assertEquals(Material.SADDLE, gear.getItemStack(16).material());
        for (var c : EQUIPMENT)
            assertEquals(
                    "空の装備枠 " + c.gui(), c.emptyMaterial(), gear.getItemStack(c.gui()).material());
        assertEquals(Material.ITEM_FRAME, gear.getItemStack(19).material());
        for (var c : FUTURE)
            assertEquals("将来枠 " + c.slot(), c.material(), gear.getItemStack(c.slot()).material());
        assertEquals(Material.BLACK_STAINED_GLASS_PANE, gear.getItemStack(53).material());
        menus.projectBag(p, data);
        assertSame(gear, p.getOpenInventory());
        click(p, 49, true);
        assertNotSame(gear, p.getOpenInventory());
        assertEquals(
                Material.NETHERITE_CHESTPLATE, p.getOpenInventory().getItemStack(12).material());
        click(p, 49, false);
        assertNull(p.getOpenInventory());
        assertTrue(menus.clickNative(p, 40)); // Paperのクラフト4番 → 装備。
        assertEquals(Material.LEATHER_HELMET, p.getOpenInventory().getItemStack(11).material());
        p.closeInventory();
        menus.openPresets(p); // 明示した拡張入口だけ。メイン／装備には挿入しない。
        click(p, 9, false);
        assertTrue(writes.isEmpty());
        click(p, 10, true);
        assertTrue(writes.isEmpty());
        // 表示用アイテムを変更しても実行対象はサーバー側の閉包が保持するIDのみ。
        p.getOpenInventory().setItemStack(11, ItemStack.of(Material.DIAMOND));
        click(p, 11, false);
        click(p, 11, false);
        assertEquals(List.of(new InventoryMenus.ApplyPreset(other)), writes);
        menus.invalidate(p);
        assertNull(p.getOpenInventory());
        assertTrue(p.getInventory().getItemStack(26).isAir());
        assertFalse(menus.clickNative(p, 26));
    }

    @Test
    public void sameWindowRefreshReplacesButtonsAndRemovesOldCallbacks() {
        MinecraftServer.init();
        Player player = fixturePlayer(UUID.randomUUID(), "WindowFixture");
        var title = Component.text("装備");
        var clicks = new ArrayList<String>();
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        menu.button(11, ItemStack.of(Material.LEATHER_HELMET), () -> clicks.add("以前の防具"));
        menu.button(20, ItemStack.of(Material.LEATHER_CHESTPLATE), () -> clicks.add("以前の胴"));
        player.openInventory(menu);

        var refreshed = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        refreshed.button(11, ItemStack.of(Material.LEATHER_HELMET), () -> clicks.add("現在の防具"));
        refreshed.setItemStack(20, ItemStack.of(Material.GRAY_STAINED_GLASS_PANE));
        assertTrue(menu.refreshFrom(refreshed));
        assertSame(menu, player.getOpenInventory());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, menu.getItemStack(20).material());
        click(player, 11, false);
        click(player, 20, false);
        assertEquals(List.of("現在の防具"), clicks);
        assertFalse(menu.refreshFrom(new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("異なる画面"))));
    }

    @Test public void bedrockEquipmentRefreshKeepsWindowAndCursorWithUpdatedContents() throws Exception {
        MinecraftServer.init();
        Player player = fixturePlayer(new UUID(0, 178), ".EquipRefresh");
        var view = InventoryStoreFixtures.emptyBag(player.getUuid());
        var first = new InventoryMenus.Data(view, null, "ja", "更新前");
        var menus = new InventoryMenus(Path.of("."),
                (who, old, shown, op, selection, reply) -> reply.accept(first),
                (who, slot) -> true, who -> false, (who, role) -> {});
        menus.openEquipment(player);
        var window = player.getOpenInventory();
        var page = BedrockInventoryBridge.page(window);
        var cursor = ItemStack.of(Material.STICK);
        player.getInventory().setCursorItem(cursor);
        menus.projectBag(player, new InventoryMenus.Data(view, null, "ja", "更新後"));

        assertSame(window, player.getOpenInventory());
        assertSame(page, BedrockInventoryBridge.page(window));
        assertEquals(cursor, player.getInventory().getCursorItem());
        var name = window.getItemStack(PLAYER_STATUS).get(net.minestom.server.component.DataComponents.CUSTOM_NAME);
        assertEquals("更新後", net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(name));
    }

    @Test
    public void inventoryInvalidationDoesNotCloseAnotherBedrockPageInTheSameWindow() throws Exception {
        MinecraftServer.init();
        Player player = fixturePlayer(new UUID(0, 177), ".StaleFixture");
        var data = new InventoryMenus.Data(
                InventoryStoreFixtures.emptyBag(player.getUuid()), null, "ja", "テスト");
        var menus = new InventoryMenus(Path.of("."),
                (who, old, shown, op, selection, reply) -> reply.accept(data),
                (who, slot) -> true, who -> false, (who, role) -> {});
        menus.refreshInventory(player);
        menus.openMain(player);
        var window = player.getOpenInventory();
        var anotherScreen = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("メール"));
        assertSame(window, BedrockInventoryBridge.open(player, anotherScreen));

        menus.invalidate(player);

        assertSame(window, player.getOpenInventory());
        assertSame(anotherScreen, BedrockInventoryBridge.page(window));
    }

    private static Player fixturePlayer(UUID playerId, String name) {
        var conn =
                new PlayerConnection() {
                    @Override
                    public void sendPacket(SendablePacket packet) {}

                    @Override
                    public SocketAddress getRemoteAddress() {
                        return new InetSocketAddress("127.0.0.1", 0);
                    }
                };
        return new Player(conn, new GameProfile(playerId, name));
    }

    private static void click(Player player, int slot, boolean right) {
        var event =
                new InventoryPreClickEvent(
                        player.getOpenInventory(),
                        player,
                        right ? new Click.Right(slot) : new Click.Left(slot));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }
}
