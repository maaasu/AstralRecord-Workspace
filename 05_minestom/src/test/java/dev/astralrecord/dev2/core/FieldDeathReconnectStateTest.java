package dev.astralrecord.dev2.core;

import java.util.Optional;
import java.util.UUID;
import net.minestom.server.coordinate.Pos;
import org.junit.Test;
import static org.junit.Assert.*;

public class FieldDeathReconnectStateTest {
    private final UUID player = UUID.randomUUID();
    private final UUID account = UUID.randomUUID();
    private final UUID world = UUID.randomUUID();

    @Test public void onlyTheSameCharacterCanClaimTheOriginalLocationAndRemainingTimeOnce() {
        var reconnect = new FieldDeathReconnectState();
        var death = new FieldDeathReconnectState.Detached(world, new Pos(4, 65, 7, 50, 15), 10);
        reconnect.remember(player, account, death, 1);
        assertTrue(reconnect.find(player, UUID.randomUUID(), 3).isEmpty());
        assertTrue(reconnect.find(UUID.randomUUID(), account, 4).isEmpty());
        assertEquals(Optional.of(death), reconnect.find(player, account, 6));
        assertEquals(Optional.of(death), reconnect.find(player, account, 7)); // a cancelled load did not claim it
        assertFalse(reconnect.claim(player, UUID.randomUUID(), death, 8));
        assertTrue(reconnect.claim(player, account, death, 8));
        assertFalse(reconnect.claim(player, account, death, 9));
        assertTrue(reconnect.find(player, account, 9).isEmpty());
    }

    @Test public void expiredOrOlderDisconnectCannotResetTheCountdown() {
        var reconnect = new FieldDeathReconnectState();
        var old = new FieldDeathReconnectState.Detached(world, Pos.ZERO, 7);
        var recent = new FieldDeathReconnectState.Detached(world, new Pos(3, 0, 0), 10);
        reconnect.remember(player, account, recent, 1);
        reconnect.remember(player, account, old, 2);
        reconnect.purge(8);
        assertEquals(Optional.of(recent), reconnect.find(player, account, 8));
        assertFalse(reconnect.claim(player, account, old, 8));

        reconnect.remember(player, account, recent, 9);
        assertTrue(reconnect.find(player, account, 10).isEmpty());
        reconnect.remember(player, account, old, 10);
        assertTrue(reconnect.find(player, account, 11).isEmpty());
    }
}
