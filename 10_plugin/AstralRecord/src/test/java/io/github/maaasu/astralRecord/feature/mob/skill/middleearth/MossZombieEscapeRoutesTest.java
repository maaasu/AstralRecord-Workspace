package io.github.maaasu.astralRecord.feature.mob.skill.middleearth;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Slab;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MossZombieEscapeRoutesTest {
    private static Location at(double x, double z) {
        return new Location(null, x, 64, z);
    }

    @Test
    void aQuakeInACornerCanShrinkToLeaveAnAccessibleLanding() {
        Location center = at(0.5, 0.5);
        Location start = at(1.5, 0.5);
        MossZombieEscapeRoutes.Floor room = (x, z) -> x >= 0 && x <= 3 && z >= 0 && z <= 2;
        var full = new MossZombieEscapeRoutes.Ring(0, 4.5);
        var reduced = new MossZombieEscapeRoutes.Ring(0, 3.375);
        assertFalse(MossZombieEscapeRoutes.canEscape(start, 0.3, 5.44, p -> full.contains(center, p), room, null));
        assertTrue(MossZombieEscapeRoutes.canEscape(start, 0.3, 5.44, p -> reduced.contains(center, p), room, null));
    }

    @Test
    void trappedBriarTargetCanEscapeTheOuterEdgeOfTheSmallerBand() {
        Location center = at(0.5, 0.5);
        Location start = at(3.5, 0.5);
        MossZombieEscapeRoutes.Floor alcove = (x, z) -> x >= 3 && x <= 5 && z == 0;
        var full = new MossZombieEscapeRoutes.Ring(2.8, 7);
        var reduced = new MossZombieEscapeRoutes.Ring(1.4, 3.5);
        assertTrue(reduced.contains(center, start));
        assertFalse(MossZombieEscapeRoutes.canEscape(start, 0.3, 3.84, p -> full.contains(center, p), alcove, null));
        assertTrue(MossZombieEscapeRoutes.canEscape(start, 0.3, 3.84, p -> reduced.contains(center, p), alcove, null));
    }

    @Test
    void aColumnAndTheCasterCannotBeUsedAsShortcuts() {
        Location start = at(0.5, 0.5);
        Predicate<Location> danger = point -> point.getX() <= 3.0;
        // 一本道に柱がある。横の通路まで回れるだけの予兆なら退路が成立する。
        MossZombieEscapeRoutes.Floor corridor = (x, z) -> x >= 0 && x <= 4 && z == 0;
        MossZombieEscapeRoutes.Floor detour = (x, z) -> x >= 0 && x <= 4 && z >= 0 && z <= 1 && !(x == 2 && z == 0);
        assertFalse(MossZombieEscapeRoutes.canEscape(start, 0.3, 3.5, danger, detour, null));
        assertTrue(MossZombieEscapeRoutes.canEscape(start, 0.3, 5.5, danger, detour, null));
        BoundingBox boss = new BoundingBox(1.65, 64, 0.13, 2.37, 66.3, 0.85);
        assertFalse(MossZombieEscapeRoutes.canEscape(start, 0.3, 5.5, danger, corridor, boss));
        assertTrue(MossZombieEscapeRoutes.canEscape(at(2.1, 0.5), 0.3, 3.5, danger, corridor, boss));
    }

    @Test
    void fanAndSporeRejectAClosedPocketAndAllowASideExit() {
        Location center = at(0.5, 0.5);
        Location start = at(1.5, 0.5);
        Vector facing = new Vector(1, 0, 0);
        Predicate<Location> fan = p -> MossZombieMossSlamMobSkillExecutor.inFan(center, facing, p);
        Predicate<Location> pool = p -> MossZombieSporePoolMobSkillExecutor.inPool(start, p);
        MossZombieEscapeRoutes.Floor pocket = (x, z) -> x == 1 && z == 0;
        MossZombieEscapeRoutes.Floor sideExit = (x, z) -> x == 1 && z >= 0 && z <= 3;
        for (var danger : java.util.List.of(fan, pool)) {
            assertFalse(MossZombieEscapeRoutes.canEscape(start, 0.3, 3.84, danger, pocket, null));
            assertTrue(MossZombieEscapeRoutes.canEscape(start, 0.3, 3.84, danger, sideExit, null));
        }
        assertFalse(fan.test(at(0.4, 0.5)));
    }

    @Test
    void openDoorToTheNextRoomCannotBeTheOnlyEscapeFromALane() {
        Location caster = at(0.5, 0.5);
        Location start = at(3.5, 0.5);
        Predicate<Location> lane = p -> MossZombieRootLaneMobSkillExecutor.inLane(caster, new Vector(1, 0, 0), 12, p);
        MossZombieEscapeRoutes.Floor doorToNextRoom = (x, z) -> x >= 2 && x <= 5 && z >= 0 && z <= 3;
        MossZombieEscapeRoutes.Floor currentRoom = (x, z) -> doorToNextRoom.at(x, z) && z == 0;
        assertTrue(MossZombieEscapeRoutes.canEscape(start, 0.3, 3.04, lane, doorToNextRoom, null));
        assertFalse(MossZombieEscapeRoutes.canEscape(start, 0.3, 3.04, lane, currentRoom, null));
        assertFalse(MossZombieEscapeRoutes.canEscape(start, 0.3, 0.4, lane, doorToNextRoom, null));
    }

    @Test
    void onlyDryFullWidthHalfStepsWithHeadroomCountAsWalkable() {
        World world = mock(World.class);
        Block lowerSlab = mock(Block.class);
        Slab slabData = mock(Slab.class);
        Block air = mock(Block.class);
        when(air.getType()).thenReturn(Material.AIR);
        when(air.isPassable()).thenReturn(true);
        when(world.getBlockAt(0, 64, 0)).thenReturn(lowerSlab);
        when(world.getBlockAt(0, 65, 0)).thenReturn(air);
        when(world.getBlockAt(0, 66, 0)).thenReturn(air);
        when(lowerSlab.getType()).thenReturn(Material.MOSSY_STONE_BRICK_SLAB);
        when(lowerSlab.getBlockData()).thenReturn(slabData);
        when(slabData.getType()).thenReturn(Slab.Type.BOTTOM);
        assertTrue(MossZombieEscapeRoutes.walkableColumn(world, 0, 64, 0, true, 3));
        assertFalse(MossZombieEscapeRoutes.walkableColumn(world, 0, 64, 0, false, 2));
        when(slabData.isWaterlogged()).thenReturn(true);
        assertFalse(MossZombieEscapeRoutes.walkableColumn(world, 0, 64, 0, true, 3));
        when(slabData.isWaterlogged()).thenReturn(false);
        when(world.getBlockAt(0, 66, 0)).thenReturn(lowerSlab);
        assertFalse(MossZombieEscapeRoutes.walkableColumn(world, 0, 64, 0, true, 3));
    }
}
