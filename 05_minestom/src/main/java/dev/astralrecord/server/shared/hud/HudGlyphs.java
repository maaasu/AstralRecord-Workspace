package dev.astralrecord.server.shared.hud;

import dev.astralrecord.server.ServerExceptions;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

/** 画面固定HUDの座標を字形に渡し、アクションバー上で字送りを相殺する。 */
public final class HudGlyphs {
    private static final Key PIXEL_FONT = Key.key("astralrecord", "quest_hud_pixel_text");
    private static final Key SPACE_FONT = Key.key("astralrecord", "quest_hud_space");
    private static final int ELLIPSIS = '…';
    private static final int SHADOW_BIT = 32;
    private static final Map<Integer, Integer> ADVANCES = loadAdvances();

    private HudGlyphs() {}

    public static boolean available() {
        return ADVANCES.containsKey((int) '?') && ADVANCES.containsKey(ELLIPSIS);
    }

    public static TextComponent.Builder builder() {
        var result = Component.text().shadowColor(ShadowColor.none());
        for (TextDecoration decoration : TextDecoration.values()) result.decoration(decoration, false);
        return result;
    }

    public static int pixelWidth(String text) {
        return glyphs(text).map(HudGlyphs::advance).sum();
    }

    /** 画素フォントで指定幅に収まる先頭部分の文字列インデックスを返す。 */
    public static int pixelPrefixEnd(String text, int maxWidth) {
        int width = 0;
        int end = 0;
        while (end < text.length()) {
            int codePoint = text.codePointAt(end);
            if (!Character.isISOControl(codePoint)) {
                width += advance(supportedGlyph(codePoint));
                if (width > maxWidth) break;
            }
            end += Character.charCount(codePoint);
        }
        return end;
    }

    /** 指定行に本文を描き、字間の1pxを除くインクの右端を返す。 */
    public static int appendPixelText(TextComponent.Builder result, String text, int maxWidth, int x,
                                      int red, int row, boolean shadow) {
        if (!available() || maxWidth <= 0) return x;
        int[] glyphs = glyphs(text).toArray();
        int width = Arrays.stream(glyphs).map(HudGlyphs::advance).sum();
        boolean truncated = width > maxWidth;
        int displayed = 0;
        if (truncated) {
            int remaining = maxWidth - advance(ELLIPSIS);
            if (remaining < 0) return x;
            while (displayed < glyphs.length && remaining >= advance(glyphs[displayed])) {
                remaining -= advance(glyphs[displayed++]);
            }
            glyphs[displayed++] = ELLIPSIS;
        } else {
            displayed = glyphs.length;
        }
        int right = x;
        for (int i = 0; i < displayed; i++) {
            int codePoint = glyphs[i];
            int advance = advance(codePoint);
            if (codePoint != ' ' && codePoint != 0x3000) {
                ShadowColor tint = shadow
                        ? ShadowColor.shadowColor(0xFF000000 | red << 16 | x << 8 | (row | SHADOW_BIT))
                        : ShadowColor.none();
                appendGlyph(result, PIXEL_FONT, codePoint, advance, red, x, row, tint);
                right = x + advance - 1;
            }
            x += advance;
        }
        return right;
    }

    public static void appendGlyph(TextComponent.Builder result, Key font, int codePoint, int advance,
                                   int red, int green, int blue) {
        appendGlyph(result, font, codePoint, advance, red, green, blue, ShadowColor.none());
    }

    private static void appendGlyph(TextComponent.Builder result, Key font, int codePoint, int advance,
                                    int red, int green, int blue, ShadowColor shadow) {
        result.append(Component.text(Character.toString(codePoint)).font(font)
                .color(TextColor.color(red, green, blue)).shadowColor(shadow));
        result.append(Component.text(Character.toString(0xE000 + advance)).font(SPACE_FONT)
                .color(TextColor.color(0xFFFFFF)).shadowColor(ShadowColor.none()));
    }

    private static java.util.stream.IntStream glyphs(String text) {
        return text.codePoints().filter(codePoint -> !Character.isISOControl(codePoint))
                .map(HudGlyphs::supportedGlyph);
    }

    private static int supportedGlyph(int codePoint) {
        return ADVANCES.containsKey(codePoint) ? codePoint : '?';
    }

    private static int advance(int codePoint) {
        return ADVANCES.getOrDefault(codePoint, 0);
    }

    private static Map<Integer, Integer> loadAdvances() {
        try (var input = HudGlyphs.class.getResourceAsStream("quest-hud-pixel-advances.txt")) {
            if (input == null) return Map.of();
            var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.US_ASCII));
            Map<Integer, Integer> advances = new HashMap<>();
            String line;
            while ((line = reader.readLine()) != null) {
                String[] fields = line.split(" ", 2);
                if (fields.length != 2) return Map.of();
                int codePoint = Integer.parseInt(fields[0], 16);
                int advance = Integer.parseInt(fields[1]);
                if (!Character.isValidCodePoint(codePoint) || advance < 1 || advance > 11
                        || advances.putIfAbsent(codePoint, advance) != null) return Map.of();
            }
            return Map.copyOf(advances);
        } catch (IOException | NumberFormatException invalid) {
            ServerExceptions.report("HudGlyphs#loadAdvances", invalid);
            return Map.of();
        }
    }
}
