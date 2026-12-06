package dev.astralrecord.dev2.feature.teleporter;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class BedrockWaystoneDisplayTest {
    @Test public void splitsPerViewerModelsAndMaintainsStandardDisplayWhileTheUnlockIsUnknown() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        var java = new Viewer("JavaFixture");
        var first = new Viewer(".Unlocked");
        var second = new Viewer(".Locked");
        var at = new Pos(8.5, 64, 11.5);
        var stone = WaystoneDefinition.capture("広場", "world", "world", new Pos(8, 64, 8), true, 10, null);
        try (var display = new WaystoneEntities()) {
            WaystoneEntities.loadChunks(List.of(stone), ignored -> world);
            java.player.setInstance(world, at).join();
            first.player.setInstance(world, at).join();
            second.player.setInstance(world, at).join();
            display.replace(List.of(stone), ignored -> world, () -> {});
            display.syncViews((viewer, ignored) -> null, (viewer, ignored) -> null);
            var standard = first.active(EntityType.ITEM_DISPLAY).getFirst();
            assertEquals(java.active(EntityType.ITEM_DISPLAY), first.active(EntityType.ITEM_DISPLAY));
            assertEquals(java.active(EntityType.ITEM_DISPLAY), second.active(EntityType.ITEM_DISPLAY));
            assertTrue(first.active(EntityType.ITEM).isEmpty());

            display.syncViews((viewer, ignored) -> viewer == first.player, (viewer, ignored) -> null);
            assertEquals(List.of(standard), java.active(EntityType.ITEM_DISPLAY));
            assertTrue(first.active(EntityType.ITEM_DISPLAY).isEmpty());
            assertTrue(second.active(EntityType.ITEM_DISPLAY).isEmpty());
            assertPair(first, 1);
            assertPair(second, 0);
            int unchanged = first.packets.size();
            display.syncViews((viewer, ignored) -> viewer == first.player, (viewer, ignored) -> null);
            assertEquals(unchanged, first.packets.size());

            // 水平は近いまま、高さだけ旧Paperの64ブロック範囲外に移動した場合も撤去。
            first.player.teleport(at.add(0, 65, 0)).join();
            second.player.setInstance(other, at).join();
            display.syncViews((viewer, ignored) -> true, (viewer, ignored) -> null);
            assertTrue(first.active(EntityType.ITEM).isEmpty());
            assertTrue(second.active(EntityType.ITEM).isEmpty());
            first.player.teleport(at).join();
            display.syncViews((viewer, ignored) -> true, (viewer, ignored) -> null);
            assertPair(first, 1);
            display.close();
            assertTrue(first.active(EntityType.ITEM).isEmpty());
            assertTrue(first.tagged(0x415354574d4f444cL).isEmpty());
        } finally {
            java.player.remove();
            first.player.remove();
            second.player.remove();
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    @Test public void javaViewerGetsModelOnlyWithPackAndConfirmedStateAndReplacesThePreviousModel() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var viewer = new Viewer("JavaFixture");
        var stone = WaystoneDefinition.capture("広場", "world", "world", new Pos(8, 64, 8), true, 10, null);
        try (var displays = new WaystoneEntities()) {
            WaystoneEntities.loadChunks(List.of(stone), ignored -> world);
            viewer.player.setInstance(world, new Pos(8.5, 64, 11.5)).join();
            displays.replace(List.of(stone), ignored -> world, () -> {});
            var icon = viewer.active(EntityType.ITEM_DISPLAY).getFirst();
            displays.syncViews((p, d) -> null, (p, d) -> false);
            var locked = viewer.active(EntityType.ITEM_DISPLAY).stream().filter(v -> !v.equals(icon)).findFirst().orElseThrow();
            assertEquals(new Pos(8.5, 64.5, 8.5), locked.position());
            displays.syncViews((p, d) -> null, (p, d) -> true);
            assertEquals(2, viewer.active(EntityType.ITEM_DISPLAY).size());
            assertFalse(viewer.active(EntityType.ITEM_DISPLAY).contains(locked));
            displays.syncViews((p, d) -> null, (p, d) -> null);
            assertEquals(List.of(icon), viewer.active(EntityType.ITEM_DISPLAY));
            assertEquals(List.of("astralrecord:world/waystone_locked"), selector(false));
            assertEquals(List.of("astralrecord:world/waystone_unlocked"), selector(true));
        } finally {
            viewer.player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static List<String> selector(boolean unlocked) {
        return JavaWaystoneModel.item(unlocked).get(net.minestom.server.component.DataComponents.CUSTOM_MODEL_DATA).strings();
    }

    private static void assertPair(Viewer viewer, int style) {
        var marker = viewer.tagged(0x415354574d4f444cL).getFirst();
        var fallback = viewer.tagged(0x4153545746414c4cL).getFirst();
        assertEquals(1, viewer.tagged(0x415354574d4f444cL).size());
        assertEquals(1, viewer.tagged(0x4153545746414c4cL).size());
        assertEquals(EntityType.TEXT_DISPLAY, marker.type());
        assertEquals(EntityType.ITEM, fallback.type());
        assertEquals(new Pos(8.5, 64, 8.5), marker.position());
        assertEquals(marker.position().add(0, .55, 0), fallback.position());
        assertEquals(((long) style << 32) | Integer.toUnsignedLong(marker.entityId()), marker.uuid().getLeastSignificantBits());
        assertEquals(((long) style << 32) | Integer.toUnsignedLong(fallback.entityId()), fallback.uuid().getLeastSignificantBits());
    }

    private static final class Viewer extends PlayerConnection {
        private final Player player;
        private final List<SendablePacket> packets = new ArrayList<>();

        Viewer(String name) {
            player = new Player(this, new GameProfile(UUID.randomUUID(), name));
            setPlayer(player);
            setClientState(ConnectionState.PLAY);
            setServerState(ConnectionState.PLAY);
        }

        @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }

        List<SpawnEntityPacket> active(EntityType type) {
            return live().values().stream().filter(packet -> packet.type() == type).toList();
        }

        List<SpawnEntityPacket> tagged(long msb) {
            return live().values().stream().filter(packet -> packet.uuid().getMostSignificantBits() == msb).toList();
        }

        private Map<Integer, SpawnEntityPacket> live() {
            Map<Integer, SpawnEntityPacket> live = new HashMap<>();
            for (var wire : packets) {
                var packet = SendablePacket.extractServerPacket(ConnectionState.PLAY, wire);
                if (packet instanceof SpawnEntityPacket spawn) live.put(spawn.entityId(), spawn);
                if (packet instanceof DestroyEntitiesPacket gone) gone.entityIds().forEach(live::remove);
            }
            return live;
        }
    }
}
