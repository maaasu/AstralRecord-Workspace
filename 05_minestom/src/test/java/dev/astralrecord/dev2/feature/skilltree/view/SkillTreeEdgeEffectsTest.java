package dev.astralrecord.dev2.feature.skilltree.view;

import static org.junit.Assert.*;
import net.minestom.server.coordinate.Pos;
import org.junit.Test;

public class SkillTreeEdgeEffectsTest {
    @Test public void excludesEndpointsAndCapsCost() {
        var small = SkillTreeEdgeEffects.points(Pos.ZERO, new Pos(2, 0, 0));
        assertEquals(6, small.size());
        assertEquals(2d / 7, small.getFirst().x(), 1e-9);
        assertEquals(.02d, small.getFirst().y(), 1e-9);
        assertTrue(small.getLast().x() < 2d);
        assertEquals(16, SkillTreeEdgeEffects.points(Pos.ZERO, new Pos(100, 0, 0)).size());
        assertTrue(SkillTreeEdgeEffects.points(Pos.ZERO, Pos.ZERO).isEmpty());
    }
}
