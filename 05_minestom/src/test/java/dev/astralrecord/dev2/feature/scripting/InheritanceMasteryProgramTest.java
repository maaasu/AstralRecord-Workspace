package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.InheritanceMasteryProgram.ImpactGate;
import java.io.IOException;
import java.util.List;
import org.junit.Test;

public class InheritanceMasteryProgramTest {
    private static final String DECLARATION = """
            {"version":2,
              "normalBowDamageMultiplierParameter":"normalAttackDamageMultiplier",
              "inheritedSkillDamageMultiplierParameter":"inheritedSkillDamageMultiplier",
              "inheritanceRulesParameter":"inheritanceBuffs",
              "consumeSourceSkillResourcesByDefault":true,"inheritanceOrder":"masterOrder",
              "impactGates":{"sharpshooter_piercing_line":"effectiveLiveTarget"}}
            """;
    private static final String MASTER = """
            {"normalAttackDamageMultiplier":0.5,"inheritedSkillDamageMultiplier":0.5,
             "inheritanceBuffs":[
                {"sourceSkillId":"skill:hunter_arrow_rain","buffId":"buff:hunter_arrow_rain_inheritance",
                 "durationConsumptionTicks":600},
                {"sourceSkillId":{"ref":"skill:sharpshooter_phantom_shot"},
                 "buffId":{"ref":"buff:sharpshooter_phantom_shot_inheritance"},"durationConsumptionTicks":600,
                 "consumeSourceSkillResources":false,"normalAttackExtraCount":2,"normalAttackExtraIntervalTicks":5},
                {"sourceSkillId":"skill:sharpshooter_piercing_line","buffId":"buff:sharpshooter_piercing_line_inheritance",
                 "durationConsumptionTicks":600,"consumeSourceSkillResources":true}]}
            """;

    @Test public void keepsMasterRowOrderAndResolvesTheSourceCostDefault() throws Exception {
        var program = InheritanceMasteryProgram.parse(DECLARATION);
        var current = program.resolve(params(MASTER));
        assertEquals(new InheritanceMasteryProgram.Plan(.5, .5, List.of(
                new InheritanceMasteryProgram.Rule("hunter_arrow_rain_inheritance", "hunter_arrow_rain", 600, true, 0, 0, ImpactGate.ANY_IMPACT),
                new InheritanceMasteryProgram.Rule("sharpshooter_phantom_shot_inheritance",
                        "sharpshooter_phantom_shot", 600, false, 2, 5, ImpactGate.ANY_IMPACT),
                new InheritanceMasteryProgram.Rule("sharpshooter_piercing_line_inheritance",
                        "sharpshooter_piercing_line", 600, true, 0, 0, ImpactGate.EFFECTIVE_LIVE_TARGET))), current);
        assertThrows(UnsupportedOperationException.class, () -> current.rules().clear());
        var changed = params(MASTER);
        changed.addProperty("normalAttackDamageMultiplier", .625);
        changed.addProperty("inheritedSkillDamageMultiplier", 1.125);
        var next = program.resolve(changed);
        assertEquals(.625d, next.normalBowDamageMultiplier(), 0);
        assertEquals(1.125d, next.inheritedSkillDamageMultiplier(), 0);
        assertEquals(current.rules(), next.rules());
    }

    @Test public void approvedPolicyCanChangeOmittedCostAndImpactGateWithoutChangingMaster() throws Exception {
        var policy = DECLARATION.replace("true", "false").replace("effectiveLiveTarget", "liveTarget");
        var plan = InheritanceMasteryProgram.parse(policy).resolve(params(MASTER));
        assertEquals(false, plan.rules().getFirst().consumeSourceSkillResources());
        assertEquals(true, plan.rules().getLast().consumeSourceSkillResources());
        assertEquals(ImpactGate.LIVE_TARGET, plan.rules().getLast().gate());
    }

    @Test public void resolvesMasterLevelOneBeforePublishingThePlan() throws Exception {
        var program = InheritanceMasteryProgram.parse(DECLARATION);
        var row = params("""
                {"id":"sharpshooter_inheritance_mastery", "implementationId":"sharpshooter_inheritance_mastery",
                 "maxLevel":1, "passive":{"bindRequired":true},
                 "levels":[{"level":1,"paramDeltas":{"normalAttackDamageMultiplier":0.125}},
                           {"level":2,"paramDeltas":{"normalAttackDamageMultiplier":0.25}}]}
                """);
        row.add("params", params(MASTER));
        var ready = program.resolveMasterRow(row);
        assertEquals(.625d, ready.normalBowDamageMultiplier(), 0);
        assertEquals(.5d, ready.inheritedSkillDamageMultiplier(), 0);
        assertEquals(3, ready.rules().size());
        row.getAsJsonObject("passive").addProperty("bindRequired", false);
        assertThrows(IOException.class, () -> program.resolveMasterRow(row));
    }

    @Test public void rejectsWrongTypesDuplicatesAndUnrecognizedDeclarationFields() {
        for (String invalid : List.of(
                DECLARATION.replace("\"version\":2", "\"version\":2,\"version\":2"),
                DECLARATION.replace("\"version\":2", "\"version\":2.000000000000000001"),
                DECLARATION.replace("\"version\":2", "\"version\":\"2\""),
                DECLARATION.replace("true", "\"true\""),
                DECLARATION.replace("effectiveLiveTarget", "missOnly"),
                DECLARATION.replace("impactGates", "impactUnknown"),
                DECLARATION.replace("masterOrder", "sort"),
                DECLARATION.replace("normalAttackDamageMultiplier", "inheritedSkillDamageMultiplier"),
                DECLARATION.replace("\"version\":2", "\"version\":2,\"run\":true"),
                DECLARATION + "{}", DECLARATION.replaceFirst("2,", "2, // non-JSON"))) {
            assertThrows(invalid, IOException.class, () -> InheritanceMasteryProgram.parse(invalid));
        }
    }

    @Test public void rejectsInvalidRestWithoutInventingFallbackNumbers() throws Exception {
        var program = InheritanceMasteryProgram.parse(DECLARATION);
        for (String invalid : List.of(
                MASTER.replaceFirst("0.5", "\"0.5\""),
                MASTER.replaceFirst("0.5", "1e1000"),
                MASTER.replaceFirst("600", "0"),
                MASTER.replaceFirst("600", "0.5"),
                MASTER.replaceFirst("600", "2147483648"),
                MASTER.replace("false", "\"false\""),
                MASTER.replace("false", "true"),
                MASTER.replace("\"normalAttackExtraCount\":2", "\"normalAttackExtraCount\":5"),
                MASTER.replace("\"normalAttackExtraIntervalTicks\":5", "\"normalAttackExtraIntervalTicks\":2147483647"),
                MASTER.replace(",\"normalAttackExtraIntervalTicks\":5", ""),
                MASTER.replace("buff:hunter_arrow_rain_inheritance", "skill:hunter_arrow_rain_inheritance"),
                MASTER.replace("skill:sharpshooter_piercing_line", "skill:hunter_arrow_rain"),
                MASTER.replace("buff:sharpshooter_piercing_line_inheritance", "buff:hunter_arrow_rain_inheritance"))) {
            assertThrows(invalid, IOException.class, () -> program.resolve(params(invalid)));
        }
        assertThrows(IOException.class, () -> program.resolve(new JsonObject()));
    }

    private static JsonObject params(String json) { return JsonParser.parseString(json).getAsJsonObject(); }
}
