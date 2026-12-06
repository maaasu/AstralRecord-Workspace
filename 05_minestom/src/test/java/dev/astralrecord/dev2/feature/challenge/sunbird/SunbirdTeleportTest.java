package dev.astralrecord.dev2.feature.challenge.sunbird;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SunbirdTeleportTest {
    @Test public void sixFixedPositionsUseTheLegacyRadiusAndRetryWithoutAdvancingTheIndex() {
        var home = new Vec(12, 80, -4);
        var plan = new SunbirdTeleport(home, 0);
        assertNull(plan.poll(239, true, false, true, ignored -> true));
        assertNull(plan.poll(240, true, true, true, ignored -> true));
        assertNull(plan.poll(255, true, false, true, ignored -> true));
        assertNull(plan.poll(260, true, false, false, ignored -> true));
        assertNull(plan.poll(280, true, false, true, ignored -> false));
        assertNull(plan.poll(300, false, false, true, ignored -> true));
        long first = 305;
        for (int i = 0; i <= 6; i++) {
            var at = plan.poll(first + i * 240L, true, false, true, ignored -> true);
            assertNotNull(at);
            assertEquals(7d, at.distance(home), .00001);
            assertEquals(home.y(), at.y(), 0);
            assertEquals(home.x() + 7 * Math.cos(Math.TAU * (i % 6) / 6), at.x(), .00001);
            assertEquals(home.z() + 7 * Math.sin(Math.TAU * (i % 6) / 6), at.z(), .00001);
        }
    }

    @Test public void successfulTeleportDefersOrdinaryAttackButCannotOverrideMeteor() {
        var home = new Vec(12, 80, -4);
        var scope = new SunbirdCastQueue.Scope(UUID.randomUUID(), 42);
        var target = new SunbirdCastQueue.Target(scope.instance(), home.add(1, 0, 2));
        var queue = new SunbirdCastQueue(scope, home, 0, new Random(1), ignored -> true);
        for (int now = 0; now < 240; now += 5) assertTrue(queue.pulse(input(scope, now, home, 100, List.of())).isEmpty());
        var shifted = queue.pulse(input(scope, 240, home, 100, List.of(target)));
        assertEquals(List.of(new SunbirdCastQueue.Event.Teleport(home, home.add(7, 0, 0))), shifted);
        assertTrue(queue.pulse(input(scope, 255, home.add(7, 0, 0), 100, List.of(target))).isEmpty());
        assertTrue(queue.pulse(input(scope, 260, home.add(7, 0, 0), 100, List.of(target))).getFirst()
                instanceof SunbirdCastQueue.Event.Warning);
        var phase = new SunbirdCastQueue(scope, home, 0, new Random(1), ignored -> true);
        assertEquals(List.of(new SunbirdCastQueue.Event.MeteorCharge(home.add(0, 5, 0), 340)),
                phase.pulse(input(scope, 240, home, 30, List.of(target))));
    }

    private static SunbirdCastQueue.Input input(SunbirdCastQueue.Scope scope, long tick, Vec boss, double hp,
                                                 List<SunbirdCastQueue.Target> targets) {
        return new SunbirdCastQueue.Input(scope, tick, boss, new Vec(1, 0, 0), targets, hp, 100, true, true, false);
    }
}
