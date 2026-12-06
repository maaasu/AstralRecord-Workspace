package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.HeldMapLayout;
import dev.astralrecord.dev2.feature.challenge.DungeonLayout;
import dev.astralrecord.dev2.feature.challenge.DungeonMapRoomState;
import dev.astralrecord.dev2.feature.challenge.DungeonRoomShape;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.NetworkBuffer;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.MapDataPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;
import org.junit.Test;

public class CartographHeldDisplayTest {
    @Test public void restoresTheRealSlotWhenTheConnectedPlayerStopsViewingTheMap() {
        verifyProjectionAndCleanup(true, true);
    }

    @Test public void removesProjectionWithoutPacketsWhenDisconnecting() {
        verifyProjectionAndCleanup(false, false);
    }

    private static void verifyProjectionAndCleanup(boolean online, boolean restore) {
        MinecraftServer.init();
        var packets = new ArrayList<SendablePacket>();
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), "CartographViewer")) {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public boolean isOnline() { return online; }
        };
        wire.setPlayer(player);
        var instances = MinecraftServer.getInstanceManager();
        var world = instances.createInstanceContainer();
        player.setInstance(world, new Pos(0, 64, 0)).join();
        try {
            var held = ItemStack.of(Material.COMPASS);
            player.getInventory().setItemStack(0, held);
            packets.clear();
            var room = new DungeonLayout.Room(0, new DungeonLayout.Rect(5, 5, 18, 18), DungeonRoomShape.RECTANGLE,
                    null, DungeonLayout.RoomRole.START, 0);
            var dungeon = new DungeonLayout(42L, 36, 40, 60, 8, List.of(room), List.of(), 0, 0);
            var layout = new HeldMapLayout(dungeon, Map.of(0, DungeonMapRoomState.CLEARED), 0);
            UUID equipment = UUID.randomUUID();
            CartographHeldDisplay.update(player, 0, equipment, layout);
            assertEquals(held, player.getInventory().getItemStack(0));
            assertTrue(packets.get(0) instanceof SetPlayerInventorySlotPacket);
            var slot = (SetPlayerInventorySlotPacket) packets.get(0);
            var patch = (MapDataPacket) packets.get(1);
            assertEquals(Material.FILLED_MAP, slot.itemStack().material());
            assertEquals(Integer.valueOf(patch.mapId()), slot.itemStack().get(DataComponents.MAP_ID));
            assertEquals(128, Byte.toUnsignedInt(patch.colorContent().columns()));
            assertEquals(128 * 128, patch.colorContent().data().length);
            assertEquals(9, Byte.toUnsignedInt(patch.colorContent().data()[0]));
            assertTrue(NetworkBuffer.makeArray(MapDataPacket.SERIALIZER, patch).length > 128 * 128);
            assertEquals(slot, CartographHeldDisplay.project(player, new SetPlayerInventorySlotPacket(
                    PlayerInventoryUtils.convertMinestomSlotToPlayerInventorySlot(0), held)));
            assertEquals(2, packets.size());
            CartographHeldDisplay.update(player, 0, equipment, layout);
            assertEquals(2, packets.size());
            player.refreshPosition(new Pos(8, 64, 0));
            CartographHeldDisplay.update(player, 0, equipment, layout);
            assertTrue(packets.getLast() instanceof MapDataPacket);
            assertTrue(((MapDataPacket) packets.getLast()).colorContent().data().length < 128 * 128);
            packets.clear();
            var real = new SetPlayerInventorySlotPacket(slot.slot(), held);
            CartographHeldDisplay.clear(player, restore);
            assertEquals(restore ? List.of(real) : List.of(), packets);
            CartographHeldDisplay.clear(player, restore);
            assertEquals(restore ? List.of(real) : List.of(), packets);
            assertSame(real, CartographHeldDisplay.project(player, real));
            assertEquals(held, player.getInventory().getItemStack(0));
        } finally {
            player.remove();
            instances.unregisterInstance(world);
        }
    }
}
