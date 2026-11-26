package io.github.maaasu.astralRecord.feature.skilltree.model;

import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** 解放時に基本能力値をひとつ選ぶ補正です。 */
public record SkillTreeStatusChoice(double value, @NotNull List<Option> options) {
    public SkillTreeStatusChoice {
        options = List.copyOf(options);
    }

    public record Option(@NotNull StatusType status, @NotNull Material icon) {
    }

    public @Nullable Option find(@Nullable String statusId) {
        return options.stream().filter(option -> option.status().getId().equals(statusId)).findFirst().orElse(null);
    }

    /** 選択値が未保存の旧データには先頭の候補を適用します。 */
    public @Nullable Option resolve(@Nullable String statusId) {
        return statusId == null ? options.getFirst() : find(statusId);
    }
}
