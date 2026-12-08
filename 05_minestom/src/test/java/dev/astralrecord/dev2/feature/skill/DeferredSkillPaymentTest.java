package dev.astralrecord.dev2.feature.skill;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

import static org.junit.Assert.*;

public final class DeferredSkillPaymentTest {
    @Test public void preservesAllCostsAndOriginalReductionAfterTheGrant() {
        var stats = new HashMap<>(Map.of("MANA_COST_REDUCTION", 50d, "ENERGY_COST_REDUCTION", 20d));
        var before = new SkillDefinition.Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0,
                Map.of(Resource.MANA,16d, Resource.ENERGY,25d, Resource.GUARD,3d));
        var payment = DeferredSkillPayment.capture(before, stats);
        stats.put("MANA_COST_REDUCTION",0d);
        stats.put("ENERGY_COST_REDUCTION",100d);
        assertTrue(payment.consume(() -> true, costs -> {
            assertEquals(Map.of(Resource.MANA,8d, Resource.ENERGY,20d, Resource.GUARD,3d), costs);
            assertThrows(UnsupportedOperationException.class, () -> costs.put(Resource.ENERGY,0d));
            return true;
        }));
    }

    @Test public void neverTouchesAStaleOwnerAndDoesNotTreatInsufficientFundsAsPayment() {
        var costs = new SkillDefinition.Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0,
                Map.of(Resource.MANA,8d, Resource.ENERGY,20d));
        var payment = DeferredSkillPayment.capture(costs, Map.of());
        var calls = new AtomicInteger();
        assertFalse(payment.consume(() -> false, ignored -> calls.incrementAndGet() > 0));
        assertEquals(0, calls.get());
        assertFalse(payment.consume(() -> true, incoming -> {
            assertEquals(2, incoming.size());
            calls.incrementAndGet();
            return false;
        }));
        assertEquals(1,calls.get());
    }

    @Test public void rejectsAnInvalidReductionBeforeItCanReachTheCombatPath() {
        var costs = new SkillDefinition.Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0,
                Map.of(Resource.MANA,8d));
        assertThrows(IllegalArgumentException.class, () ->
                DeferredSkillPayment.capture(costs, Map.of("MANA_COST_REDUCTION", Double.NaN)));
    }
}
