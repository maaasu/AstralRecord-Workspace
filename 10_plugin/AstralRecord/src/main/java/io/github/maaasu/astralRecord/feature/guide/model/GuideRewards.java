package io.github.maaasu.astralRecord.feature.guide.model;

import org.jetbrains.annotations.NotNull;

import java.util.List;

/** ガイドマスターが定める章の達成報酬です。 */
public record GuideRewards(long gold, @NotNull List<Item> items) {
    public static final GuideRewards EMPTY = new GuideRewards(0, List.of());

    public GuideRewards {
        items = List.copyOf(items);
    }

    public boolean configured() {
        return gold > 0 || !items.isEmpty();
    }

    public record Item(@NotNull String itemId, @NotNull String category, int amount) {
    }
}
