package dev.astralrecord.dev2.feature.challenge.panel;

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
final class PanelCanvas {
    enum Align { LEFT, CENTER }

    private static final double QUANTUM = 0.125;
    private static final TextColor WHITE = TextColor.color(0xFFFFFF);

    private final ChallengePanelGlyphs glyphs;
    private final List<Component> parts = new ArrayList<>();
    private final StringBuilder run = new StringBuilder();
    private Key runFont;
    private TextColor runColor;
    private double pen;

    PanelCanvas(ChallengePanelGlyphs glyphs) {
        this.glyphs = glyphs;
    }

    /** 絵柄の字形を左端 x に置く。 */
    PanelCanvas art(String name, double x) {
        var glyph = glyphs.glyph(name);
        moveTo(x);
        append(glyphs.artFont(), WHITE, glyph.character());
        pen += glyph.advance();
        return this;
    }

    /** 文字を置き、描いた幅（論理px）を返す。tracking は文字間に足す論理px。 */
    double text(String styleName, String text, double x, Align align, int rgb, double tracking) {
        var style = glyphs.style(styleName);
        String shown = supported(text);
        double width = width(styleName, shown, tracking);
        double start = align == Align.CENTER ? x - width / 2 : x;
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

    double width(String styleName, String text, double tracking) {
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
    String fit(String styleName, String text, double maxWidth, double tracking) {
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
    String supported(String text) {
        var out = new StringBuilder(text.length());
        text.codePoints().forEach(codePoint -> {
            if (Character.isISOControl(codePoint) || Character.getType(codePoint) == Character.FORMAT) return;
            out.appendCodePoint(glyphs.covers(codePoint) ? codePoint : '・');
        });
        return out.toString();
    }

    Component finish(double width) {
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
