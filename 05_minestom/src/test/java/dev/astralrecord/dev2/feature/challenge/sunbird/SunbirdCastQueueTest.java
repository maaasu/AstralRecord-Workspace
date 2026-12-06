package dev.astralrecord.dev2.feature.challenge.sunbird;

import static org.junit.Assert.*;
import static dev.astralrecord.dev2.feature.challenge.sunbird.SunbirdCadence.Attack.*;

import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SunbirdCastQueueTest {
    private final SunbirdCastQueue.Scope home = new SunbirdCastQueue.Scope(UUID.randomUUID(), 35);
    private final SunbirdCastQueue.Scope outside = new SunbirdCastQueue.Scope(UUID.randomUUID(), 35);
    private final Vec center = new Vec(8, 72, -20);
    private final Vec primary = center.add(2, 0, 0);
    private final Random random = new Random(8);

    @Test public void scopeAndCancellationProtectOtherInstancesAndNeverRetargetReservedWarning() {
        var queue = new SunbirdCastQueue(home, center, 0, random);
        var outsider = new SunbirdCastQueue.Target(outside.instance(), center);
        var near = new SunbirdCastQueue.Target(home.instance(), primary);
        assertTrue(queue.pulse(input(outside, 40, 100, true, List.of(outsider))).isEmpty());
        assertTrue(queue.pulse(input(home, 40, 100, true, List.of(outsider))).isEmpty());
        var nova = warning(queue.pulse(input(home, 60, 100, true, List.of(near))).getFirst());
        assertEquals(SOLAR_NOVA, nova.attack());
        assertEquals(120, nova.impactAt());
        assertEquals(center, nova.anchor());
        assertEquals(new Vec(1, 0, 0), nova.facing());
        assertTrue(queue.pulse(input(outside, 65, 100, false, List.of())).isEmpty());
        assertSame(nova, queue.pending());
        assertEquals(List.of(new SunbirdCastQueue.Event.Cancel(nova)), queue.pulse(input(home, 65, 100, false, List.of(near))));
        assertNull(queue.pending());
        var flare = warning(queue.pulse(input(home, 120, 100, true, List.of(near))).getFirst());
        assertEquals(SOLAR_FLARE, flare.attack());
        assertEquals(List.of(new SunbirdCastQueue.Event.Impact(flare)), queue.pulse(input(home, 140, 100, true, List.of(near))));
        var strike = warning(queue.pulse(input(home, 180, 100, true, List.of(near))).getFirst());
        assertEquals(SUNSTRIKE, strike.attack());
        assertEquals(primary, strike.anchor());
        var moved = new SunbirdCastQueue.Target(home.instance(), primary.add(4, 0, 0));
        assertEquals(List.of(new SunbirdCastQueue.Event.Impact(strike)), queue.pulse(input(home, 205, 100, true, List.of(moved))));
        assertEquals(primary, strike.anchor());
        assertFalse(strike.hits(moved.position()));
    }

    @Test public void meteorReplacesOldWarningOnceAndKeepsTheSameSafeZoneBehindTheVisual() {
        var queue = new SunbirdCastQueue(home, center, 0, random);
        var near = new SunbirdCastQueue.Target(home.instance(), primary);
        var nova = warning(queue.pulse(input(home, 40, 100, true, List.of(near))).getFirst());
        var start = queue.pulse(input(home, 45, 30, false, List.of()));
        // Freeze cancels the old ordinary warning, never the 30% ultimate.
        assertEquals(List.of(new SunbirdCastQueue.Event.Cancel(nova),
                new SunbirdCastQueue.Event.MeteorCharge(center.add(0, 5, 0), 145)), start);
        assertTrue(queue.meteorInvulnerable());
        assertTrue(queue.pulse(input(home, 140, 30, false, List.of())).isEmpty());
        var meteor = warning(queue.pulse(input(home, 145, 30, false, List.of())).getFirst());
        assertTrue(meteor.meteor());
        assertEquals(225, meteor.impactAt());
        assertFalse(meteor.hits(meteor.safeCenter().add(0, 100, 0)));
        assertTrue(meteor.safeCenter().distance(center) <= SunbirdImpact.maximumMeteorSafeCenterOffset());
        assertTrue(queue.pulse(input(home, 180, 30, false, List.of())).isEmpty());
        assertSame(meteor, queue.pending());
        assertEquals(List.of(new SunbirdCastQueue.Event.Impact(meteor), new SunbirdCastQueue.Event.ReleaseMeteor()),
                queue.pulse(input(home, 225, 30, false, List.of())));
        assertFalse(queue.meteorInvulnerable());
        assertTrue(queue.pulse(input(home, 230, 30, true, List.of(near))).isEmpty());
        assertEquals(SOLAR_BEAM, warning(queue.pulse(input(home, 245, 30, true, List.of(near))).getFirst()).attack());
    }

    @Test public void runClosureIsIdempotentAndReleasesHeldBossEvenBeforeMeteorWarning() {
        var queue = new SunbirdCastQueue(home, center, 0, random);
        assertEquals(List.of(new SunbirdCastQueue.Event.MeteorCharge(center.add(0, 5, 0), 100)),
                queue.pulse(input(home, 0, 10, false, List.of())));
        assertEquals(List.of(new SunbirdCastQueue.Event.ReleaseMeteor()), queue.close());
        assertFalse(queue.meteorInvulnerable());
        assertTrue(queue.close().isEmpty());
        assertTrue(queue.pulse(input(home, 100, 10, true, List.of())).isEmpty());
    }

    private SunbirdCastQueue.Input input(SunbirdCastQueue.Scope scope, long tick, double health, boolean ai,
                                        List<SunbirdCastQueue.Target> targets) {
        return new SunbirdCastQueue.Input(scope, tick, center, new Vec(0, 0, -1), targets, health, 100, true, ai, false);
    }

    private static SunbirdCastQueue.Window warning(SunbirdCastQueue.Event event) {
        return ((SunbirdCastQueue.Event.Warning)event).window();
    }
}
