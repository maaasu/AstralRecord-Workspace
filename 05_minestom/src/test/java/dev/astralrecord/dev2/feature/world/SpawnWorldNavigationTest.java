package dev.astralrecord.dev2.feature.world;

import com.google.gson.JsonParser;
import net.minestom.server.coordinate.Pos;
import org.junit.Test;
import static org.junit.Assert.*;

public class SpawnWorldNavigationTest {
    @Test public void checksPaperHorizontalRadiusWithoutDependingOnY() {
        assertTrue(SpawnWorldNavigation.near(new Pos(5, 4, -6), new Pos(7, 9, -6)));
        assertFalse(SpawnWorldNavigation.near(new Pos(5, 4, -6), new Pos(7, 4, -5.9)));
    }

    @Test public void respectsMasterSlotsCurrencyAndUnsupportedConsumption() {
        var data = JsonParser.parseString("""
                [
                {"id":"b","worldType":"OVERWORLD","overworldTeleportGui":{"slot":40}},
                {"id":"a","worldType":"OVERWORLD","requiredItemId":{"ref":"item:99a00015"},"overworldTeleportGui":{"slot":40}},
                {"id":"c","worldType":"OVERWORLD","requiredItemId":"99a00022","consumeRequiredItem":true,"overworldTeleportGui":{"slot":1}},
                {"id":"not_field","worldType":"BASE","overworldTeleportGui":{"slot":2}},
                {"id":"invalid","worldType":"OVERWORLD","overworldTeleportGui":{"slot":49}}
                ]
                """).getAsJsonArray();
        var result = SpawnWorldNavigation.destinations(data);
        assertEquals(2, result.size());
        assertEquals("c", result.getFirst().id());
        assertFalse(result.getFirst().selectable(true, ignored -> true));
        var field = result.getLast();
        assertEquals("a", field.id());
        assertEquals("99a00015", field.requirement());
        assertFalse(field.selectable(true, ignored -> false));
        assertFalse(field.selectable(false, ignored -> true));
        assertTrue(field.selectable(true, "99a00015"::equals));
    }
}
