package dev.astralrecord.dev2.feature.skilltree.view;

import static dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewPlan.Presentation.*;
import static org.junit.Assert.*;

import java.util.List;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SkillTreeTargetingTest {
    @Test public void nearestEligibleEntryWinsAndTieIsStable() {
        var hidden = node("0", "tree", 2d, CONDITION_BLOCKED);
        var other = node("1", "other", 2d, AVAILABLE);
        var second = node("10", "tree", 5d, AVAILABLE);
        var chosen = node("2", "tree", 5d, AVAILABLE);
        var hit = SkillTreeTargeting.nearest(List.of(other, hidden, chosen, second), "tree",
                new Vec(0, .6, 0), new Vec(0, 0, 2)).orElseThrow();
        assertEquals("10", hit.node().id());
        assertEquals(4.1d, hit.distance(), 1e-9);
    }

    @Test public void behindOrOutOfReachNodesCannotBeTargeted() {
        assertTrue(SkillTreeTargeting.nearest(List.of(node("a", "tree", -2, AVAILABLE),
                node("b", "tree", 9, AVAILABLE)), "tree", new Vec(0, .6, 0), new Vec(0, 0, 1)).isEmpty());
        assertTrue(SkillTreeTargeting.nearest(List.of(), "tree", new Vec(0, .6, 0), Vec.ZERO).isEmpty());
    }

    private static SkillTreeViewPlan.Node node(String id, String world, double z,
                                                SkillTreeViewPlan.Presentation state) {
        return new SkillTreeViewPlan.Node(id, id, "STONE", new SkillTreeViewPlan.Position(world, 0, 0, z), state);
    }
}
