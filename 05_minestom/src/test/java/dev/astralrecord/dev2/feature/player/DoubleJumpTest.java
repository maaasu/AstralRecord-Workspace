package dev.astralrecord.dev2.feature.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.listener.PlayerInputListener;
import net.minestom.server.listener.PlayerPositionListener;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.play.ClientInputPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerPositionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerPositionStatusPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.EntityVelocityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class DoubleJumpTest {
    private static final Pos GROUND = new Pos(8.5, 70, 8.5);
    private static final Pos AIR = GROUND.add(0, 0.8, 0);
    private final List<EntityVelocityPacket> boosts = new ArrayList<>();
    private InstanceContainer world;
    private Player player;
    private long tick;
    private boolean playing = true;
    private boolean movementBlocked;

    @Before
    public void join() {
        MinecraftServer.init();
        new DoubleJump(ignored -> playing, ignored -> movementBlocked)
                .register(MinecraftServer.getGlobalEventHandler());
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).join();
        world.setBlock(GROUND.sub(0, 1, 0), Block.STONE);

        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof EntityVelocityPacket velocity) boosts.add(velocity);
            }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        player = new Player(connection, new GameProfile(UUID.randomUUID(), "AirJumpFixture")) {
            @Override public long getAliveTicks() { return tick; }
        };
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(world, GROUND).join();
        player.setGameMode(GameMode.ADVENTURE);
        player.refreshReceivedTeleportId(player.getLastSentTeleportId());
        player.refreshOnGround(true);
        boosts.clear();
    }

    @After
    public void leave() {
        if (player != null) player.remove();
        if (world != null) MinecraftServer.getInstanceManager().unregisterInstance(world);
    }

    @Test
    public void pressReleaseAndPressProducesOneBoostPerTakeoff() {
        jump(true);
        move(AIR, false);
        tick = 3;
        tap();
        assertTrue(boosts.isEmpty());

        tick = 4;
        jump(true);
        assertTrue(boosts.isEmpty());
        tap();
        tap();
        assertEquals(1, boosts.size());
        assertEquals(0.55, boosts.getFirst().velocity().y(), 0.0001);
        assertEquals(0.30, boosts.getFirst().velocity().z(), 0.0001);

        move(GROUND, true);
        jump(false);
        jump(true);
        move(AIR, false);
        tick = 8;
        tap();
        assertEquals(2, boosts.size());
    }

    @Test
    public void walkingOffAPlatformKeepsOneJump() {
        move(GROUND.add(1, -0.1, 0), false);
        jump(true);
        tap();
        assertEquals(1, boosts.size());
    }

    @Test
    public void statusOnlyLandingClearsThePreviousTakeoff() {
        Pos landed = GROUND.add(0, 1, 0);
        jump(true);
        move(landed, false);
        world.setBlock(GROUND, Block.STONE);
        PlayerPositionListener.playerPacketListener(new ClientPlayerPositionStatusPacket(true, false), player);
        EventDispatcher.call(new PlayerTickEvent(player));

        world.setBlock(GROUND, Block.AIR);
        PlayerPositionListener.playerPacketListener(new ClientPlayerPositionStatusPacket(false, false), player);
        tick = 5;
        tap();
        assertTrue(boosts.isEmpty());
    }

    @Test
    public void blockedMovementAndReloadDoNotTurnHeldInputIntoAnotherJump() {
        jump(true);
        move(AIR, false);
        tick = 5;
        movementBlocked = true;
        tap();
        movementBlocked = false;
        jump(true);
        assertTrue(boosts.isEmpty());

        DoubleJump.reset(player);
        playing = false;
        jump(false);
        playing = true;
        jump(true);
        assertTrue(boosts.isEmpty());
    }

    @Test
    public void teleportAndWaterPreventAnArmedJump() {
        jump(true);
        move(AIR, false);
        player.teleport(AIR.add(2, 1, 0)).join();
        player.refreshReceivedTeleportId(player.getLastSentTeleportId());
        tick = 5;
        tap();
        assertTrue(boosts.isEmpty());

        move(GROUND, true);
        jump(false);
        jump(true);
        move(AIR.add(0, 1, 0), false);
        world.setBlock(player.getPosition(), Block.WATER);
        tick = 10;
        tap();
        assertTrue(boosts.isEmpty());
    }

    private void move(Pos destination, boolean grounded) {
        PlayerPositionListener.playerPositionListener(new ClientPlayerPositionPacket(destination, grounded, false), player);
        assertEquals(destination, player.getPosition());
    }

    private void jump(boolean pressed) {
        PlayerInputListener.listener(new ClientInputPacket(false, false, false, false, pressed, false, false), player);
    }

    private void tap() {
        jump(false);
        jump(true);
    }
}
