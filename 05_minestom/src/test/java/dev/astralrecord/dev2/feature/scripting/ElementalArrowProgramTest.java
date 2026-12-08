package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import org.junit.Test;

public class ElementalArrowProgramTest {
    private static final String FIRE = """
            {"version":1,"operation":"rangedElementalArrow","element":"FIRE","condition":"BURNING","presentation":"fireArrow",
             "projectile":{"attack":"RANGED","trajectory":"straight","collision":"firstEntityOrBlock","range":"range","speed":"projectileSpeed","padding":"projectileHitRadius","damage":"damageRatio"},
             "direct":{"chance":"conditionChance","durationTicks":"conditionDurationTicks","gate":"nonEvadedHpOrShieldDamage"},
             "inherited":{"grant":"commonGrantOnceOnAcceptedCast","damage":"addToNormalAttack","extraProjectile":false,
                "durationCost":"firstImpactIncludingBlockOrEvade","onNoImpact":"keepDuration","additionalResourceCost":false,
                "chance":"inheritedConditionChance","durationTicks":"conditionDurationTicks","gate":"nonEvadedHpOrShieldDamage"}}
            """;

    public static ElementalArrowProgram program(boolean ice) throws IOException {
        return ElementalArrowProgram.parse(ice ? ElementalArrowProgram.ICE_ID : ElementalArrowProgram.FIRE_ID,
                ice ? FIRE.replace("FIRE", "ICE").replace("BURNING", "FROZEN").replace("fireArrow", "iceArrow") : FIRE);
    }

    public static JsonObject params() {
        return JsonParser.parseString("""
                {"range":16,"damageRatio":1.15,"projectileSpeed":1.6,"projectileHitRadius":0.6,
                 "conditionChance":100,"inheritedConditionChance":100,"conditionDurationTicks":100,"inheritanceDurationTicks":2980}
                """).getAsJsonObject();
    }

    @Test public void readsValuesFromTheResolvedMasterAndRejectsMalformedNumbers() throws IOException {
        var p = params();
        var spark = program(false).resolve(p);
        assertEquals(1.15, spark.damage(), 0);
        assertEquals(100d, spark.directChance(), 0);
        assertEquals(2980, spark.inherited().grantTicks());
        assertEquals("BURNING", spark.inherited().palette().condition());
        var frozen = program(true).resolve(p).inherited();
        assertEquals("FROZEN", frozen.palette().condition());
        p.addProperty("conditionChance", 101);
        assertNull(program(true).resolve(p));
        p.addProperty("conditionChance", "100");
        assertNull(program(true).resolve(p));
        p.addProperty("conditionChance", 0);
        p.addProperty("conditionDurationTicks", 1.5);
        assertNull(program(true).resolve(p));
        p.addProperty("conditionDurationTicks", 40);
        p.remove("inheritanceDurationTicks");
        assertNull(program(true).resolve(p));
    }

    @Test public void rejectsMasteryConflictsBeforePublishing() throws IOException {
        var checked = program(false);
        var gate = InheritanceMasteryProgram.ImpactGate.ANY_IMPACT;
        var valid = new InheritanceMasteryProgram.Rule("fire", checked.id(), 600, false, 0, 0, gate);
        var paid = new InheritanceMasteryProgram.Rule("fire", checked.id(), 600, true, 0, 0, gate);
        var extra = new InheritanceMasteryProgram.Rule("fire", checked.id(), 600, false, 2, 5, gate);
        var live = new InheritanceMasteryProgram.Rule("fire", checked.id(), 600, false, 0, 0,
                InheritanceMasteryProgram.ImpactGate.LIVE_TARGET);
        checked.verifyInheritance(new InheritanceMasteryProgram.Plan(.5, .5, java.util.List.of(valid)));
        for (var invalid : java.util.List.of(paid, extra, live)) {
            var plan = new InheritanceMasteryProgram.Plan(.5, .5, java.util.List.of(invalid));
            assertThrows(IOException.class, () -> checked.verifyInheritance(plan));
        }
    }

    @Test public void rejectsUnknownOperationsFieldsAndDuplicateMembers() {
        for (String bad : new String[]{
                FIRE.replace("rangedElementalArrow", "arbitrary"), FIRE.replace("BURNING", "FROZEN"),
                FIRE.replace("\"extraProjectile\":false", "\"extraProjectile\":true"),
                FIRE.replace("\"version\":1", "\"version\":1,\"version\":1"),
                FIRE.replace("\"damage\":\"damageRatio\"", "\"unexpected\":true,\"damage\":\"damageRatio\"")}) {
            assertThrows(IOException.class, () -> ElementalArrowProgram.parse(ElementalArrowProgram.FIRE_ID, bad));
        }
        assertThrows(IOException.class, () -> ElementalArrowProgram.parse("unknown", FIRE));
    }
}
