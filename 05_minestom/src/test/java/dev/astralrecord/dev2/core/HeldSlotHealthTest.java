package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.player.PlayerChangeHeldSlotEvent;
import net.minestom.server.listener.PlayerHeldListener;
import net.minestom.server.network.packet.client.play.ClientHeldItemChangePacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class HeldSlotHealthTest {
    private final PlayerSessions sessions = new PlayerSessions();
    private Player player;
    private PlayerSessions.Session session;

    @Before
    public void readyCharacter() {
        MinecraftServer.init();
        GameEvents.heldSlots(sessions);
        player = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(UUID.randomUUID(), "fixture")) {
            @Override public void setView(float yaw, float pitch) {}
        };
        session = sessions.begin(player);
        session.joining = false;
        session.character = character(new CharacterHealth(145d, Map.of(1, 160d, 2, 175d)));
        session.character.health().apply(player, true);
    }

    @After
    public void closeSession() {
        if (player != null) sessions.remove(player);
        sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
    }

    @Test
    public void appliesTheConfirmedSelectionWithoutHealing() {
        player.setHealth(100f);
        select(1);
        assertEquals(1, player.getHeldSlot());
        assertHealth(145d, 100f);
        tick();
        assertHealth(160d, 100f);

        player.setHealth(160f);
        select(0);
        tick();
        assertHealth(145d, 145f);
    }

    @Test
    public void followsTheSlotSetByLaterEventListeners() {
        MinecraftServer.getGlobalEventHandler().addListener(
                PlayerChangeHeldSlotEvent.class, event -> event.setNewSlot((byte) 2));
        select(0);
        assertEquals(2, player.getHeldSlot());
        tick();
        assertHealth(175d, 145f);
    }

    @Test
    public void skipsACancelledEventEvenIfItsSlotIsSetLater() {
        MinecraftServer.getGlobalEventHandler().addListener(
                PlayerChangeHeldSlotEvent.class, event -> event.setCancelled(true));
        select(1);
        assertEquals(0, player.getHeldSlot());
        player.setHeldItemSlot((byte) 1);
        tick();
        assertHealth(145d, 145f);
    }

    @Test
    public void skipsTheSameSlotAndASelectionThatHasBeenReplaced() {
        player.setHeldItemSlot((byte) 1);
        select(1);
        tick();
        assertHealth(145d, 145f);

        select(2);
        player.setHeldItemSlot((byte) 1);
        tick();
        assertHealth(145d, 145f);
    }

    @Test
    public void ignoresAnEventWhileTransferringOrAfterTheSessionChanges() {
        select(1);
        session.transferring = true;
        tick();
        assertHealth(145d, 145f);

        session.transferring = false;
        select(2);
        sessions.remove(player);
        var replacement = sessions.begin(player);
        replacement.joining = false;
        replacement.character = character(new CharacterHealth(200d, Map.of()));
        replacement.character.health().apply(player, true);
        tick();
        assertHealth(200d, 200f);
    }

    @Test
    public void doesNotOverwriteANewerCharacterProjection() {
        select(2);
        CharacterState updated = character(new CharacterHealth(200d, Map.of(2, 210d)));
        updated.apply(player, false);
        session.character = updated;
        tick();
        assertHealth(210d, 145f);
    }

    @Test
    public void restoresTheSavedSlotBeforeProjectingHealthAfterAConflict() {
        player.setHeldItemSlot((byte) 1);
        session.character.health().apply(player, true);
        player.setHealth(150f);
        player.setHeldItemSlot((byte) 0);

        PlayerProfiles.projectCharacter(player, session.character, false, true);
        assertEquals(2, player.getHeldSlot());
        assertHealth(175d, 150f);
        tick();
        assertHealth(175d, 150f);
    }

    private CharacterState character(CharacterHealth health) {
        return new CharacterState(player.getUuid(), UUID.fromString("00000000-0000-0000-0000-000000000001"),
                "fixture", 0, 0, 1, 0, "adventurer", "fixture", 1, 0, 0, 2, 0f, 0f, false,
                Map.of(), List.of(), Map.of(), List.of(), List.of(), health);
    }

    private void select(int slot) {
        PlayerHeldListener.heldListener(new ClientHeldItemChangePacket((short) slot), player);
    }

    private static void tick() {
        MinecraftServer.getSchedulerManager().processTick();
    }

    private void assertHealth(double maximum, float current) {
        assertEquals(maximum, player.getAttributeValue(Attribute.MAX_HEALTH), 0d);
        assertEquals(current, player.getHealth(), 0f);
    }
}
