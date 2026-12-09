package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.skill.scripting.program.ArcaneFlowProgram;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.server.infrastructure.master.MasterData;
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

    /**
     * 管理対象の評価。呼び出し側は同じマスタースナップショットの解決値と準備済み宣言を渡す。
     * 未準備時に旧実装へ戻さない。保留中の詠唱には返した数値だけを引き渡し、宣言を保持しない。
     */
    public static double managedCastTimeReduction(Player player, String nextId, boolean magic, Resolved active,
                                                   ArcaneFlowProgram program) {
        if (!magic || active == null || program == null) return 0d;
        return program.castTimeReduction(nextId, true, player.getTag(PREVIOUS), active.params());
    }

    /** 詠唱受付で固定したマスター・スクリプトの組だけを使い、世代が混ざった場合は旧実装へ戻らない。 */
    public static double pinnedCastTimeReduction(Player player, String nextId, boolean magic, Resolved active,
            MasterData.Snapshot master, String generation, ArcaneFlowProgram.Published published) {
        if (published == null || !published.matches(master, generation)) return 0d;
        return managedCastTimeReduction(player, nextId, magic, active, published.program());
    }

    public static void record(Player player, String skillId, Resolved active) {
        if (active == null) player.removeTag(PREVIOUS);
        else if (skillId != null && !skillId.isBlank()) player.setTag(PREVIOUS, skillId);
    }

    public static void clear(Player player) {
        player.removeTag(PREVIOUS);
    }
}
