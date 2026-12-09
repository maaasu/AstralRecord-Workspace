package dev.astralrecord.server.shared.hud.panel;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;

/**
 * 1 行のタイトルに、絵柄の字形と文字をパネル座標（論理px）で重ねる。
 * 描画位置は直前までの字送りの合計なので、置く前に小数の空白で目的の x まで戻す・進める。
 * 最後にパネル幅まで進め、タイトルの中央寄せがパネルの中央になるようにする。
 */
public final class PanelCanvas {
    public enum Align { LEFT, CENTER, RIGHT }

    private static final double QUANTUM = 0.125;
    private static final TextColor WHITE = TextColor.color(0xFFFFFF);

    private final PanelGlyphs glyphs;
    private final List<Component> parts = new ArrayList<>();
    private final StringBuilder run = new StringBuilder();
    private Key runFont;
    private TextColor runColor;
    private double pen;

    public PanelCanvas(PanelGlyphs glyphs) {
        this.glyphs = glyphs;
    }

    /** 絵柄の字形を左端 x に置く。 */
    public PanelCanvas art(String name, double x) {
        var glyph = glyphs.glyph(name);
        moveTo(x);
        append(glyphs.artFont(), WHITE, glyph.character());
        pen += glyph.advance();
        return this;
    }

    /** 文字を置き、描いた幅（論理px）を返す。tracking は文字間に足す論理px。 */
    public double text(String styleName, String text, double x, Align align, int rgb, double tracking) {
        var style = glyphs.style(styleName);
        String shown = supported(text);
        double width = width(styleName, shown, tracking);
        double start = switch (align) {
            case LEFT -> x;
            case CENTER -> x - width / 2;
            case RIGHT -> x - width;
        };
        moveTo(start);
        double cursor = start;
        var color = TextColor.color(rgb);
        int index = 0;
        for (int i = 0; i < shown.length(); ) {
            int codePoint = shown.codePointAt(i);
            if (index > 0 && tracking != 0) moveTo(cursor);
            appendCodePoint(style.font(), color, codePoint);
            double advance = glyphs.advance(style, codePoint);
            pen += advance;
            cursor += advance + tracking;
            i += Character.charCount(codePoint);
            index++;
        }
        return width;
    }

    public double width(String styleName, String text, double tracking) {
        var style = glyphs.style(styleName);
        String shown = supported(text);
        double width = 0;
        int count = 0;
        for (int i = 0; i < shown.length(); ) {
            int codePoint = shown.codePointAt(i);
            width += glyphs.advance(style, codePoint);
            count++;
            i += Character.charCount(codePoint);
        }
        return width + Math.max(0, count - 1) * tracking;
    }

    /** 幅に収まらない文字列を末尾の「…」で切り詰める。 */
    public String fit(String styleName, String text, double maxWidth, double tracking) {
        String shown = supported(text);
        if (width(styleName, shown, tracking) <= maxWidth) return shown;
        int end = shown.length();
        while (end > 0) {
            end = shown.offsetByCodePoints(end, -1);
            String candidate = shown.substring(0, end) + "…";
            if (width(styleName, candidate, tracking) <= maxWidth) return candidate;
        }
        return "";
    }

    /** 字形のない文字を中黒に置き換え、制御文字と装飾記号を除く。 */
    public String supported(String text) {
        var out = new StringBuilder(text.length());
        text.codePoints().forEach(codePoint -> {
            if (Character.isISOControl(codePoint) || Character.getType(codePoint) == Character.FORMAT) return;
            out.appendCodePoint(glyphs.covers(codePoint) ? codePoint : '・');
        });
        return out.toString();
    }

    /** 幅に収まるよう、文字単位で折り返す。句読点と閉じ括弧は行頭に置かず前の行へ付ける。 */
    public List<String> wrap(String styleName, String text, double maxWidth) {
        var lines = new ArrayList<String>();
        for (String source : text.split("\n", -1)) {
            String paragraph = supported(source);
            var line = new StringBuilder();
            for (int i = 0; i < paragraph.length(); ) {
                int codePoint = paragraph.codePointAt(i);
                String next = line + new String(Character.toChars(codePoint));
                if (!line.isEmpty() && width(styleName, next, 0) > maxWidth && "、。，．）」』！？".indexOf(codePoint) < 0) {
                    lines.add(line.toString().stripTrailing());
                    line.setLength(0);
                    if (codePoint == ' ') {
                        i += Character.charCount(codePoint);
                        continue;
                    }
                }
                line.appendCodePoint(codePoint);
                i += Character.charCount(codePoint);
            }
            lines.add(line.toString());
        }
        return lines;
    }

    public Component finish(double width) {
        moveTo(width);
        flush();
        return Component.text().shadowColor(ShadowColor.none()).color(WHITE).append(parts).build();
    }

    private void moveTo(double x) {
        long steps = Math.round((x - pen) / QUANTUM);
        if (steps == 0) return;
        double remaining = steps * QUANTUM;
        boolean negative = remaining < 0;
        remaining = Math.abs(remaining);
        for (var space : glyphs.spaces()) {
            while (remaining + 1e-9 >= space.step()) {
                append(glyphs.artFont(), WHITE, negative ? space.negative() : space.positive());
                remaining -= space.step();
            }
        }
        pen += steps * QUANTUM;
    }

    private void append(Key font, TextColor color, char character) {
        switchRun(font, color);
        run.append(character);
    }

    private void appendCodePoint(Key font, TextColor color, int codePoint) {
        switchRun(font, color);
        run.appendCodePoint(codePoint);
    }

    private void switchRun(Key font, TextColor color) {
        if (font.equals(runFont) && color.equals(runColor)) return;
        flush();
        runFont = font;
        runColor = color;
    }

    private void flush() {
        if (run.isEmpty()) return;
        parts.add(Component.text(run.toString()).font(runFont).color(runColor));
        run.setLength(0);
    }
}
