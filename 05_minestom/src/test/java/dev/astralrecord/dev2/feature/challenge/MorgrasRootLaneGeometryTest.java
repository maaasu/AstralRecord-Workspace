package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class MorgrasRootLaneGeometryTest {
    @Test public void warningStopsAtTheSameWallWhereHitsStop() {
        var lane = MorgrasRootLaneGeometry.targeted(Vec.ZERO, new Vec(4,0,0), ignored -> 6);
        assertEquals(6, lane.length(), 1e-9);
        assertTrue(lane.warning().stream().allMatch(lane::hits));
        assertTrue(lane.hits(new Vec(6,1.25,1.2)));
        assertFalse(lane.hits(new Vec(6.01,0,0)));
        assertFalse(lane.hits(new Vec(-.01,0,0)));
        assertFalse(lane.hits(new Vec(3,0,1.21)));
        assertFalse(lane.hits(new Vec(3,1.26,0)));
    }

    @Test public void ignoresInvalidAndTooShortLanesAndCapsEmptyHallway() {
        assertNull(MorgrasRootLaneGeometry.targeted(Vec.ZERO, Vec.ZERO, ignored -> 14));
        assertNull(MorgrasRootLaneGeometry.targeted(Vec.ZERO,new Vec(1,0,0), ignored -> .9));
        assertNull(MorgrasRootLaneGeometry.targeted(Vec.ZERO,new Vec(1,0,0), ignored -> Double.NaN));
        var lane = MorgrasRootLaneGeometry.targeted(Vec.ZERO,new Vec(30,0,0), ignored -> 30);
        assertEquals(14,lane.length(),1e-9);
        assertEquals(25,MorgrasRootLaneGeometry.WARNING_TICKS);
    }
}
