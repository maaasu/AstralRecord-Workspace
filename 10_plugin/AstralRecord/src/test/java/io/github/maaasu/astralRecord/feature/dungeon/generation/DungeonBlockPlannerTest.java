package io.github.maaasu.astralRecord.feature.dungeon.generation;

import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonLayout.Connection;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonLayout.Point;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DungeonBlockPlannerTest {
    /** 幅のある通路が自分自身と重なっても、別の接続と交わったマスだけを共有として扱います。 */
    @Test
    void preservesFirstVisitOrderAndSeparatesSharedCellsFromRepeatedVisits() {
        var owners = DungeonBlockPlanner.indexCorridorOwners(List.of(
                new Connection(7, 0, 1, List.of(new Point(0, 0), new Point(1, 0))),
                new Connection(3, 1, 2, List.of(new Point(2, 1), new Point(2, 2))),
                new Connection(9, 1, 3, List.of(new Point(2, 1)))
        ), 2);

        assertEquals(List.of(
                new Point(0, 0), new Point(0, 1), new Point(1, 0), new Point(1, 1),
                new Point(2, 0), new Point(2, 1), new Point(2, 2), new Point(3, 1),
                new Point(3, 2), new Point(2, 3), new Point(3, 3)
        ), List.copyOf(owners.keySet()));
        assertEquals(OptionalInt.of(7), owners.get(new Point(1, 0)));
        assertEquals(OptionalInt.of(3), owners.get(new Point(2, 3)));
        assertEquals(OptionalInt.empty(), owners.get(new Point(2, 1)));
        assertEquals(OptionalInt.empty(), owners.get(new Point(3, 2)));
    }
}
