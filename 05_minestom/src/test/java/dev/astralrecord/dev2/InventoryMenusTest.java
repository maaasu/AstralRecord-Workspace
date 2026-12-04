package dev.astralrecord.dev2;

import static dev.astralrecord.dev2.InventoryMenusLayout.*;
import static dev.astralrecord.dev2.InventoryStore.Slot;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;

import org.junit.Test;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class InventoryMenusTest {
    private static final Stack POTION = new Stack("potion", 6, false);
    private static final JsonObject CONSUMABLE =
            JsonParser.parseString("{\"category\":\"consumable\",\"maxStack\":16}")
                    .getAsJsonObject();

    @Test
    public void eachVisibleBagPositionMatchesPaperAcrossRowsAndPartialLastPage() {
        assertEquals(0, maxRow(0));
        assertEquals(0, maxRow(24));
        assertEquals(1, maxRow(25));
        assertEquals(2, maxRow(35));
        assertEquals(bag(1), bagAt(9, 0, 35));
        assertEquals(bag(8), bagAt(16, 0, 35));
        assertEquals(bag(9), bagAt(18, 0, 35));
        assertEquals(bag(17), bagAt(9, 2, 35));
        assertEquals(bag(35), bagAt(29, 2, 35));
        assertNull(bagAt(30, 2, 35));
        for (int control : List.of(17, 26, 35, 36)) assertNull(bagAt(control, 0, 35));
        assertNull(bagAt(9, 3, 35));
    }

    @Test
    public void quickAssignPrefersExplicitThenHeldThenCompatibleStackThenEmpty() {
        Map<Slot, Stack> cells = new HashMap<>();
        cells.put(hotbar(1), new Stack("potion", 16, false));
        cells.put(hotbar(2), new Stack("potion", 1, false));
        cells.put(hotbar(3), new Stack("potion", 8, false));
        cells.put(hotbar(4), new Stack("potion", 1, true));
        assertEquals(hotbar(9), quickDestination(CONSUMABLE, POTION, cells, 9, 8, s -> true));
        assertEquals(hotbar(8), quickDestination(CONSUMABLE, POTION, cells, 1, 8, s -> true));
        // 自動統合はサービスに同カテゴリ・同metadataと確認できた行だけを使う。
        assertEquals(
                hotbar(3),
                quickDestination(CONSUMABLE, POTION, cells, 0, 1, s -> s.equals(hotbar(3))));
        assertEquals(hotbar(5), quickDestination(CONSUMABLE, POTION, cells, 0, 1, s -> false));
        for (int i = 1; i <= 9; i++) cells.put(hotbar(i), new Stack("other", 1, false));
        assertNull(quickDestination(CONSUMABLE, POTION, cells, 8, 1, s -> false));
        assertNull(
                quickDestination(
                        JsonParser.parseString("{\"category\":\"material\"}").getAsJsonObject(),
                        POTION,
                        Map.of(),
                        0,
                        1,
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
        assertEquals(accessory(5), quickDestination(equip, POTION, cells, 1, 1, s -> false));
        cells.put(accessory(5), POTION);
        cells.put(accessory(6), POTION);
        assertNull(quickDestination(equip, POTION, cells, 1, 1, s -> false));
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

    @Test
    public void allEquipmentAndSlotNamesAreLocalised() throws Exception {
        var dictionary =
                JsonParser.parseString(Files.readString(Path.of("config/lang/inventory-ja.json")))
                        .getAsJsonObject();
        for (var cell : EQUIPMENT) {
            Slot slot = cell.slot();
            String key =
                    "ACCESSORY".equals(slot.type()) ? "accessory_" + slot.index() : slot.type();
            assertFalse(dictionary.get(key).getAsString().isBlank());
        }
        for (String key :
                List.of("bag_slot", "hotbar_slot", "wear", "wear_help", "sort_destination"))
            assertFalse(dictionary.get(key).getAsString().isBlank());
    }

    /** 実Minestomの在庫とクリックイベントを使う。通信ポートもDBも開かない。 */
    @Test
    public void nativeInfoLeadsToBagAndOnlyConfirmedPresetDispatchesOnce() throws Exception {
        MinecraftServer.init();
        UUID playerId = UUID.randomUUID(), active = UUID.randomUUID(), other = UUID.randomUUID();
        var conn =
                new PlayerConnection() {
                    @Override
                    public void sendPacket(SendablePacket packet) {}

                    @Override
                    public SocketAddress getRemoteAddress() {
                        return new InetSocketAddress("127.0.0.1", 0);
                    }
                };
        Player p = new Player(conn, new GameProfile(playerId, "UiFixture"));
        var current =
                new InventoryStore.Loadout(
                        new InventoryStore.Preset(active, "A", true), "v", Map.of());
        var alternate =
                new InventoryStore.Loadout(
                        new InventoryStore.Preset(other, "B", false), "v", Map.of());
        var view =
                new InventoryStore.View(
                        playerId,
                        UUID.randomUUID(),
                        1,
                        1,
                        "novice",
                        id -> null,
                        Map.of(),
                        Map.of(active, current, other, alternate),
                        Map.of(),
                        32);
        var data = new InventoryMenus.Data(view, null, "en");
        var writes = new ArrayList<InventoryMenus.Change>();
        InventoryMenus menus =
                new InventoryMenus(
                        Path.of("."),
                        (who, previous, shown, op, render) -> {
                            if (op == null) render.accept(data);
                            else {
                                assertSame(view, shown);
                                assertSame(who.getOpenInventory(), previous);
                                writes.add(op);
                            }
                        });
        menus.projectBag(p, data);
        assertTrue(CharacterState.isProjected(p.getInventory().getItemStack(26)));
        assertTrue(menus.clickNative(p, 26));
        assertTrue(p.getOpenInventory() instanceof ActionMenu);
        click(p, 53, false); // バッグ → 保存済み装備セット。
        click(p, 9, false); // 使用中のセットは変更不可。
        assertTrue(writes.isEmpty());
        click(p, 10, true); // 統合版でも使える通常のタップで確認画面へ。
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
