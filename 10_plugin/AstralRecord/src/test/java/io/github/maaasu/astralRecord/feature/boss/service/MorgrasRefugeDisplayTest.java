package io.github.maaasu.astralRecord.feature.boss.service;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class MorgrasRefugeDisplayTest {
    @Test
    void allSelectedFloorsMustRemainDeliveredForFortyTicks() {
        var delivery = new MorgrasRefugeDisplay.Delivery();
        var first = new Location(null, .5, 64, .5);
        var other = new Location(null, 6.5, 64, 8.5);
        delivery.tiles.add(first);
        delivery.observed(2, 1);
        assertFalse(delivery.ready(60));
        delivery.tiles.add(other);
        delivery.observed(2, 61);
        assertFalse(delivery.ready(100));
        assertTrue(delivery.ready(101));
        delivery.tiles.remove(other);
        delivery.observed(2, 102);
        delivery.tiles.add(other);
        delivery.observed(2, 103);
        assertFalse(delivery.ready(142));
        assertTrue(delivery.ready(143));
    }

    @Test
    void eachConnectedFloorGetsItsOwnLanternAtTheCentre() {
        World world = mock(World.class);
        var tiles = List.of(new Location(world, -2.5, 63, 1.5), new Location(world, -1.5, 63, 1.5),
            new Location(world, -2.5, 63, 2.5), new Location(world, -1.5, 63, 2.5),
            new Location(world, 3.5, 63, 5.5), new Location(world, 4.5, 63, 5.5));
        assertEquals(List.of(new Location(world, -2, 63, 2), new Location(world, 4, 63, 5.5)),
            MorgrasRefugeDisplay.anchors(tiles));
    }

    @Test
    void adjacentFloorsOnDifferentLevelsRemainSeparate() {
        World world = mock(World.class);
        var tiles = List.of(new Location(world, .5, 61, .5), new Location(world, 1.5, 62, .5));
        assertEquals(tiles, MorgrasRefugeDisplay.anchors(tiles));
    }
}
