package dev.astralrecord.server.feature.player.status;

import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** 装備込みの値への補正と、装備条件に使う装備抜きの能力値を分ける。 */
public final class SkillTreeStatOverlay {
    private static final Set<String> PRIMARY = Set.of(
            "STRENGTH", "DEXTERITY", "INTELLIGENCE", "VITALITY", "AGILITY", "LUCK");

    private SkillTreeStatOverlay() {}

    static double apply(Map<String, Modifier> tree, String stat, double original) {
        var modifier = tree.get(stat);
        if (modifier == null) return original;
        double result = original + modifier.bonus(original);
        return Double.isFinite(result) ? result : original;
    }

    public static Map<String, Double> requirementBonuses(Map<String, Double> classes, double base,
                                                    Map<String, Modifier> tree) {
        if (tree.isEmpty()) return classes;
        var result = new HashMap<>(classes);
        for (String stat : PRIMARY) {
            if (tree.containsKey(stat)) {
                double unarmed = base + classes.getOrDefault(stat, 0d);
                result.put(stat, apply(tree, stat, unarmed) - base);
            }
        }
        return Map.copyOf(result);
    }
}
