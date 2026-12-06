package dev.astralrecord.dev2.feature.mob;

import java.util.List;
import net.minestom.server.coordinate.Pos;
import org.junit.Test;
import static org.junit.Assert.*;

public class MobRegionsTest {
    @Test public void selectsTheNearestNamedSpawnerAndWeightsAllInRange() {
        var east = new MobRegions.Site("b", new Pos(5, 5, 0), 36, "東", 24, 2);
        var west = new MobRegions.Site("a", new Pos(-5, 5, 0), 36, "西", 30, 1);
        var quiet = new MobRegions.Site("c", new Pos(0, 5, 0), 1, "", 10, 1);
        assertEquals(new MobRegions.Value("西", 16),
                MobRegions.resolve(List.of(east, quiet), List.of(west), new Pos(0, 5, 0)));
        assertEquals(new MobRegions.Value("東", 12),
                MobRegions.resolve(List.of(east, quiet), List.of(west), new Pos(3, 5, 0)));
        assertEquals(new MobRegions.Value(null, 0),
                MobRegions.resolve(List.of(east, quiet), List.of(west), new Pos(0, 30, 0)));
    }
}
