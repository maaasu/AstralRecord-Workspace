package dev.astralrecord.server.feature.quest.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.quest.service.QuestCatalog;
import dev.astralrecord.server.feature.quest.service.QuestService;
import dev.astralrecord.server.shared.hud.HudGlyphs;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/** Javaパックのクエスト追跡HUD互換版4へ、受注順の依頼と条件を送る。 */
public final class QuestTrackingHud {
    private static final int MAX_ROWS = 10;
    private static final int MAX_QUESTS = 3;
    private static final int LABEL_X = 26;
    private static final int OBJECTIVE_X = 31;
    private static final int GUIDE_CONTINUATION_X = LABEL_X + 8;
    private static final int OVERFLOW_X = 13;
    private static final int TEXT_RIGHT = 175;
    private static final int VALUE_MAX_WIDTH = 127;
    private static final int VALUE_GAP = 5;
    private static final int GUIDE_VALUE_GAP = 3;
    private static final int GUIDE_BIT = 16;
    private static final int BAR_X = 130;
    private static final int BAR_WIDTH = 18;
    private static final int TEXT_MARKER = 180;
    private static final int DIVIDER_MARKER = 221;
    private static final int TRACK_MARKER = 222;
    private static final int FILL_MARKER = 223;
    private static final int ICON_MARKER = 224;
    private static final int COMPLETE_FILL_MARKER = 225;
    private static final int SOLID_PIXEL = 0xE010;
    private static final Key SHAPE_FONT = Key.key("astralrecord", "quest_hud");

    private QuestTrackingHud() {}

    record Objective(String label, int current, int required) {}
    record Quest(String title, boolean ready, List<Objective> objectives) {}
    public record Guide(int chapterNumber, String title, int completed, int total, int nextNumber, String action) {}
    enum Kind { TITLE, OBJECTIVE, COMPLETE, OVERFLOW, GUIDE_TITLE, GUIDE_ACTION, GUIDE_CONTINUATION }
    record Row(Kind kind, String label, String value, int percent) {}

    public static Component render(QuestService.Page page, MessageCatalog messages, String language) {
        return render(page, messages, language, null);
    }

    public static Component render(QuestService.Page page, MessageCatalog messages, String language, Guide guide) {
        if (!HudGlyphs.available()) return Component.empty();
        var quests = quests(page);
        var result = new ArrayList<Row>(MAX_ROWS);
        appendGuideRows(result, guide, messages, language);
        result.addAll(rows(quests, messages, language, MAX_ROWS - result.size()));
        return glyphs(result);
    }

    private static void appendGuideRows(List<Row> rows, Guide guide, MessageCatalog messages, String language) {
        if (guide == null || guide.completed() < 0 || guide.completed() >= guide.total()
                || guide.nextNumber() < 1 || guide.nextNumber() > guide.total() || guide.action().isBlank()) return;

        String progress = guide.completed() + "/" + guide.total();
        String chapter = plain(messages.format(language, "hud_guide_chapter", "number", guide.chapterNumber()));
        String header = chapter + " " + guide.title();
        int headerWidth = TEXT_RIGHT - LABEL_X - GUIDE_VALUE_GAP - HudGlyphs.pixelWidth(progress);
        boolean fits = HudGlyphs.pixelWidth(header) <= headerWidth;
        rows.add(new Row(Kind.GUIDE_TITLE, fits ? header : chapter, progress, -1));
        if (!fits) rows.add(new Row(Kind.GUIDE_CONTINUATION, guide.title(), "", -1));

        String step = plain(messages.format(language, "hud_guide_next_step", "number", guide.nextNumber()));
        rows.add(new Row(Kind.GUIDE_ACTION, step, "", -1));
        String action = guide.action().strip();
        int lineBreak = action.indexOf('\n');
        int end = HudGlyphs.pixelPrefixEnd(action, TEXT_RIGHT - GUIDE_CONTINUATION_X);
        if (lineBreak >= 0) end = Math.min(end, lineBreak);
        rows.add(new Row(Kind.GUIDE_CONTINUATION, action.substring(0, end), "", -1));
        if (end < action.length()) {
            rows.add(new Row(Kind.GUIDE_CONTINUATION, action.substring(end).stripLeading().replace('\n', ' '), "", -1));
        }
    }

    /** Old 10-row Bedrock JSON panel payload. It is independent of the Java font assets. */
    public static String renderBedrock(QuestService.Page page, MessageCatalog messages, String language) {
        return bedrockText(rows(quests(page), messages, language));
    }

    private static List<Quest> quests(QuestService.Page page) {
        var quests = new ArrayList<Quest>();
        var activeQuests = page == null ? List.<JsonObject>of() : page.state().getAsJsonArray("activeQuests").asList().stream()
                .map(JsonElement::getAsJsonObject)
                .sorted(Comparator.comparingLong(QuestTrackingHud::acceptedAt)
                        .thenComparing(active -> active.get("questId").getAsString()))
                .toList();
        for (var active : activeQuests) {
            QuestCatalog.Quest quest = page.catalog().quest(active.get("questId").getAsString());
            if (quest == null) continue;
            var objectives = quest.objectives().stream().map(objective -> new Objective(plain(objective.label()),
                    Math.min(QuestService.progress(active, objective.id()), objective.amount()), objective.amount())).toList();
            quests.add(new Quest(plain(quest.name()), active.get("readyToTurnIn").getAsBoolean(), objectives));
        }
        return quests;
    }

    static String bedrockText(List<Row> rows) {
        if (rows.isEmpty()) return " ";
        var result = new java.util.StringJoiner("\n");
        for (var row : rows.stream().limit(MAX_ROWS).toList()) {
            String prefix = switch (row.kind()) {
                case TITLE -> "§6";
                case OBJECTIVE -> "§f◇ ";
                case COMPLETE -> "§a◆ ";
                case OVERFLOW -> "§7";
                case GUIDE_TITLE, GUIDE_ACTION, GUIDE_CONTINUATION ->
                        throw new IllegalArgumentException("Bedrock quest panel does not contain guide rows");
            };
            String value = sanitizeRow(row.value());
            String suffix = value.isEmpty() ? "" : "  " + value;
            int available = 160 - textWidth(prefix.substring(2)) - textWidth(suffix);
            String label = fit(sanitizeRow(row.label()), available);
            result.add(prefix + label + (label.isEmpty() ? suffix.stripLeading() : suffix));
        }
        return result.toString();
    }

    private static String sanitizeRow(String text) {
        var clean = new StringBuilder(text.length());
        text.codePoints().forEach(cp -> {
            int type = Character.getType(cp);
            if (cp == '§') return;
            if (Character.isWhitespace(cp) || Character.isISOControl(cp)
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR)
                clean.append(' ');
            else clean.appendCodePoint(cp);
        });
        return clean.toString().strip();
    }

    private static String fit(String text, int available) {
        if (textWidth(text) <= available) return text;
        int dots = textWidth("..");
        if (available < dots) return "";
        int limit = available - dots;
        int end = 0;
        while (end < text.length()) {
            int cp = text.codePointAt(end);
            limit -= glyphWidth(cp);
            if (limit < 0) break;
            end += Character.charCount(cp);
        }
        return text.substring(0, end).stripTrailing() + "..";
    }

    private static int textWidth(String text) { return text.codePoints().map(QuestTrackingHud::glyphWidth).sum(); }
    private static int glyphWidth(int cp) { return cp == ' ' ? 4 : cp < 128 ? 7 : 10; }

    private static long acceptedAt(JsonObject quest) {
        var time = quest.get("acceptedAtEpochMillis");
        // 受注時刻が保存されていない依頼は、時刻が分かる依頼の後に並べる。
        return time == null || time.isJsonNull() ? Long.MAX_VALUE : time.getAsLong();
    }

    static List<Row> rows(List<Quest> quests, MessageCatalog messages, String language) {
        return rows(quests, messages, language, MAX_ROWS);
    }

    private static List<Row> rows(List<Quest> quests, MessageCatalog messages, String language, int maxRows) {
        List<Row> rows = new ArrayList<>(maxRows);
        int displayed = 0;
        while (displayed < Math.min(MAX_QUESTS, quests.size())) {
            Quest quest = quests.get(displayed);
            List<Objective> objectives = quest.objectives();
            int available = maxRows - rows.size() - (displayed + 1 < quests.size() ? 1 : 0);
            int shown = objectives.size();
            if (shown + 1 > available) {
                if (displayed > 0) break;
                shown = available - 2;
            }
            String status = "";
            if (quest.ready()) {
                status = messages.text(language, "hud_ready");
            } else if (objectives.size() > 1) {
                long completed = objectives.stream().filter(objective -> objective.current() >= objective.required()).count();
                status = completed + "/" + objectives.size();
            }
            rows.add(new Row(Kind.TITLE, quest.title(), status, -1));
            for (Objective objective : objectives.subList(0, shown)) {
                int percent = (int) (100L * objective.current() / objective.required());
                Kind kind = percent >= 100 ? Kind.COMPLETE : Kind.OBJECTIVE;
                rows.add(new Row(kind, objective.label(), objective.current() + "/" + objective.required(), percent));
            }
            if (shown < objectives.size()) rows.add(overflow(messages, language, "hud_more_objectives", objectives.size() - shown));
            displayed++;
        }
        if (displayed < quests.size()) rows.add(overflow(messages, language, "hud_more_quests", quests.size() - displayed));
        return List.copyOf(rows);
    }

    private static Row overflow(MessageCatalog messages, String language, String key, int count) {
        return new Row(Kind.OVERFLOW, messages.format(language, key, "count", count), "", -1);
    }

    static Component glyphs(List<Row> rows) {
        if (rows.isEmpty()) return Component.empty();
        TextComponent.Builder result = HudGlyphs.builder();
        for (int index = 0; index < rows.size(); index++) {
            Row row = rows.get(index);
            int palette = switch (row.kind()) {
                case TITLE, GUIDE_TITLE -> 0;
                case OBJECTIVE, GUIDE_ACTION, GUIDE_CONTINUATION -> 1;
                case COMPLETE -> 2;
                case OVERFLOW -> 3;
            };
            int red = TEXT_MARKER + (rows.size() - 1) * 4 + palette;
            int shapeRow = rows.size() * 16 + index;
            boolean guide = switch (row.kind()) {
                case GUIDE_TITLE, GUIDE_ACTION, GUIDE_CONTINUATION -> true;
                default -> false;
            };
            int section = guide ? GUIDE_BIT : 0;
            int textRow = index | section;
            int labelX = switch (row.kind()) {
                case OBJECTIVE, COMPLETE, GUIDE_ACTION -> OBJECTIVE_X;
                case GUIDE_CONTINUATION -> GUIDE_CONTINUATION_X;
                default -> LABEL_X;
            };
            int valueX = TEXT_RIGHT - Math.min(VALUE_MAX_WIDTH, HudGlyphs.pixelWidth(row.value()));

            if (row.kind() == Kind.TITLE && index > 0 && rows.get(index - 1).kind() == Kind.GUIDE_CONTINUATION) {
                appendShape(result, SOLID_PIXEL, DIVIDER_MARKER, shapeRow, 1);
            }
            if (row.kind() == Kind.OVERFLOW) {
                HudGlyphs.appendPixelText(result, "…", LABEL_X - OVERFLOW_X, OVERFLOW_X, red, index, false);
            } else if (row.kind() != Kind.GUIDE_CONTINUATION) {
                int icon = row.kind() == Kind.GUIDE_ACTION ? SOLID_PIXEL + 4 : SOLID_PIXEL + 1 + palette;
                appendShape(result, icon, ICON_MARKER, shapeRow, palette | section);
            }
            int labelRight = row.value().isEmpty() ? TEXT_RIGHT : valueX - (guide ? GUIDE_VALUE_GAP : VALUE_GAP);
            if (row.percent() >= 0) appendProgress(result, row, labelX, valueX, shapeRow);
            HudGlyphs.appendPixelText(result, row.label(), labelRight - labelX, labelX, red, textRow, true);
            HudGlyphs.appendPixelText(result, row.value(), TEXT_RIGHT - valueX, valueX, red, textRow, true);
        }
        return result.build();
    }

    private static void appendProgress(TextComponent.Builder result, Row row, int labelX, int valueX, int shapeRow) {
        int room = valueX - 3 - BAR_WIDTH - BAR_X;
        if (room < 0) return;
        int shift = Math.min(room / 2, 7);
        if (HudGlyphs.pixelWidth(row.label()) > BAR_X + shift * 2 - 3 - labelX) return;
        int fill = Math.clamp((row.percent() * BAR_WIDTH + 50) / 100, 0, BAR_WIDTH);
        int variant = shift * 32 + fill;
        if (fill < BAR_WIDTH) appendShape(result, SOLID_PIXEL, TRACK_MARKER, shapeRow, variant);
        if (fill > 0) appendShape(result, SOLID_PIXEL,
                row.kind() == Kind.COMPLETE ? COMPLETE_FILL_MARKER : FILL_MARKER, shapeRow, variant);
    }

    private static void appendShape(TextComponent.Builder result, int glyph, int red, int green, int blue) {
        HudGlyphs.appendGlyph(result, SHAPE_FONT, glyph, 7, red, green, blue);
    }

    private static String plain(String text) {
        return PlainTextComponentSerializer.plainText().serialize(
                LegacyComponentSerializer.legacyAmpersand().deserialize(text.replace('§', '&')));
    }
}
