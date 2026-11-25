package io.github.maaasu.astralRecord.feature.skill.service;

import java.util.List;
import java.util.Objects;

/** アクションリングの表示順と、視線の角度から選べる範囲を定義します。 */
final class ActionRingLayout {
    private static final double TURN = 2 * Math.PI;
    private static final double BOUNDARY_MARGIN = Math.toRadians(3.0D);

    private ActionRingLayout() {
    }

    /** プリセットの保存順を保って空の枠を除きます。 */
    static List<String> configuredBindings(List<String> bindings) {
        return bindings.stream().filter(Objects::nonNull).toList();
    }

    /** 真上を0とした時計回りの角度をラジアンで返します。count は設定済み枠数です。 */
    static double angle(int index, int count) {
        return TURN * index / count;
    }

    /** 境界付近の揺れを吸収して視線に対応する枠を返します。count は1以上です。 */
    static int focus(double angle, int count, int previous) {
        double sector = TURN / count;
        if (previous >= 0) {
            double offset = Math.IEEEremainder(angle - angle(previous, count), TURN);
            if (Math.abs(offset) <= sector / 2 + BOUNDARY_MARGIN) {
                return previous;
            }
        }
        return Math.floorMod((int) Math.round(angle / sector), count);
    }
}
