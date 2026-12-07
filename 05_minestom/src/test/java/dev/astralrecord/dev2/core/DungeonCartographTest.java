package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.MapCorridor;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.MapRoom;
import dev.astralrecord.dev2.feature.challenge.DungeonLayout.RoomRole;
import dev.astralrecord.dev2.feature.challenge.DungeonMapRoomState;
import dev.astralrecord.dev2.feature.challenge.DungeonRunFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.EntityType;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.SystemChatPacket;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class DungeonCartographTest {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    @Test public void mixedSlotUsesPaperNorthEastOpenSouthClosedIcon() {
        var process = MinecraftServer.updateProcess();
        try {
            var icon = DungeonCartograph.corridorIcon(new MapCorridor(0, 12, 3, 4), "通路");
            assertEquals(Material.WHITE_STAINED_GLASS_PANE, icon.material());
            assertEquals(910145f, icon.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
        } finally {
            process.stop();
        }
    }

    @Test public void hidesLockedBossDetailsAndRefreshesOnlyOpenMapsInTheSameRun() throws Exception {
        try (var fixture = new DungeonRunFixture()) {
            var viewer = fixture.join(".viewer", new UUID(0, 2));
            var fighter = fixture.join("fighter", UUID.randomUUID());
            var closed = fixture.join("closed", UUID.randomUUID());
            var switched = fixture.join(".switched", new UUID(0, 1));
            var outsider = fixture.join("outsider", UUID.randomUUID());
            var run = fixture.start(3, 17, fighter, viewer, closed, switched);
            var otherRun = fixture.start(3, 19, outsider);
            var cartograph = new DungeonCartograph(null, null, null, fixture.runs, MessageCatalog.load(Path.of("."), ""));
            fixture.startCombat(run);
            fixture.startCombat(otherRun);
            var rooms = fixture.runs.dungeonMap(viewer, run).rooms();
            var boss = room(rooms, RoomRole.BOSS);
            var normal = room(rooms, RoomRole.NORMAL);

            viewer.setView(0, 0);
            cartograph.openMap(viewer, run, boss.page(), "ja", () -> true);
            var map = viewer.getOpenInventory();
            var locked = map.getItemStack(boss.slot());
            assertEquals("旧版の未開放区画の素材", Material.BLACK_STAINED_GLASS_PANE, locked.material());
            assertEquals(910089f, locked.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            assertEquals("?", PLAIN.serialize(locked.get(DataComponents.CUSTOM_NAME)));
            assertEquals(List.of("区間 " + (boss.id() + 1)), lore(locked));
            var start = room(rooms, RoomRole.START);
            var current = map.getItemStack(start.slot());
            assertEquals(Material.EMERALD_BLOCK, current.material());
            assertEquals(910104f, current.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);

            cartograph.openMap(outsider, otherRun, 0, "ja", () -> true);
            var otherMap = outsider.getOpenInventory();
            var marker = ItemStack.of(Material.STICK);
            otherMap.setItemStack(49, marker);

            cartograph.openMap(closed, run, boss.page(), "ja", () -> true);
            var closedMap = closed.getOpenInventory();
            closed.closeInventory();
            cartograph.openMap(switched, run, boss.page(), "ja", () -> true);
            var sharedWindow = switched.getOpenInventory();
            var switchedMap = BedrockInventoryBridge.page(sharedWindow);
            var replacement = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("別のメニュー"));
            BedrockInventoryBridge.open(switched, replacement);
            assertSame(sharedWindow, switched.getOpenInventory());

            fixture.runs.moved(fighter, normal.center());
            assertEquals("攻略中の部屋", PLAIN.serialize(map.getItemStack(normal.slot()).get(DataComponents.CUSTOM_NAME)));
            assertEquals(Material.ORANGE_STAINED_GLASS_PANE, map.getItemStack(normal.slot()).material());
            assertEquals(910088f, map.getItemStack(normal.slot()).get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            assertEquals(locked, map.getItemStack(boss.slot()));
            fixture.await(() -> run.instance().getEntities().stream().filter(entity -> entity.getEntityType() == EntityType.ZOMBIE)
                    .findFirst().map(entity -> fixture.runs.defeated(entity, fighter)).orElse(false));
            fixture.await(() -> room(fixture.runs.dungeonMap(viewer, run).rooms(), RoomRole.BOSS).state()
                    == DungeonMapRoomState.AVAILABLE);

            assertSame(map, viewer.getOpenInventory());
            assertEquals("攻略済みの部屋", PLAIN.serialize(map.getItemStack(normal.slot()).get(DataComponents.CUSTOM_NAME)));
            assertEquals(Material.LIME_STAINED_GLASS_PANE, map.getItemStack(normal.slot()).material());
            assertEquals(910086f, map.getItemStack(normal.slot()).get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            var unlocked = map.getItemStack(boss.slot());
            assertEquals("未踏査の部屋", PLAIN.serialize(unlocked.get(DataComponents.CUSTOM_NAME)));
            assertEquals(910087f, unlocked.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            assertEquals(List.of("区間 " + (boss.id() + 1), "最深部", "部屋様式: 鉱脈の間", "ここへ緊急移動"), lore(unlocked));
            assertSame(otherMap, outsider.getOpenInventory());
            assertEquals(marker, otherMap.getItemStack(49));
            assertNull(closed.getOpenInventory());
            assertEquals(locked, closedMap.getItemStack(boss.slot()));
            assertSame(replacement, BedrockInventoryBridge.page(switched.getOpenInventory()));
            assertEquals(locked, switchedMap.getItemStack(boss.slot()));
        }
    }

    @Test public void refreshKeepsTheCurrentPageWhenTheMapHasMultiplePages() throws Exception {
        try (var fixture = new DungeonRunFixture()) {
            var viewer = fixture.join("viewer", UUID.randomUUID());
            var run = fixture.start(46, 17, viewer);
            var cartograph = new DungeonCartograph(null, null, null, fixture.runs, MessageCatalog.load(Path.of("."), ""));
            cartograph.openMap(viewer, run, 1, "ja", () -> true);
            var map = viewer.getOpenInventory();
            assertEquals(Material.PLAYER_HEAD, map.getItemStack(45).material());
            var marker = ItemStack.of(Material.STICK);
            map.setItemStack(52, marker);

            fixture.startCombat(run);

            assertSame(map, viewer.getOpenInventory());
            assertEquals(Material.PLAYER_HEAD, map.getItemStack(45).material());
            assertEquals(ItemStack.AIR, map.getItemStack(52));
            assertEquals(Material.BARRIER, map.getItemStack(49).material());
        }
    }

    @Test public void emergencyDoesNotCloseAReplacementJavaWindow() throws Exception {
        verifyEmergencyWindow(false, true);
    }

    @Test public void emergencyDoesNotCloseAReplacementBedrockPageInTheSameWindow() throws Exception {
        verifyEmergencyWindow(true, true);
    }

    @Test public void emergencyStillClosesItsOwnMap() throws Exception {
        verifyEmergencyWindow(false, false);
    }

    @Test public void emergencyNoticeShowsTheMapSectionNumberButJoinsByRoomId() throws Exception {
        try (var fixture = new DungeonRunFixture()) {
            var leader = fixture.join("leader", UUID.randomUUID());
            var notifications = new ArrayList<Component>();
            var ally = fixture.join("ally", UUID.randomUUID(), packet -> {
                if (packet instanceof SystemChatPacket chat) notifications.add(chat.message());
            });
            var run = fixture.start(3, 17, leader, ally);
            var cartograph = new DungeonCartograph(null, new PlayerSessions(), null, fixture.runs,
                    MessageCatalog.load(Path.of("."), ""));
            fixture.startCombat(run);
            var target = fixture.runs.dungeonMap(leader, run).rooms().stream()
                    .filter(MapRoom::emergencyTarget).findFirst().orElseThrow();
            cartograph.openMap(leader, run, target.page(), "ja", () -> true);
            var map = leader.getOpenInventory();
            String section = lore(map.getItemStack(target.slot())).getFirst();
            notifications.clear();

            ActionMenu.click(new InventoryPreClickEvent(map, leader, new Click.Left(target.slot())));
            fixture.await(() -> fixture.runs.dungeonMap(leader, run).cooldown() > 0);
            var invitation = notifications.stream()
                    .filter(message -> PLAIN.serialize(message).contains("［合流する］"))
                    .findFirst().orElseThrow();
            assertTrue(PLAIN.serialize(invitation),
                    PLAIN.serialize(invitation).contains("部屋 " + section.substring("区間 ".length()) + " へ"));
            assertTrue(hasClick(invitation, ClickEvent.runCommand("/dungeon emergency join " + run.id() + " " + target.id())));
        }
    }

    @Test public void cancelsRoomSelectionOnBedrockWithoutStartingEmergencyTravel() throws Exception {
        try (var fixture = new DungeonRunFixture()) {
            var player = fixture.join(".viewer", new UUID(0L, 11L));
            var run = fixture.start(3, 17, player);
            var cartograph = new DungeonCartograph(null, null, null, fixture.runs, MessageCatalog.load(Path.of("."), ""));
            fixture.startCombat(run);
            var snapshot = fixture.runs.dungeonMap(player, run);
            var targets = snapshot.rooms().stream().filter(room -> room.role() != RoomRole.START).toList();
            assertEquals(2, targets.size());
            var chooser = cartograph.emergencyChooser(player, run, "ja", 0, () -> true, targets, snapshot.currentRoom());
            BedrockInventoryBridge.open(player, chooser);
            var display = player.getOpenInventory();
            var close = display.getItemStack(49);
            assertEquals(Material.BARRIER, close.material());
            assertEquals("閉じる", PLAIN.serialize(close.get(DataComponents.CUSTOM_NAME)));
            ActionMenu.click(new InventoryPreClickEvent(display, player, new Click.Left(49)));
            assertNull(player.getOpenInventory());
            assertEquals(0, fixture.runs.dungeonMap(player, run).cooldown());
        }
    }

    @Test public void mapUsesPaperPageIconsAndClosesFromTheOriginalSlot() throws Exception {
        try (var fixture = new DungeonRunFixture()) {
            var player = fixture.join("viewer", UUID.randomUUID());
            var run = fixture.start(46, 17, player);
            var cartograph = new DungeonCartograph(null, null, null, fixture.runs, MessageCatalog.load(Path.of("."), ""));
            cartograph.openMap(player, run, 0, "ja", () -> true);
            var pageOne = player.getOpenInventory();
            assertEquals("旧版の次ページ枠", Material.PLAYER_HEAD, pageOne.getItemStack(51).material());
            assertEquals(910004f, pageOne.getItemStack(51).get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            assertEquals(910007f, pageOne.getItemStack(45).get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            ActionMenu.click(new InventoryPreClickEvent(pageOne, player, new Click.Left(51)));
            var later = player.getOpenInventory();
            assertEquals(910003f, later.getItemStack(45).get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            ActionMenu.click(new InventoryPreClickEvent(later, player, new Click.Left(49)));
            assertNull(player.getOpenInventory());
        }
    }

    @Test public void dungeonMapShowsAndRefreshesThePaperDirectionArrow() throws Exception {
        try (var fixture = new DungeonRunFixture()) {
            var player = fixture.join(".viewer", new UUID(0L, 44L));
            var run = fixture.start(3, 17, player);
            var cartograph = new DungeonCartograph(null, null, null, fixture.runs, MessageCatalog.load(Path.of("."), ""));
            player.setView(0, 0);
            cartograph.openMap(player, run, 0, "ja", () -> true);
            var display = player.getOpenInventory();
            var south = display.getItemStack(47);
            assertEquals("旧版の方角矢印枠", Material.ARROW, south.material());
            assertEquals(910105f, south.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            assertEquals("↓ 南", PLAIN.serialize(south.get(DataComponents.CUSTOM_NAME)));
            player.setView(90, 0);
            ActionMenu.click(new InventoryPreClickEvent(display, player, new Click.Left(50)));
            assertSame(display, player.getOpenInventory());
            var west = display.getItemStack(47);
            assertEquals(910111f, west.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
            assertEquals("← 西", PLAIN.serialize(west.get(DataComponents.CUSTOM_NAME)));
        }
    }

    private static boolean hasClick(Component root, ClickEvent click) {
        return click.equals(root.clickEvent()) || root.children().stream().anyMatch(child -> hasClick(child, click));
    }

    private static void verifyEmergencyWindow(boolean bedrock, boolean switchPage) throws Exception {
        try (var fixture = new DungeonRunFixture()) {
            var player = fixture.join(bedrock ? ".viewer" : "viewer", bedrock ? new UUID(0, 2) : UUID.randomUUID());
            var run = fixture.start(3, 17, player);
            var cartograph = new DungeonCartograph(null, null, null, fixture.runs, MessageCatalog.load(Path.of("."), ""));
            fixture.startCombat(run);
            var target = fixture.runs.dungeonMap(player, run).rooms().stream()
                    .filter(MapRoom::emergencyTarget).findFirst().orElseThrow();
            cartograph.openMap(player, run, target.page(), "ja", () -> true);
            var map = player.getOpenInventory();

            ActionMenu.click(new InventoryPreClickEvent(map, player, new Click.Left(target.slot())));
            assertEquals(0, fixture.runs.dungeonMap(player, run).cooldown());

            var replacement = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("別のメニュー"));
            if (switchPage) {
                BedrockInventoryBridge.open(player, replacement);
                if (bedrock) assertSame(map, player.getOpenInventory());
            }
            fixture.await(() -> fixture.runs.dungeonMap(player, run).cooldown() > 0);

            if (switchPage) assertSame(replacement, BedrockInventoryBridge.page(player.getOpenInventory()));
            else assertNull(player.getOpenInventory());
        }
    }

    private static MapRoom room(List<MapRoom> rooms, RoomRole role) {
        return rooms.stream().filter(room -> room.role() == role).findFirst().orElseThrow();
    }

    private static List<String> lore(ItemStack item) {
        return item.get(DataComponents.LORE).stream().map(PLAIN::serialize).toList();
    }
}
