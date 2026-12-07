package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.challenge.ChallengeType;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ClearTitlesPacket;
import net.minestom.server.network.packet.server.play.SetTitleTextPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class FieldAfkTest {
    private static final Pos ORIGIN = new Pos(4, 70, 4);
    private static final long FIVE_MINUTES = 300_000;

    private final List<InstanceContainer> worlds = new ArrayList<>();
    private final List<SendablePacket> packets = new ArrayList<>();
    private long now;
    private final FieldAfk afk = new FieldAfk(() -> now);
    private Player player;

    @Before
    public void join() {
        MinecraftServer.init();
        GameEvents.fieldCombat(afk);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        player = new Player(connection, new GameProfile(UUID.randomUUID(), "fixture"));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(world(), ORIGIN).join();
    }

    @After
    public void leave() {
        player.remove();
        worlds.forEach(MinecraftServer.getInstanceManager()::unregisterInstance);
    }

    @Test
    public void becomesAfkAtFiveMinutesAndOnlyAnAccumulatedBlockOfInputMovementClearsIt() {
        now = FIVE_MINUTES - 1;
        assertFalse(afk.isAfk(player));
        now++;
        assertTrue(afk.isAfk(player));
        player.refreshInput(true, false, false, false, false, false, false);
        move(ORIGIN.add(.5, 0, 0));
        assertTrue(afk.isAfk(player));
        move(ORIGIN.add(1, 0, 0));
        assertFalse(afk.isAfk(player));
        now += FIVE_MINUTES;
        assertTrue(afk.isAfk(player));
    }

    @Test
    public void resetsTheAnchorForTeleportsAndMovementWithoutDirectionalInput() {
        now = FIVE_MINUTES;
        player.refreshInput(true, false, false, false, false, false, false);
        var destination = ORIGIN.add(5, 0, 0);
        player.teleport(destination).join();
        assertTrue(afk.isAfk(player));
        move(destination.add(.5, 0, 0));
        assertTrue(afk.isAfk(player));

        player.refreshInput(false, false, false, false, true, false, false);
        var pushed = destination.add(3, 0, 0);
        move(pushed);
        assertTrue(afk.isAfk(player));
        player.refreshInput(false, false, true, false, false, false, false);
        move(pushed.add(.5, 0, 0));
        assertTrue(afk.isAfk(player));
        move(pushed.add(1, 0, 0));
        assertFalse(afk.isAfk(player));
    }

    @Test
    public void resetsOnJoinKeepsInactivityAcrossWorldChangesAndRemovesTheStateOnDisconnect() {
        now = FIVE_MINUTES;
        assertTrue(afk.isAfk(player));
        EventDispatcher.call(new PlayerSpawnEvent(player, player.getInstance(), true));
        assertFalse(afk.isAfk(player));
        now += FIVE_MINUTES;
        assertTrue(afk.isAfk(player));
        player.setInstance(world(), ORIGIN).join();
        assertTrue(afk.isAfk(player));
        player.refreshInput(true, false, false, false, false, false, false);
        move(ORIGIN.add(1, 0, 0));
        assertFalse(afk.isAfk(player));
        now += FIVE_MINUTES;
        assertTrue(afk.isAfk(player));
        EventDispatcher.call(new PlayerDisconnectEvent(player));
        assertFalse(afk.isAfk(player));
    }

    @Test
    public void onlyDungeonClearRewardsRequireActivityAndMovementRestoresEligibility() {
        var rewards = new ChallengeRewards(null, null, null, afk);
        assertTrue(rewards.activeRecipient(ChallengeType.DUNGEON, player));
        now = FIVE_MINUTES;
        assertFalse(rewards.activeRecipient(ChallengeType.DUNGEON, player));
        assertTrue(rewards.activeRecipient(ChallengeType.BOSS, player));
        player.refreshInput(true, false, false, false, false, false, false);
        move(ORIGIN.add(1, 0, 0));
        assertTrue(rewards.activeRecipient(ChallengeType.DUNGEON, player));
    }

    @Test
    public void showsOnePrivateTitlePerAfkPeriodWithoutClearingOtherTitlesOnMovement() throws Exception {
        var messages = MessageCatalog.load(Path.of("."), "", "P_7120");
        packets.clear();
        now = FIVE_MINUTES - 1;
        afk.showNotice(player, "ja", messages);
        assertTrue(packets.isEmpty());
        now++;
        afk.showNotice(player, null, messages);
        assertTrue(packets.isEmpty());
        afk.showNotice(player, "ja", messages);
        afk.showNotice(player, "ja", messages);
        var titles = packets.stream().filter(SetTitleTextPacket.class::isInstance)
                .map(SetTitleTextPacket.class::cast).toList();
        assertEquals(1, titles.size());
        assertEquals("AFK状態", PlainTextComponentSerializer.plainText().serialize(titles.getFirst().title()));

        player.refreshInput(true, false, false, false, false, false, false);
        move(ORIGIN.add(1, 0, 0));
        afk.showNotice(player, "ja", messages);
        assertFalse(packets.stream().anyMatch(ClearTitlesPacket.class::isInstance));
        now += FIVE_MINUTES;
        afk.showNotice(player, "ja", messages);
        assertEquals(2, packets.stream().filter(SetTitleTextPacket.class::isInstance).count());
    }

    private void move(Pos destination) {
        EventDispatcher.call(new PlayerMoveEvent(player, destination, true));
    }

    private InstanceContainer world() {
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        worlds.add(world);
        world.loadChunk(ORIGIN).join();
        return world;
    }
}
