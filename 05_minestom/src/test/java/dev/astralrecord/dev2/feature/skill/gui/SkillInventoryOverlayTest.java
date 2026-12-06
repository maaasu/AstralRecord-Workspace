package dev.astralrecord.dev2.feature.skill.gui;

import static org.junit.Assert.*;
import dev.astralrecord.dev2.feature.skill.SkillLoadout;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SetSlotPacket;
import net.minestom.server.network.packet.server.play.WindowItemsPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public class SkillInventoryOverlayTest {
    @BeforeClass public static void start() { MinecraftServer.init(); }

    @Test public void currentSkillPageProjectsOnlyTheClientAndReleasesSameBedrockWindow() throws Exception {
        for (String name : List.of("JavaViewer", ".BedrockViewer")) {
            List<SendablePacket> sent = new ArrayList<>();
            var player = new Player(new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) { sent.add(packet); }
                @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            }, new GameProfile(UUID.randomUUID(), name));
            var precious = ItemStack.of(Material.DIAMOND, 12);
            player.getInventory().setItemStack(9, precious);
            var presets = IntStream.rangeClosed(1, SkillLoadout.PRESET_COUNT)
                    .mapToObj(i -> new SkillLoadout.Preset(i, List.of(), null, List.of(), true, 0)).toList();
            var skills = new SkillLoadout(UUID.randomUUID(), List.of(), presets, 1, 0, 8, 0);
            new SkillMenus(player, skills, StorageTransportFixture.masterData().refresh(), Set.of(),
                    ignored -> fail("閲覧のみで割り当てを変更してはいけない"),
                    ignored -> fail("閲覧のみでスキルを変更してはいけない"), ignored -> {}, () -> {}).open();
            assertTrue(SkillInventoryOverlay.active(player));
            var physical = player.getOpenInventory();
            assertNotNull(physical);
            var packet = sent.stream().filter(p -> p instanceof WindowItemsPacket w && w.windowId() == physical.getWindowId())
                    .map(WindowItemsPacket.class::cast).reduce((a,b) -> b).orElseThrow();
            int top = physical.getSize();
            assertEquals(top + 36, packet.items().size());
            assertEquals(Material.GRAY_STAINED_GLASS_PANE, packet.items().get(top).material());
            assertEquals(Material.WRITABLE_BOOK, packet.items().get(top + 27).material());
            assertEquals(precious, player.getInventory().getItemStack(9));
            var later = (SetSlotPacket) SkillInventoryOverlay.project(player,
                    new SetSlotPacket(physical.getWindowId(), 3, (short) top, precious));
            assertEquals(3, later.stateId());
            assertEquals(Material.GRAY_STAINED_GLASS_PANE, later.itemStack().material());

            int ordinarySlot = net.minestom.server.utils.inventory.PlayerInventoryUtils
                    .convertMinestomSlotToPlayerInventorySlot(9);
            var inventoryUpdate = new net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket(ordinarySlot, precious);
            var reflected = (net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket)
                    SkillInventoryOverlay.project(player, inventoryUpdate);
            assertEquals(Material.GRAY_STAINED_GLASS_PANE, reflected.itemStack().material());

            var click = new InventoryPreClickEvent(player.getInventory(), player, new Click.Left(9));
            ActionMenu.click(click);
            assertTrue(click.isCancelled());
            assertFalse(SkillInventoryOverlay.active(player));
            assertSame(inventoryUpdate, SkillInventoryOverlay.project(player, inventoryUpdate));
            assertEquals(precious, player.getInventory().getItemStack(9));
            if (name.startsWith(".")) {
                assertSame(physical, player.getOpenInventory());
                packet = sent.stream().filter(p -> p instanceof WindowItemsPacket w && w.windowId() == physical.getWindowId()
                                && w.items().size() == top + 36).map(WindowItemsPacket.class::cast)
                        .reduce((a,b) -> b).orElseThrow();
                assertEquals(precious, packet.items().get(top));
            }
            var unrelated = new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("他の画面"));
            BedrockInventoryBridge.open(player, unrelated);
            assertFalse(SkillInventoryOverlay.active(player));
            SkillInventoryOverlay.closed(player, physical);
            var sounds = sent.stream().filter(net.minestom.server.network.packet.server.play.SoundEffectPacket.class::isInstance)
                    .map(net.minestom.server.network.packet.server.play.SoundEffectPacket.class::cast)
                    .map(p -> p.soundEvent().key().asString()).toList();
            assertEquals(List.of("minecraft:block.chest.open", "minecraft:ui.button.click"), sounds);
        }
    }
}
