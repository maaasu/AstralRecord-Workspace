package dev.astralrecord.dev2.feature.pet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public final class PetPeriodicHealingTest {
    @Test public void healAllAppliesImmediatelyThenOnceEachSecondBeforeDurationEnds() {
        var definitions = PetPeriodicHealing.parse(JsonParser.parseString("""
                [{"id":"rhythm","trigger":"PERIODIC","effect":"HEAL_ALL","value":0.025,
                  "cooldownSeconds":40,"durationSeconds":12}]
                """));
        var state = new PetPeriodicHealing.State();
        var amounts = new ArrayList<PetPeriodicHealing.Recovery>();
        for (int tick = 0; tick <= 300; tick += 4) {
            state.tick(tick, tick * 50L, definitions, List.of("rhythm"), .2, () -> true, () -> 0, amounts::add);
        }
        assertEquals(12, amounts.size());
        for (var recovery : amounts) {
            assertEquals(PetPeriodicHealing.Pool.ALL, recovery.pool());
            assertEquals(.03, recovery.ratio(), 1e-9);
        }
    }

    @Test public void noPulsesContinueAfterSummonIsUnavailableOrNoLongerKnowsSkill() {
        var definitions = PetPeriodicHealing.parse(JsonParser.parseString("""
                [{"id":"rhythm","trigger":"PERIODIC","effect":"HEAL_ALL","value":0.025,
                  "cooldownSeconds":40,"durationSeconds":12},
                 {"id":"invalid","trigger":"OWNER_HIT","effect":"HEAL_HP","value":0.02},
                 {"id":"overflow","trigger":"PERIODIC","effect":"HEAL_MP","value":1e100}]
                """));
        assertEquals(List.of("rhythm"), List.copyOf(definitions.keySet()));
        var state = new PetPeriodicHealing.State();
        var amounts = new ArrayList<PetPeriodicHealing.Recovery>();
        state.tick(0, 0, definitions, List.of(), 0, () -> true, () -> 0, amounts::add);
        assertTrue(amounts.isEmpty());
        state.tick(20, 1000, definitions, List.of("rhythm"), 0, () -> true, () -> 0, amounts::add);
        state.tick(40, 2000, definitions, List.of("rhythm"), 0, () -> false, () -> 0, amounts::add);
        state.tick(60, 3000, definitions, List.of("rhythm"), 0, () -> true, () -> 0, amounts::add);
        assertEquals(1, amounts.size());
        var newState = new PetPeriodicHealing.State();
        newState.tick(0, 0, definitions, List.of("rhythm"), 0, () -> true, () -> 0, amounts::add);
        newState.tick(20, 1000, definitions, List.of(), 0, () -> true, () -> 0, amounts::add);
        assertEquals(2, amounts.size());
    }
}
