package dev.astralrecord.dev2.feature.teleporter;

import static org.junit.Assert.*;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class WaystoneEntitiesTest {
    @Test
    public void stagedReloadRollsBackAndTheLiveHitboxRequiresReachAndLineOfSight() {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "fixture"));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var stone = WaystoneDefinition.capture("広場", "world", "world", new Pos(8, 64, 8), true, 10, null);
        var next = WaystoneDefinition.capture("街道", "world", "world", new Pos(8, 64, 7), false, 0, null);
        try (var display = new WaystoneEntities()) {
            WaystoneEntities.loadChunks(List.of(stone), ignored -> world);
            player.setInstance(world, new Pos(8.5, 64, 11.5, 180, 14)).join();
            display.replace(List.of(stone), ignored -> world, () -> {});
            var hitbox = world.getEntities().stream().filter(entity -> entity.getEntityType() == EntityType.INTERACTION)
                    .findFirst().orElseThrow();
            assertEquals(stone, display.forEntity(hitbox));
            assertTrue(display.reaches(player, stone, true));
            world.setBlock(8, 65, 10, Block.STONE);
            assertFalse(display.reaches(player, stone, true));
            world.setBlock(8, 65, 10, Block.AIR);
            assertThrows(IllegalStateException.class,
                    () -> display.replace(List.of(next), ignored -> world, () -> {
                        throw new IllegalStateException("別の配置の公開失敗");
                    }));
            assertEquals(stone, display.forEntity(hitbox));
            assertFalse(hitbox.isRemoved());
            assertEquals(3, world.getEntities().stream().filter(entity -> entity != player).count());

            display.replace(List.of(next), ignored -> world, () -> {});
            assertNull(display.forEntity(hitbox));
            assertTrue(hitbox.isRemoved());
            assertEquals(3, world.getEntities().stream().filter(entity -> entity != player).count());
        } finally {
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
        assertTrue(world.getEntities().stream().allMatch(Entity::isRemoved));
    }
}
