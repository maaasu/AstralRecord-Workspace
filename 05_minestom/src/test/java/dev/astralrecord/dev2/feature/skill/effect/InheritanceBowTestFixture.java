package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.InheritanceMasteryProgram;
import dev.astralrecord.dev2.feature.scripting.InheritanceMasteryProgram.ImpactGate;
import dev.astralrecord.dev2.feature.skill.DeferredSkillPayment;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minestom.server.entity.Player;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/** 継承そのものを試すため、マスタの代わりに決定済みの型付き計画を与える。 */
final class InheritanceBowTestFixture {
    static final ImpactGate ANY = ImpactGate.ANY_IMPACT;
    static final ImpactGate LIVE = ImpactGate.LIVE_TARGET;
    static final ImpactGate EFFECTIVE = ImpactGate.EFFECTIVE_LIVE_TARGET;
    private static final Map<Resource, Double> COST = Map.of(Resource.ENERGY, 0d);
    private InheritanceBowTestFixture() {}

    static Resolved bound() {
        return new Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
    }

    static InheritanceMasteryProgram.Plan plan(String source, boolean spend, ImpactGate gate) {
        return new InheritanceMasteryProgram.Plan(.5, .5, List.of(
                new InheritanceMasteryProgram.Rule(source + "_fixture_grant", source, 600, spend, 0, 0, gate)));
    }

    static SkillEffects.ConditionEvents payment() {
        var source = new Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0, COST);
        return SkillEffects.ConditionEvents.withDeferredPayment(null, DeferredSkillPayment.capture(source, Map.of()));
    }

    static void assertPayment(Player expected, Player payer, Map<Resource, Double> costs) {
        assertSame(expected, payer);
        assertEquals(COST, costs);
    }
}
