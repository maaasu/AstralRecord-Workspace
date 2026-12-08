package dev.astralrecord.dev2.feature.quest.service;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.quest.gui.QuestMenus;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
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
    public void openingQuestBoardAndChangingPagesHaveDistinctCues() throws Exception {
        var sounds = new ArrayList<String>();
        var player = player("Java", sounds);
        var menus = menus();
        menus.openBoard(player, scope.board(), scope.npc(), () -> true);
        complete();
        click(player, 53);
        assertEquals("村長の依頼 (2/2)", title((ActionMenu) player.getOpenInventory()));
        click(player, 45);
        assertEquals("村長の依頼 (1/2)", title((ActionMenu) player.getOpenInventory()));
        assertEquals(List.of("minecraft:block.chest.open", "minecraft:item.book.page_turn",
                "minecraft:item.book.page_turn"), sounds);
    }

    @Test
    public void questAcceptanceAndStaleBoardUseDifferentResultSounds() throws Exception {
        var originalSounds = new ArrayList<String>();
        var staleSounds = new ArrayList<String>();
        var player = player("First", originalSounds);
        var staleViewer = player("Second", staleSounds);
        var menus = menus();
        menus.openBoard(player, scope.board(), scope.npc(), () -> true);
        complete();
        menus.openBoard(staleViewer, scope.board(), scope.npc(), () -> true);
        complete();
        originalSounds.clear();
        staleSounds.clear();

        click(player, 21);
        complete();
        assertNotNull(service.load(scope.account(), 3).active("hunt"));
        click(staleViewer, 21);
        complete();
        assertEquals(1, service.load(scope.account(), 3).count());
        assertEquals(List.of("minecraft:ui.button.click"), originalSounds);
        assertEquals(List.of("minecraft:block.note_block.bass"), staleSounds);
    }

    @Test
    public void newerQuestListChoiceWinsBeforeOlderBoardLoads() throws Exception {
        var sounds = new ArrayList<String>();
        var player = player(".QuestRace", sounds);
        var menus = menus();
        menus.openBoard(player, scope.board(), scope.npc(), () -> true);
        menus.openList(player);
        complete();
        complete();
        var page = dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge.page(player.getOpenInventory());
        assertEquals("受領中のクエスト", title((ActionMenu) page));
        assertEquals(List.of("minecraft:block.chest.open"), sounds);
    }

    private QuestMenus menus() throws Exception {
        return new QuestMenus(Path.of("."), service, (player, action) -> work.addLast(action),
                (player, page) -> {}, player -> null, player -> false);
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
        return player(name, new ArrayList<>());
    }

    private Player player(String name, List<String> sounds) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound) sounds.add(sound.soundEvent().key().asString());
            }
            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        return new Player(connection, new GameProfile(scope.player(), name));
    }
}
