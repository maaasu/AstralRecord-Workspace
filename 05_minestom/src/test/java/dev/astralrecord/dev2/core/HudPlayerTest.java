package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.MinecraftServer;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class HudPlayerTest {
    @Test
    public void distinguishesAnUnmeasuredPingFromAZeroMillisecondMeasurement() {
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            public void sendPacket(SendablePacket packet) {}
            public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new HudPlayer(connection, new GameProfile(UUID.randomUUID(), "LatencyFixture"));

        assertEquals(-1, player.measuredLatency());
        CompletableFuture.runAsync(() -> player.refreshLatency(0)).join();
        assertEquals(0, player.measuredLatency());
        player.refreshLatency(42);
        assertEquals(42, player.measuredLatency());
    }
}
