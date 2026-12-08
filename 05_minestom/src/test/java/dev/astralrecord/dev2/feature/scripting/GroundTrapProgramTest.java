package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import org.junit.Test;

public class GroundTrapProgramTest {
    private static final String DECLARATION = """
            {"version":1,"operation":"delayedGroundTrap","presentation":"frostTrap",
             "direct":{"anchor":"groundUnderAim","range":"range"},
             "inherited":{"anchor":"effectiveMobImpact","multiplier":"inheritanceMastery",
                "grant":"commonGrantOnceOnAcceptedCast"},
             "field":{"attack":"RANGED","element":"ICE","selection":"visibleSphere","radius":"radius","maxTargets":"maxTargets",
                "damage":"damageRatio","armTicks":12,"condition":{"type":"FROZEN",
                    "chance":"conditionChance","durationTicks":"conditionTicks","gate":"nonEvadedHpOrShieldDamage"}},
             "lifecycle":{"anchor":"fixedInCapturedInstance","cancel":"ownerLeavesOrDies"}}
            """;

    public static GroundTrapProgram program() throws IOException { return GroundTrapProgram.parse(DECLARATION); }

    public static JsonObject params() {
        return JsonParser.parseString("""
                {"range":4,"radius":2,"maxTargets":5,"damageRatio":0.9,"conditionChance":100,
                 "conditionTicks":40,"inheritanceDurationTicks":2980}
                """).getAsJsonObject();
    }

    @Test public void normalizesOnlyBoundedTimingAndMasterValues() throws Exception {
        var p = params();
        var trap = program().resolve(p);
        assertEquals(12, trap.armTicks());
        assertEquals(3, GroundTrapProgram.parse(DECLARATION.replace("\"armTicks\":12", "\"armTicks\":3")).resolve(p).armTicks());
        assertEquals(2980, trap.grantTicks());
        assertEquals(.9, trap.damage(), 0);
        p.addProperty("maxTargets", 11);
        assertNull(program().resolve(p));
        p.addProperty("maxTargets", 5);
        p.addProperty("conditionChance", "35");
        assertNull(program().resolve(p));
    }

    @Test public void rejectsUnknownShapesAndAnchorChangesBeforeActivation() {
        for (String declaration : new String[]{
                DECLARATION.replace("effectiveMobImpact", "anyImpact"),
                DECLARATION.replace("\"armTicks\":12", "\"armTicks\":0"),
                DECLARATION.replace("\"armTicks\":12", "\"armTicks\":12.5"),
                DECLARATION.replace("\"armTicks\":12", "\"armTicks\":81"),
                DECLARATION.replace("\"armTicks\":12", "\"armTicks\":12,\"armTicks\":12"),
                DECLARATION.replace("ownerLeavesOrDies", "always")}) {
            assertThrows(IOException.class, () -> GroundTrapProgram.parse(declaration));
        }
    }
}
