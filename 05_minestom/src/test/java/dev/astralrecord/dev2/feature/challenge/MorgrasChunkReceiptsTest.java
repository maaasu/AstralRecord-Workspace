package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.player.PlayerChunkLoadEvent;
import net.minestom.server.event.player.PlayerChunkUnloadEvent;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class MorgrasChunkReceiptsTest {
    @Test public void loadedTerrainIsNotEvidenceAndEveryServerResendCreatesANewRevision() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        UUID account = UUID.randomUUID();
        var player = player(account,"RitualReady");
        var reconnect = player(account,"RitualFresh");
        var at = new Pos(34,64,-18);
        try (var receipts = new MorgrasChunkReceipts()) {
            world.loadChunk(at).join();
            player.setInstance(world,at).join();
            // Register after initial paths: a locally loaded chunk cannot produce a receipt.
            receipts.start();
            assertEquals(0,receipts.revision(player,world,2,-2));
            EventDispatcher.call(new PlayerChunkLoadEvent(player, 2, -2));
            long first = receipts.revision(player,world,2,-2);
            assertTrue(first > 0);
            EventDispatcher.call(new PlayerChunkLoadEvent(player, 2, -2));
            long resent = receipts.revision(player,world,2,-2);
            assertTrue(resent > first);
            assertEquals(0,receipts.revision(player,other,2,-2));
            assertEquals(0,receipts.revision(reconnect,world,2,-2));
            EventDispatcher.call(new PlayerChunkUnloadEvent(player, 2, -2));
            assertEquals(0,receipts.revision(player,world,2,-2));
        } finally {
            player.remove();
            reconnect.remove();
            manager.unregisterInstance(other);
            manager.unregisterInstance(world);
        }
    }
    private static Player player(UUID id,String name) {
        var conn = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        var player = new Player(conn,new GameProfile(id,name));
        conn.setPlayer(player);
        conn.setServerState(ConnectionState.PLAY);
        conn.setClientState(ConnectionState.PLAY);
        return player;
    }
}
