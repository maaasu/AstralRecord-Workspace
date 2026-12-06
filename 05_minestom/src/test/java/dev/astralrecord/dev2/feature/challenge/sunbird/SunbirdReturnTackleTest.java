package dev.astralrecord.dev2.feature.challenge.sunbird;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SunbirdReturnTackleTest {
    private final SunbirdCastQueue.Scope scope = new SunbirdCastQueue.Scope(UUID.randomUUID(), 222);
    private final Vec home = new Vec(0, 64, 0);
    private final Vec outside = home.add(20, 0, 0);

    @Test public void outsideBossAimsInsideCapsDestinationAndRetainsTheStrikeAfterTargetLeaves() {
        var queue = new SunbirdCastQueue(scope, home, 0, new Random(2), ignored -> true);
        var unsafe = new SunbirdCastQueue.Target(scope.instance(), home.add(19, 0, 0));
        var safe = new SunbirdCastQueue.Target(scope.instance(), home.add(14, 2, 0));
        var other = new SunbirdCastQueue.Target(UUID.randomUUID(), home.add(18, 3, 0));
        var event = queue.pulse(input(0, outside, 100, true, List.of(unsafe, safe, other))).getFirst();
        var tackle = ((SunbirdCastQueue.Event.TackleWarning)event).tackle();
        assertEquals(new Vec(9, 67, 0), tackle.destination());
        assertEquals(10, tackle.impactAt());
        assertEquals(11, tackle.shape().extent(), 0);
        assertTrue(tackle.shape().hits(outside, tackle.facing(), new Vec(12, 100, 1.5)));
        assertFalse(tackle.shape().hits(outside, tackle.facing(), new Vec(12, 100, 1.51)));
        assertTrue(queue.pulse(input(5, outside, 100, true, List.of())).isEmpty());
        assertEquals(List.of(new SunbirdCastQueue.Event.TackleImpact(tackle)),
                queue.pulse(input(10, outside, 100, true, List.of())));
        assertNull(queue.pendingTackle());
    }

    @Test public void ordinaryWarningCanCoexistButMeteorClearsBoth() {
        var queue = new SunbirdCastQueue(scope, home, 0, new Random(2), ignored -> true);
        var target = new SunbirdCastQueue.Target(scope.instance(), home.add(5, 0, 0));
        var victims = List.of(target);
        queue.pulse(input(40, home, 100, true, victims));
        queue.pulse(input(100, home, 100, true, victims));
        var flare = queue.pending();
        assertEquals(SunbirdCadence.Attack.SOLAR_FLARE, flare.attack());
        var warning = (SunbirdCastQueue.Event.TackleWarning)queue.pulse(input(105, outside, 100, true, victims)).getFirst();
        assertSame(flare, queue.pending());
        assertSame(warning.tackle(), queue.pendingTackle());
        var transition = queue.pulse(input(110, outside, 30, true, victims));
        assertEquals(List.of(new SunbirdCastQueue.Event.Cancel(flare),
                new SunbirdCastQueue.Event.TackleCancel(warning.tackle()),
                new SunbirdCastQueue.Event.MeteorCharge(home.add(0, 5, 0), 210)), transition);
        assertNull(queue.pendingTackle());
        assertNull(queue.pending());
    }

    @Test public void frozenBossCancelsRatherThanLateStrikingOrReusingTheOldDestination() {
        var queue = new SunbirdCastQueue(scope, home, 0, new Random(2), ignored -> true);
        var target = new SunbirdCastQueue.Target(scope.instance(), home.add(10, 0, 0));
        var warning = (SunbirdCastQueue.Event.TackleWarning)queue.pulse(input(0, outside, 100, true, List.of(target))).getFirst();
        assertEquals(List.of(new SunbirdCastQueue.Event.TackleCancel(warning.tackle())),
                queue.pulse(input(5, outside, 100, false, List.of(target))));
        assertTrue(queue.pulse(input(10, outside, 100, false, List.of(target))).isEmpty());
        assertTrue(queue.close().isEmpty());
    }

    private SunbirdCastQueue.Input input(long tick, Vec boss, double hp, boolean ai, List<SunbirdCastQueue.Target> targets) {
        return new SunbirdCastQueue.Input(scope, tick, boss, new Vec(0, 0, 1), targets, hp, 100, true, ai, false);
    }
}
