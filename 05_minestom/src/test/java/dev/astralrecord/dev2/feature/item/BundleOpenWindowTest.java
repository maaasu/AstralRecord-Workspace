package dev.astralrecord.dev2.feature.item;

import net.minestom.server.coordinate.Pos;
import org.junit.Test;
import static org.junit.Assert.*;

public class BundleOpenWindowTest {
    @Test public void usesPaperWaitTimingAndDistanceWithoutCountingRotation() {
        var w = new BundleOpenWindow(Pos.ZERO, 100, 20);
        assertFalse(w.moved(new Pos(0, 0, 0, 90, 30)));
        assertFalse(w.moved(new Pos(0.2, 0, 0)));
        assertTrue(w.moved(new Pos(0, 0.201, 0)));
        assertFalse(w.finished(119));
        assertTrue(w.finished(120));
        assertEquals(0f, w.progress(99), 0f);
        assertEquals(0.5f, w.progress(110), 0f);
        assertEquals(1f, w.progress(121), 0f);
    }
}
