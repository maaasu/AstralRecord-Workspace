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
    private static final int LAST_FRAME_BEFORE_PLACEMENT = 2;
    private static final int PLACEMENT_REVEAL_STEPS = 4;
    private static final int LOADING_HOLD_INTERVALS = 3;
    private static final int LOADING_REVEAL_INTERVALS = 11;
    private static final int LOADING_GRACE_SECONDS = 15;
    private static final long LOADING_GRACE_NANOS = Duration.ofSeconds(LOADING_GRACE_SECONDS).toNanos();

    private final int lastFrame;
    private final ChallengeStartCountdown countdown = new ChallengeStartCountdown();
    private int frame = INTRO;
    private int frameAtTransfer;
    private int loadingIntervals = -1;
    private long transfersCompletedAtNanos;
    private boolean transfersCompleted;
    private boolean countdownStarted;

    /** @param frameCount 先頭から完成図までの生成図フレーム数 */
    DungeonEntryPreparation(int frameCount) {
        lastFrame = frameCount - 1;
    }

    /** 配置が確定した時点で先頭のフレームへ切り替えます。 */
    void layoutReady() {
        frame = 0;
    }

    /** @param nowNanos 全員の初回転送が成功した時点の単調時計 */
    void completeTransfers(long nowNanos) {
        transfersCompletedAtNanos = nowNanos;
        frameAtTransfer = frame;
        transfersCompleted = true;
    }

    /**
     * 20 tick ごとに一段進めます。転送後の15周期と実時間15秒の両方を満たしてから開始を数えます。
     *
     * @param nowNanos 現在の単調時計
     * @param appliedPlacements 最後のバッチ境界で反映済みの件数
     * @param totalPlacements ブロック計画の総件数。配置開始前は0
     * @return 共通の開始進行。生成中・読み込み中は {@code null}
     */
    @Nullable ChallengeStartCountdown.Tick advance(long nowNanos, int appliedPlacements, int totalPlacements) {
        if (!transfersCompleted) {
            if (frame != INTRO) {
                // 最初のバッチと後続の節目で、次に表示できるフレームの上限を広げます。
                int unlocked = totalPlacements == 0 ? 0 : (int) (
                        ((long) appliedPlacements * PLACEMENT_REVEAL_STEPS + totalPlacements - 1) / totalPlacements);
                int frameLimit = Math.min(lastFrame, LAST_FRAME_BEFORE_PLACEMENT + unlocked);
                frame = Math.min(frame + 1, frameLimit);
            }
            return null;
        }
        if (!countdownStarted) {
            loadingIntervals = Math.min(loadingIntervals + 1, LOADING_GRACE_SECONDS);
            if (loadingIntervals >= LOADING_HOLD_INTERVALS) {
                // 転送時に残っているフレームを猶予の間に配分し、最後の図を留めます。
                int interval = Math.min(loadingIntervals - LOADING_HOLD_INTERVALS + 1, LOADING_REVEAL_INTERVALS);
                int frameLimit = frameAtTransfer + (lastFrame - frameAtTransfer) * interval / LOADING_REVEAL_INTERVALS;
                frame = Math.min(frame + 1, frameLimit);
            }
            countdownStarted = loadingIntervals == LOADING_GRACE_SECONDS
                    && nowNanos - transfersCompletedAtNanos >= LOADING_GRACE_NANOS;
        }
        return countdownStarted ? countdown.advance() : null;
    }

    /** @return 現在の共通フレーム。配置が未確定なら {@link #INTRO} */
    int frame() {
        return frame;
    }

    /** @return 全員の初回転送が成功済みなら {@code true} */
    boolean transfersCompleted() {
        return transfersCompleted;
    }

    /** @return 共通開始カウントダウンへ引き渡し済みなら {@code true} */
    boolean countdownStarted() {
        return countdownStarted;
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
