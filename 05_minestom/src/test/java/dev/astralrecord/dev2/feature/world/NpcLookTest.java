package dev.astralrecord.dev2.feature.world;

import com.google.gson.JsonPrimitive;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;
import static org.junit.Assert.*;

public class NpcLookTest {
    @Test public void usesPaperStationaryDefaultWithoutOverridingWanderOrPatrol() {
        assertTrue(NpcLook.stationary(null));
        assertTrue(NpcLook.stationary(new JsonPrimitive("Stationary")));
        assertFalse(NpcLook.stationary(new JsonPrimitive("WANDER")));
        assertFalse(NpcLook.stationary(new JsonPrimitive("PATROL")));
    }

    @Test public void turnsTowardsThePlayerEyesWithoutMovingTheNpc() {
        var origin = new Pos(0, 64, 0, 0, 0);
        var facing = NpcLook.aim(origin, 1.6, new Pos(5, 66, 0));
        assertTrue(origin.samePoint(facing));
        assertEquals(-90f, facing.yaw(), .001f);
        assertTrue(facing.pitch() < 0);
        assertEquals(origin, NpcLook.aim(origin, 1.6, origin.add(0, 1.6, 0)));
    }

    @Test public void onlyTurnsHeadForNearbyVisiblePlayersAndHoldsItWhenNoTargetRemains() {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).join();
        world.enableAutoChunkLoad(false);
        var npc = new LivingEntity(EntityType.MANNEQUIN);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "viewer")) {
            @Override public boolean isOnline() { return true; }
        };
        try {
            npc.setInstance(world, new Pos(.5, 0, .5, 20, 0)).join();
            player.setInstance(world, new Pos(10.5, 0, .5)).join();
            npc.addViewer(player);
            NpcLook.update(npc, ignored -> true);
            assertEquals(20f, npc.getHeadRotation(), .001f);

            player.teleport(new Pos(3.5, 0, .5)).join();
            world.setBlock(2, 1, 0, Block.STONE);
            NpcLook.update(npc, ignored -> true);
            assertEquals(20f, npc.getHeadRotation(), .001f);

            world.setBlock(2, 1, 0, Block.AIR);
            NpcLook.update(npc, ignored -> false);
            assertEquals(20f, npc.getHeadRotation(), .001f);
            NpcLook.update(npc, ignored -> true);
            assertEquals(-90f, npc.getHeadRotation(), .001f);
            assertEquals(20f, npc.getPosition().yaw(), .001f);

            player.teleport(new Pos(10.5, 0, .5)).join();
            NpcLook.update(npc, ignored -> true);
            assertEquals(-90f, npc.getHeadRotation(), .001f);
        } finally {
            player.remove();
            npc.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }
}
