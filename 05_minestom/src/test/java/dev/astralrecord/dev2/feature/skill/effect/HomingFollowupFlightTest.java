package dev.astralrecord.dev2.feature.skill.effect;

import java.util.ArrayList;
import java.util.List;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;
import static org.junit.Assert.*;

public final class HomingFollowupFlightTest {
    private static final class Probe implements HomingFollowupFlight.Hooks {
        Vec target = new Vec(9, 0, 0);
        boolean visible = true;
        final List<Vec> points = new ArrayList<>();
        int impacts;
        double multiplier;
        @Override public Vec authorizedTarget(double range) {
            assertEquals(30, range, 0);
            return target;
        }
        @Override public boolean visible(Vec from, Vec to) {
            assertEquals(points.isEmpty() ? Vec.ZERO : points.getLast(), from);
            return visible;
        }
        @Override public void trail(Vec from, Vec to) { points.add(to); }
        @Override public void impact(double amount, Vec point) { impacts++; multiplier = amount; }
    }

    @Test public void homesInOnOriginalMovingTargetAndHitsOnceAtFinalFrame() {
        var probe = new Probe();
        var flight = new HomingFollowupFlight(Vec.ZERO, 30, 1.2, 3);
        assertTrue(flight.step(probe));
        probe.target = new Vec(12, 0, 0);
        assertTrue(flight.step(probe));
        assertEquals(0, probe.impacts);
        assertFalse(flight.step(probe));
        assertFalse(flight.step(probe));
        assertEquals(List.of(new Vec(3, 0, 0), new Vec(8, 0, 0), new Vec(12, 0, 0)), probe.points);
        assertEquals(1, probe.impacts);
        assertEquals(1.2, probe.multiplier, 0);
    }

    @Test public void invalidAuthorizationOrOcclusionCancelsPermanently() {
        for (boolean occluded : List.of(false, true)) {
            var probe = new Probe();
            var flight = new HomingFollowupFlight(Vec.ZERO, 30, 1.2, 3);
            assertTrue(flight.step(probe));
            if (occluded) probe.visible = false;
            else probe.target = null;
            assertFalse(flight.step(probe));
            probe.visible = true;
            probe.target = new Vec(9, 0, 0);
            assertFalse(flight.step(probe));
            assertEquals(1, probe.points.size());
            assertEquals(0, probe.impacts);
        }
    }
}
