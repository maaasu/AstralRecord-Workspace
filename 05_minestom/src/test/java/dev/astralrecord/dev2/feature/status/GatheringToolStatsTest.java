package dev.astralrecord.dev2.feature.status;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

public final class GatheringToolStatsTest {
    @Test public void toolLevelComesFromHeldItemAndMiningSpeedIncludesOtherEquipment() {
        var held = UUID.randomUUID();
        var gloves = UUID.randomUUID();
        var definitions = Map.of("hoe", definition("TOOL", "HOE", 4, 2), "gloves", definition("HEAD", "HAT", 90, 3));
        var combat = CharacterCombat.calculate(0, 20, "adventurer", 5, Map.of(),
                List.of(rolled(gloves, "gloves", 90, 3)), Map.of(1, rolled(held, "hoe", 4, 2)), definitions::get);
        assertEquals(new CharacterCombat.GatheringStats("HOE", 4, 5), combat.gatheringTool(0, held, () -> .5));
        assertNull(combat.gatheringTool(0, gloves, () -> .5));
        assertNull(combat.gatheringTool(1, held, () -> .5));
    }

    @Test public void missingExplicitLevelIsZeroAndBrokenToolCannotBeUsed() {
        var held = UUID.randomUUID();
        var item = owned(held, "hoe");
        var noLevel = JsonParser.parseString("""
                {"equipment":{"slot":"TOOL","tag":"HOE","stats":[]}}
                """).getAsJsonObject();
        var combat = CharacterCombat.calculate(0, 20, "adventurer", 5, Map.of(),
                List.of(), Map.of(1, item), key -> noLevel);
        assertEquals(new CharacterCombat.GatheringStats("HOE", 0, 1), combat.gatheringTool(0, held, () -> 0));
        item.addProperty("durabilityMax", 100);
        item.addProperty("durabilityValue", 0);
        combat = CharacterCombat.calculate(0, 20, "adventurer", 5, Map.of(),
                List.of(), Map.of(1, item), key -> noLevel);
        assertNull(combat.gatheringTool(0, held, () -> 0));
    }

    private static JsonObject owned(UUID id, String item) {
        return JsonParser.parseString("""
                {"equipmentInstanceId":"%s","itemId":"%s","statRolls":[]}
                """.formatted(id, item)).getAsJsonObject();
    }

    private static JsonObject rolled(UUID id, String name, int level, int speed) {
        var stack = owned(id, name);
        stack.add("statRolls", JsonParser.parseString("""
                [{"status":"GATHERING_LEVEL","min":%d,"max":%d,"sortOrder":0},
                 {"status":"MINING_SPEED","min":%d,"max":%d,"sortOrder":0}]
                """.formatted(level, level, speed, speed)));
        return stack;
    }

    private static JsonObject definition(String slot, String tag, int level, int speed) {
        return JsonParser.parseString("""
                {"equipment":{"slot":"%s","tag":"%s","stats":[
                  {"status":"GATHERING_LEVEL","type":"FLAT","value":%d},
                  {"status":"MINING_SPEED","type":"FLAT","value":%d}]}}
                """.formatted(slot, tag, level, speed)).getAsJsonObject();
    }
}
