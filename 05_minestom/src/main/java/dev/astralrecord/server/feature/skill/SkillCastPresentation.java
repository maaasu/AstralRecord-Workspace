package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.shared.hud.HudOpacity;
import dev.astralrecord.server.shared.hud.TitleYield;
import java.util.Locale;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.ClearTitlesPacket;
import net.minestom.server.network.packet.server.play.SetTitleSubTitlePacket;
import net.minestom.server.network.packet.server.play.SetTitleTextPacket;
import net.minestom.server.network.packet.server.play.SetTitleTimePacket;

/**
 * スキル詠唱中・発動時の表示をサブタイトル規模（タイトル領域＋専用フォント）で描画する。
 * Java 版リソースパック適用時は装飾バーとアイコンを重ね、統合版・未適用接続では同サイズの装飾サブタイトルへフォールバックする。
 * プレイヤー設定の透明度（0〜100%）に従い、0% は完全非表示、1〜99% はコアテキストシェーダーで透過描画する。
 */
public final class SkillCastPresentation {
    public static final Key FONT = Key.key("astralrecord", "skill_cast");
    public static final String ICON_CAST_ORB = "\uE600";
    public static final String ICON_WING_LEFT = "\uE601";
    public static final String ICON_WING_RIGHT = "\uE602";
    public static final String ICON_TIMER = "\uE603";
    public static final int BAR_BASE = 0xE610;
    public static final int BAR_STEPS = 24;
    public static final String ACTIVATION_BANNER = "\uE629";

    private static final int CAST_STAY_TICKS = 12;
    private static final int CAST_FADE_OUT_TICKS = 2;
    private static final int ACTIVATE_FADE_IN_TICKS = 1;
    private static final int ACTIVATE_STAY_TICKS = 14;
    private static final int ACTIVATE_FADE_OUT_TICKS = 6;
    private static final int ACTIVATE_TOTAL_TICKS = ACTIVATE_FADE_IN_TICKS + ACTIVATE_STAY_TICKS + ACTIVATE_FADE_OUT_TICKS;
    private static final int FALLBACK_BAR_SEGMENTS = 10;

    private static final TextColor CAST_ACCENT = TextColor.color(0x76ecff);
    private static final TextColor CAST_TIMER = TextColor.color(0xffe082);
    private static final TextColor FALLBACK_BAR_FILLED = TextColor.color(0x5ceeff);
    private static final TextColor FALLBACK_BAR_EMPTY = TextColor.color(0x475569);
    private static final TextColor ACTIVATE_ACCENT = TextColor.color(0xffdf7a);
    private static final TextColor ACTIVATE_NAME = TextColor.color(0xfff8e1);

    public record View(Component title, Component subtitle) {}

    private SkillCastPresentation() {}

    /** 詠唱中のサブタイトル規模表示（進捗バー＋スキル名＋残り時間）を生成する。 */
    public static View castView(Component skillName, long remainingTicks, long durationTicks, boolean packReady) {
        return castView(skillName, remainingTicks, durationTicks, packReady, 100, false);
    }

    public static View castView(Component skillName, long remainingTicks, long durationTicks,
                                boolean packReady, int opacity, boolean opacityShaderReady) {
        Component safeName = normalizeName(skillName, NamedTextColor.WHITE);
        double progress = durationTicks <= 0L
                ? 1.0
                : Math.clamp(1.0 - (double) Math.max(0L, remainingTicks) / durationTicks, 0.0, 1.0);
        String seconds = String.format(Locale.ROOT, "%.1fs", Math.max(0L, remainingTicks) / 20.0);
        boolean shaded = opacity < 100 && opacityShaderReady;

        if (packReady) {
            int step = Math.clamp((int) Math.round(progress * BAR_STEPS), 0, BAR_STEPS);
            Component title = glyph(Character.toString(BAR_BASE + step), opacity, shaded);
            Component subtitle = Component.empty()
                    .append(glyph(ICON_CAST_ORB, 100, false))
                    .append(Component.space())
                    .append(safeName)
                    .append(Component.text("  "))
                    .append(glyph(ICON_TIMER, 100, false))
                    .append(Component.text(" " + seconds, CAST_TIMER));
            return new View(title, HudOpacity.applySubtitleOpacity(subtitle, opacity, shaded, NamedTextColor.WHITE));
        }

        int filled = Math.clamp((int) Math.round(progress * FALLBACK_BAR_SEGMENTS), 0, FALLBACK_BAR_SEGMENTS);
        Component subtitle = Component.empty()
                .append(Component.text("✦ ", CAST_ACCENT))
                .append(safeName)
                .append(Component.text("  " + seconds + "  ", CAST_TIMER))
                .append(Component.text("━".repeat(filled), FALLBACK_BAR_FILLED))
                .append(Component.text("─".repeat(FALLBACK_BAR_SEGMENTS - filled), FALLBACK_BAR_EMPTY));
        return new View(Component.empty(), HudOpacity.applySubtitleOpacity(subtitle, opacity, shaded, NamedTextColor.WHITE));
    }

    /** スキル発動時のサブタイトル規模表示（装飾ライン＋スキル名）を生成する。 */
    public static View activatedView(Component skillName, boolean packReady) {
        return activatedView(skillName, packReady, 100, false);
    }

    public static View activatedView(Component skillName, boolean packReady, int opacity, boolean opacityShaderReady) {
        Component safeName = normalizeName(skillName, ACTIVATE_NAME);
        boolean shaded = opacity < 100 && opacityShaderReady;
        if (packReady) {
            Component title = glyph(ACTIVATION_BANNER, opacity, shaded);
            Component subtitle = Component.empty()
                    .append(glyph(ICON_WING_LEFT, 100, false))
                    .append(Component.space())
                    .append(safeName)
                    .append(Component.space())
                    .append(glyph(ICON_WING_RIGHT, 100, false));
            return new View(title, HudOpacity.applySubtitleOpacity(subtitle, opacity, shaded, ACTIVATE_NAME));
        }

        Component subtitle = Component.empty()
                .append(Component.text("✦ ", ACTIVATE_ACCENT))
                .append(safeName)
                .append(Component.text(" ✦", ACTIVATE_ACCENT));
        return new View(Component.empty(), HudOpacity.applySubtitleOpacity(subtitle, opacity, shaded, ACTIVATE_NAME));
    }

    public static boolean showCasting(Player player, Component skillName, long remainingTicks, long durationTicks,
                                      boolean packReady) {
        return showCasting(player, skillName, remainingTicks, durationTicks, packReady, false);
    }

    public static boolean showCasting(Player player, Component skillName, long remainingTicks, long durationTicks,
                                      boolean packReady, boolean opacityShaderReady) {
        if (player == null) return false;
        int opacity = PlayerSettings.percentage(player, PlayerSettingKey.SKILL_CAST_TIME_OPACITY);
        if (opacity <= 0) return false;
        View view = castView(skillName, remainingTicks, durationTicks, packReady, opacity, opacityShaderReady);
        TitleYield.before(player, CAST_STAY_TICKS + CAST_FADE_OUT_TICKS);
        player.sendPacket(new SetTitleTimePacket(0, CAST_STAY_TICKS, CAST_FADE_OUT_TICKS));
        player.sendPacket(new SetTitleSubTitlePacket(view.subtitle()));
        player.sendPacket(new SetTitleTextPacket(view.title()));
        return true;
    }

    public static boolean showActivated(Player player, Component skillName, boolean packReady) {
        return showActivated(player, skillName, packReady, false);
    }

    public static boolean showActivated(Player player, Component skillName, boolean packReady, boolean opacityShaderReady) {
        if (player == null) return false;
        int opacity = PlayerSettings.percentage(player, PlayerSettingKey.SKILL_ACTIVATION_NAME_OPACITY);
        if (opacity <= 0) return false;
        View view = activatedView(skillName, packReady, opacity, opacityShaderReady);
        TitleYield.before(player, ACTIVATE_TOTAL_TICKS);
        player.sendPacket(new SetTitleTimePacket(ACTIVATE_FADE_IN_TICKS, ACTIVATE_STAY_TICKS, ACTIVATE_FADE_OUT_TICKS));
        player.sendPacket(new SetTitleSubTitlePacket(view.subtitle()));
        player.sendPacket(new SetTitleTextPacket(view.title()));
        return true;
    }

    public static void clearCasting(Player player) {
        if (player == null || TitleYield.holding(player)) return;
        player.sendPacket(new ClearTitlesPacket(true));
    }

    private static Component glyph(String symbol, int opacity, boolean shaded) {
        TextColor color = shaded ? HudOpacity.bitmapColor(opacity, false, true) : NamedTextColor.WHITE;
        return Component.text(symbol)
                .font(FONT)
                .color(color)
                .shadowColor(ShadowColor.none());
    }

    private static Component normalizeName(Component skillName, TextColor defaultColor) {
        Component base = skillName == null ? Component.empty() : skillName;
        if (base.color() == null) base = base.color(defaultColor);
        return base.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
