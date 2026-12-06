package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.player.PlayerChunkLoadEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class MorgrasRefugeFloorTest {
    @Test public void paintsOnlyChunksSentToTheViewerAndRestartsAfterResendWithoutChangingTerrain() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var conn = new PlayerConnection() {
            final ArrayList<BlockChangePacket> changes = new ArrayList<>();
            @Override public void sendPacket(SendablePacket p) {
                if (p instanceof BlockChangePacket change) changes.add(change);
            }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        var viewer = new Player(conn,new GameProfile(UUID.randomUUID(),"RefugePlayer")) {
            @Override public void sendPackets(Collection<? extends SendablePacket> items) { items.forEach(this::sendPacket); }
        };
        conn.setPlayer(viewer);
        conn.setServerState(ConnectionState.PLAY);
        conn.setClientState(ConnectionState.PLAY);
        var a = new MorgrasRefugeExposure.Tile(15,63,8);
        var b = new MorgrasRefugeExposure.Tile(16,63,8);
        try (var receipts = new MorgrasChunkReceipts()) {
            world.loadChunk(0,0).join();
            world.loadChunk(1,0).join();
            world.setBlock(a.x(),a.y(),a.z(),Block.STONE);
            world.setBlock(b.x(),b.y(),b.z(),Block.DEEPSLATE);
            viewer.setInstance(world,new Pos(12,64,8)).join();
            receipts.start();
            try (var floor = new MorgrasRefugeFloor(world,receipts,Set.of(a,b),List.of(viewer),0)) {
                EventDispatcher.call(new PlayerChunkLoadEvent(viewer,0,0));
                conn.changes.clear();
                floor.sync(List.of(viewer),0);
                assertEquals(1,conn.changes.size());
                assertEquals(Block.SEA_LANTERN.stateId(),conn.changes.getFirst().blockStateId());
                assertFalse(floor.canHit(viewer,50,t->true));
                EventDispatcher.call(new PlayerChunkLoadEvent(viewer,1,0));
                floor.sync(List.of(viewer),5);
                assertFalse(floor.canHit(viewer,44,t->true));
                assertTrue(floor.canHit(viewer,45,t->true));
                EventDispatcher.call(new PlayerChunkLoadEvent(viewer,1,0));
                assertFalse(floor.canHit(viewer,46,t->true));
                floor.sync(List.of(viewer),46);
                assertFalse(floor.canHit(viewer,85,t->true));
                assertTrue(floor.canHit(viewer,86,t->true));
                assertFalse(floor.canHit(viewer,86,t->!t.equals(a)));
                assertEquals(Block.STONE, world.getBlock(a.x(),a.y(),a.z()));
                assertEquals(Block.DEEPSLATE, world.getBlock(b.x(),b.y(),b.z()));
                conn.changes.clear();
            }
            assertEquals(Set.of((int)Block.STONE.stateId(),(int)Block.DEEPSLATE.stateId()), conn.changes.stream()
                    .map(BlockChangePacket::blockStateId).collect(java.util.stream.Collectors.toSet()));
        } finally {
            viewer.remove();
            manager.unregisterInstance(world);
        }
    }
}
