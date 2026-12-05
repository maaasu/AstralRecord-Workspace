package dev.astralrecord.dev2.feature.status.gui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.feature.status.gui.PlayerInfoMenus.OnlinePlayer;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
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
import org.junit.Test;

public class PlayerInfoMenusTest {
    @BeforeClass
    public static void start() {
        MinecraftServer.init();
    }

    @Test
    public void selfProfileUsesPaperSlotsAndOpensStatusAndSkillDetails() throws Exception {
        Player viewer = player(UUID.randomUUID(), "JavaPlayer");
        var menus = menus();
        var back = new AtomicInteger();
        var equipment = new AtomicInteger();
        menus.open(viewer, state(viewer, "本人"), null, "ja", 2500L, "スタリット・ノクス", false,
                Material.NETHERITE_CHESTPLATE, back::incrementAndGet, equipment::incrementAndGet);

        var screen = viewer.getOpenInventory();
        assertEquals(54, screen.getSize());
        assertEquals(Material.PLAYER_HEAD, screen.getItemStack(4).material());
        assertNotNull(screen.getItemStack(4).get(DataComponents.PROFILE));
        assertTrue(lore(viewer, 4).contains("所持ゴールド　2,500 G"));
        assertTrue(lore(viewer, 4).contains("現在地　スタリット・ノクス"));
        assertEquals(Material.GOLDEN_APPLE, screen.getItemStack(10).material());
        assertEquals(Material.NETHERITE_SWORD, screen.getItemStack(12).material());
        assertNotNull(screen.getItemStack(12).get(DataComponents.TOOLTIP_DISPLAY));
        assertEquals(Material.POTION, screen.getItemStack(32).material());
        assertEquals(Material.NETHERITE_CHESTPLATE, screen.getItemStack(49).material());

        click(viewer, 10);
        assertTrue(plain(((ActionMenu) viewer.getOpenInventory()).getTitle()).contains("ステータス詳細"));
        assertEquals("最大HP", name(viewer, 0));
        click(viewer, 49);
        assertEquals("本人", name(viewer, 4));
        click(viewer, 31);
        assertEquals("表示する項目がありません", name(viewer, 22));
        click(viewer, 49);
        click(viewer, 22);
        assertEquals(1, equipment.get());
        click(viewer, 49);
        assertEquals(1, back.get());
    }

    @Test
    public void directProfileHasAWorkingCloseButton() throws Exception {
        Player viewer = player(UUID.randomUUID(), "DirectProfile");
        menus().open(viewer, state(viewer, "本人"), null, "ja", null, null, false,
                Material.BARRIER, null, null);
        assertEquals("閉じる", name(viewer, 49));
        click(viewer, 49);
        assertNull(viewer.getOpenInventory());
    }

    @Test
    public void bedrockOnlineListPagesAndPublicDetailsKeepOneWindowAndHidePrivateFields() throws Exception {
        Player viewer = player(new UUID(0, 29), ".Bedrock");
        var menus = menus();
        List<OnlinePlayer> candidates = IntStream.range(0, 46).mapToObj(index -> {
            String name = "User" + (index < 10 ? "0" : "") + index;
            Player player = player(UUID.randomUUID(), name);
            return new OnlinePlayer(player, state(player, name));
        }).toList();
        var selected = new AtomicReference<UUID>();
        var page = new AtomicInteger(-1);
        menus.openList(viewer, () -> candidates, "ja", false, 0, () -> {}, (target, from) -> {
            selected.set(target);
            page.set(from);
            var profile = candidates.stream().filter(entry -> entry.player().getUuid().equals(target)).findFirst().orElseThrow();
            menus.openPublic(viewer, profile, "ja", false, Material.NAME_TAG, () -> {});
        });
        var physical = viewer.getOpenInventory();
        assertEquals("User00", name(viewer, 0));
        assertEquals("User44", name(viewer, 44));
        click(viewer, 53);
        assertSame(physical, viewer.getOpenInventory());
        assertEquals("User45", name(viewer, 0));
        assertTrue(physical.getItemStack(1).isAir());
        click(viewer, 0);
        assertSame(physical, viewer.getOpenInventory());
        assertEquals(candidates.getLast().player().getUuid(), selected.get());
        assertEquals(1, page.get());
        assertEquals("User45", name(viewer, 4));
        assertFalse(lore(viewer, 4).stream().anyMatch(line -> line.contains("ゴールド") || line.contains("EXP")));
        assertEquals(Material.NAME_TAG, physical.getItemStack(49).material());
    }

    private static PlayerInfoMenus menus() throws Exception {
        return new PlayerInfoMenus(MessageCatalog.load(Path.of("."), ""));
    }

    private static CharacterState state(Player player, String name) {
        return new CharacterState(player.getUuid(), UUID.randomUUID(), name, 0, 0, 12, 3650,
                "swordsman", "剣士", 3, 120, 0, 0, 0, 0, false,
                Map.of("STRENGTH", 7d), List.of(), Map.of(), List.of(), List.of(),
                new CharacterHealth(20, Map.of()));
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
                .map(PlayerInfoMenusTest::plain).toList();
    }

    private static String plain(net.kyori.adventure.text.Component component) {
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
