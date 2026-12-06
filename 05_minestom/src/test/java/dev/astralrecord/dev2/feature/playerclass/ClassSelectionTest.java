package dev.astralrecord.dev2.feature.playerclass;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

public class ClassSelectionTest {
    private final UUID account = UUID.randomUUID();
    private final JsonObject profile = json("""
            {"progressVersion":17,"level":25,"highestLevel":31,"totalExperience":750000,
             "classId":"swordsman","classLevel":50,"classExperience":17500,
             "rebirthOriginalLevel":31,"rebirthExperienceRemainder":42,
             "classProgresses":[{"classId":"hunter","level":9,"experience":3000},
                                {"classId":"swordsman","level":50,"experience":17500}]}
            """);

    @Test public void returningToClassPreservesItsPreviousProgressAndDoesNotResetRebirthOrMode() {
        var state = ClassSelection.read(profile);
        var target = ClassSelection.choice(json("""
                {"id":"hunter","classGui":{"slot":13}}
                """));
        var plan = ClassSelection.plan(account, state, target, false);
        assertEquals(9, plan.get("classLevel").getAsInt());
        assertEquals(3000, plan.get("classExperience").getAsLong());
        assertEquals(750000, plan.get("totalExperience").getAsLong());
        assertEquals(31, plan.get("highestLevel").getAsInt());
        assertEquals(17, plan.get("expectedProgressVersion").getAsInt());
        assertFalse(plan.has("rebirthActive"));
        assertFalse(plan.has("mode"));
        assertFalse(plan.has("classProgresses"));
    }

    @Test public void preservesMasterGateAndCreatesNewProgressAtLevelOneOnlyOnFirstSelection() {
        var state = ClassSelection.read(profile);
        var master = json("""
                {"id":"paladin","classGui":{"slot":28},"adminChangeOnly":true,"unlockLevel":15,
                 "unlockClassLevel":[{"class":"swordsman","level":50}]}
                """);
        var target = ClassSelection.choice(master);
        assertEquals(28, target.slot());
        assertFalse(target.allowed(state, false));
        assertThrows(IllegalArgumentException.class, () -> ClassSelection.plan(account, state, target, false));
        var allowed = ClassSelection.plan(account, state, target, true);
        assertEquals(1, allowed.get("classLevel").getAsInt());
        assertEquals("paladin", allowed.getAsJsonArray("classProgresses").get(0).getAsJsonObject().get("classId").getAsString());
        master.addProperty("commandOnly", true);
        assertFalse(ClassSelection.choice(master).allowed(state, true));
        master.remove("commandOnly");
        master.getAsJsonArray("unlockClassLevel").get(0).getAsJsonObject().addProperty("level", 51);
        assertFalse(ClassSelection.choice(master).allowed(state, true));
        master.getAsJsonArray("unlockClassLevel").get(0).getAsJsonObject().remove("class");
        assertNull(ClassSelection.choice(master));
    }

    @Test public void staleOrInconsistentVersionsAreRejectedAndSelectionCannotTargetCurrentClass() {
        var state = ClassSelection.read(profile);
        var target = ClassSelection.choice(json("""
                {"id":"swordsman","classGui":{"slot":10}}
                """));
        assertThrows(IllegalArgumentException.class, () -> ClassSelection.plan(account, state, target, true));
        profile.addProperty("classLevel", 49);
        assertThrows(IllegalArgumentException.class, () -> ClassSelection.read(profile));
        profile.remove("progressVersion");
        assertThrows(IllegalArgumentException.class, () -> ClassSelection.read(profile));
    }

    private static JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }
}
