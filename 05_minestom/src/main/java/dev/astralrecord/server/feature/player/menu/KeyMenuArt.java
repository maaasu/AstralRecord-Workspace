package dev.astralrecord.server.feature.player.menu;

import dev.astralrecord.server.shared.hud.panel.PanelCanvas;
import dev.astralrecord.server.shared.hud.panel.PanelCanvas.Align;
import dev.astralrecord.server.shared.hud.panel.PanelGlyphs;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;

/**
 * キー操作メニュー（メインメニュー・プレイヤー設定）の 1 コマを、パックの字形でタイトル 1 行に描く。
 * 位置は generate-menu-panel.py が書き出した配置（論理px）に従う。
 */
public final class KeyMenuArt {
    public static final int TITLE = 0xFFE9A0;
    public static final int WHITE = 0xFFFFFF;
    public static final int HOVER = 0xFFFFA0;
    public static final int DISABLED = 0xA0A0A0;
    public static final int CREAM = 0xFFF3D6;
    public static final int MUTED = 0xD8C8A8;
    public static final int INK = 0x3B2614;
    public static final int INK_NAME = 0x7A3B10;
    public static final int ON = 0x55FF55;
    public static final int OFF = 0xFF5555;
    public static final int CHOICE = 0x55FFFF;
    public static final int CHANGED = 0xFFFF55;

    private static final double PANEL_WIDTH = 104;
    private static final double CENTER = 52;
    private static final int DETAIL_LINES = 5;
    private static final String FALLBACK_ICON = "settings";

    /** 色付きの文字列。 */
    public record Span(String text, int color) {}

    /** 操作案内 1 組。1 文字のキーは小さいキー、それ以外は幅の広いキーで描く。 */
    public record Hint(List<String> keys, String label) {
        public Hint {
            keys = List.copyOf(keys);
        }
    }

    /**
     * 右の詳細欄。lines は折り返す前の段落。action を描けない場合は notice を中央に描く。
     */
    public record Detail(String icon, String name, List<Span> lines, Hint action, String notice) {
        public Detail {
            lines = List.copyOf(lines);
        }
    }

    /** メインメニューのボタン。 */
    public record Button(String label, int color, boolean enabled) {}

    /** 設定の 1 行。 */
    public record Row(String label, String value, int valueColor, boolean enabled) {}

    private final PanelGlyphs glyphs;
    private final List<String> roles;
    private final int rows;

    public KeyMenuArt(PanelGlyphs glyphs) {
        this.glyphs = glyphs;
        roles = glyphs.names("menu");
        rows = (int) glyphs.number("rows");
    }

    /** @return メインメニューのボタンの役割（左上から右へ、2 列）。閉じるは含まない */
    public List<String> roles() {
        return roles;
    }

    /** @return 一覧に一度に並べる行数 */
    public int rows() {
        return rows;
    }

    /**
     * メインメニューを描く。selected が buttons の数と同じなら閉じるを選んでいる。
     */
    public Component main(String title, List<Span> strip, String stripRight, List<Button> buttons, Button close,
                          int selected, Detail detail, List<Hint> keys) {
        var canvas = background("menu", title);
        strip(canvas, strip, stripRight);
        var columns = glyphs.numbers("menuColumns");
        double sword = glyphs.number("sword");
        double width = glyphs.number("buttonWidth");
        double inset = glyphs.number("iconInset");
        for (int i = 0; i < buttons.size(); i++) {
            var button = buttons.get(i);
            int row = i / 2;
            double x = columns.get(i % 2);
            if (!button.enabled()) canvas.art("dim." + row, x);
            if (i == selected) canvas.art("sel.half." + row, x - sword);
            int color = !button.enabled() ? DISABLED : i == selected ? HOVER : button.color();
            String label = canvas.fit("row" + row, button.label(), width - inset - 1.5, 0);
            canvas.text("row" + row, label, x + inset, Align.LEFT, color, 0);
        }
        int closeRow = rows() - 1;
        double listX = glyphs.number("listX");
        double listWidth = glyphs.number("listWidth");
        if (selected == buttons.size()) fullSelection(canvas, closeRow);
        canvas.text("row" + closeRow, canvas.fit("row" + closeRow, close.label(), listWidth - 12, 0),
                listX + listWidth / 2, Align.CENTER, selected == buttons.size() ? HOVER : close.color(), 0);
        detail(canvas, detail);
        keys(canvas, keys);
        return canvas.finish(PANEL_WIDTH);
    }

    /**
     * プレイヤー設定を描く。selected が -1 ならタブの行、0 以上なら rows の位置を選んでいる。
     * offset と total は一覧全体のうち表示している範囲で、スクロールのつまみに使う。
     */
    public Component settings(String title, List<String> tabs, int activeTab, List<Row> rows, int selected,
                              int offset, int total, Detail detail, List<Hint> keys) {
        var canvas = background("settings", title);
        var tabX = glyphs.numbers("tabs");
        double tabWidth = glyphs.number("tabWidth");
        double sword = glyphs.number("sword");
        canvas.art("tab.on", tabX.get(activeTab));
        if (selected < 0) canvas.art("tab.sel", tabX.get(activeTab) - sword);
        for (int i = 0; i < tabs.size() && i < tabX.size(); i++) {
            int color = i == activeTab ? (selected < 0 ? HOVER : WHITE) : DISABLED;
            canvas.text("strip", canvas.fit("strip", tabs.get(i), tabWidth - 3, 0), tabX.get(i) + tabWidth / 2,
                    Align.CENTER, color, 0);
        }
        double listX = glyphs.number("listX");
        double listWidth = glyphs.number("listWidth");
        double labelInset = glyphs.number("labelInset");
        double right = listX + listWidth - 2;
        for (int i = 0; i < rows.size() && i < rows(); i++) {
            var row = rows.get(i);
            String style = "row" + i;
            boolean chosen = i == selected;
            if (chosen) fullSelection(canvas, i);
            String value = canvas.fit(style, row.value(), listWidth / 2 - 4, 0);
            double valueWidth;
            if (chosen && row.enabled()) {
                canvas.art("arrow.r." + i, right - 1.5);
                valueWidth = canvas.text(style, value, right - 2.25, Align.RIGHT, row.valueColor(), 0);
                canvas.art("arrow.l." + i, right - 2.25 - valueWidth - 2.25);
                valueWidth += 4.5;
            } else {
                valueWidth = canvas.text(style, value, right, Align.RIGHT, row.enabled() ? row.valueColor() : DISABLED, 0);
            }
            int labelColor = !row.enabled() ? DISABLED : chosen ? HOVER : WHITE;
            String label = canvas.fit(style, row.label(), right - valueWidth - 2 - (listX + labelInset), 0);
            canvas.text(style, label, listX + labelInset, Align.LEFT, labelColor, 0);
        }
        scrollbar(canvas, offset, rows.size(), total);
        detail(canvas, detail);
        keys(canvas, keys);
        return canvas.finish(PANEL_WIDTH);
    }

    private PanelCanvas background(String kind, String title) {
        var canvas = new PanelCanvas(glyphs);
        for (int piece = 0; piece < 8; piece++) canvas.art("bg." + kind + "." + piece, (piece % 4) * 26);
        canvas.text("title", canvas.fit("title", title, 40, 0), CENTER, Align.CENTER, TITLE, 0);
        return canvas;
    }

    private void strip(PanelCanvas canvas, List<Span> left, String right) {
        double start = glyphs.number("stripLeft");
        double end = glyphs.number("stripRight");
        double rightWidth = 0;
        if (right != null && !right.isBlank()) {
            String shown = canvas.fit("strip", right, (end - start) / 2, 0);
            rightWidth = canvas.text("strip", shown, end, Align.RIGHT, MUTED, 0);
        }
        double x = start;
        double limit = end - rightWidth - 3;
        for (var span : left) {
            String shown = canvas.fit("strip", span.text(), limit - x, 0);
            if (shown.isEmpty()) break;
            x += canvas.text("strip", shown, x, Align.LEFT, span.color(), 0);
        }
    }

    private void fullSelection(PanelCanvas canvas, int row) {
        double sword = glyphs.number("sword");
        double left = glyphs.number("listX") - sword;
        canvas.art("sel.full." + row + ".0", left);
        canvas.art("sel.full." + row + ".1", left + (sword + glyphs.number("listWidth")) / 2);
    }

    private void scrollbar(PanelCanvas canvas, int offset, int visible, int total) {
        if (total <= visible || visible <= 0) return;
        int slots = rows();
        int length = Math.max(1, (int) Math.round(slots * (double) visible / total));
        int start = (int) Math.round((slots - length) * (double) offset / (total - visible));
        double x = glyphs.number("trackX");
        for (int row = start; row < start + length && row < slots; row++) canvas.art("thumb." + row, x);
    }

    private void detail(PanelCanvas canvas, Detail detail) {
        if (detail == null) return;
        double center = glyphs.number("detailCenter");
        double width = glyphs.number("detailWidth");
        String icon = "icon." + detail.icon();
        canvas.art(glyphs.hasGlyph(icon) ? icon : "icon." + FALLBACK_ICON, glyphs.number("detailIcon"));
        canvas.text("d_name", canvas.fit("d_name", detail.name(), width, 0), center, Align.CENTER, INK_NAME, 0);
        var lines = new ArrayList<Span>();
        for (var paragraph : detail.lines()) {
            for (String line : canvas.wrap("d_line0", paragraph.text(), width)) lines.add(new Span(line, paragraph.color()));
        }
        double left = center - width / 2;
        for (int i = 0; i < Math.min(DETAIL_LINES, lines.size()); i++) {
            var line = lines.get(i);
            String text = i == DETAIL_LINES - 1 && lines.size() > DETAIL_LINES
                    ? canvas.fit("d_line" + i, line.text() + "…", width, 0) : line.text();
            canvas.text("d_line" + i, text, left, Align.LEFT, line.color(), 0);
        }
        if (detail.action() != null) hints(canvas, List.of(detail.action()), "act", "d_action", center, INK);
        else if (detail.notice() != null)
            canvas.text("d_action", canvas.fit("d_action", detail.notice(), width, 0), center, Align.CENTER, INK_NAME, 0);
    }

    private void keys(PanelCanvas canvas, List<Hint> keys) {
        double center = (glyphs.number("keysLeft") + glyphs.number("keysRight")) / 2;
        hints(canvas, keys, "keys", "keys", center, CREAM);
    }

    private void hints(PanelCanvas canvas, List<Hint> hints, String row, String style, double center, int labelColor) {
        double small = glyphs.number("keySmall");
        double wide = glyphs.number("keyWide");
        double total = 0;
        for (var hint : hints) {
            for (String key : hint.keys()) total += (key.length() > 1 ? wide : small) + .5;
            total += 1 + canvas.width(style, hint.label(), 0) + 4;
        }
        double x = center - (total - 4) / 2;
        for (var hint : hints) {
            for (String key : hint.keys()) {
                boolean large = key.length() > 1;
                double keyWidth = large ? wide : small;
                canvas.art("key." + row + "." + (large ? "w" : "s"), x);
                canvas.text(style, key, x + keyWidth / 2, Align.CENTER, WHITE, 0);
                x += keyWidth + .5;
            }
            x += 1;
            x += canvas.text(style, hint.label(), x, Align.LEFT, labelColor, 0) + 4;
        }
    }
}
