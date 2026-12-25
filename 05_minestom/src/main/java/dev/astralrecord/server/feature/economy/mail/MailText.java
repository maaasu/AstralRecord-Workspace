package dev.astralrecord.server.feature.economy.mail;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import dev.astralrecord.server.shared.text.MessageCatalog;

final class MailText {
    // 全角を含んでいても、本文のツールチップが横に大きく広がらない幅。
    private static final int LINE_WIDTH = 24;

    private MailText() {}

    static TextComponent parse(String text) {
        var parsed = MessageCatalog.legacy(text);
        return parsed instanceof TextComponent component ? component : Component.text().append(parsed).build();
    }

    static List<Component> lines(String body) {
        var lines = new ArrayList<Component>();
        for (String line : body.split("\\R", -1)) {
            var wrapped = new WrappedLine(lines);
            wrapped.add(parse(line), Style.empty());
            wrapped.finish();
        }
        return List.copyOf(lines);
    }

    /** Paper の本文色へ寄せる。マスターや本文が指定した強調色は残す。 */
    static Component bodyColor(Component source) {
        var adjusted = palette(source);
        return adjusted.colorIfAbsent(TextColor.color(0xe8e3d6));
    }

    private static Component palette(Component source) {
        var color = source.color();
        var adjusted = NamedTextColor.WHITE.equals(color) || NamedTextColor.GRAY.equals(color)
                ? source.color(TextColor.color(0xe8e3d6)) : source;
        return adjusted.children().isEmpty() ? adjusted
                : adjusted.children(adjusted.children().stream().map(MailText::palette).toList());
    }

    private static final class WrappedLine {
        private final List<Component> output;
        private TextComponent.Builder line = Component.text();
        private int width;

        WrappedLine(List<Component> output) {
            this.output = output;
        }

        void add(TextComponent text, Style inherited) {
            Style style = text.style().merge(inherited, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
            String content = text.content();
            int remaining = content.codePointCount(0, content.length());
            for (int start = 0; remaining > 0;) {
                if (width == LINE_WIDTH) finish();
                int count = Math.min(LINE_WIDTH - width, remaining);
                int end = content.offsetByCodePoints(start, count);
                line.append(Component.text(content.substring(start, end), style));
                width += count;
                remaining -= count;
                start = end;
            }
            for (Component child : text.children()) add((TextComponent) child, style);
        }

        void finish() {
            output.add(MailMenus.noItalic(line.build()));
            line = Component.text();
            width = 0;
        }
    }
}
