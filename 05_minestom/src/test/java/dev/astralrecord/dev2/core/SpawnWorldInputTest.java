package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerInputEvent;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class SpawnWorldInputTest {
    @Test public void worldMenuInputOnlyTriggersOnTheActualShiftPressEdge() {
        MinecraftServer.init();
        Player player = player("SpawnInputA");
        player.inputs().refresh(false, false, false, false, false, true, false);
        assertTrue(input(player, false, false).hasPressedShiftKey());

        player.inputs().refresh(true, false, false, false, false, true, false);
        assertFalse(input(player, false, true).hasPressedShiftKey());

        player.inputs().refresh(true, false, false, false, false, false, false);
        assertFalse(input(player, true, true).hasPressedShiftKey());

        player.inputs().refresh(true, false, false, false, false, true, false);
        assertTrue(input(player, true, false).hasPressedShiftKey());
    }

    private static PlayerInputEvent input(Player player, boolean previousForward, boolean previousShift) {
        return new PlayerInputEvent(player, previousForward, false, false, false, false, previousShift, false);
    }

    private static Player player(String name) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        return new Player(connection, new GameProfile(UUID.randomUUID(), name));
    }
}
