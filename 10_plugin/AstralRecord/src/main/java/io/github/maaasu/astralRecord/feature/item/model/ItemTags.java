package io.github.maaasu.astralRecord.feature.item.model;

import io.github.maaasu.astralRecord.shared.masterdata.tag.MasterTagIds;
import org.jetbrains.annotations.NotNull;

/** アイテム一覧とツールチップで共通のタグ表示名を使用します。 */
public final class ItemTags {
    private ItemTags() { }

    /** カタログに定義された日本語名を返します。新しいタグも区別できるよう、未登録時はIDを返します。 */
    public static @NotNull String displayName(@NotNull String id) {
        var definition = MasterTagIds.find(id);
        return definition == null ? id : definition.displayName();
    }
}
