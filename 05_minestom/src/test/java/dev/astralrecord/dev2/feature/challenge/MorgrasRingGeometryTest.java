package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class MorgrasRingGeometryTest {
    @Test public void briarKeepsASafeCenterAndSelectsTheLargestEscapableRing() {
        var seen = new ArrayList<Double>();
        var ring = MorgrasRingGeometry.largestEscapable(MorgrasRingGeometry.Kind.BRIAR, Vec.ZERO,
                new Vec(1,0,0), new Vec(5,0,0), 100, 100, g -> { seen.add(g.scale()); return g.scale() <= .75; });
        assertEquals(List.of(1d,.75d),seen);
        assertFalse(ring.hits(Vec.ZERO));
        assertTrue(ring.hits(new Vec(4,0,0)));
        assertFalse(ring.hits(new Vec(5.26,0,0)));
        assertEquals(144,ring.warning().size());
        assertTrue(ring.warning().stream().allMatch(ring::hits));
    }

    @Test public void quakeNeedsHalfHealthAndSkipsWhenNoScaleCanBeEscaped() {
        var origin = Vec.ZERO;
        var facing = new Vec(1,0,0);
        var target = new Vec(3,0,0);
        var quake = MorgrasRingGeometry.Kind.QUAKE;
        assertNull(MorgrasRingGeometry.largestEscapable(quake,origin,facing,target,50.1,100,g -> true));
        assertNull(MorgrasRingGeometry.largestEscapable(quake,origin,facing,target,50,100,g -> false));
        var chosen = MorgrasRingGeometry.largestEscapable(quake,origin,facing,target,50,100,g -> g.scale() == .5);
        assertEquals(2.25,chosen.outer(),.0001);
        assertTrue(chosen.hits(origin));
        assertFalse(chosen.hits(target));
        assertEquals(104,chosen.warning().size());
        assertEquals(40,chosen.warningTicks());
    }
}
