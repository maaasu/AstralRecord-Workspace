package io.github.maaasu.astralRecord.feature.item.view;

import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.model.ItemTags;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** 所持品に保存せず、表示時に現在のマスターからアイテムタグの行を補います。 */
public final class ItemTagLore {
    private ItemTagLore() { }

    /** レアリティ・カテゴリを示す見出しの次にタグを表示します。 */
    static List<Component> render(List<Component> lines, @Nullable ItemModel model) {
        if (model == null || model.getTags().isEmpty()) return lines;

        String labels = model.getTags().stream().map(ItemTags::displayName).distinct().collect(Collectors.joining(" / "));
        Component row = Component.text("タグ  ", NamedTextColor.GRAY)
            .append(Component.text(labels, NamedTextColor.AQUA))
            .decoration(TextDecoration.ITALIC, false);
        if (lines.contains(row)) return lines;

        List<Component> rendered = new ArrayList<>(lines);
        rendered.add(Math.min(1, lines.size()), row);
        return rendered;
    }

    /** インベントリの送信処理を経由しないチャットのホバーにも同じ行を表示します。 */
    public static ItemStack forHover(ItemStack item, @Nullable ItemModel model) {
        if (model == null || model.getTags().isEmpty()) return item;

        ItemStack copy = item.clone();
        copy.editMeta(meta -> {
            List<Component> lore = meta.lore();
            meta.lore(render(lore == null ? List.of() : lore, model));
        });
        return copy;
    }
}
