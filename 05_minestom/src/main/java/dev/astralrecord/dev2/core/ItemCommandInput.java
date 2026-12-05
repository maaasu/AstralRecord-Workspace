package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.item.ItemEnhancement;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.stream.Stream;

/** アイテム名の空白を保ち、末尾の数量・強化値・対象名を切り分ける。 */
final class ItemCommandInput {
    private ItemCommandInput() {}

    record Grant(String item, int amount, String player) {}
    record Enhance(String selection, String level, String player) {}

    static Grant grant(String[] words, Predicate<String> knownItem, Predicate<String> online) {
        int last = words.length - 1;
        if (last < 0) return null;
        String input = join(words, words.length);
        if (last == 0 || knownItem.test(input)) return new Grant(input, 1, null);
        String tail = words[last];
        String before = join(words, last);
        int amount = positive(tail);
        boolean knownBefore = knownItem.test(before);
        if (last >= 2 && (!knownBefore || online.test(tail))) {
            String item = join(words, last - 1);
            int explicitAmount = positive(words[last - 1]);
            if (knownItem.test(item) && (explicitAmount > 0 || !knownBefore)) {
                return explicitAmount > 0 ? new Grant(item, explicitAmount, tail) : null;
            }
        }
        if (amount > 0) return new Grant(before, amount, null);
        if (online.test(tail)) {
            if (!knownBefore && last >= 2 && ItemEnhancement.isLevelInput(words[last - 1])) {
                int explicitAmount = positive(words[last - 1]);
                return explicitAmount > 0 ? new Grant(join(words, last - 1), explicitAmount, tail) : null;
            }
            return new Grant(before, 1, tail);
        }
        if (ItemEnhancement.isLevelInput(tail)) return null;
        return knownBefore ? new Grant(before, 1, tail) : new Grant(input, 1, null);
    }

    static Enhance enhance(String[] words, Predicate<String> online) {
        int level = words.length - 1;
        if (level < 1) return null;
        String tail = words[level];
        boolean numericPlayer = level >= 2 && ItemEnhancement.isLevelInput(words[level - 1]) && online.test(tail);
        String player = null;
        if (!ItemEnhancement.isLevelInput(tail) || numericPlayer) {
            player = tail;
            level--;
        }
        return level >= 1 && ItemEnhancement.isLevelInput(words[level])
                ? new Enhance(join(words, level), words[level], player) : null;
    }

    static String[] words(String text) {
        String stripped = text.strip();
        return stripped.isEmpty() ? new String[0] : stripped.split("\\s+");
    }

    static int positive(String value) {
        try {
            int parsed = Integer.parseInt(value);
            return Math.max(0, parsed);
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    static List<String> complete(Stream<String> choices, String input) {
        String prefix = input.toLowerCase(Locale.ROOT);
        return choices.filter(choice -> choice.toLowerCase(Locale.ROOT).startsWith(prefix)).distinct().toList();
    }

    record Tail(String before, String partial) {
        static Tail of(String input) {
            int boundary = input.lastIndexOf(' ');
            return boundary < 0 ? new Tail("", input)
                    : new Tail(input.substring(0, boundary).strip(), input.substring(boundary + 1));
        }

        List<String> complete(Stream<String> choices) {
            return ItemCommandInput.complete(choices, partial).stream().map(value -> before + " " + value).toList();
        }
    }

    private static String join(String[] words, int end) {
        return String.join(" ", Arrays.copyOf(words, end));
    }
}
