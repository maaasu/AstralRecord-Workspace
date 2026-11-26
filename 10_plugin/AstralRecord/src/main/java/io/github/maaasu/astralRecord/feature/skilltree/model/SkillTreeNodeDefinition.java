package io.github.maaasu.astralRecord.feature.skilltree.model;

import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * filebase で定義されるスキルツリーノードのマスタデータです。
 */
public record SkillTreeNodeDefinition(
        @NotNull String nodeId,
        @NotNull String name,
        @NotNull Material icon,
        @NotNull List<String> tags,
        @NotNull SkillTreePointType pointType,
        int pointCost,
        @NotNull SkillTreeUnlockCondition unlockCondition,
        @NotNull List<SkillTreeNodeEffect> effects,
        @Nullable SkillTreeStatusChoice statusChoice
) {
    public SkillTreeNodeDefinition {
        pointCost = Math.max(0, pointCost);
        tags = List.copyOf(tags);
        unlockCondition = unlockCondition == null ? SkillTreeUnlockCondition.NONE : unlockCondition;
        effects = List.copyOf(effects);
    }

    public SkillTreeNodeDefinition(
            @NotNull String nodeId,
            @NotNull String name,
            @NotNull Material icon,
            @NotNull List<String> tags,
            @NotNull SkillTreePointType pointType,
            int pointCost,
            @NotNull List<SkillTreeNodeEffect> effects
    ) {
        this(nodeId, name, icon, tags, pointType, pointCost, SkillTreeUnlockCondition.NONE, effects);
    }

    public SkillTreeNodeDefinition(
            @NotNull String nodeId,
            @NotNull String name,
            @NotNull Material icon,
            @NotNull List<String> tags,
            @NotNull SkillTreePointType pointType,
            int pointCost,
            @NotNull SkillTreeUnlockCondition unlockCondition,
            @NotNull List<SkillTreeNodeEffect> effects
    ) {
        this(nodeId, name, icon, tags, pointType, pointCost, unlockCondition, effects, null);
    }

    public boolean hasStatusEffect() {
        return statusChoice != null || effects.stream().anyMatch(SkillTreeStatusEffect.class::isInstance);
    }

    public boolean acceptsStatusSelection(@Nullable String selectedStatus) {
        return statusChoice == null ? selectedStatus == null : statusChoice.find(selectedStatus) != null;
    }

    /** 解放済みノードに適用する候補を返します。 */
    public @Nullable SkillTreeStatusChoice.Option selectedOption(@Nullable SkillTreeUnlockedNode unlockedNode) {
        return unlockedNode == null || statusChoice == null ? null : statusChoice.resolve(unlockedNode.selectedStatus());
    }

    /**
     * スキル使用許可効果だけを返します。
     *
     * @return 定義順を維持したスキル使用許可効果
     */
    public @NotNull List<SkillTreeSkillEffect> skillEffects() {
        return effects.stream()
                .filter(SkillTreeSkillEffect.class::isInstance)
                .map(SkillTreeSkillEffect.class::cast)
                .toList();
    }

    /**
     * ステータス補正効果だけを返します。
     *
     * @return 定義順を維持したステータス補正効果
     */
    public @NotNull List<SkillTreeStatusEffect> statusEffects() {
        return effects.stream()
                .filter(SkillTreeStatusEffect.class::isInstance)
                .map(SkillTreeStatusEffect.class::cast)
                .toList();
    }
}
