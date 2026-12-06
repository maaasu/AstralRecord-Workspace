package dev.astralrecord.dev2.feature.skill.hud;

import dev.astralrecord.dev2.feature.skill.SkillLoadout;
import dev.astralrecord.dev2.shared.hud.HudGlyphs;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import dev.astralrecord.dev2.feature.world.Worlds;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;

/** 既存の現在地HUDと同じ座標・配色で性能情報と装備スキルを描画する。 */
public final class EquippedSkillHud {
    private static final Key ICON_FONT = Key.key("astralrecord", "location_hud_icons");
    private static final Key BACKGROUND_FONT = Key.key("astralrecord", "quest_hud");
    private static final int LEFT = 10;
    private static final int SLOT_WIDTH = 20;
    private static final int RIGHT = 166;
    private static final int BACKGROUND_PADDING = 2;
    private static final int METRIC_LABEL_GAP = 3;
    private static final int METRIC_COLUMN_GAP = 9;
    private static final int PERFORMANCE_GREEN = 8;
    private static final int PERFORMANCE_RED = 9;
    private static final int PERFORMANCE_YELLOW = 10;

    public enum State {
        READY("P_5677", PERFORMANCE_GREEN), MANA("P_5895", 4), ENERGY("P_5896", 4), BLOCKED("P_5897", 4), COOLDOWN(null, 6);

        private final String label;
        private final int palette;

        State(String label, int palette) {
            this.label = label;
            this.palette = palette;
        }
    }

    public record Entry(int slot, String name, long remainingTicks, State state) {}

    public record Performance(boolean showMspt, boolean showPing, double mspt, int ping) {
        private boolean hasMspt() { return showMspt && Double.isFinite(mspt) && mspt >= 0; }
        private boolean hasPing() { return showPing && ping >= 0; }
    }

    public record Location(String world, String area, String time, Integer areaLevel) {
        public Location(String world, String area, String time) { this(world, area, time, null); }
        public static Location of(Worlds.HudLocation source, boolean showWorld, boolean showArea) {
            return new Location(showWorld ? plain(source.world()) : null, showArea ? plain(source.defaultArea()) : null,
                    showWorld && source.time() != null ? formatWorldTime(source.time()) : null);
        }
        public Location withRegion(String name, int level) {
            if (area == null) return this;
            return new Location(world, name == null || name.isBlank() ? area : plain(name), time, Math.max(0, level));
        }
        int count() { return (world == null ? 0 : 1) + (area == null ? 0 : 1); }
    }

    static String formatWorldTime(long ticks) {
        long minutes = (Math.floorMod(ticks, 24_000L) * 60L / 1_000L + 360L) % 1_440L;
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60L, minutes % 60L);
    }

    private static String plain(String input) {
        return input == null ? null : PlainTextComponentSerializer.plainText().serialize(
                LegacyComponentSerializer.legacyAmpersand().deserialize(input.replace('§', '&'))).strip();
    }

    private record Metric(String label, String value, int palette) {}

    private EquippedSkillHud() {}

    /** 解放済み枠の順序を保ち、未設定・通常攻撃・左クリックの重複を省く。 */
    public static List<Entry> collect(SkillLoadout loadout, BiFunction<Integer, String, Entry> resolve) {
        var preset = loadout.selectedPreset();
        if (!preset.unlocked()) return List.of();
        var bindings = preset.active().subList(0, loadout.activeSlotCount());
        var entries = new ArrayList<Entry>(bindings.size() + 1);
        for (int index = 0; index < bindings.size(); index++) {
            var binding = bindings.get(index);
            if (binding == null || SkillLoadout.NORMAL_ATTACK.equals(binding)) continue;
            var entry = resolve.apply(index + 1, binding);
            if (entry != null) entries.add(entry);
        }
        var left = preset.leftClick();
        if (left != null && !SkillLoadout.NORMAL_ATTACK.equals(left) && bindings.stream().noneMatch(left::equalsIgnoreCase)) {
            var entry = resolve.apply(0, left);
            if (entry != null) entries.add(entry);
        }
        return List.copyOf(entries);
    }

    public static Component render(List<Entry> entries, Performance performance,
                                   MessageCatalog messages, String language, int version) {
        return render(entries, performance, messages, language, version, null);
    }

    public static Component render(List<Entry> entries, Performance performance,
                                   MessageCatalog messages, String language, int version, Location location) {
        if (!HudGlyphs.available() || (version != 6 && version != 7)) return Component.empty();
        boolean showPerformance = performance.hasMspt() || performance.hasPing();
        int layoutRows = location == null ? 0 : location.count();
        int headerRows = layoutRows + (showPerformance ? 1 : 0);
        if (entries.isEmpty() && headerRows == 0) return Component.empty();
        int skillStart = headerRows == 0 ? 0 : headerRows + 1;
        int rows = entries.isEmpty() ? headerRows : skillStart + entries.size() + 1;
        int textMarker = (rows - 1) / 2 * 8;
        int parity = ((rows - 1) & 1) * 128;
        var background = HudGlyphs.builder();
        var foreground = HudGlyphs.builder();
        if (location != null) {
            int row = 0;
            if (location.world() != null) appendLocation(background, foreground, location.world(),
                    location.time(), 0xeb00, rows, row++, textMarker, parity, version, false);
            if (location.area() != null) appendLocation(background, foreground, location.area(),
                    location.areaLevel() == null ? null : "Lv." + location.areaLevel(),
                    0xeb01, rows, row, textMarker, parity, version, true);
        }
        if (showPerformance) appendPerformance(background, foreground, performance, messages, language,
                rows, textMarker, parity, layoutRows);
        if (!entries.isEmpty()) appendSkills(background, foreground, entries, messages, language, version,
                skillStart, rows, textMarker, parity);
        return background.append(foreground.build().children()).build();
    }

    private static void appendLocation(TextComponent.Builder background, TextComponent.Builder foreground,
                                       String name, String time, int icon, int rows, int row, int textMarker,
                                       int parity, int version, boolean secondary) {
        int encoded = parity + row;
        int left = version == 7 ? LEFT + 16 : LEFT;
        if (version == 7) HudGlyphs.appendGlyph(foreground, ICON_FONT, icon, 11, textMarker + 7, LEFT, encoded);
        int timeWidth = time == null ? 0 : HudGlyphs.pixelWidth(time);
        int nameRight = time == null ? RIGHT : RIGHT - timeWidth - 6;
        int nameLeft = Math.max(left, nameRight - HudGlyphs.pixelWidth(name));
        HudGlyphs.appendPixelText(foreground, name, nameRight - nameLeft, nameLeft,
                textMarker + (secondary ? 2 : 1), encoded, true);
        if (time != null) HudGlyphs.appendPixelText(foreground, time, timeWidth, RIGHT - timeWidth,
                secondary ? textMarker + 6 : textMarker + 2, encoded, true);
        appendBackground(background, rows, row, version == 7 ? LEFT : nameLeft, RIGHT);
    }

    private static void appendSkills(TextComponent.Builder background, TextComponent.Builder foreground,
                                     List<Entry> entries, MessageCatalog messages, String language, int version,
                                     int start, int rows, int textMarker, int parity) {
        // 性能行がある場合は空行を挟む。すべての行に同じ行数を符号化する。
        int titleRow = parity + start;
        if (version == 7) HudGlyphs.appendGlyph(foreground, ICON_FONT, 0xEB02, 11, textMarker + 7, LEFT, titleRow);
        int titleLeft = version == 7 ? LEFT + 12 : LEFT;
        String cooldown = messages.text(language, "P_5678");
        int ctLeft = Math.max(titleLeft + 5, RIGHT - HudGlyphs.pixelWidth(cooldown));
        HudGlyphs.appendPixelText(foreground, messages.text(language, "P_5676"), ctLeft - titleLeft - 5,
                titleLeft, textMarker + 2, titleRow, true);
        int headerRight = HudGlyphs.appendPixelText(foreground, cooldown, RIGHT - ctLeft,
                ctLeft, textMarker + 1, titleRow, true);
        appendBackground(background, rows, start, LEFT, headerRight);

        for (int index = 0; index < entries.size(); index++) {
            var entry = entries.get(index);
            int row = start + index + 1;
            int encodedRow = parity + row;
            var state = entry.state();
            var name = entry.name().isBlank() ? messages.text(language, "P_5673") : entry.name();
            var slot = entry.slot() == 0 ? messages.text(language, "P_5679") : entry.slot() + ".";
            var value = state == State.COOLDOWN ? seconds(entry.remainingTicks()) : messages.text(language, state.label);
            int valueLeft = Math.max(LEFT + SLOT_WIDTH + 5, RIGHT - HudGlyphs.pixelWidth(value));
            HudGlyphs.appendPixelText(foreground, slot, SLOT_WIDTH, LEFT, textMarker + 1, encodedRow, true);
            HudGlyphs.appendPixelText(foreground, name, valueLeft - 5 - LEFT - SLOT_WIDTH,
                    LEFT + SLOT_WIDTH, textMarker, encodedRow, true);
            int valueRight = HudGlyphs.appendPixelText(foreground, value, RIGHT - valueLeft, valueLeft,
                    textMarker + (state.palette & 7), encodedRow + (state.palette >= 8 ? 64 : 0), true);
            appendBackground(background, rows, row, LEFT, valueRight);
        }
    }

    private static void appendPerformance(TextComponent.Builder background, TextComponent.Builder foreground,
                                          Performance performance, MessageCatalog messages, String language,
                                          int rows, int textMarker, int parity, int row) {
        int left = RIGHT;
        int encoded = parity + row;
        if (performance.hasPing()) {
            var ping = new Metric(messages.text(language, "P_5675"), performance.ping() + "ms",
                    performance.ping() < 50 ? PERFORMANCE_GREEN
                            : performance.ping() < 100 ? PERFORMANCE_YELLOW : PERFORMANCE_RED);
            int minLeft = performance.hasMspt() ? (LEFT + RIGHT) / 2 : LEFT;
            left = appendMetric(foreground, ping, minLeft, RIGHT, textMarker, encoded);
        }
        if (performance.hasMspt()) {
            var mspt = new Metric(messages.text(language, "P_5674"), String.format(Locale.ROOT, "%.1f", performance.mspt()),
                    performance.mspt() <= 25 ? PERFORMANCE_GREEN
                            : performance.mspt() <= 40 ? PERFORMANCE_YELLOW : PERFORMANCE_RED);
            int right = performance.hasPing() ? left - METRIC_COLUMN_GAP : RIGHT;
            left = appendMetric(foreground, mspt, LEFT, right, textMarker, encoded);
        }
        appendBackground(background, rows, row, left, RIGHT - 1);
    }

    private static int appendMetric(TextComponent.Builder result, Metric metric, int minLeft, int right,
                                    int textMarker, int parity) {
        int valueLeft = Math.max(minLeft, right - HudGlyphs.pixelWidth(metric.value()));
        int labelRight = valueLeft - METRIC_LABEL_GAP;
        int labelLeft = Math.max(minLeft, labelRight - HudGlyphs.pixelWidth(metric.label()));
        HudGlyphs.appendPixelText(result, metric.label(), labelRight - labelLeft, labelLeft, textMarker + 1, parity, true);
        HudGlyphs.appendPixelText(result, metric.value(), right - valueLeft, valueLeft,
                textMarker + (metric.palette() & 7), parity | 64, true);
        return labelLeft;
    }

    static String seconds(long ticks) {
        long tenths = ticks / 2 + ticks % 2;
        return tenths / 10 + "." + tenths % 10 + "s";
    }

    private static void appendBackground(TextComponent.Builder result, int rows, int row, int left, int right) {
        for (int x = left - BACKGROUND_PADDING; x < right + BACKGROUND_PADDING;) {
            int width = Integer.highestOneBit(right + BACKGROUND_PADDING - x);
            int encodedRow = row + (Integer.numberOfTrailingZeros(width) << 5);
            HudGlyphs.appendGlyph(result, BACKGROUND_FONT, 0xE010, 7, 128 + rows - 1, x, encodedRow);
            x += width;
        }
    }
}
