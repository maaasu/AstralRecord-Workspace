package dev.astralrecord.server.shared.hud;

import java.util.ArrayList;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;

/**
 * タイトル・サブタイトル系 HUD（アクションリング・詠唱時間・発動スキル名）の透明度を
 * コアテキストシェーダー（BEGIN ASTRALRECORD HUD OPACITY）へエンコードする共通変換。
 * 100% 時または未対応パック時は元の Component / 色をそのまま返す。
 */
public final class HudOpacity {
    public static final int MARKER_R = 231;
    public static final int TINT_WHITE = 253;
    public static final int TINT_DIMMED = 254;
    public static final TextColor DIMMED_DEFAULT = TextColor.color(0x9a9eae);
    private static final TextColor SHADOW_ONLY_FOREGROUND = TextColor.color(MARKER_R, 0, 255);

    private HudOpacity() {}

    public static int alphaByte(int percent) {
        return Math.clamp((int) Math.round(percent * 255.0 / 100.0), 1, 254);
    }

    /** 固定色ビットマップ字形（リング枠・アイコン・詠唱バー・バナー）用のシェーダー色。 */
    public static TextColor bitmapColor(int percent, boolean dimmed, boolean shaderReady) {
        if (percent >= 100 || !shaderReady) {
            return dimmed ? DIMMED_DEFAULT : null;
        }
        return TextColor.color(MARKER_R, alphaByte(percent), dimmed ? TINT_DIMMED : TINT_WHITE);
    }

    /** Action Ring VFX（R=228..230）用の透明度付き R マーカー。100% 時は従来マーカーをそのまま返す。 */
    public static int vfxRedMarker(int legacyMarker, int percent, boolean shaderReady) {
        if (percent >= 100 || !shaderReady) return legacyMarker;
        int step = Math.clamp((int) Math.round(percent * 63.0 / 100.0), 1, 63);
        return (legacyMarker - 228) * 64 + step;
    }

    /**
     * 任意色テキスト・インラインアイコンを含むサブタイトル Component へ透明度を適用する。
     * ShadowColor.none() を持つビットマップアイコンは R=231 乗算、通常テキストは前景破棄＋ARGB影パスで描画する。
     */
    public static Component applySubtitleOpacity(Component component, int percent, boolean shaderReady,
                                                 TextColor defaultColor) {
        if (component == null || percent >= 100 || !shaderReady) return component;
        int alpha = alphaByte(percent);
        TextColor fallback = defaultColor == null ? NamedTextColor.WHITE : defaultColor;
        return rewrite(component, fallback, alpha);
    }

    private static Component rewrite(Component node, TextColor inheritedColor, int alpha) {
        TextColor effective = node.color() != null ? node.color() : inheritedColor;
        boolean bitmapIcon = ShadowColor.none().equals(node.shadowColor());
        var children = node.children();
        Component updated;
        if (node instanceof TextComponent text && !text.content().isEmpty()) {
            if (bitmapIcon) {
                boolean dimmed = DIMMED_DEFAULT.equals(effective);
                updated = text.color(TextColor.color(MARKER_R, alpha, dimmed ? TINT_DIMMED : TINT_WHITE))
                        .shadowColor(ShadowColor.none());
            } else {
                int rgb = effective.value() & 0xFFFFFF;
                // シャドウパスがシェーダーの R=231 マーカー分岐に誤爆しないよう R を 1 だけ退避する。
                if (((rgb >> 16) & 0xFF) == MARKER_R) {
                    rgb = ((MARKER_R - 1) << 16) | (rgb & 0xFFFF);
                }
                updated = text.color(SHADOW_ONLY_FOREGROUND)
                        .shadowColor(ShadowColor.shadowColor((alpha << 24) | rgb));
            }
        } else {
            updated = node;
        }
        if (children.isEmpty()) return updated;
        var nextChildren = new ArrayList<Component>(children.size());
        for (Component child : children) {
            nextChildren.add(rewrite(child, effective, alpha));
        }
        return updated.children(nextChildren);
    }
}
