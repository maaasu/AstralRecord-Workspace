package dev.astralrecord.server.feature.challenge.panel;

import dev.astralrecord.server.shared.hud.panel.PanelCanvas;
import dev.astralrecord.server.shared.hud.panel.PanelGlyphs;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;

/**
 * ボス挑戦のカウントダウンで出すパネル。ボスのマスタの名前・二つ名・レベル・説明文（lore）・タグを一枚にまとめ、
 * 説明文は 10〜5 秒にかけて一文字ずつ表示する。
 */
public final class BossPanel {
    /** 表示する値と文言。言語ごとに用意する。 */
    public record Labels(String name, String epithet, String level, List<String> lore, List<String> tags,
                         String headRole, String loreLabel, String preparing, String imminent, String engage,
                         String recommended, String capacity, String banner) {
        public Labels {
            lore = List.copyOf(lore);
            tags = List.copyOf(tags);
        }
    }

    public static final int UPDATES = 40;
    public static final int START_BRIGHT = 40;
    public static final int START_DIM = 41;

    private static final double PANEL_WIDTH = 104;
    private static final double CENTER = PANEL_WIDTH / 2;
    private static final double COLUMN_CENTER = 89.5;
    private static final double PORTRAIT_CENTER = 14;
    private static final double LORE_LEFT = 30;
    private static final double LORE_WIDTH = 42.5;
    private static final double TAG_LIMIT = 72.5;
    private static final int LORE_LINES = 5;
    private static final int GOLD = 0xF3C970;

    private final PanelGlyphs glyphs;
    private final Labels labels;
    private final List<String> lore;
    private final int loreCharacters;
    private final String head;

    private BossPanel(PanelGlyphs glyphs, Labels labels, List<String> lore) {
        this.glyphs = glyphs;
        this.labels = labels;
        this.lore = List.copyOf(lore);
        this.loreCharacters = lore.stream().mapToInt(line -> line.codePointCount(0, line.length())).sum();
        this.head = glyphs.head(labels.headRole());
    }

    public static BossPanel create(PanelGlyphs glyphs, Labels labels) {
        return new BossPanel(glyphs, labels, wrap(new PanelCanvas(glyphs), labels.lore()));
    }

    /**
     * @param update 0〜39 はカウントダウン（0.25 秒ごと）、40 は開始の瞬間、41 は開始後の表示
     * @return タイトルに送る 1 行
     */
    public Component frame(int update) {
        var canvas = new PanelCanvas(glyphs);
        if (update >= START_BRIGHT) {
            common(canvas, 0, loreCharacters, labels.engage(), 0xFFECBE, Boolean.TRUE);
            canvas.art("banner.boss.0", 20);
            canvas.art("banner.boss.1", 52);
            canvas.text("b_banner", canvas.fit("b_banner", labels.banner(), 56, .8), CENTER, PanelCanvas.Align.CENTER,
                    update == START_BRIGHT ? 0xFFFFFF : 0xFFD696, .8);
            for (int i = 0; i < 10; i++) canvas.art("seg.bossgo", 3.3 + i * 9.75);
            return canvas.finish(PANEL_WIDTH);
        }
        double remaining = 10 - update * .25;
        int seconds = (int) Math.ceil(remaining);
        int revealed = Math.min(loreCharacters, (int) Math.round(loreCharacters * update / 20.0));
        boolean late = seconds <= 3;
        common(canvas, seconds, revealed, late ? labels.imminent() : labels.preparing(), late ? 0xFF8C64 : GOLD,
                late ? (update / 2) % 2 == 0 : null);
        for (int i = 0; i < seconds; i++) canvas.art(late ? "seg.late" : "seg.live", 3.3 + i * 9.75);
        return canvas.finish(PANEL_WIDTH);
    }

    private void common(PanelCanvas canvas, int seconds, int revealed, String status, int statusColor, Boolean pulse) {
        for (int piece = 0; piece < 8; piece++) canvas.art("panel.boss." + piece, (piece % 4) * 26);
        if (pulse != null) canvas.art(pulse ? "portraitglow.strong" : "portraitglow.soft", PORTRAIT_CENTER - 15);
        if (head != null) canvas.art(head, PORTRAIT_CENTER - 10);
        String name = canvas.fit("b_name", labels.name(), 80, .3);
        double width = canvas.text("b_name", name, CENTER, PanelCanvas.Align.CENTER, GOLD, .3);
        canvas.art("orn.boss.l", CENTER - width / 2 - 10);
        canvas.art("orn.boss.r", CENTER + width / 2 + 2);
        if (!labels.epithet().isBlank())
            canvas.text("b_title", canvas.fit("b_title", labels.epithet(), 90, 0), CENTER, PanelCanvas.Align.CENTER, 0xF0C48C, 0);
        canvas.text("b_level", canvas.fit("b_level", labels.level(), 20, 0), PORTRAIT_CENTER + 1, PanelCanvas.Align.CENTER,
                0xFFE2B4, 0);
        canvas.text("b_lore_label", labels.loreLabel(), LORE_LEFT + 1.4, PanelCanvas.Align.LEFT, 0xE2AE76, 0);
        int left = revealed;
        for (int i = 0; i < lore.size() && left > 0; i++) {
            String line = lore.get(i);
            int count = line.codePointCount(0, line.length());
            String shown = count <= left ? line : line.substring(0, line.offsetByCodePoints(0, left));
            left -= count;
            canvas.text("b_lore" + i, shown, LORE_LEFT, PanelCanvas.Align.LEFT, 0xE2D8CC, 0);
        }
        chips(canvas);
        canvas.art("medal.boss." + seconds, 77.5);
        canvas.text("b_status", canvas.fit("b_status", status, 24, 0), COLUMN_CENTER, PanelCanvas.Align.CENTER,
                statusColor, 0);
        canvas.text("b_row1", canvas.fit("b_row1", labels.recommended(), 24, 0), COLUMN_CENTER,
                PanelCanvas.Align.CENTER, 0xE8DDD0, 0);
        canvas.text("b_row2", canvas.fit("b_row2", labels.capacity(), 24, 0), COLUMN_CENTER,
                PanelCanvas.Align.CENTER, 0xE8DDD0, 0);
    }

    /** タグを札に入れて左から並べ、伝承欄の右端を越える札は出さない。 */
    private void chips(PanelCanvas canvas) {
        double x = LORE_LEFT;
        for (String tag : labels.tags()) {
            String shown = canvas.supported(tag);
            int pieces = (int) Math.ceil(canvas.width("b_tag", shown, 0) + 3);
            if (x + pieces > TAG_LIMIT) break;
            canvas.art("chip.l", x);
            for (int i = 1; i < pieces - 1; i++) canvas.art("chip.m", x + i);
            canvas.art("chip.r", x + pieces - 1);
            canvas.text("b_tag", shown, x + pieces / 2.0, PanelCanvas.Align.CENTER, 0xFFDCBE, 0);
            x += pieces + 1.2;
        }
    }

    /** 説明文を欄の幅で折り返す。句読点は行頭に置かず、5 行を超える分は末尾を「…」で切る。 */
    private static List<String> wrap(PanelCanvas canvas, List<String> source) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : source) {
            String text = canvas.supported(paragraph.strip());
            var current = new StringBuilder();
            for (int i = 0; i < text.length(); ) {
                int codePoint = text.codePointAt(i);
                i += Character.charCount(codePoint);
                String next = current + new String(Character.toChars(codePoint));
                if (!current.isEmpty() && canvas.width("b_lore0", next, 0) > LORE_WIDTH
                        && "、。，．）」』！？…".indexOf(codePoint) < 0) {
                    lines.add(current.toString());
                    current.setLength(0);
                }
                current.appendCodePoint(codePoint);
            }
            if (!current.isEmpty()) lines.add(current.toString());
        }
        if (lines.size() <= LORE_LINES) return lines;
        var kept = new ArrayList<>(lines.subList(0, LORE_LINES));
        String last = kept.get(LORE_LINES - 1);
        kept.set(LORE_LINES - 1, canvas.fit("b_lore0", last + "…", LORE_WIDTH, 0));
        return kept;
    }
}
