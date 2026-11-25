package io.github.maaasu.astralRecord.feature.dungeon.service;

import io.github.maaasu.astralRecord.shared.challenge.ChallengeStartCountdown;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DungeonEntryPreparationTest {
    private static final long SECOND = Duration.ofSeconds(1).toNanos();

    /** 生成中に時間が経過しても、全員の転送後に改めて猶予と共通カウントを進めます。 */
    @Test
    void startsOnlyAfterTransfersGraceAndCountdown() {
        DungeonEntryPreparation preparation = new DungeonEntryPreparation(12);
        for (int second = 0; second < 120; second++) {
            assertNull(preparation.advance(second * SECOND, 0, 0));
        }

        long transferredAt = 120 * SECOND;
        preparation.completeTransfers(transferredAt);
        for (int second = 0; second < 15; second++) {
            assertNull(preparation.advance(transferredAt + second * SECOND, 0, 0));
        }

        for (int left = ChallengeStartCountdown.DEFAULT_SECONDS; left > 0; left--) {
            long elapsedSeconds = 15L + ChallengeStartCountdown.DEFAULT_SECONDS - left;
            assertEquals(new ChallengeStartCountdown.Tick(ChallengeStartCountdown.Phase.COUNTDOWN, left),
                    preparation.advance(transferredAt + elapsedSeconds * SECOND, 0, 0));
        }
        assertEquals(ChallengeStartCountdown.Phase.START,
                preparation.advance(transferredAt + 25 * SECOND, 0, 0).phase());
        assertEquals(ChallengeStartCountdown.Phase.COMPLETED,
                preparation.advance(transferredAt + 26 * SECOND, 0, 0).phase());
    }

    /** tickが遅延した場合と短時間に実行された場合のどちらも読み込み猶予を短縮しません。 */
    @Test
    void requiresBothRealTimeAndScheduledIntervals() {
        DungeonEntryPreparation slow = new DungeonEntryPreparation(12);
        slow.completeTransfers(0L);
        for (int interval = 0; interval < 15; interval++) {
            assertNull(slow.advance(interval * 3L * SECOND, 0, 0));
        }
        assertEquals(ChallengeStartCountdown.Phase.COUNTDOWN, slow.advance(45 * SECOND, 0, 0).phase());

        DungeonEntryPreparation catchUp = new DungeonEntryPreparation(12);
        catchUp.completeTransfers(0L);
        for (int interval = 0; interval < 30; interval++) {
            assertNull(catchUp.advance(interval * SECOND / 3L, 0, 0));
        }
        assertEquals(ChallengeStartCountdown.Phase.COUNTDOWN, catchUp.advance(15 * SECOND, 0, 0).phase());
    }

    /** チャンク待機と分割反映が長い場合は、件数の節目に応じて中盤まで進みます。 */
    @Test
    void revealsMoreFramesAsSlowPlacementAdvances() {
        DungeonEntryPreparation preparation = new DungeonEntryPreparation(12);
        preparation.layoutReady();
        for (int interval = 0; interval < 6; interval++) {
            preparation.advance(interval * SECOND, 0, 0);
        }
        assertEquals(2, preparation.frame());

        for (int step = 0; step < 4; step++) {
            assertNull(preparation.advance((6 + step) * SECOND, 1 + step * 25, 100));
            assertEquals(3 + step, preparation.frame());
        }
        assertNull(preparation.advance(10 * SECOND, 100, 100));
        assertEquals(6, preparation.frame());

        preparation.completeTransfers(11 * SECOND);
        for (int interval = 0; interval < 5; interval++) {
            assertNull(preparation.advance((11 + interval) * SECOND, 0, 0));
            assertEquals(6, preparation.frame());
        }
        assertNull(preparation.advance(16 * SECOND, 0, 0));
        assertEquals(7, preparation.frame());
        for (int interval = 6; interval <= 13; interval++) {
            assertNull(preparation.advance((11 + interval) * SECOND, 0, 0));
        }
        assertEquals(11, preparation.frame());
    }

    /** 1周期で全配置が終わっても途中の段階を飛ばさず、転送後に完成図まで見せます。 */
    @Test
    void fastPlacementStillRevealsAtMostOneFramePerInterval() {
        DungeonEntryPreparation preparation = new DungeonEntryPreparation(12);
        preparation.layoutReady();
        assertNull(preparation.advance(0L, 100, 100));
        assertEquals(1, preparation.frame());

        preparation.completeTransfers(SECOND);
        for (int interval = 0; interval <= 13; interval++) {
            int previous = preparation.frame();
            assertNull(preparation.advance((1 + interval) * SECOND, 0, 0));
            assertTrue(preparation.frame() >= previous && preparation.frame() <= previous + 1);
        }
        assertEquals(11, preparation.frame());
    }

    /** 離脱中と離脱済みの転送失敗は、残る参加者の入場を妨げません。 */
    @Test
    void excludesDepartingAndRemovedParticipantsFromTransferCheck() {
        UUID remaining = new UUID(0L, 1L);
        UUID departing = new UUID(0L, 2L);
        UUID removed = new UUID(0L, 3L);
        Map<UUID, CompletableFuture<Boolean>> transfers = Map.of(
                remaining, CompletableFuture.completedFuture(true),
                departing, CompletableFuture.failedFuture(new IllegalStateException()),
                removed, CompletableFuture.completedFuture(false));

        assertTrue(DungeonEntryPreparation.allRemainingParticipantsArrived(
                Set.of(remaining, departing), Set.of(departing), transfers, Set.of(remaining)));
        assertFalse(DungeonEntryPreparation.allRemainingParticipantsArrived(
                Set.of(departing), Set.of(departing), transfers, Set.of()));
    }

    /** 残る参加者が転送に失敗した場合や、成功結果に反して実際には不在の場合は開始しません。 */
    @Test
    void rejectsFailedTransferOrMissingArrivalForRemainingParticipant() {
        UUID participant = new UUID(0L, 1L);
        Set<UUID> participants = Set.of(participant);
        assertFalse(DungeonEntryPreparation.allRemainingParticipantsArrived(participants, Set.of(),
                Map.of(participant, CompletableFuture.completedFuture(false)), participants));
        assertFalse(DungeonEntryPreparation.allRemainingParticipantsArrived(participants, Set.of(),
                Map.of(participant, CompletableFuture.failedFuture(new IllegalStateException())), participants));
        assertFalse(DungeonEntryPreparation.allRemainingParticipantsArrived(participants, Set.of(),
                Map.of(participant, CompletableFuture.completedFuture(true)), Set.of()));
    }
}
