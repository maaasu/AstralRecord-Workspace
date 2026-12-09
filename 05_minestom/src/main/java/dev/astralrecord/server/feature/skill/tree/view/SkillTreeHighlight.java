package dev.astralrecord.server.feature.skill.tree.view;

import java.util.Objects;
import java.util.Set;
import net.minestom.server.instance.block.Block;
import net.minestom.server.tag.Tag;
import net.minestom.server.tag.Taggable;

/** ログイン中の本人だけに適用するノードビームの表示設定。 */
public record SkillTreeHighlight(boolean skills, Set<String> statuses) {
    private static final SkillTreeHighlight DEFAULT = new SkillTreeHighlight(true, Set.of());
    private static final Tag<SkillTreeHighlight> SETTING = Tag.Transient("astralrecord:skilltree_highlight");

    public SkillTreeHighlight {
        statuses = Set.copyOf(statuses);
    }

    public static SkillTreeHighlight get(Taggable viewer) {
        return Objects.requireNonNullElse(viewer.getTag(SETTING), DEFAULT);
    }

    public void apply(Taggable viewer) {
        if (equals(DEFAULT)) viewer.removeTag(SETTING);
        else viewer.setTag(SETTING, this);
    }

    Block beam(SkillTreeViewPlan.Node node) {
        if (!statuses.isEmpty() && node.filterStatuses().stream().anyMatch(statuses::contains)) {
            return statuses.size() > 1 && node.filterStatuses().containsAll(statuses)
                    ? Block.MAGENTA_STAINED_GLASS : Block.PURPLE_STAINED_GLASS;
        }
        return skills && node.grantsSkill() ? Block.YELLOW_STAINED_GLASS : null;
    }
}
