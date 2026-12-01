package io.github.maaasu.astralRecord.feature.mob.skill.middleearth;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MossZombieAreaTest {
    @Test
    void rootLaneStopsAtTheWallAndLeavesBothSidesSafe() {
        Location center = new Location(null, 2, 64, 1);
        Vector forward = new Vector(-0.6D, 0, 0.8D);
        Vector sideways = new Vector(0.8D, 0, 0.6D);
        double length = 6.0D;
        Location middle = center.clone().add(forward.clone().multiply(4));
        assertTrue(MossZombieRootLaneMobSkillExecutor.inLane(center, forward, length, middle));
        for (int sign : new int[]{-1, 1}) {
            Location edge = middle.clone().add(sideways.clone().multiply(sign * 1.19D));
            Location safe = middle.clone().add(sideways.clone().multiply(sign * 1.21D));
            assertTrue(MossZombieRootLaneMobSkillExecutor.inLane(center, forward, length, edge));
            assertFalse(MossZombieRootLaneMobSkillExecutor.inLane(center, forward, length, safe));
        }
        assertFalse(MossZombieRootLaneMobSkillExecutor.inLane(center, forward, length, center.clone().subtract(forward)));
        assertFalse(MossZombieRootLaneMobSkillExecutor.inLane(center, forward, length, center.clone().add(forward.clone().multiply(6.01D))));
    }

    @Test
    void briarsOnlyHitBetweenTheTwoWarningRings() {
        Location center = new Location(null, 0, 64, 0);
        assertFalse(MossZombieBriarRingMobSkillExecutor.inRing(center, center));
        assertFalse(MossZombieBriarRingMobSkillExecutor.inRing(center, center.clone().add(0, 0, 2.79D)));
        assertTrue(MossZombieBriarRingMobSkillExecutor.inRing(center, center.clone().add(-2.8D, 0, 0)));
        assertTrue(MossZombieBriarRingMobSkillExecutor.inRing(center, center.clone().add(0, 0, 7)));
        assertFalse(MossZombieBriarRingMobSkillExecutor.inRing(center, center.clone().add(7.01D, 0, 0)));
    }
}
