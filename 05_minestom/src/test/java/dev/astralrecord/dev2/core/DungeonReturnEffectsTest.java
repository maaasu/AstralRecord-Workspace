package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.State;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.particle.Particle;
import org.junit.Test;

public class DungeonReturnEffectsTest {
    @Test public void usesOldPortalAppearanceAndStopsAfterClosure() {
        var packet = DungeonReturnEffects.packetAt(new Pos(8, 62, 8));
        assertEquals(8, packet.x(), 0);
        assertEquals(63, packet.y(), 0);
        assertEquals(8, packet.z(), 0);
        assertEquals(Particle.PORTAL, packet.particle());
        assertEquals(.42f, packet.offsetX(), 0);
        assertEquals(.78f, packet.offsetY(), 0);
        assertEquals(.10f, packet.offsetZ(), 0);
        assertEquals(8, packet.particleCount());
        assertEquals(.08f, packet.maxSpeedX(), .00001f);
        assertEquals(10, DungeonReturnEffects.INTERVAL_TICKS);
        assertTrue(DungeonReturnEffects.isVisible(State.COUNTDOWN));
        assertTrue(DungeonReturnEffects.isVisible(State.RUNNING));
        assertTrue(DungeonReturnEffects.isVisible(State.RESULT));
        assertFalse(DungeonReturnEffects.isVisible(State.CLOSING));
    }

    @Test public void doesNotSendToOtherArenaOrBeyondOldViewRange() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var arena = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        var gate = new Pos(0, 62, 0);
        try {
            assertTrue(DungeonReturnEffects.isNearby(arena, arena, gate.add(64, 1, 0), gate));
            assertFalse(DungeonReturnEffects.isNearby(arena, arena, gate.add(64.01, 1, 0), gate));
            assertFalse(DungeonReturnEffects.isNearby(other, arena, gate, gate));
        } finally {
            manager.unregisterInstance(arena);
            manager.unregisterInstance(other);
        }
    }
}
