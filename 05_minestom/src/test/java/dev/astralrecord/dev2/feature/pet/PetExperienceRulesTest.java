package dev.astralrecord.dev2.feature.pet;

import com.google.gson.JsonParser;
import org.junit.Test;
import static org.junit.Assert.*;

public final class PetExperienceRulesTest {
    @Test public void usesPaperMasterForBaseExperienceAndMilestoneProgress() {
        var rules = PetExperienceRules.parse(JsonParser.parseString("""
                {"wave":[0,90,35,140,60,185,95,230],
                 "combatGain":{"base":50,"perLevel":25},"gatheringGain":{"base":20,"perLevel":10},
                 "growthRateMin":0.25,"activityRate":2}
                """).getAsJsonObject());
        assertEquals(75, rules.combat().experience(0));
        assertEquals(300, rules.combat().experience(10));
        assertEquals(120, rules.gathering().experience(10));
        assertEquals(4560, rules.progress(5, 2280, 100).required());
        assertEquals(.50, rules.progress(5, 2280, 100).ratio(), 1e-9);
        assertEquals(14840, rules.progress(10, 20000, 100).current());
        assertTrue(rules.progress(100, 1L, 100).maxed());
    }

    @Test public void missingOrInvalidMasterAvoidsFalseProgressAndOverflow() {
        var rules = PetExperienceRules.parse(JsonParser.parseString("""
                {"wave":[0,"invalid"],"combatGain":{"base":1e100,"perLevel":1}}
                """).getAsJsonObject());
        assertNull(rules.progress(5, 0, 100));
        assertThrows(ArithmeticException.class, () -> rules.combat().experience(10));
    }
}
