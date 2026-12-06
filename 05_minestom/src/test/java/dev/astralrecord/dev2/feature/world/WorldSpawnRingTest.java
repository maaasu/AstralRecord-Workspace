package dev.astralrecord.dev2.feature.world;

import net.minestom.server.coordinate.Pos;
import org.junit.Test;
import static org.junit.Assert.*;

public class WorldSpawnRingTest {
    @Test public void ringRotatesAroundTheConfiguredSpawnWithSixNormalPoints() {
        var spawn = new Pos(-444.5, 8, -599.5);
        var initial = WorldSpawnRing.points(spawn, 0);
        assertEquals(6, initial.size());
        assertEquals(spawn.x() + 1.5, initial.getFirst().x(), .00001);
        assertEquals(spawn.y() + 1.15, initial.getFirst().y(), .00001);
        assertNotEquals(initial, WorldSpawnRing.points(spawn, 1));
    }

    @Test public void stopsAtThePaperViewerRadiusAndRequiresAnEnabledSpawn() {
        assertTrue(WorldSpawnRing.inRange(Pos.ZERO, new Pos(64, 0, 0)));
        assertFalse(WorldSpawnRing.inRange(Pos.ZERO, new Pos(64, 1, 0)));
        assertFalse(WorldSpawnRing.inRange(null, Pos.ZERO));
    }
}
