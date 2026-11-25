package io.github.maaasu.astralRecord.feature.dungeon.service;

import io.github.maaasu.astralRecord.shared.challenge.ChallengeStartCountdown;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 生成図の進行と、転送後に共通の開始カウントダウンへ切り替える時点を管理します。 */
final class DungeonEntryPreparation {
    static final int INTRO = -1;
    static final int HIDDEN = -2;
    private static final long TITLE_KEEPALIVE_NANOS = Duration.ofSeconds(2L).toNanos();
    private static final int LOADING_GRACE_SECONDS = 15;
    private static final long LOADING_GRACE_NANOS = Duration.ofSeconds(LOADING_GRACE_SECONDS).toNanos();

    private final int lastFrame;
    private final ChallengeStartCountdown countdown = new ChallengeStartCountdown();
    private int frame = INTRO;
    private int loadingIntervals = -1;
    private long transfersCompletedAtNanos;
    private boolean transfersCompleted;
    private boolean countdownStarted;

    /** @param frameCount 先頭から完成図までの生成図フレーム数 */
    DungeonEntryPreparation(int frameCount) {
        lastFrame = frameCount - 1;
    }

    /** @return 配置が確定した時点で表示するフレーム */
    int layoutReady() {
        if (frame == INTRO) {
            frame = 0;
        }
        return frame;
    }

    /**
     * チャンク準備中は確定済みの配置図の前半を1回に1段進め、反映開始後は配置件数で後半を進めます。
     *
     * @param appliedPlacements 最後のバッチ境界で反映済みの件数
     * @param totalPlacements ブロック計画の総件数。配置開始前は0
     * @return 今回表示するフレーム、または {@link #INTRO}、{@link #HIDDEN}
     */
    int sampleGeneration(int appliedPlacements, int totalPlacements) {
        if (frame >= 0 && frame < lastFrame) {
            int lastPreparationFrame = (lastFrame - 1) / 2;
            int placementFrames = lastFrame - lastPreparationFrame + 1;
            int sampled = totalPlacements == 0
                    ? Math.min(frame + 1, lastPreparationFrame)
                    : lastPreparationFrame + (int) ((long) appliedPlacements * placementFrames / totalPlacements);
            // 初回の配置サンプルで完成図へ飛ばさず、すでに表示が進んでいれば反映の終盤で完成図まで見せます。
            int frameLimit = frame == 0 ? lastFrame - 1 : lastFrame;
            frame = Math.max(frame, Math.min(sampled, frameLimit));
        }
        return frame;
    }

    /** 転送要求や中断時に、生成図の再送を無効にします。 */
    void hideGeneration() {
        frame = HIDDEN;
    }

    /** @param nowNanos 全員の初回転送が成功した時点の単調時計 */
    void completeTransfers(long nowNanos) {
        hideGeneration();
        transfersCompletedAtNanos = nowNanos;
        transfersCompleted = true;
    }

    /**
     * 20 tick ごとに一段進めます。転送後の15周期と実時間15秒の両方を満たしてから開始を数えます。
     *
     * @param nowNanos 現在の単調時計
     * @return 共通の開始進行。読み込み猶予が終わるまでは {@code null}
     */
    @Nullable ChallengeStartCountdown.Tick advanceCountdown(long nowNanos) {
        if (!transfersCompleted) {
            return null;
        }
        if (!countdownStarted) {
            loadingIntervals = Math.min(loadingIntervals + 1, LOADING_GRACE_SECONDS);
            countdownStarted = loadingIntervals == LOADING_GRACE_SECONDS
                    && nowNanos - transfersCompletedAtNanos >= LOADING_GRACE_NANOS;
        }
        return countdownStarted ? countdown.advance() : null;
    }

    /** @return 共通開始カウントダウンへ引き渡し済みなら {@code true} */
    boolean countdownStarted() {
        return countdownStarted;
    }

    /** 閲覧者ごとに実際に送った表示と、再送の判定に使う送信時刻です。 */
    record SentTitle(int frame, long sentAtNanos) {
        private static final int TEXT = -3;

        /**
         * 送信先が表示できる内容に合わせ、差分と維持に必要な送信だけを返します。
         * @param previous 同じ閲覧者へ直前に送ったタイトル。初回は {@code null}
         * @param frame 見せたい生成フレームまたは非表示・導入
         * @param graphicAvailable 現在のフレームと対応パックの両方が使える場合は {@code true}
         * @param nowNanos 現在の単調時計
         * @return 今回送る状態。送信不要の場合は {@code null}
         */
        static @Nullable SentTitle next(@Nullable SentTitle previous, int frame, boolean graphicAvailable, long nowNanos) {
            if (frame == HIDDEN) {
                return null;
            }
            int displayed = graphicAvailable ? frame : TEXT;
            if (previous != null && previous.frame == displayed
                    && nowNanos - previous.sentAtNanos < TITLE_KEEPALIVE_NANOS) {
                return null;
            }
            return new SentTitle(displayed, nowNanos);
        }

        /** @return 代替タイトルの代わりに生成図を送る場合は {@code true} */
        boolean usesGraphic() {
            return frame != TEXT;
        }

        /**
         * @param nowNanos 現在の単調時計
         * @param lifetimeNanos 送信タイトルの表示時間
         * @return 送信したタイトルが表示時間内であれば {@code true}
         */
        boolean mayStillBeVisible(long nowNanos, long lifetimeNanos) {
            long elapsed = nowNanos - sentAtNanos;
            return elapsed >= 0 && elapsed < lifetimeNanos;
        }
    }

    /**
     * 転送完了時に、残る参加者全員が実際に到着したか確認します。
     *
     * @param participants 現在の参加者
     * @param departing 離脱処理中の参加者
     * @param transfers 初回転送の結果。離脱済みの参加者の結果を含む場合があります
     * @param arrived 現在インスタンス内にいる参加者
     * @return 離脱を除いた参加者が1人以上いて、全員の転送が成功し到着した場合に {@code true}
     */
    static boolean allRemainingParticipantsArrived(
            Set<UUID> participants,
            Set<UUID> departing,
            Map<UUID, CompletableFuture<Boolean>> transfers,
            Set<UUID> arrived
    ) {
        boolean hasRemainingParticipant = false;
        for (UUID playerId : participants) {
            if (departing.contains(playerId)) {
                continue;
            }
            CompletableFuture<Boolean> transfer = transfers.get(playerId);
            if (transfer == null || transfer.isCompletedExceptionally()
                    || !Boolean.TRUE.equals(transfer.getNow(false)) || !arrived.contains(playerId)) {
                return false;
            }
            hasRemainingParticipant = true;
        }
        return hasRemainingParticipant;
    }
}
