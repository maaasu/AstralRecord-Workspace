package io.github.maaasu.astralRecord.feature.skilltree.model;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;

/** 解放済みノードと、その解放に使用した CP のクラス・基本能力値の選択結果を表します。 */
public record SkillTreeUnlockedNode(
        @NotNull String nodeId,
        @Nullable String consumedClassId,
        @Nullable String selectedStatus
) {
    public SkillTreeUnlockedNode(@NotNull String nodeId, @Nullable String consumedClassId) {
        this(nodeId, consumedClassId, null);
    }

    public SkillTreeUnlockedNode {
        nodeId = Objects.requireNonNull(nodeId, "nodeId").trim();
        consumedClassId = consumedClassId == null || consumedClassId.isBlank()
                ? null
                : consumedClassId.trim().toLowerCase(Locale.ROOT);
    }
}
