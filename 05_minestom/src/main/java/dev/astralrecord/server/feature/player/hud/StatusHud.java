package dev.astralrecord.server.feature.player.hud;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

/** Javaパックの個人情報HUDと戦闘リソースを一つのアクションバーに描画する。 */
public final class StatusHud {
    private static final Key GAMEPLAY = Key.key("astralrecord", "gameplay_hud");
    private static final Key DETAILS = Key.key("astralrecord", "gameplay_hud_details");
    private static final Key PLAYER = Key.key("astralrecord", "profile_hud_player");
    private static final Key CLASS = Key.key("astralrecord", "profile_hud_class");
    private static final Key POINTS = Key.key("astralrecord", "profile_hud_points");
    private static final Key CLASS_NAME = Key.key("astralrecord", "profile_hud_class_name_compact");
    private static final Map<Integer, Integer> CLASS_NAME_ADVANCES = loadClassNameAdvances();

    private static final TextColor HEALTH = TextColor.color(0xe35f73);
    private static final TextColor HEALTH_PULSE = TextColor.color(0xffb092);
    private static final TextColor MANA = TextColor.color(0x68d8f5);
    private static final TextColor ENERGY = TextColor.color(0xebc165);
    private static final int FIRST_METER = 0xe910;
    private static final int FIRST_WIDE_METER = 0xe960;
    private static final int HEALTH_ICON = 0xe900;
    private static final int MANA_ICON = 0xe901;
    private static final int ENERGY_ICON = 0xe902;
    private static final int LEVEL_ICON = 0xe940;
    private static final int GOLD_ICON = 0xe941;
    private static final int CLASS_ICON = 0xe942;
    private static final int EXPERIENCE_ICON = 0xe943;
    private static final int POINTS_ICON = 0xe944;
    private static final int POSITIVE_SPACE = 0xe950;
    private static final int NEGATIVE_SPACE = 0xe955;
    private static final int PROFILE_LEFT_OF_CENTER = 142;
    private static final int VIEW_HALF_WIDTH = 154;
    private static final int RESOURCE_TARGET_WIDTH = 268;
    private static final int MIN_RESOURCE_GAP = 10;
    private static final int MAX_CLASS_NAME_WIDTH = 156;
    private static final Line EMPTY_LINE = new Line(Component.empty(), 0);
    private static final Component EMPTY_GAMEPLAY = Component.empty().font(GAMEPLAY);
    private static final Component EMPTY_PLAYER = Component.empty().font(PLAYER);
    private static final Component EMPTY_CLASS = Component.empty().font(CLASS);
    private static final Component EMPTY_POINTS = Component.empty().font(POINTS);
    private static final Component SLASH = Component.text("/", NamedTextColor.GRAY);
    private static final Component POINTS_SEPARATOR = Component.text(" / ", NamedTextColor.GRAY);
    private static final Component GOLD_SUFFIX = Component.text(" G", NamedTextColor.YELLOW);
    private static final Component TRIPLE_SPACE = Component.text("   ");
    private static final Component TRIPLE_SPACE_CLASS = Component.text("   ").font(CLASS);
    private static final Component QUAD_SPACE = Component.text("    ");
    private static final Component HEALTH_ICON_GLYPH = glyph(HEALTH_ICON, NamedTextColor.WHITE);
    private static final Component MANA_ICON_GLYPH = glyph(MANA_ICON, NamedTextColor.WHITE);
    private static final Component ENERGY_ICON_GLYPH = glyph(ENERGY_ICON, NamedTextColor.WHITE);
    private static final Component LEVEL_ICON_GLYPH = glyph(LEVEL_ICON, NamedTextColor.AQUA);
    private static final Component GOLD_ICON_GLYPH = glyph(GOLD_ICON, NamedTextColor.GOLD);
    private static final Component CLASS_ICON_GLYPH = glyph(CLASS_ICON, NamedTextColor.LIGHT_PURPLE);
    private static final Component EXPERIENCE_ICON_GLYPH = glyph(EXPERIENCE_ICON, NamedTextColor.AQUA);
    private static final Component POINTS_ICON_GLYPH = glyph(POINTS_ICON, NamedTextColor.YELLOW);
    private static final Component[] HEALTH_FILL = meterFillGlyphs(false, HEALTH);
    private static final Component[] HEALTH_PULSE_FILL = meterFillGlyphs(false, HEALTH_PULSE);
    private static final Component[] MANA_FILL = meterFillGlyphs(false, MANA);
    private static final Component[] ENERGY_FILL = meterFillGlyphs(false, ENERGY);
    private static final Component[] HEALTH_WIDE_FILL = meterFillGlyphs(true, HEALTH);
    private static final Component[] HEALTH_PULSE_WIDE_FILL = meterFillGlyphs(true, HEALTH_PULSE);
    private static final Component[] MANA_WIDE_FILL = meterFillGlyphs(true, MANA);
    private static final Component[] ENERGY_WIDE_FILL = meterFillGlyphs(true, ENERGY);
    private static final Component[] PERCENT_COMPONENTS = buildPercentComponents();
    private static final int[] PERCENT_WIDTHS = buildPercentWidths();
    private static final int SPACING_CACHE_LIMIT = 320;
    private static final Component[] SPACING_GAMEPLAY = buildSpacingCache();
    private static final int SPACE_WIDTH_1 = gameplayAdvance(' ');
    private static final int SPACE_WIDTH_3 = gameplayWidth("   ");
    private static final int SPACE_WIDTH_4 = gameplayWidth("    ");
    private static final int SLASH_WIDTH = gameplayAdvance('/');
    private static final int GOLD_SUFFIX_WIDTH = gameplayWidth(" G");
    private static final int POINTS_SEP_WIDTH = gameplayWidth(" / ");
    private static final int LV_PREFIX_WIDTH = gameplayWidth("Lv. ");
    private static final int CP_PREFIX_WIDTH = gameplayWidth("CP ");
    private static final int PP_PREFIX_WIDTH = gameplayWidth("PP ");

    private StatusHud() {}

    public record Gauge(double current, double maximum) {}

    /** スキルツリーワールド滞在中の現在クラスの未使用 CP と未使用 PP。 */
    public record SkillTreePoints(String className, long classPoints, long passivePoints) {}

    /** 職業表示名から装飾を除いたプレーン文字列を返す。空白時は fallbackId を返す。 */
    public static String plainClassName(String rawClassName, String fallbackId) {
        if (rawClassName == null || rawClassName.isBlank()) return fallbackId;
        String plain = MessageCatalog.plainText(rawClassName).strip();
        return plain.isBlank() ? fallbackId : plain;
    }

    /** 所持金・職業経験値・スキルツリーポイントは取得できた場合にだけ表示する。 */
    public record Profile(int level, String className, int classLevel, Long gold, Integer classProgressPercent,
                          SkillTreePoints skillTreePoints) {
        public Profile(int level, String className, int classLevel, Long gold, Integer classProgressPercent) {
            this(level, className, classLevel, gold, classProgressPercent, null);
        }
    }

    /** 利用できるリソースと個人情報を上側に重ね、戦闘の補足を通常の高さに残す。 */
    public static Component render(Gauge health, Gauge mana, Gauge energy, Profile profile, Component details,
                                   boolean wideMeter, long tick) {
        Line resources = resources(health, mana, energy, wideMeter, tick);
        if (details.equals(Component.empty())) {
            return profileLayers(profile, resources.width() / 2).append(resources.text());
        }
        // 任意のアイテム名や敵名の既定書体を保ったまま、従来の戦闘行と同様に幅を見積もる。
        int halfWidth = detailsWidth(details, false, false) / 2;
        return profileLayers(profile, halfWidth)
                .append(overlay(resources, halfWidth - resources.width() / 2))
                .append(details);
    }

    private static Line resources(Gauge health, Gauge mana, Gauge energy, boolean wideMeter, long tick) {
        Line first = null;
        Line second = null;
        Line third = null;
        int count = 0;
        int width = 0;
        if (valid(health)) {
            TextColor color = health.maximum() > 0 && health.current() / health.maximum() <= 0.25
                    && (tick / 10 & 1) == 0 ? HEALTH_PULSE : HEALTH;
            first = meter(health, HEALTH_ICON, color, wideMeter);
            width += first.width();
            count = 1;
        }
        if (valid(mana)) {
            Line line = meter(mana, MANA_ICON, MANA, wideMeter);
            if (count == 0) first = line;
            else second = line;
            width += line.width();
            count++;
        }
        if (valid(energy)) {
            Line line = meter(energy, ENERGY_ICON, ENERGY, wideMeter);
            if (count == 0) first = line;
            else if (count == 1) second = line;
            else third = line;
            width += line.width();
            count++;
        }
        if (count == 0) return EMPTY_LINE;
        if (count == 1) return first;

        int gap = MIN_RESOURCE_GAP;
        if (count == 3) {
            gap = Math.min(Math.max(MIN_RESOURCE_GAP, (RESOURCE_TARGET_WIDTH - width) / 2),
                    Math.max(0, (VIEW_HALF_WIDTH * 2 - width) / 2));
        }
        Component gapSpace = spacing(gap, GAMEPLAY);
        var result = Component.text().append(first.text()).append(gapSpace).append(second.text());
        if (count == 3) result.append(gapSpace).append(third.text());
        return new Line(result.build(), width + (count - 1) * gap);
    }

    private static boolean valid(Gauge value) {
        return value != null && Double.isFinite(value.current()) && value.current() >= 0
                && Double.isFinite(value.maximum()) && value.maximum() >= 0;
    }

    private static Line meter(Gauge value, int icon, TextColor color, boolean wide) {
        int meterStart = gameplayAdvance(icon) + 5;
        int meterWidth = wide ? 25 : 13;
        int fill = value.maximum() == 0 ? 0
                : (int) Math.round(Math.clamp(value.current() / value.maximum(), 0d, 1d) * 10);
        String current = amount(value.current());
        String maximum = amount(value.maximum());
        int valuesWidth = gameplayWidth(current) + SLASH_WIDTH + gameplayWidth(maximum) + 2;
        Component text = EMPTY_GAMEPLAY
                .append(spacing(meterStart, GAMEPLAY))
                .append(meterFillGlyph(icon, color, wide, fill))
                .append(spacing(-meterStart - meterWidth, GAMEPLAY))
                .append(iconGlyph(icon))
                .append(spacing(5, GAMEPLAY))
                .append(Component.text(current, NamedTextColor.WHITE))
                .append(spacing(1, GAMEPLAY))
                .append(SLASH)
                .append(spacing(1, GAMEPLAY))
                .append(Component.text(maximum, NamedTextColor.GRAY))
                .append(spacing(Math.max(0, meterWidth - valuesWidth), GAMEPLAY));
        return new Line(text, meterStart + Math.max(meterWidth, valuesWidth));
    }

    private static String amount(double value) {
        long tenths = Math.round(value * 10d);
        // 配布済み書体の最小単位を使い、残量があるリソースを0と区別する。
        if (tenths == 0 && value > 0d) return "0.1";
        return tenths % 10 == 0 ? Long.toString(tenths / 10) : (tenths / 10) + "." + (tenths % 10);
    }

    private static Component profileLayers(Profile profile, int halfWidth) {
        if (profile == null) return Component.empty();
        Line player = playerLine(profile);
        Line job = classLine(profile);
        Line points = EMPTY_LINE;
        if (profile.skillTreePoints() != null) {
            Line inlinePoints = pointsLine(profile.skillTreePoints(), CLASS);
            if (job.width() + SPACE_WIDTH_3 + inlinePoints.width() <= VIEW_HALF_WIDTH * 2) {
                job = new Line(job.text().append(TRIPLE_SPACE_CLASS).append(inlinePoints.text()),
                        job.width() + SPACE_WIDTH_3 + inlinePoints.width());
            } else {
                points = pointsLine(profile.skillTreePoints(), POINTS);
            }
        }
        int limit = VIEW_HALF_WIDTH - Math.max(points.width(), Math.max(player.width(), job.width()));
        int left = Math.clamp(-PROFILE_LEFT_OF_CENTER, -VIEW_HALF_WIDTH, Math.max(-VIEW_HALF_WIDTH, limit));
        return Component.empty()
                .append(overlay(points, halfWidth + left))
                .append(overlay(player, halfWidth + left))
                .append(overlay(job, halfWidth + left));
    }

    private static Line pointsLine(SkillTreePoints points, Key font) {
        String cpDigits = Long.toString(Math.max(0L, points.classPoints()));
        String ppDigits = Long.toString(Math.max(0L, points.passivePoints()));
        Component base = CLASS.equals(font) ? EMPTY_CLASS : POINTS.equals(font) ? EMPTY_POINTS : Component.empty().font(font);
        Component line = base
                .append(POINTS_ICON_GLYPH).append(Component.space())
                .append(Component.text("CP " + cpDigits, NamedTextColor.AQUA))
                .append(POINTS_SEPARATOR)
                .append(Component.text("PP " + ppDigits, NamedTextColor.LIGHT_PURPLE));
        int width = gameplayAdvance(POINTS_ICON) + SPACE_WIDTH_1
                + CP_PREFIX_WIDTH + gameplayWidth(cpDigits)
                + POINTS_SEP_WIDTH
                + PP_PREFIX_WIDTH + gameplayWidth(ppDigits);
        return new Line(line, width);
    }

    private static Line playerLine(Profile profile) {
        String levelDigits = Integer.toString(profile.level());
        Component line = EMPTY_PLAYER
                .append(LEVEL_ICON_GLYPH).append(Component.space())
                .append(Component.text("Lv. " + levelDigits, NamedTextColor.WHITE));
        int width = gameplayAdvance(LEVEL_ICON) + SPACE_WIDTH_1 + LV_PREFIX_WIDTH + gameplayWidth(levelDigits);
        if (profile.gold() != null) {
            String gold = formatWithCommas(profile.gold());
            line = line.append(TRIPLE_SPACE)
                    .append(GOLD_ICON_GLYPH).append(Component.space())
                    .append(Component.text(gold, NamedTextColor.WHITE))
                    .append(GOLD_SUFFIX);
            width += gameplayAdvance(GOLD_ICON) + SPACE_WIDTH_4 + gameplayWidth(gold) + GOLD_SUFFIX_WIDTH;
        }
        return new Line(line, width);
    }

    private static Line classLine(Profile profile) {
        var title = MessageCatalog.legacy(profile.className());
        var name = MessageCatalog.plainText(title);
        int nameWidth = classNameWidth(name);
        String levelDigits = Integer.toString(profile.classLevel());
        Component line = EMPTY_CLASS
                .append(CLASS_ICON_GLYPH).append(Component.space());
        int width = gameplayAdvance(CLASS_ICON) + SPACE_WIDTH_1;
        if (nameWidth > 0 && nameWidth <= MAX_CLASS_NAME_WIDTH) {
            line = line.append(classColours(title)).append(QUAD_SPACE);
            width += nameWidth + SPACE_WIDTH_4;
        }
        line = line.append(Component.text("Lv. " + levelDigits, NamedTextColor.WHITE));
        width += LV_PREFIX_WIDTH + gameplayWidth(levelDigits);
        if (profile.classProgressPercent() != null) {
            int pct = Math.clamp(profile.classProgressPercent(), 0, 100);
            line = line.append(TRIPLE_SPACE)
                    .append(EXPERIENCE_ICON_GLYPH).append(Component.space())
                    .append(PERCENT_COMPONENTS[pct]);
            width += gameplayAdvance(EXPERIENCE_ICON) + SPACE_WIDTH_4 + PERCENT_WIDTHS[pct];
        }
        return new Line(line, width);
    }

    private static Component classColours(Component source) {
        var rendered = Component.text(((TextComponent) source).content()).font(CLASS_NAME).color(source.color());
        for (Component child : source.children()) rendered = rendered.append(classColours(child));
        return rendered;
    }

    private static Component overlay(Line line, int left) {
        if (line.width() == 0) return Component.empty();
        // 描画した幅だけ字送りを戻して、後続の行の開始位置を保つ。
        return spacing(left, GAMEPLAY).append(line.text()).append(spacing(-left - line.width(), GAMEPLAY));
    }

    private static Component spacing(int width, Key font) {
        if (width == 0) return Component.empty();
        if (width >= -SPACING_CACHE_LIMIT && width <= SPACING_CACHE_LIMIT && GAMEPLAY.equals(font)) {
            return SPACING_GAMEPLAY[width + SPACING_CACHE_LIMIT];
        }
        return buildSpacing(width, font);
    }

    private static Component buildSpacing(int width, Key font) {
        if (width == 0) return Component.empty();
        int offset = width < 0 ? NEGATIVE_SPACE : POSITIVE_SPACE;
        int remaining = Math.abs(width);
        var glyphs = new StringBuilder();
        for (int bit = 4; bit >= 0; bit--) {
            int advance = 1 << bit;
            int count = remaining / advance;
            char glyph = (char) (offset + bit);
            for (int i = 0; i < count; i++) glyphs.append(glyph);
            remaining %= advance;
        }
        return Component.text(glyphs.toString()).font(font);
    }

    private static Component[] buildSpacingCache() {
        var cache = new Component[SPACING_CACHE_LIMIT * 2 + 1];
        for (int w = -SPACING_CACHE_LIMIT; w <= SPACING_CACHE_LIMIT; w++) {
            cache[w + SPACING_CACHE_LIMIT] = buildSpacing(w, GAMEPLAY);
        }
        return cache;
    }

    private static Component[] meterFillGlyphs(boolean wide, TextColor color) {
        int base = wide ? FIRST_WIDE_METER : FIRST_METER;
        var glyphs = new Component[11];
        for (int fill = 0; fill <= 10; fill++) {
            glyphs[fill] = glyph(base + fill, color);
        }
        return glyphs;
    }

    private static Component meterFillGlyph(int icon, TextColor color, boolean wide, int fill) {
        if (fill >= 0 && fill <= 10) {
            if (icon == HEALTH_ICON && HEALTH.equals(color)) return (wide ? HEALTH_WIDE_FILL : HEALTH_FILL)[fill];
            if (icon == HEALTH_ICON && HEALTH_PULSE.equals(color)) return (wide ? HEALTH_PULSE_WIDE_FILL : HEALTH_PULSE_FILL)[fill];
            if (icon == MANA_ICON && MANA.equals(color)) return (wide ? MANA_WIDE_FILL : MANA_FILL)[fill];
            if (icon == ENERGY_ICON && ENERGY.equals(color)) return (wide ? ENERGY_WIDE_FILL : ENERGY_FILL)[fill];
        }
        return glyph((wide ? FIRST_WIDE_METER : FIRST_METER) + fill, color);
    }

    private static Component iconGlyph(int icon) {
        return switch (icon) {
            case HEALTH_ICON -> HEALTH_ICON_GLYPH;
            case MANA_ICON -> MANA_ICON_GLYPH;
            case ENERGY_ICON -> ENERGY_ICON_GLYPH;
            default -> glyph(icon, NamedTextColor.WHITE);
        };
    }

    private static Component[] buildPercentComponents() {
        var components = new Component[101];
        for (int i = 0; i <= 100; i++) components[i] = Component.text(i + "%", NamedTextColor.AQUA);
        return components;
    }

    private static int[] buildPercentWidths() {
        var widths = new int[101];
        for (int i = 0; i <= 100; i++) widths[i] = gameplayWidth(i + "%");
        return widths;
    }

    private static String formatWithCommas(long value) {
        if (value >= 0L && value < 1_000L) return Long.toString(value);
        String digits = Long.toString(value);
        int start = value < 0L ? 1 : 0;
        int digitCount = digits.length() - start;
        if (digitCount <= 3) return digits;
        int commas = (digitCount - 1) / 3;
        var out = new char[digits.length() + commas];
        if (start == 1) out[0] = '-';
        int write = out.length - 1;
        int group = 0;
        for (int read = digits.length() - 1; read >= start; read--) {
            if (group == 3) {
                out[write--] = ',';
                group = 0;
            }
            out[write--] = digits.charAt(read);
            group++;
        }
        return new String(out);
    }

    private static Component glyph(int code, TextColor color) {
        return Component.text(Character.toString(code), color);
    }

    private static int gameplayWidth(String text) {
        int width = 0;
        for (int offset = 0, len = text.length(); offset < len;) {
            int glyph = text.codePointAt(offset);
            width += gameplayAdvance(glyph);
            offset += Character.charCount(glyph);
        }
        return width;
    }

    private static int gameplayAdvance(int glyph) {
        return switch (glyph) {
            case HEALTH_ICON, MANA_ICON -> 10;
            case LEVEL_ICON -> 7;
            case ENERGY_ICON, GOLD_ICON, CLASS_ICON, EXPERIENCE_ICON, POINTS_ICON -> 8;
            case ' ', '(', ')', '[', ']' -> 3;
            case '.', ',', ':', '|', '!' -> 2;
            default -> 6;
        };
    }

    private static int detailsWidth(Component component, boolean inheritedBold, boolean inheritedDetailsFont) {
        boolean bold = switch (component.decoration(TextDecoration.BOLD)) {
            case TRUE -> true;
            case FALSE -> false;
            case NOT_SET -> inheritedBold;
        };
        Key font = component.font();
        boolean detailsFont = font == null ? inheritedDetailsFont : DETAILS.equals(font);
        int width = 0;
        if (component instanceof TextComponent text) {
            String content = text.content();
            int boldAdvance = bold ? 1 : 0;
            for (int offset = 0, len = content.length(); offset < len;) {
                int glyph = content.codePointAt(offset);
                width += (detailsFont ? gameplayAdvance(glyph) : detailAdvance(glyph)) + boldAdvance;
                offset += Character.charCount(glyph);
            }
        }
        for (Component child : component.children()) width += detailsWidth(child, bold, detailsFont);
        return width;
    }

    private static int detailAdvance(int glyph) {
        return switch (glyph) {
            case ' ' -> 4;
            case '█' -> 5; // 26.3の標準Unifontで使われる詠唱ゲージの送り幅。
            default -> glyph < 128 ? 6 : 10;
        };
    }

    private static int classNameWidth(String name) {
        int width = 0;
        for (int offset = 0; offset < name.length();) {
            int glyph = name.codePointAt(offset);
            int advance = CLASS_NAME_ADVANCES.getOrDefault(glyph, 0);
            if (advance == 0) return 0;
            width += glyph == ' ' || glyph == 0x3000 ? advance * 3 / 4 : Math.ceilDiv((advance - 1) * 3, 4) + 1;
            offset += Character.charCount(glyph);
        }
        return width;
    }

    private static Map<Integer, Integer> loadClassNameAdvances() {
        try (var input = StatusHud.class.getResourceAsStream("class-name-glyph-advances.txt")) {
            if (input == null) return Map.of();
            var advances = new HashMap<Integer, Integer>();
            try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.US_ASCII))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] columns = line.split(" ", 2);
                    int glyph = Integer.parseInt(columns[0], 16);
                    int advance = Integer.parseInt(columns[1]);
                    if (!Character.isValidCodePoint(glyph) || advance <= 0 || advances.putIfAbsent(glyph, advance) != null)
                        return Map.of();
                }
            }
            return Map.copyOf(advances);
        } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException invalid) {
            ServerExceptions.report("StatusHud#loadClassNameAdvances", invalid);
            return Map.of();
        }
    }

    private record Line(Component text, int width) {}
}
