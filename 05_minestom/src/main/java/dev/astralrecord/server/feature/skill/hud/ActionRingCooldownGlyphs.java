package dev.astralrecord.server.feature.skill.hud;

import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.shared.hud.HudGlyphs;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** ActionBarの幅を変えずに、パック側で画面固定するアクションリングの字形を送ります。 */
public final class ActionRingCooldownGlyphs {
    private static final Key FONT = Key.key("astralrecord", "action_ring_cooldown");
    private static final int RED_MARKER = 226;
    private static final int CENTER_RED_MARKER = 232;
    private static final int END_OF_RING = 8;
    private static final int START_GLYPH = 0xE100;
    private static final int SPACER = 0xE118;
    private static final int READY_GLYPH = 11;
    private static final int HUB_GLYPH = 12;
    private static final int FIRST_DIGIT = 13;
    private static final int MANY_SECONDS = 23;
    private static final int FRACTION_STEPS = 10;

    public record Entry(int index, long remainingTicks, long totalCooldownTicks, boolean available) {}

    private ActionRingCooldownGlyphs() {
    }

    /**
     * 装備枠をプリセット順に詰め、設定数に合わせて等角度に描画する文字列を組み立てます。
     * 管理パックの専用版が適用されていると確認できた接続にのみ送信します。
     *
     * @param entries 装備済みのリング枠と、1 tick単位で得た残り時間
     * @return 既存のActionBarの幅を変えないオーバーレイ
     */
    public static @NotNull Component render(@NotNull List<Entry> entries) {
        return render(entries, 0);
    }

    /** ドッジ残数が占める幅をシェーダーへ伝え、重ならない位置にリングを表示する。 */
    public static @NotNull Component render(@NotNull List<Entry> entries, int dodgeLayout) {
        return renderEncoded(entries, RED_MARKER, (dodgeLayout & 31) << 3);
    }

    /**
     * アクションリングを開いたときと同じ中央付近へ、透明度付きでクールタイムリングを描画する。
     * {@code actionRingCooldownHud: "3"} 対応パックが適用された接続にのみ送信する。
     */
    public static @NotNull Component renderCenter(@NotNull List<Entry> entries, int opacityPercent) {
        if (opacityPercent <= 0) return Component.empty();
        return renderEncoded(entries, CENTER_RED_MARKER, centerOpacityStep(opacityPercent) << 3);
    }

    /**
     * 1〜100% の透明度をシェーダーの 5 ビット段階（4〜31）へ変換する。
     * バニラのテキスト描画は alpha &lt; 0.1 を破棄するため、下限を 4（約 0.129）に保ち 1〜11% でも消えないようにする。
     */
    static int centerOpacityStep(int opacityPercent) {
        return Math.clamp((int) Math.round(opacityPercent * 31.0 / 100.0), 4, 31);
    }

    private static @NotNull Component renderEncoded(@NotNull List<Entry> entries, int redMarker, int flags) {
        Entry[] byBinding = new Entry[SkillLoadout.RING_SLOTS];
        int count = 0;
        for (Entry entry : entries) {
            int index = entry.index();
            if (index >= 0 && index < byBinding.length && byBinding[index] == null) {
                byBinding[index] = entry;
                count++;
            }
        }
        if (count == 0) return Component.empty();

        TextComponent.Builder result = HudGlyphs.builder();
        append(result, redMarker, HUB_GLYPH, END_OF_RING, flags);
        // 緑の上位4ビットは空き枠数、下位4ビットは詰めた後の表示順。8枠時は従来と同じ符号です。
        int layout = (byBinding.length - count) << 4;
        int ordinal = 0;
        for (Entry entry : byBinding) {
            if (entry == null) continue;
            int slot = layout | ordinal++;
            if (entry.remainingTicks() <= 0) {
                append(result, redMarker, entry.available() ? READY_GLYPH : 0, slot, flags);
                continue;
            }
            long duration = Math.max(entry.totalCooldownTicks(), entry.remainingTicks());
            int step = Math.clamp((int) Math.round(FRACTION_STEPS * (entry.remainingTicks() / (double) duration)),
                1, FRACTION_STEPS);
            append(result, redMarker, step, slot, flags);
            long seconds = 1 + (entry.remainingTicks() - 1) / 20;
            if (seconds >= 1_000) {
                append(result, redMarker, MANY_SECONDS, slot, flags + 1);
            } else if (seconds >= 100) {
                append(result, redMarker, FIRST_DIGIT + (int) (seconds / 100), slot, flags + 4);
                append(result, redMarker, FIRST_DIGIT + (int) (seconds / 10 % 10), slot, flags + 1);
                append(result, redMarker, FIRST_DIGIT + (int) (seconds % 10), slot, flags + 5);
            } else if (seconds >= 10) {
                append(result, redMarker, FIRST_DIGIT + (int) (seconds / 10), slot, flags + 2);
                append(result, redMarker, FIRST_DIGIT + (int) (seconds % 10), slot, flags + 3);
            } else {
                append(result, redMarker, FIRST_DIGIT + (int) seconds, slot, flags + 1);
            }
        }
        return result.build();
    }

    /**
     * 色へ枠番号と数字位置を符号化し、幅15のビットマップを負の空白で相殺します。
     *
     * @param result 描画文字列
     * @param redMarker 左側（226）または中央（232）を示す赤成分
     * @param glyph フォント内の字形番号
     * @param slot 配置と表示順を含む符号。8は中央飾り
     * @param layer 台座または数字の位置を含む符号
     */
    private static void append(TextComponent.Builder result, int redMarker, int glyph, int slot, int layer) {
        result.append(Component.text(String.valueOf((char) (START_GLYPH + glyph)))
            .font(FONT).color(TextColor.color(redMarker, slot, layer)));
        result.append(Component.text(String.valueOf((char) SPACER)).font(FONT).color(TextColor.color(0xFFFFFF)));
    }
}
