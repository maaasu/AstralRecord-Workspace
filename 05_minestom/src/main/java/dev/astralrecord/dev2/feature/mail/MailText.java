package dev.astralrecord.dev2.feature.mail;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

final class MailText {
    // 全角を含んでいても、本文のツールチップが横に大きく広がらない幅。
    private static final int LINE_WIDTH = 24;

    private MailText() {}

    static TextComponent parse(String text) {
        return LegacyComponentSerializer.legacySection().deserialize(text.replace('&', '§'));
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
