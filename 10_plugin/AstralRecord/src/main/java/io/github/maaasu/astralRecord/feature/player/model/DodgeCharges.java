package io.github.maaasu.astralRecord.feature.player.model;

/**
 * プレイヤーのドッジチャージと順次回復の状態。サーバーのメインスレッドで使用します。
 */
public final class DodgeCharges {
    public static final long DODGE_CHARGE_COOLDOWN_MS = 2000L;
    private static final int MAX_CHARGES = 6;

    private int current = 1;
    private int maximum = 1;
    private long nextRecoveryAtMs;

    /**
     * セッション開始・死亡復帰・レベルアップ時に最大数まで補充します。
     *
     * @param additionalCount ステータスによる追加チャージ数
     */
    public void reset(double additionalCount) {
        maximum = calculateMaximum(additionalCount);
        current = maximum;
        nextRecoveryAtMs = 0L;
    }

    /**
     * 変更前の上限まで回復を進め、現在数を新しい上限へ収めます。
     * 上限増加で空いた枠は通常の回復間隔で補充します。
     *
     * @param additionalCount ステータスによる追加チャージ数
     * @param nowMs 現在時刻（ミリ秒）
     */
    public void updateMaximum(double additionalCount, long nowMs) {
        recover(nowMs);
        maximum = calculateMaximum(additionalCount);
        current = Math.min(current, maximum);
        if (current == maximum) {
            nextRecoveryAtMs = 0L;
        } else if (nextRecoveryAtMs == 0L) {
            nextRecoveryAtMs = nowMs + DODGE_CHARGE_COOLDOWN_MS;
        }
    }

    /**
     * 回復を反映した現在数・最大数・次の回復時刻を返します。
     *
     * @param nowMs 現在時刻（ミリ秒）
     * @return 表示や発動判定に使う状態
     */
    public Snapshot snapshot(long nowMs) {
        recover(nowMs);
        return new Snapshot(current, maximum, nextRecoveryAtMs);
    }

    /**
     * 発動成功時にチャージを1つ消費し、必要なら回復を開始します。
     *
     * @param nowMs 現在時刻（ミリ秒）
     * @return 消費できた場合は true
     */
    public boolean tryConsume(long nowMs) {
        recover(nowMs);
        if (current == 0) {
            return false;
        }
        if (current == maximum) {
            nextRecoveryAtMs = nowMs + DODGE_CHARGE_COOLDOWN_MS;
        }
        current--;
        return true;
    }

    /**
     * 時刻を過ぎたチャージを順次回復します。
     *
     * @param nowMs 現在時刻（ミリ秒）
     */
    private void recover(long nowMs) {
        while (current < maximum && nowMs >= nextRecoveryAtMs) {
            current++;
            nextRecoveryAtMs += DODGE_CHARGE_COOLDOWN_MS;
        }
        if (current == maximum) {
            nextRecoveryAtMs = 0L;
        }
    }

    /**
     * 基礎1枠にステータスの整数部を加算し、1～6枠に収めます。
     *
     * @param additionalCount ステータスによる追加チャージ数
     * @return チャージ上限
     */
    private static int calculateMaximum(double additionalCount) {
        return 1 + (int) Math.min(MAX_CHARGES - 1, Math.floor(Math.max(0.0D, additionalCount)));
    }

    /**
     * 同じ時刻におけるドッジチャージの状態。
     *
     * @param current 使用可能な数
     * @param maximum 保持できる最大数
     * @param nextRecoveryAtMs 次の回復時刻（ミリ秒）。満タンの場合は0
     */
    public record Snapshot(int current, int maximum, long nextRecoveryAtMs) { }
}
