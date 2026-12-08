package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class MorgrasEscapeSearchTest {
    @Test public void adequateBudgetAndClearPathCanEscapeButWallOrBossCannotBeCrossed() {
        var start = Vec.ZERO;
        var danger = (java.util.function.Predicate<Vec>) p -> p.x() < 1;
        assertTrue(MorgrasEscapeSearch.canEscape(start, .2, 1.5, danger, (x,z) -> true, null));
        assertFalse(MorgrasEscapeSearch.canEscape(start, .2, 1, danger, (x,z) -> true, null));
        assertFalse(MorgrasEscapeSearch.canEscape(start, .2, 1.5, danger, (x,z) -> x != 1, null));
        var boss = new MorgrasEscapeSearch.Obstacle(.6, 1.1, -2, 2);
        assertFalse(MorgrasEscapeSearch.canEscape(start, .2, 1.5, danger, (x,z) -> true, boss));
    }

    @Test public void aCornerIsNotAnEscapeWithinOneStep() {
        assertFalse(MorgrasEscapeSearch.canEscape(Vec.ZERO, .1, .5,
                p -> p.x() < .25 || p.z() < .25, (x,z) -> true, null));
    }
}
