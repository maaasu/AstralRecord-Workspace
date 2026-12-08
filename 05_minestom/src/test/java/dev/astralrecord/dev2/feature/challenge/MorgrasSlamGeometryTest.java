package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class MorgrasSlamGeometryTest {
    @Test public void fixedWarningAndDamageUseTheSameFan() {
        var cast = MorgrasSlamGeometry.targeted(Vec.ZERO, new Vec(2, 0, 0), new Vec(-1, 0, 0));
        assertNotNull(cast);
        assertTrue(cast.warning().stream().allMatch(cast::hits));
        assertTrue(cast.hits(new Vec(3.5, 1.25, 0)));
        assertFalse(cast.hits(new Vec(3.501, 0, 0)));
        assertFalse(cast.hits(new Vec(3, 1.251, 0)));
        assertFalse(cast.hits(new Vec(-1, 0, 0)));
        assertFalse(cast.hits(new Vec(1, 0, 1.001)));
    }
    @Test public void invalidCastDoesNotSpoolAWarningAndOverlappingTargetUsesTheFacing() {
        assertNull(MorgrasSlamGeometry.targeted(Vec.ZERO, new Vec(3.6, 0, 0), new Vec(1, 0, 0)));
        assertNull(MorgrasSlamGeometry.targeted(Vec.ZERO, Vec.ZERO, Vec.ZERO));
        var overlap = MorgrasSlamGeometry.targeted(Vec.ZERO, Vec.ZERO, new Vec(0, 1, 1));
        assertTrue(overlap.hits(new Vec(0, 0, 2)));
    }
}
