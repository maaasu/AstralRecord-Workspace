package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;

public final class MagicArcaneFlow {
    private static final Tag<String> PREVIOUS = Tag.Transient("astralrecord.skill.arcane_flow_previous");

    private MagicArcaneFlow() {}

    public static double castTimeReduction(Player player, String nextId, boolean magic, Resolved active) {
        if (!magic || active == null) return 0;
        String previous = player.getTag(PREVIOUS);
        if (previous == null || previous.equals(nextId)) return 0;
        var raw = active.params().get("castTimeReductionPercent");
        double reduction = raw != null && raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isNumber()
                ? raw.getAsDouble() : 5;
        return Double.isFinite(reduction) ? Math.clamp(reduction, 0, 10) : 0;
    }

    public static void record(Player player, String skillId, Resolved active) {
        if (active == null) player.removeTag(PREVIOUS);
        else if (skillId != null && !skillId.isBlank()) player.setTag(PREVIOUS, skillId);
    }

    public static void clear(Player player) {
        player.removeTag(PREVIOUS);
    }
}
