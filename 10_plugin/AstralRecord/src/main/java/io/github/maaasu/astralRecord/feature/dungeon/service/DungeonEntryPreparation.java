package io.github.maaasu.astralRecord.feature.dungeon.service;

import io.github.maaasu.astralRecord.shared.challenge.ChallengeStartCountdown;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 参加者の転送と開始地点の準備が済んだ後のカウントダウンを管理します。 */
final class DungeonEntryPreparation {
    private final ChallengeStartCountdown countdown = new ChallengeStartCountdown();
    private boolean transfersCompleted;
    private boolean countdownStarted;

    /** 全員の初回転送と開始地点の準備が済み、すぐカウントダウンを開始できる状態にします。 */
    void completeTransfers() {
        transfersCompleted = true;
    }

    /**
     * 初回は到着時に10を返し、次の1秒 tick から一段ずつ進めます。
     * @return 共通の開始進行。転送か準備が未完了なら {@code null}
     */
    @Nullable ChallengeStartCountdown.Tick advanceCountdown() {
        if (!transfersCompleted) {
            return null;
        }
        countdownStarted = true;
        return countdown.advance();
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
