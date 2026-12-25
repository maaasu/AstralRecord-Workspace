package dev.astralrecord.server.shared.portal;

/**
 * ポータル／ゲートの水平半径・高さ踏み込み判定、初期内包除外（{@code initiallyInside}）解除範囲、
 * スニーク帰還判定、および連続発火抑止クールダウンの設定。
 */
public record PortalStepConfig(
        double stepRadiusSquared,
        double leaveRadiusSquared,
        double stepMinDy,
        double stepMaxDy,
        double leaveMinDy,
        double leaveMaxDy,
        boolean defaultExcluded,
        boolean excludeOnStepTrigger,
        double sneakRadiusSquared,
        double sneakMinDy,
        double sneakMaxDy,
        long cooldownNanos) {

    /** 標準的な初期内包除外付きポータル踏み込み設定を生成する。 */
    public static PortalStepConfig standard(
            double stepRadius,
            double leaveRadius,
            long cooldownNanos) {
        return new PortalStepConfig(
                stepRadius * stepRadius,
                leaveRadius * leaveRadius,
                -0.5,
                2.6,
                -1.0,
                3.2,
                false,
                false,
                0.0,
                0.0,
                0.0,
                cooldownNanos);
    }

    /** スニーク判定も備えた帰還ポータル設定を生成する。 */
    public static PortalStepConfig withSneak(
            double stepRadius,
            double leaveRadius,
            double sneakRadius,
            double sneakMinDy,
            double sneakMaxDy,
            long cooldownNanos) {
        return new PortalStepConfig(
                stepRadius * stepRadius,
                leaveRadius * leaveRadius,
                -0.5,
                2.6,
                -1.0,
                3.2,
                false,
                false,
                sneakRadius * sneakRadius,
                sneakMinDy,
                sneakMaxDy,
                cooldownNanos);
    }
}
