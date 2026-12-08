package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class PhantomShotProgramTest {
    static final String DECLARATION = """
            {"version":1,"operation":"rangedSuccessiveHitVolley",
             "parameters":{"range":"range","speed":"projectileSpeed","padding":"projectileHitRadius",
              "damage":"damageRatio","count":"shotCount","intervalTicks":"shotIntervalTicks",
              "windowTicks":"successiveHitWindowTicks","recoveryRatio":"resourceRecoveryRatio"},
             "launch":{"aim":"liveAtEachShot","owner":"sameActiveCastAndInstance","collision":"firstEntityOrBlock"},
             "hit":{"attack":"RANGED","element":"NONE","recovery":"nonEvadedHpOrShieldDamage","scope":"sameCast",
              "window":"inclusiveSincePreviousEffectiveHit","recoveryBase":"currentMaximum","resources":["MP","ENG"]},
             "accepted":{"inheritance":"commonGrantOnce"},
             "cooldown":{"trigger":"anyActiveInheritanceAtCast","operation":"doubleBaseBeforeReduction"}}
            """;

    @Test public void resolvesRestValuesWithoutInventingMissingShotCount() throws Exception {
        var program = PhantomShotProgram.parse(DECLARATION);
        var values = JsonParser.parseString("""
                {"range":16,"projectileSpeed":1.8,"projectileHitRadius":1.1,"damageRatio":1.7,
                 "shotCount":3,"shotIntervalTicks":5,"successiveHitWindowTicks":40,"resourceRecoveryRatio":0.1}
                """).getAsJsonObject();
        assertEquals(new PhantomShotProgram.Plan(16, 1.8, 1.1, 1.7, 3, 5, 40, .1), program.resolve(resolved(values)));
        values.addProperty("shotCount", 3.5);
        assertNull(program.resolve(resolved(values)));
        values.addProperty("shotCount", "3");
        assertNull(program.resolve(resolved(values)));
        values.remove("shotCount");
        assertNull(program.resolve(resolved(values)));
    }

    @Test public void rejectsChangedOrDuplicateExecutionContracts() {
        assertThrows(IOException.class, () -> PhantomShotProgram.parse(DECLARATION.replace(
                "\"attack\":\"RANGED\"", "\"attack\":\"RANGED\",\"attack\":\"RANGED\"")));
        assertThrows(IOException.class, () -> PhantomShotProgram.parse(DECLARATION.replace("liveAtEachShot", "castAim")));
        assertThrows(IOException.class, () -> PhantomShotProgram.parse(DECLARATION.replace("\"MP\",\"ENG\"", "\"MP\"")));
        assertThrows(IOException.class, () -> PhantomShotProgram.parse(DECLARATION + "{}"));
    }

    private static Resolved resolved(JsonObject params) {
        return new Resolved(params, Map.of(), Set.of(), 0, 60, Map.of());
    }
}
