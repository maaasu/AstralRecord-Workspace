package io.github.maaasu.astralRecord.feature.hud.view;

import io.github.maaasu.astralRecord.feature.player.model.DodgeCharges;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.inventory.MainHand;
import org.jetbrains.annotations.NotNull;

/** チャージの現在数と順次回復をホットバー右側の字形に変換します。 */
public final class DodgeChargeGlyphs {
    private static final Key FONT = Key.key("astralrecord", "dodge_charges");
    private static final int RED_MARKER = 227;
    private static final char EMPTY = '\uE120';
    private static final int FULL = 6;
    private static final Component SPACER = Component.text("\uE127").font(FONT).color(TextColor.color(0xFFFFFF));

    private DodgeChargeGlyphs() {
    }

    /** チャージの字形と、最大ストック数・ホットバー右側の空き領域を符号化した配置情報です。 */
    public record Display(Component glyphs, int layout) {
    }

    /**
     * 満充填の枠、次に回復する枠、待機中の枠を順に描画します。
     *
     * @param charges 同じ時刻に取得したチャージ状態
     * @param nowMs チャージ状態を取得した時刻（ミリ秒）
     * @param mainHand プレイヤーのメインハンド。右利きでは攻撃インジケーターの表示領域を予約します
     * @param hasOffhand オフハンドにアイテムがある場合はtrue
     * @return 既存のアクションバーの幅を変えないチャージ表示
     */
    public static @NotNull Display render(DodgeCharges.Snapshot charges, long nowMs, MainHand mainHand,
                                          boolean hasOffhand) {
        var result = HudOverlayGlyphs.builder();
        int hotbarMode = mainHand == MainHand.RIGHT ? 1 : hasOffhand ? 3 : 2;
        int layout = (hotbarMode << 3) | charges.maximum();
        int recovering = recoveryStage(charges.nextRecoveryAtMs(), nowMs);
        for (int slot = 0; slot < charges.maximum(); slot++) {
            int stage = slot < charges.current() ? FULL : slot == charges.current() ? recovering : 0;
            result.append(Component.text(String.valueOf((char) (EMPTY + stage)))
                .font(FONT).color(TextColor.color(RED_MARKER, slot, layout)));
            result.append(SPACER);
        }
        return new Display(result.build(), layout);
    }

    /**
     * @param nextRecoveryAtMs 次の回復時刻。満タンの場合は0
     * @param nowMs 現在時刻（ミリ秒）
     * @return 空と満充填の間で表す回復段階
     */
    private static int recoveryStage(long nextRecoveryAtMs, long nowMs) {
        if (nextRecoveryAtMs == 0L) return 0;
        long cooldownMs = DodgeCharges.DODGE_CHARGE_COOLDOWN_MS;
        double progress = 1.0D - (nextRecoveryAtMs - nowMs) / (double) cooldownMs;
        return Math.clamp(1 + (int) (progress * (FULL - 1)), 1, FULL - 1);
    }
}
