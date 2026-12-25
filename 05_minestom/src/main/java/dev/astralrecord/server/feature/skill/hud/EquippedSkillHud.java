package dev.astralrecord.server.feature.skill.hud;

import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.shared.hud.HudGlyphs;
import dev.astralrecord.server.shared.item.ItemTooltip;
import dev.astralrecord.server.shared.text.MessageCatalog;
import dev.astralrecord.server.feature.world.Worlds;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.minestom.server.entity.Player;

/** 既存の現在地HUDと同じ座標・配色で性能情報と装備スキルを描画する。 */
public final class EquippedSkillHud {
    private static final Key ICON_FONT = Key.key("astralrecord", "location_hud_icons");
    private static final Key BACKGROUND_FONT = Key.key("astralrecord", "quest_hud");
    private static final int LEFT = 10;
    private static final int SLOT_WIDTH = 20;
    private static final int RIGHT = 166;
    private static final int ICON_ADVANCE = 11;
    private static final int HEADING_ICON_SPACE = ICON_ADVANCE + 1;
    private static final int LOCATION_VALUE_GAP = 6;
    private static final int CHALLENGE_COLUMN_SPLIT = 94;
    private static final int CHALLENGE_LABEL_GAP = 5;
    private static final int CHALLENGE_SPLIT_GAP = 4;
    private static final int WHITE = 0;
    private static final int GRAY = 1;
    private static final int GOLD = 2;
    private static final int SECONDARY = 3;
    private static final int RED = 4;
    private static final int BACKGROUND_PADDING = 2;
    private static final int METRIC_LABEL_GAP = 3;
    private static final int METRIC_COLUMN_GAP = 9;
    private static final int PERFORMANCE_GREEN = 8;
    private static final int PERFORMANCE_RED = 9;
    private static final int PERFORMANCE_YELLOW = 10;
    private static final int MAX_ROWS = 32;
    private static final int MAX_BUFF_ROWS = 5;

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

    public record BuffEntry(String name, long remainingTicks, boolean negative, int iconGlyph) {}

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
    }

    static String formatWorldTime(long ticks) {
        long minutes = (Math.floorMod(ticks, 24_000L) * 60L / 1_000L + 360L) % 1_440L;
        int hours = (int) (minutes / 60L);
        int mins = (int) (minutes % 60L);
        return new String(new char[]{
                (char) ('0' + hours / 10),
                (char) ('0' + hours % 10),
                ':',
                (char) ('0' + mins / 10),
                (char) ('0' + mins % 10)
        });
    }

    private static String plain(String input) {
        return input == null ? null : MessageCatalog.plainText(input).strip();
    }

    /** プレイヤーに付与中のバフを HUD 表示用のエントリへ変換する。 */
    public static List<BuffEntry> collectBuffs(Player player, boolean showBuffs) {
        return collectBuffs(SkillBuffs.active(player), showBuffs);
    }

    /** アクティブなバフ一覧を HUD 表示用のエントリへ変換する。 */
    private static List<BuffEntry> collectBuffs(List<SkillBuffs.Active> active, boolean showBuffs) {
        if (active == null || active.isEmpty()) return List.of();
        var entries = new ArrayList<BuffEntry>(active.size());
        for (var buff : active) {
            if (!showBuffs && !buff.negative()) continue;
            entries.add(new BuffEntry(
                    buffLabel(buff),
                    buff.remainingTicks(),
                    buff.negative(),
                    buffIconGlyph(buff)));
        }
        return List.copyOf(entries);
    }

    private static String buffLabel(SkillBuffs.Active buff) {
        if (!buff.modifiers().isEmpty()) {
            String status = buff.modifiers().getFirst().status();
            String label = ItemTooltip.statusLabel(status);
            if (!label.isBlank()) return label;
        }
        String raw = buff.id();
        int sep = Math.max(raw.lastIndexOf('/'), raw.lastIndexOf(':'));
        if (sep >= 0 && sep + 1 < raw.length()) raw = raw.substring(sep + 1);
        return raw.replace('_', ' ');
    }

    private static int buffIconGlyph(SkillBuffs.Active buff) {
        if (!buff.modifiers().isEmpty()) {
            String status = buff.modifiers().getFirst().status().toUpperCase(Locale.ROOT);
            int glyph = switch (status) {
                case "ATTACK", "PHYSICAL_ATTACK", "STRENGTH" -> 0xEA02;
                case "DEFENSE", "VITALITY" -> 0xEA03;
                case "ATTACK_SPEED", "COOLDOWN_REDUCTION", "HASTE" -> 0xEA04;
                case "MOVEMENT_SPEED", "AGILITY" -> 0xEA05;
                case "MAGIC_ATTACK", "INTELLIGENCE" -> 0xEA06;
                case "MAGIC_DEFENSE" -> 0xEA07;
                case "CRITICAL_RATE", "LUCK" -> 0xEA08;
                case "CRITICAL_DAMAGE" -> 0xEA09;
                case "MP_REGEN", "MAX_MANA" -> 0xEA0A;
                case "HP_REGEN", "MAX_HEALTH" -> 0xEA0D;
                default -> 0;
            };
            if (glyph != 0) return glyph;
        }
        return buff.negative() ? 0xEA01 : 0xEA00;
    }

    private record LocationRow(String name, String value, int icon, int namePalette, int valuePalette) {}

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
        return render(entries, performance, messages, language, version, location, List.of());
    }

    public static Component render(List<Entry> entries, Performance performance,
                                   MessageCatalog messages, String language, int version, Location location,
                                   List<ChallengeHud.Row> challengeRows) {
        return render(entries, performance, messages, language, version, location, challengeRows, List.of());
    }

    public static Component render(List<Entry> entries, Performance performance,
                                   MessageCatalog messages, String language, int version, Location location,
                                   List<ChallengeHud.Row> challengeRows, List<BuffEntry> buffs) {
        if (!HudGlyphs.available() || (version != 6 && version != 7)) return Component.empty();
        var locationRows = locationRows(location, version == 7);
        boolean showPerformance = performance.hasMspt() || performance.hasPing();
        int headerRows = locationRows.size() + (showPerformance ? 1 : 0);
        int skillStart = headerRows == 0 ? 0 : headerRows + 1;
        int challengeStart = entries.isEmpty() ? headerRows : skillStart + entries.size() + 1;
        int baseRows = Math.min(MAX_ROWS, challengeStart + challengeRows.size());
        int buffStart = baseRows;
        int buffCount = 0;
        if (buffs != null && !buffs.isEmpty() && baseRows < MAX_ROWS) {
            int remaining = MAX_ROWS - baseRows;
            if (baseRows > 0 && remaining >= 2) {
                buffStart = baseRows + 1;
                remaining--;
            }
            buffCount = Math.min(MAX_BUFF_ROWS, Math.min(buffs.size(), remaining));
        }
        int rows = buffCount == 0 ? baseRows : buffStart + buffCount;
        if (rows == 0) return Component.empty();
        int textMarker = (rows - 1) / 2 * 8;
        int parity = ((rows - 1) & 1) * 128;
        var background = HudGlyphs.builder();
        var foreground = HudGlyphs.builder();
        for (int row = 0; row < locationRows.size(); row++) {
            appendLocation(background, foreground, locationRows.get(row), rows, row, textMarker, parity);
        }
        if (showPerformance) appendPerformance(background, foreground, performance, messages, language,
                rows, textMarker, parity, locationRows.size());
        if (!entries.isEmpty()) appendSkills(background, foreground, entries, messages, language, version,
                skillStart, rows, textMarker, parity);
        int maxChallenges = Math.max(0, baseRows - challengeStart);
        for (int index = 0; index < Math.min(challengeRows.size(), maxChallenges); index++) {
            appendChallenge(background, foreground, challengeRows.get(index), rows,
                    challengeStart + index, textMarker, parity);
        }
        for (int index = 0; index < buffCount; index++) {
            appendBuff(background, foreground, buffs.get(index), version, rows, buffStart + index, textMarker, parity);
        }
        return background.append(foreground.build().children()).build();
    }

    private static List<LocationRow> locationRows(Location location, boolean icons) {
        if (location == null || (location.world() == null && location.area() == null)) return List.of();
        var rows = new ArrayList<LocationRow>(4);
        if (location.world() != null) {
            String name = location.world();
            String time = location.time();
            int labelWidth = RIGHT - LEFT - (icons ? HEADING_ICON_SPACE : 0);
            if (time != null) labelWidth -= HudGlyphs.pixelWidth(time) + LOCATION_VALUE_GAP;
            int split = HudGlyphs.pixelPrefixEnd(name, labelWidth);
            rows.add(new LocationRow(name.substring(0, split).stripTrailing(), time, icons ? 0xeb00 : 0,
                    WHITE, SECONDARY));
            // 旧版と同様、長い地名は時計を残したまま後続行へ送る。
            if (split < name.length()) {
                String rest = name.substring(split).stripLeading();
                if (icons) {
                    int next = HudGlyphs.pixelPrefixEnd(rest, RIGHT - LEFT);
                    if (next < rest.length()) {
                        rows.add(new LocationRow(rest.substring(0, next).stripTrailing(), null, 0, WHITE, WHITE));
                        rest = rest.substring(next).stripLeading();
                    }
                }
                if (!rest.isEmpty()) rows.add(new LocationRow(rest, null, 0, WHITE, WHITE));
            }
        }
        if (location.area() != null) {
            int level = location.areaLevel() == null ? 0 : Math.max(0, location.areaLevel());
            rows.add(new LocationRow(location.area(), "Lv." + level, icons ? 0xeb01 : 0, SECONDARY, GOLD));
        }
        return rows;
    }

    private static void appendLocation(TextComponent.Builder background, TextComponent.Builder foreground,
                                       LocationRow location, int rows, int row, int textMarker, int parity) {
        int encoded = parity + row;
        String value = location.value();
        int valueWidth = value == null ? 0 : HudGlyphs.pixelWidth(value);
        int valueLeft = RIGHT - valueWidth;
        int nameRight = value == null ? RIGHT : valueLeft - LOCATION_VALUE_GAP;
        int minimumNameLeft = LEFT + (location.icon() == 0 ? 0 : HEADING_ICON_SPACE);
        String name = fit(location.name(), nameRight - minimumNameLeft);
        int nameWidth = HudGlyphs.pixelWidth(name);
        int nameLeft = nameRight - nameWidth;
        int inkRight = HudGlyphs.appendPixelText(foreground, name, nameWidth, nameLeft,
                textMarker + location.namePalette(), encoded, true);
        int inkLeft = name.isEmpty() ? valueLeft : nameLeft;
        if (location.icon() != 0 && (!name.isEmpty() || value != null)) {
            inkLeft -= HEADING_ICON_SPACE;
            HudGlyphs.appendGlyph(foreground, ICON_FONT, location.icon(), ICON_ADVANCE, textMarker + 7,
                    inkLeft, encoded);
        }
        if (value != null) {
            inkRight = HudGlyphs.appendPixelText(foreground, value, valueWidth, valueLeft,
                    textMarker + location.valuePalette(), encoded, true);
        }
        if (inkLeft < inkRight) appendBackground(background, rows, row, inkLeft, inkRight);
    }

    private static String fit(String text, int width) {
        int split = HudGlyphs.pixelPrefixEnd(text, width);
        if (split == text.length()) return text;
        int remaining = width - HudGlyphs.pixelWidth("…");
        return remaining < 0 ? "" : text.substring(0, HudGlyphs.pixelPrefixEnd(text, remaining)) + "…";
    }

    private static void appendChallenge(TextComponent.Builder background, TextComponent.Builder foreground,
                                        ChallengeHud.Row challenge, int rows, int row, int textMarker, int parity) {
        int encoded = parity + row;
        ChallengeHud.Cell left = challenge.left();
        ChallengeHud.Cell right = challenge.right();
        int inkRight;
        if (right == null) {
            inkRight = appendChallengeCell(foreground, left, LEFT, RIGHT, textMarker, encoded, true);
        } else {
            int minimum = Math.min(RIGHT, LEFT + HudGlyphs.pixelWidth(left.label()) + CHALLENGE_LABEL_GAP);
            int maximum = Math.max(minimum, RIGHT - challengeCellWidth(right));
            int preferred = Math.max(CHALLENGE_COLUMN_SPLIT, LEFT + challengeCellWidth(left) + CHALLENGE_LABEL_GAP);
            // 両方のラベルを守りながら、右列が収まる範囲で左列を広げる。
            int split = Math.clamp(preferred, minimum, maximum);
            int leftEnd = appendChallengeCell(foreground, left, LEFT, Math.min(RIGHT, split - CHALLENGE_LABEL_GAP),
                    textMarker, encoded, false);
            int rightEnd = appendChallengeCell(foreground, right, Math.max(LEFT, split), RIGHT, textMarker, encoded, false);
            inkRight = Math.max(leftEnd, rightEnd);
        }
        if (inkRight > LEFT) appendBackground(background, rows, row, LEFT, inkRight);
    }

    private static int challengeCellWidth(ChallengeHud.Cell cell) {
        int labelWidth = HudGlyphs.pixelWidth(cell.label());
        if (cell.value() == null) return labelWidth;
        return labelWidth + (labelWidth == 0 ? 0 : CHALLENGE_SPLIT_GAP) + HudGlyphs.pixelWidth(cell.value());
    }

    private static int appendChallengeCell(TextComponent.Builder foreground, ChallengeHud.Cell cell, int left, int right,
                                           int textMarker, int encoded, boolean alignValueRight) {
        if (right <= left) return left;
        int tone = switch (cell.tone()) {
            case GRAY -> GRAY;
            case WHITE -> WHITE;
            case GOLD -> GOLD;
            case RED -> RED;
        };
        String value = cell.value();
        if (value == null) {
            return HudGlyphs.appendPixelText(foreground, cell.label(), right - left, left,
                    textMarker + tone, encoded, true);
        }
        int labelGap = alignValueRight ? CHALLENGE_LABEL_GAP : CHALLENGE_SPLIT_GAP;
        int labelMax = Math.max(0, right - left);
        int labelWidth = Math.min(HudGlyphs.pixelWidth(cell.label()), labelMax);
        int labelRight = HudGlyphs.appendPixelText(foreground, cell.label(), labelWidth, left,
                textMarker + GRAY, encoded, true);
        int valueLeft = labelWidth == 0 ? left : Math.min(right, left + labelWidth + labelGap);
        if (alignValueRight) {
            value = fit(value, right - valueLeft);
            valueLeft = Math.max(valueLeft, right - HudGlyphs.pixelWidth(value));
        }
        int valueMax = Math.max(0, right - valueLeft);
        if (valueMax <= 0) return labelRight;
        return Math.max(labelRight, HudGlyphs.appendPixelText(foreground, value, valueMax, valueLeft,
                textMarker + tone, encoded, true));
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
            int pingValue = performance.ping();
            int palette = pingValue < 50 ? PERFORMANCE_GREEN
                    : pingValue < 100 ? PERFORMANCE_YELLOW : PERFORMANCE_RED;
            int minLeft = performance.hasMspt() ? (LEFT + RIGHT) / 2 : LEFT;
            left = appendMetric(foreground, messages.text(language, "P_5675"), pingValue + "ms", palette,
                    minLeft, RIGHT, textMarker, encoded);
        }
        if (performance.hasMspt()) {
            double msptValue = performance.mspt();
            int palette = msptValue <= 25 ? PERFORMANCE_GREEN
                    : msptValue <= 40 ? PERFORMANCE_YELLOW : PERFORMANCE_RED;
            int right = performance.hasPing() ? left - METRIC_COLUMN_GAP : RIGHT;
            left = appendMetric(foreground, messages.text(language, "P_5674"), formatOneDecimal(msptValue), palette,
                    LEFT, right, textMarker, encoded);
        }
        appendBackground(background, rows, row, left, RIGHT - 1);
    }

    private static int appendMetric(TextComponent.Builder result, String label, String value, int palette,
                                    int minLeft, int right, int textMarker, int parity) {
        int valueLeft = Math.max(minLeft, right - HudGlyphs.pixelWidth(value));
        int labelRight = valueLeft - METRIC_LABEL_GAP;
        int labelLeft = Math.max(minLeft, labelRight - HudGlyphs.pixelWidth(label));
        HudGlyphs.appendPixelText(result, label, labelRight - labelLeft, labelLeft, textMarker + 1, parity, true);
        HudGlyphs.appendPixelText(result, value, right - valueLeft, valueLeft,
                textMarker + (palette & 7), parity | 64, true);
        return labelLeft;
    }

    private static String formatOneDecimal(double value) {
        if (Double.doubleToRawLongBits(value) >= 0L && value < 1_000_000d) {
            long tenths = Math.round(value * 10d);
            return (tenths / 10L) + "." + (tenths % 10L);
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static void appendBuff(TextComponent.Builder background, TextComponent.Builder foreground,
                                   BuffEntry buff, int version, int rows, int row, int textMarker, int parity) {
        int encoded = parity + row;
        String time = formatRemaining(buff.remainingTicks());
        int timeWidth = HudGlyphs.pixelWidth(time);
        int timeLeft = RIGHT - timeWidth;
        int iconSpace = version == 7 && buff.iconGlyph() != 0 ? HEADING_ICON_SPACE : 0;
        String name = fit(buff.name(), timeLeft - 5 - LEFT - iconSpace);
        if (iconSpace > 0) {
            HudGlyphs.appendGlyph(foreground, ICON_FONT, buff.iconGlyph(), ICON_ADVANCE, textMarker + 7, LEFT, encoded);
        }
        int palette = buff.negative() ? RED : PERFORMANCE_GREEN;
        int nameRight = HudGlyphs.appendPixelText(foreground, name, timeLeft - 5 - LEFT - iconSpace,
                LEFT + iconSpace, textMarker + (palette & 7), encoded + (palette >= 8 ? 64 : 0), true);
        int valueRight = Math.max(nameRight, HudGlyphs.appendPixelText(foreground, time, timeWidth, timeLeft,
                textMarker + GOLD, encoded, true));
        appendBackground(background, rows, row, LEFT, valueRight);
    }

    public static String formatRemaining(long ticks) {
        if (ticks < 1200L) return seconds(ticks);
        long totalSeconds = Math.max(0L, ticks / 20L);
        long minutes = totalSeconds / 60L;
        int seconds = (int) (totalSeconds % 60L);
        return minutes + (seconds < 10 ? ":0" : ":") + seconds;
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
