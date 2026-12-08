package dev.astralrecord.dev2.feature.scripting;

import com.google.gson.JsonObject;
import java.io.IOException;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

public class PhantomMarkArrowProgramTest {
    private static final String SOUL_SCRIPT = """
            {"version":1,"operation":"phantomMarkArrow","action":"soulPierce",
             "projectile":{"range":"range","speed":"projectileSpeed","padding":"projectileHitRadius","trajectory":"straight","maxHits":"maxHits","stopAtBlock":true},
             "damage":{"attack":"RANGED","element":"NONE","base":"damageRatio","reaction":"markedAndWeakenedOrBlinded",
                "markBase":"markDamageRatio","conditionBonus":"conditionBonusRatio","cursePassive":"currentBoundCurseWeaving"},
             "onEffectiveHit":{"mark":"consumeOwnerMarks","condition":null},
             "phantom":{"source":"boundWraithStep","trigger":"consumeEligibleReadyOnce","multiplier":"pinnedWraithStep",
                "lateralOffset":0.35,"projectileLimit":1,"modifiesMarks":false,"usesConditionBonus":false},
             "lifecycle":{"mode":"ownerAndBowRetained","blockImpact":"visualOnly"}}
            """;

    public static PhantomMarkArrowProgram fixture(String id) throws IOException {
        if (PhantomMarkArrowProgram.SOUL.equals(id)) return PhantomMarkArrowProgram.parse(id, SOUL_SCRIPT);
        return PhantomMarkArrowProgram.parse(id, SOUL_SCRIPT.replace("soulPierce", "shadowStitch")
                .replace("\"maxHits\":\"maxHits\"", "\"maxHits\":1")
                .replace("markedAndWeakenedOrBlinded", "none")
                .replace("\"markBase\":\"markDamageRatio\"", "\"markBase\":null")
                .replace("\"conditionBonus\":\"conditionBonusRatio\"", "\"conditionBonus\":null")
                .replace("\"cursePassive\":\"currentBoundCurseWeaving\"", "\"cursePassive\":null")
                .replace("\"mark\":\"consumeOwnerMarks\",\"condition\":null",
                        "\"mark\":\"addOneForOwner\",\"condition\":\"WEAKNESS\",\"conditionChance\":\"conditionChance\",\"conditionDuration\":\"conditionTicks\""));
    }

    public static JsonObject fixtureParams(String id) {
        var p = params();
        if (PhantomMarkArrowProgram.SHADOW.equals(id)) {
            p.addProperty("range", 20);
            p.addProperty("projectileSpeed", 2.2);
            p.addProperty("projectileHitRadius", .4);
            p.addProperty("damageRatio", 2.6);
            p.addProperty("conditionChance", 70);
            p.addProperty("conditionTicks", 100);
        }
        return p;
    }

    @Test public void consumesOnlyOwnerMarksWithoutExtraWraithEffects() throws Exception {
        var program = PhantomMarkArrowProgram.parse(PhantomMarkArrowProgram.SOUL, SOUL_SCRIPT);
        var p = params();
        var plan = program.resolve(p);
        assertEquals(4, plan.maxHits());
        assertEquals(.65, plan.markBonus(), 0d);
        assertEquals(.4, plan.conditionBonus(), 0d);
        assertThrows(IOException.class, () -> PhantomMarkArrowProgram.parse(PhantomMarkArrowProgram.SHADOW, SOUL_SCRIPT));
        assertThrows(IOException.class, () -> PhantomMarkArrowProgram.parse(PhantomMarkArrowProgram.SOUL,
                SOUL_SCRIPT.replace("\"modifiesMarks\":false", "\"modifiesMarks\":true")));
    }

    @Test public void rejectsUnboundedOrNonIntegralHitCountAndNonNumericRates() throws Exception {
        var program = PhantomMarkArrowProgram.parse(PhantomMarkArrowProgram.SOUL, SOUL_SCRIPT);
        var p = params();
        for (double bad : new double[]{0, 4.5, 9, Double.POSITIVE_INFINITY}) {
            p.addProperty("maxHits", bad);
            assertNull(program.resolve(p));
        }
        p.addProperty("maxHits", 4);
        p.addProperty("conditionBonusRatio", "0.4");
        assertNull(program.resolve(p));
    }

    private static JsonObject params() {
        var p = new JsonObject();
        p.addProperty("range", 24);
        p.addProperty("projectileSpeed", 2.6);
        p.addProperty("projectileHitRadius", .45);
        p.addProperty("damageRatio", 2.8);
        p.addProperty("maxHits", 4);
        p.addProperty("markDamageRatio", .65);
        p.addProperty("conditionBonusRatio", .4);
        return p;
    }
}
