package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class MorgrasSporeGeometryTest {
    @Test public void sporesStayAtTheOriginalFloorAndHaveNoKnockback() {
        var pool = MorgrasSporeGeometry.place(Vec.ZERO,new Vec(4,0,0),new Vec(0,0,1));
        assertNotNull(pool);
        assertEquals(new Vec(4,0,0),pool.origin());
        assertTrue(pool.hits(new Vec(6,1.25,0)));
        assertFalse(pool.hits(new Vec(6.01,0,0)));
        assertTrue(pool.warning().stream().allMatch(pool::hits));
        assertEquals(56,pool.warning().size());
        assertEquals(0,pool.knockback(),0);
    }

    @Test public void skipsMissingCloseOrVerticallyInaccessibleFloor() {
        var facing = new Vec(0,0,1);
        assertNull(MorgrasSporeGeometry.place(Vec.ZERO,null,facing));
        assertNull(MorgrasSporeGeometry.place(Vec.ZERO,new Vec(3.99,0,0),facing));
        assertNull(MorgrasSporeGeometry.place(Vec.ZERO,new Vec(5,1.26,0),facing));
    }
}
