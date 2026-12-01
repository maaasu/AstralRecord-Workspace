package io.github.maaasu.astralRecord.feature.world.command;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldTimeArgumentTest {
    @Test
    void parsesPresetsClockTimesAndDayTicks() {
        assertTicks("day", 1000);
        assertTicks("NOON", 6000);
        assertTicks("sunset", 12000);
        assertTicks("night", 13000);
        assertTicks("midnight", 18000);
        assertTicks("sunrise", 23000);
        assertTicks("06:00", 0);
        assertTicks("6:01", 17);
        assertTicks("05:59", 23984);
        assertTicks("00:00", 18000);
        assertTicks("23:59", 17984);
        assertTicks("0", 0);
        assertTicks("23999", 23999);
    }

    @Test
    void rejectsInvalidClockTimesAndTicks() {
        for (String input : List.of("", "unknown", "24:00", "12:60", "06:1", "12:00:00", "６:００", "23999t",
                "24000", "-1", "+1", "２", "2147483648")) {
            assertTrue(WorldTimeArgument.parse(input).isEmpty(), input);
        }
    }

    @Test
    void everySuggestionCanBeExecuted() {
        assertTrue(WorldTimeArgument.completions().stream().allMatch(input -> WorldTimeArgument.parse(input).isPresent()));
    }

    private static void assertTicks(String input, int ticks) {
        assertEquals(ticks, WorldTimeArgument.parse(input).orElse(-1), input);
    }
}
