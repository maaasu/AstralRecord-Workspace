package dev.astralrecord.server.feature.player.hud;

import dev.astralrecord.server.ServerExceptions;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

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

    private StatusHud() {}

    public record Gauge(double current, double maximum) {}

    /** スキルツリーワールド滞在中の現在クラスの未使用 CP と未使用 PP。 */
    public record SkillTreePoints(String className, long classPoints, long passivePoints) {}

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
        List<Line> lines = new ArrayList<>(3);
        if (valid(health)) {
            TextColor color = health.maximum() > 0 && health.current() / health.maximum() <= 0.25
                    && (tick / 10 & 1) == 0 ? HEALTH_PULSE : HEALTH;
            lines.add(meter(health, HEALTH_ICON, color, wideMeter));
        }
        if (valid(mana)) lines.add(meter(mana, MANA_ICON, MANA, wideMeter));
        if (valid(energy)) lines.add(meter(energy, ENERGY_ICON, ENERGY, wideMeter));

        int width = lines.stream().mapToInt(Line::width).sum();
        int gap = MIN_RESOURCE_GAP;
        if (lines.size() == 3) {
            gap = Math.min(Math.max(MIN_RESOURCE_GAP, (RESOURCE_TARGET_WIDTH - width) / 2),
                    Math.max(0, (VIEW_HALF_WIDTH * 2 - width) / 2));
        }
        var result = Component.text();
        for (int index = 0; index < lines.size(); index++) {
            if (index > 0) result.append(spacing(gap, GAMEPLAY));
            result.append(lines.get(index).text());
        }
        return new Line(result.build(), width + Math.max(0, lines.size() - 1) * gap);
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
        int valuesWidth = gameplayWidth(current + "/" + maximum) + 2;
        Component text = Component.empty().font(GAMEPLAY)
                .append(spacing(meterStart, GAMEPLAY))
                .append(glyph((wide ? FIRST_WIDE_METER : FIRST_METER) + fill, color))
                .append(spacing(-meterStart - meterWidth, GAMEPLAY))
                .append(glyph(icon, NamedTextColor.WHITE))
                .append(spacing(5, GAMEPLAY))
                .append(Component.text(current, NamedTextColor.WHITE))
                .append(spacing(1, GAMEPLAY))
                .append(Component.text("/", NamedTextColor.GRAY))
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
            int gapWidth = gameplayWidth("   ");
            if (job.width() + gapWidth + inlinePoints.width() <= VIEW_HALF_WIDTH * 2) {
                job = new Line(job.text().append(Component.text("   ").font(CLASS)).append(inlinePoints.text()),
                        job.width() + gapWidth + inlinePoints.width());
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
        String cp = "CP " + Math.max(0L, points.classPoints());
        String pp = "PP " + Math.max(0L, points.passivePoints());
        Component line = Component.empty().font(font)
                .append(glyph(POINTS_ICON, NamedTextColor.YELLOW)).append(Component.space())
                .append(Component.text(cp, NamedTextColor.AQUA))
                .append(Component.text(" / ", NamedTextColor.GRAY))
                .append(Component.text(pp, NamedTextColor.LIGHT_PURPLE));
        int width = gameplayAdvance(POINTS_ICON) + gameplayWidth(" " + cp + " / " + pp);
        return new Line(line, width);
    }

    private static Line playerLine(Profile profile) {
        String level = "Lv. " + profile.level();
        Component line = Component.empty().font(PLAYER)
                .append(glyph(LEVEL_ICON, NamedTextColor.AQUA)).append(Component.space())
                .append(Component.text(level, NamedTextColor.WHITE));
        int width = gameplayAdvance(LEVEL_ICON) + gameplayWidth(" " + level);
        if (profile.gold() != null) {
            String gold = String.format(Locale.ROOT, "%,d", profile.gold());
            line = line.append(Component.text("   "))
                    .append(glyph(GOLD_ICON, NamedTextColor.GOLD)).append(Component.space())
                    .append(Component.text(gold, NamedTextColor.WHITE))
                    .append(Component.text(" G", NamedTextColor.YELLOW));
            width += gameplayAdvance(GOLD_ICON) + gameplayWidth("    " + gold + " G");
        }
        return new Line(line, width);
    }

    private static Line classLine(Profile profile) {
        var title = LegacyComponentSerializer.legacyAmpersand().deserialize(profile.className());
        var name = PlainTextComponentSerializer.plainText().serialize(title);
        int nameWidth = classNameWidth(name);
        String level = "Lv. " + profile.classLevel();
        Component line = Component.empty().font(CLASS)
                .append(glyph(CLASS_ICON, NamedTextColor.LIGHT_PURPLE)).append(Component.space());
        int width = gameplayAdvance(CLASS_ICON) + gameplayAdvance(' ');
        if (nameWidth > 0 && nameWidth <= MAX_CLASS_NAME_WIDTH) {
            line = line.append(classColours(title)).append(Component.text("    "));
            width += nameWidth + gameplayWidth("    ");
        }
        line = line.append(Component.text(level, NamedTextColor.WHITE));
        width += gameplayWidth(level);
        if (profile.classProgressPercent() != null) {
            String percent = Math.clamp(profile.classProgressPercent(), 0, 100) + "%";
            line = line.append(Component.text("   "))
                    .append(glyph(EXPERIENCE_ICON, NamedTextColor.AQUA)).append(Component.space())
                    .append(Component.text(percent, NamedTextColor.AQUA));
            width += gameplayAdvance(EXPERIENCE_ICON) + gameplayWidth("    " + percent);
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
        int offset = width < 0 ? NEGATIVE_SPACE : POSITIVE_SPACE;
        int remaining = Math.abs(width);
        var glyphs = new StringBuilder();
        for (int bit = 4; bit >= 0; bit--) {
            int advance = 1 << bit;
            glyphs.append(String.valueOf((char) (offset + bit)).repeat(remaining / advance));
            remaining %= advance;
        }
        return Component.text(glyphs.toString()).font(font);
    }

    private static Component glyph(int code, TextColor color) {
        return Component.text(Character.toString(code), color);
    }

    private static int gameplayWidth(String text) {
        return text.codePoints().map(StatusHud::gameplayAdvance).sum();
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
        int width = component instanceof TextComponent text
                ? text.content().codePoints()
                        .map(glyph -> (detailsFont ? gameplayAdvance(glyph) : detailAdvance(glyph)) + (bold ? 1 : 0))
                        .sum()
                : 0;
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
