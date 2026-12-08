package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.Set;
import org.junit.Test;

public class SplitElementImpactProgramTest {
    private static final String DECLARATION = """
            {"version":1,"operation":"rangedSplitElementImpact",
             "projectile":{"range":"range","speed":"projectileSpeed","padding":"projectileHitRadius","trajectory":"straight","collision":"firstEntityOrBlock"},
             "damage":{"attack":"RANGED","base":"damageRatio","conditionBonus":"statusBonusRatio","matchAny":["BURNING","FROZEN"],"split":{"FIRE":0.5,"ICE":0.5}},
             "inherited":{"anchor":"effectiveMobImpact","target":"sameLivingTarget","multiplier":"inheritanceMastery","grant":"commonGrantOnceOnAcceptedCast"},
             "presentation":{"style":"thermalParadox","impact":"entityOrBlock"}}
            """;

    public static SplitElementImpactProgram program() throws IOException {
        return SplitElementImpactProgram.parse(DECLARATION);
    }

    public static JsonObject params() {
        return JsonParser.parseString("""
                {"range":18,"projectileSpeed":1.8,"projectileHitRadius":0.6,"damageRatio":1.2,
                 "statusBonusRatio":0.9,"inheritanceDurationTicks":2980}
                """).getAsJsonObject();
    }

    @Test public void resolvesMasterValuesWithApprovedConditionsAndBalancedWeights() throws IOException {
        var params = params();
        var plan = program().resolve(params);
        assertEquals(18d, plan.range(), 0);
        assertEquals(.5, plan.fire(), 0);
        assertEquals(.5, plan.ice(), 0);
        assertEquals(.9, plan.conditionBonus(), 0);
        assertEquals(Set.of("BURNING", "FROZEN"), plan.matchAny());
        var update = SplitElementImpactProgram.parse(DECLARATION.replace("0.5,\"ICE\":0.5", "0.7,\"ICE\":0.3"));
        assertEquals(.7, update.resolve(params).fire(), 0);
        params.remove("inheritanceDurationTicks");
        assertNull(program().resolve(params));
    }

    @Test public void rejectsAmbiguousAndOversizedEffects() {
        for (String bad : new String[]{
                DECLARATION.replace("BURNING", "POISON"),
                DECLARATION.replace("BURNING", "FROZEN"),
                DECLARATION.replace("0.5,\"ICE\":0.5", "0.7,\"ICE\":0.5"),
                DECLARATION.replace("effectiveMobImpact", "anyImpact"),
                DECLARATION.replace("\"FIRE\":0.5", "\"FIRE\":0.5,\"FIRE\":0.5"),
                DECLARATION.replace("\"trajectory\":\"straight\"", "\"trajectory\":true")}) {
            assertThrows(IOException.class, () -> SplitElementImpactProgram.parse(bad));
        }
    }
}
