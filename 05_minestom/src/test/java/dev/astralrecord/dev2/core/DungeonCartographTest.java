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
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.EntityType;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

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

            cartograph.openMap(viewer, run, boss.page(), "ja", () -> true);
            var map = viewer.getOpenInventory();
            var locked = map.getItemStack(boss.slot());
            assertEquals("?", PLAIN.serialize(locked.get(DataComponents.CUSTOM_NAME)));
            assertEquals(List.of("区間 " + (boss.id() + 1)), lore(locked));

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
            assertEquals(locked, map.getItemStack(boss.slot()));
            fixture.await(() -> run.instance().getEntities().stream().filter(entity -> entity.getEntityType() == EntityType.ZOMBIE)
                    .findFirst().map(entity -> fixture.runs.defeated(entity, fighter)).orElse(false));
            fixture.await(() -> room(fixture.runs.dungeonMap(viewer, run).rooms(), RoomRole.BOSS).state()
                    == DungeonMapRoomState.AVAILABLE);

            assertSame(map, viewer.getOpenInventory());
            assertEquals("攻略済みの部屋", PLAIN.serialize(map.getItemStack(normal.slot()).get(DataComponents.CUSTOM_NAME)));
            var unlocked = map.getItemStack(boss.slot());
            assertEquals("未踏査の部屋", PLAIN.serialize(unlocked.get(DataComponents.CUSTOM_NAME)));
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
            assertEquals(Material.ARROW, map.getItemStack(45).material());
            var marker = ItemStack.of(Material.STICK);
            map.setItemStack(49, marker);

            fixture.startCombat(run);

            assertSame(map, viewer.getOpenInventory());
            assertEquals(Material.ARROW, map.getItemStack(45).material());
            assertEquals(ItemStack.AIR, map.getItemStack(49));
        }
    }

    private static MapRoom room(List<MapRoom> rooms, RoomRole role) {
        return rooms.stream().filter(room -> room.role() == role).findFirst().orElseThrow();
    }

    private static List<String> lore(ItemStack item) {
        return item.get(DataComponents.LORE).stream().map(PLAIN::serialize).toList();
    }
}
