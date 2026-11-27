package io.github.maaasu.astralRecord.feature.account.command;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ProgressionCommandArgumentsTest {
    @Test
    void parsesOptionalPlayerAndLevelInEitherOrder() {
        assertEquals(new ProgressionCommandArguments("PRESET", null, null), parse("PRESET"));
        assertEquals(new ProgressionCommandArguments("preset", "Steve", null), parse("preset", "Steve"));
        assertEquals(new ProgressionCommandArguments("preset", null, 50), parse("preset", "50"));
        var both = new ProgressionCommandArguments("preset", "Steve", 10);
        assertEquals(both, parse("preset", "Steve", "10"));
        assertEquals(both, parse("preset", "10", "Steve"));
        assertEquals(new ProgressionCommandArguments("preset", "123", 1), parse("preset", "123", "01"));
    }

    @Test
    void rejectsDuplicateArgumentTypesAndOutOfRangeLevels() {
        assertNull(parse());
        assertNull(parse(" "));
        assertNull(parse("preset", " "));
        assertNull(parse("preset", "0"));
        assertNull(parse("preset", "51"));
        assertNull(parse("preset", "10", "20"));
        assertNull(parse("preset", "Steve", "Alex"));
        assertNull(parse("preset", "10", "Steve", "extra"));
        assertNull(parse("10", "adventurer", "chapter_1_clear"));
    }

    private static ProgressionCommandArguments parse(String... args) {
        return ProgressionCommandArguments.parse(args);
    }
}
