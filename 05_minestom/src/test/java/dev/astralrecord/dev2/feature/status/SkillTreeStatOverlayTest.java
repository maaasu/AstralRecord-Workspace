package dev.astralrecord.dev2.feature.status;

import static org.junit.Assert.assertEquals;

import dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewEvaluation.Modifier;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class SkillTreeStatOverlayTest {
    @Test public void equipmentRequirementsUseUnequippedBase() {
        var tree = Map.of("STRENGTH", new Modifier(2d, .1d));
        var classes = Map.of("STRENGTH", 5d);
        assertEquals(8d, SkillTreeStatOverlay.requirementBonuses(classes, 5d, tree).get("STRENGTH"), 0);
        assertEquals(24d, SkillTreeStatOverlay.apply(tree, "STRENGTH", 20d), 0);
    }

    @Test public void maximumHealthTreeScalarDoesNotAlsoMultiplyVitalityDerivedHealth() {
        var tree = Map.of("VITALITY", new Modifier(2d, 0d), "MAX_HEALTH", new Modifier(0d, .5d));
        // Paper: 最大HPの直接補正 20×1.5、その後に体力由来 (5+2)×2。
        assertEquals(44d, CharacterHealth.calculate(0, 1, "adventurer", 1, Map.of(), List.of(), Map.of(),
                id -> null, id -> null, tree).maximumHealth(0), 0);
        assertEquals(30d, CharacterHealth.calculate(0, 1, "adventurer", 1, Map.of(), List.of(), Map.of(),
                id -> null, id -> null).maximumHealth(0), 0);
    }
}
