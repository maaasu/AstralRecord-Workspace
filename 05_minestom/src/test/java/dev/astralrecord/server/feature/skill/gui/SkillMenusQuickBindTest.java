package dev.astralrecord.server.feature.skill.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class SkillMenusQuickBindTest {
    @Test
    void firstEmptySlotRespectsLimitAndReturnsFirstNull() {
        var slots = Arrays.asList("a", null, "b", null);
        assertEquals(1, SkillMenus.firstEmptySlot(slots, 4));
        assertEquals(-1, SkillMenus.firstEmptySlot(slots, 1));
        assertEquals(3, SkillMenus.firstEmptySlot(Arrays.asList("a", "b", "c", null), 4));
        assertEquals(-1, SkillMenus.firstEmptySlot(Arrays.asList("a", "b", "c", null), 3));
        assertEquals(-1, SkillMenus.firstEmptySlot(Arrays.asList("a", "b"), 2));
    }
}
