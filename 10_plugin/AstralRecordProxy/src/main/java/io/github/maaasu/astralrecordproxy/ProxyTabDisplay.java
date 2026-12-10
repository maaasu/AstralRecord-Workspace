package io.github.maaasu.astralrecordproxy;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.List;
import java.util.Locale;

/** Proxy共通Tabのヘッダーとフッターを生成する。 */
final class ProxyTabDisplay {
    private static final String TITLE = "A S T R A L   R E C O R D";
    private static final String WEB_TITLE = "Astral Record";
    static final Key FONT_DECOR = Key.key("astralrecord", "tab_decor");
    static final Key FONT_TITLE = Key.key("astralrecord", "tab_title");
    static final Key FONT_TEXT = Key.key("astralrecord", "tab_text");

    private static final int HEADER_CREST_BASE = 0xE000;
    private static final int HEADER_CREST_FRAMES = 8;
    private static final int DIVIDER_BASE = 0xE010;
    private static final int DIVIDER_FRAMES = 12;
    private static final int FINIAL_BASE = 0xE020;
    private static final int FINIAL_FRAMES = 8;
    static final String ICON_STAR = "\uE030";
    static final String ICON_GEM = "\uE031";
    static final String ICON_GOLD_STAR = "\uE032";
    static final String ICON_CRIMSON_GEM = "\uE033";

    static final TextColor SILVER = TextColor.color(0xB9C6D3);
    static final TextColor WHITE = TextColor.color(0xF6FAFF);
    static final TextColor MUTED = TextColor.color(0x8293A3);
    static final TextColor GOLD = TextColor.color(0xD8B26A);
    static final TextColor GOLD_BRIGHT = TextColor.color(0xF2D796);
    static final TextColor GOLD_GLOW = TextColor.color(0xFFF6D6);
    static final TextColor DIAMOND = TextColor.color(0x74DCE6);
    static final TextColor PARCHMENT = TextColor.color(0xEDE7DA);
    static final TextColor STONE_MUTED = TextColor.color(0x8B8378);
    static final TextColor STONE_DIM = TextColor.color(0x52493F);
    private static final TextColor TITLE_BASE = TextColor.color(0x879BAF);
    private static final TextColor TITLE_GLOW = TextColor.color(0xFFFFFF);
    private static final TextColor GOOD = TextColor.color(0x62C48C);
    private static final TextColor CAUTION = TextColor.color(0xD4A371);
    private static final TextColor CRITICAL = TextColor.color(0xD47777);

    private ProxyTabDisplay() {
    }

    /** 公開接続先、現在サーバー、人数、MSPT、通信遅延を表示する。 */
    static HeaderFooter render(String serverAddress, String channelName, int channelPlayers,
                               long ping, Double mspt, int totalPlayers) {
        return render(serverAddress, channelName, channelPlayers, ping, mspt, totalPlayers, List.of(), 0, false);
    }

    /** 銀白の見出しと、現在サーバー・人数・通信状態を描画する（パック未適用・Bedrock向けフォールバック）。 */
    static HeaderFooter render(String serverAddress, String channelName, int channelPlayers,
                               long ping, Double mspt, int totalPlayers, List<Component> boostRows, int frame) {
        return render(serverAddress, channelName, channelPlayers, ping, mspt, totalPlayers, boostRows, frame, false);
    }

    /**
     * Java版リソースパック適用時はダークファンタジー装飾＋Webサイト準拠Cinzelフォントで描画し、
     * 未適用・Bedrock接続時はテキストフォールバックを描画する。
     */
    static HeaderFooter render(String serverAddress, String channelName, int channelPlayers,
                               long ping, Double mspt, int totalPlayers, List<Component> boostRows,
                               int frame, boolean resourcePackReady) {
        if (resourcePackReady) {
            return renderDarkFantasy(serverAddress, channelName, channelPlayers, ping, mspt, totalPlayers,
                boostRows, frame);
        }
        return renderFallback(serverAddress, channelName, channelPlayers, ping, mspt, totalPlayers, boostRows, frame);
    }

    private static HeaderFooter renderDarkFantasy(String serverAddress, String channelName, int channelPlayers,
                                                  long ping, Double mspt, int totalPlayers,
                                                  List<Component> boostRows, int frame) {
        int crestFrame = Math.floorMod(frame / 2, HEADER_CREST_FRAMES);
        int topDividerFrame = Math.floorMod(frame, DIVIDER_FRAMES);
        int bottomDividerFrame = Math.floorMod(frame + (DIVIDER_FRAMES / 2), DIVIDER_FRAMES);
        int finialFrame = Math.floorMod(frame / 2, FINIAL_FRAMES);

        Component header = decorGlyph(HEADER_CREST_BASE + crestFrame)
            .append(Component.newline())
            .append(shimmer(WEB_TITLE, GOLD, GOLD_GLOW, frame, false).font(FONT_TITLE));
        if (serverAddress != null && !serverAddress.isBlank()) {
            header = header.append(Component.newline())
                .append(decorText(ICON_STAR))
                .append(tabText("  " + serverAddress.trim() + "  ", SILVER))
                .append(decorText(ICON_STAR));
        }
        header = header.append(Component.newline())
            .append(decorGlyph(DIVIDER_BASE + topDividerFrame));

        String resolvedChannel = channelName == null || channelName.isBlank() ? "CONNECTING" : channelName;
        Component footer = decorGlyph(DIVIDER_BASE + bottomDividerFrame)
            .append(Component.newline())
            .append(tabText("REALM ", STONE_MUTED))
            .append(tabText(resolvedChannel, GOLD_BRIGHT))
            .append(tabText("  ", STONE_DIM))
            .append(decorText(ICON_GEM))
            .append(tabText("  ONLINE ", STONE_MUTED))
            .append(tabText(String.valueOf(Math.max(0, channelPlayers)), DIAMOND))
            .append(tabText("  ", STONE_DIM))
            .append(decorText(ICON_GEM))
            .append(tabText("  TOTAL ", STONE_MUTED))
            .append(tabText(String.valueOf(Math.max(0, totalPlayers)), PARCHMENT));

        if (!boostRows.isEmpty()) {
            double pulse = 0.5D + 0.5D * Math.sin(frame * 0.35D);
            TextColor boostTitleColor = blend(GOLD, GOLD_GLOW, pulse);
            footer = footer.append(Component.newline())
                .append(decorText(ICON_GOLD_STAR))
                .append(tabText("  ACTIVE BOOSTS  ", boostTitleColor))
                .append(decorText(ICON_GOLD_STAR));
            for (Component row : boostRows) {
                footer = footer.append(Component.newline()).append(row.font(FONT_TEXT));
            }
        }

        Component msptValue = mspt == null
            ? tabText("MEASURING", STONE_MUTED)
            : tabText(String.format(Locale.ROOT, "%.1f", mspt), darkFantasyMsptColor(mspt));
        footer = footer.append(Component.newline())
            .append(tabText("MSPT ", STONE_MUTED))
            .append(msptValue)
            .append(tabText("   |   ", STONE_DIM))
            .append(tabText("PING ", STONE_MUTED))
            .append(tabText(Math.max(0L, ping) + "ms", darkFantasyPingColor(ping)))
            .append(Component.newline())
            .append(decorGlyph(FINIAL_BASE + finialFrame));

        return new HeaderFooter(header, footer);
    }

    private static HeaderFooter renderFallback(String serverAddress, String channelName, int channelPlayers,
                                               long ping, Double mspt, int totalPlayers,
                                               List<Component> boostRows, int frame) {
        Component header = Component.text("✦  ", SILVER)
            .append(shimmer(TITLE, TITLE_BASE, TITLE_GLOW, frame, true))
            .append(Component.text("  ✦", SILVER));
        if (serverAddress != null && !serverAddress.isBlank()) {
            header = header.append(Component.newline())
                .append(Component.text("[ ", MUTED))
                .append(Component.text(serverAddress.trim(), SILVER))
                .append(Component.text(" ]", MUTED));
        }

        Component footer = Component.text("[ SERVER: ", MUTED)
            .append(Component.text(channelName == null || channelName.isBlank() ? "CONNECTING" : channelName, WHITE))
            .append(Component.text(" ]", MUTED))
            .append(Component.newline())
            .append(Component.text("[ ONLINE: ", MUTED))
            .append(Component.text(Math.max(0, channelPlayers), SILVER))
            .append(Component.text("  |  TOTAL: ", MUTED))
            .append(Component.text(Math.max(0, totalPlayers), WHITE))
            .append(Component.text(" ]", MUTED));
        if (!boostRows.isEmpty()) {
            footer = footer.append(Component.newline())
                .append(Component.text("✧  ACTIVE BOOSTS  ✧", SILVER));
            for (Component row : boostRows) footer = footer.append(Component.newline()).append(row);
        }
        Component msptValue = mspt == null
            ? Component.text("MEASURING", MUTED)
            : Component.text(String.format(Locale.ROOT, "%.1f", mspt), msptColor(mspt));
        footer = footer.append(Component.newline())
            .append(Component.text("[ MSPT: ", MUTED))
            .append(msptValue)
            .append(Component.text("  |  PING: ", MUTED))
            .append(Component.text(Math.max(0L, ping) + "ms", pingColor(ping)))
            .append(Component.text(" ]", MUTED));
        return new HeaderFooter(header, footer);
    }

    static Component decorText(String glyph) {
        return Component.text(glyph, NamedTextColor.WHITE).font(FONT_DECOR);
    }

    static Component tabText(String text, TextColor color) {
        return Component.text(text, color).font(FONT_TEXT);
    }

    private static Component decorGlyph(int codePoint) {
        return decorText(String.valueOf((char) codePoint));
    }

    /** 中心と左右1文字を明るくし、滑らかな裾を移動させて文字列と太字の範囲を維持する。 */
    static Component shimmer(String value, TextColor base, TextColor highlight, int frame, boolean bold) {
        Component result = Component.empty();
        int center = Math.floorMod(frame, value.length() + 8) - 3;
        for (int index = 0; index < value.length(); index++) {
            double strength = Math.max(0.0D, 1.0D - Math.max(0.0D, Math.abs(index - center) - 1.0D) / 3.0D);
            TextColor color = blend(base, highlight, strength);
            Component letter = Component.text(String.valueOf(value.charAt(index)), color);
            result = result.append(bold ? letter.decorate(TextDecoration.BOLD) : letter);
        }
        return result;
    }

    private static TextColor blend(TextColor base, TextColor highlight, double amount) {
        int red = (int) Math.round(base.red() + (highlight.red() - base.red()) * amount);
        int green = (int) Math.round(base.green() + (highlight.green() - base.green()) * amount);
        int blue = (int) Math.round(base.blue() + (highlight.blue() - base.blue()) * amount);
        return TextColor.color(red, green, blue);
    }

    private static TextColor msptColor(double mspt) {
        if (mspt <= 25.0D) return WHITE;
        if (mspt <= 40.0D) return CAUTION;
        return CRITICAL;
    }

    private static TextColor pingColor(long ping) {
        if (ping < 50L) return WHITE;
        if (ping < 100L) return CAUTION;
        return CRITICAL;
    }

    private static TextColor darkFantasyMsptColor(double mspt) {
        if (mspt <= 25.0D) return DIAMOND;
        if (mspt <= 40.0D) return CAUTION;
        return CRITICAL;
    }

    private static TextColor darkFantasyPingColor(long ping) {
        if (ping < 50L) return GOOD;
        if (ping < 100L) return CAUTION;
        return CRITICAL;
    }

    record HeaderFooter(Component header, Component footer) {
    }
}
