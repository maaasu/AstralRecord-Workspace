package io.github.maaasu.astralRecord.feature.dungeon.service;

import io.github.maaasu.astralRecord.feature.dungeon.service.DungeonEntryPreparation.SentTitle;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeStartCountdown;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DungeonEntryPreparationTest {
    private static final long SECOND = Duration.ofSeconds(1).toNanos();

    /** 生成中に時間が経過しても、全員の転送後に改めて猶予と共通カウントを進めます。 */
    @Test
    void startsOnlyAfterTransfersGraceAndCountdown() {
        DungeonEntryPreparation preparation = new DungeonEntryPreparation(12);
        for (int second = 0; second < 120; second++) {
            assertNull(preparation.advanceCountdown(second * SECOND));
        }

        long transferredAt = 120 * SECOND;
        preparation.completeTransfers(transferredAt);
        for (int second = 0; second < 15; second++) {
            assertNull(preparation.advanceCountdown(transferredAt + second * SECOND));
        }

        for (int left = ChallengeStartCountdown.DEFAULT_SECONDS; left > 0; left--) {
            long elapsedSeconds = 15L + ChallengeStartCountdown.DEFAULT_SECONDS - left;
            assertEquals(new ChallengeStartCountdown.Tick(ChallengeStartCountdown.Phase.COUNTDOWN, left),
                    preparation.advanceCountdown(transferredAt + elapsedSeconds * SECOND));
        }
        assertEquals(ChallengeStartCountdown.Phase.START,
                preparation.advanceCountdown(transferredAt + 25 * SECOND).phase());
        assertEquals(ChallengeStartCountdown.Phase.COMPLETED,
                preparation.advanceCountdown(transferredAt + 26 * SECOND).phase());
    }

    /** tickが遅延した場合と短時間に実行された場合のどちらも読み込み猶予を短縮しません。 */
    @Test
    void requiresBothRealTimeAndScheduledIntervals() {
        DungeonEntryPreparation slow = new DungeonEntryPreparation(12);
        slow.completeTransfers(0L);
        for (int interval = 0; interval < 15; interval++) {
            assertNull(slow.advanceCountdown(interval * 3L * SECOND));
        }
        assertEquals(ChallengeStartCountdown.Phase.COUNTDOWN, slow.advanceCountdown(45 * SECOND).phase());

        DungeonEntryPreparation catchUp = new DungeonEntryPreparation(12);
        catchUp.completeTransfers(0L);
        for (int interval = 0; interval < 30; interval++) {
            assertNull(catchUp.advanceCountdown(interval * SECOND / 3L));
        }
        assertEquals(ChallengeStartCountdown.Phase.COUNTDOWN, catchUp.advanceCountdown(15 * SECOND).phase());
    }

    /** ハブでチャンク準備中の前半を一段ずつ見せ、反映開始後は件数に追随します。 */
    @Test
    void revealsMoreFramesAsSlowPlacementAdvances() {
        DungeonEntryPreparation preparation = new DungeonEntryPreparation(12);
        assertEquals(DungeonEntryPreparation.INTRO, preparation.sampleGeneration(0, 0));
        assertEquals(0, preparation.layoutReady());
        for (int frame = 1; frame <= 5; frame++) {
            assertEquals(frame, preparation.sampleGeneration(0, 0));
        }
        assertEquals(5, preparation.sampleGeneration(0, 0));
        assertEquals(5, preparation.sampleGeneration(0, 100));
        assertEquals(6, preparation.sampleGeneration(22, 100));
        assertEquals(8, preparation.sampleGeneration(54, 100));
        assertEquals(10, preparation.sampleGeneration(83, 100));
        assertEquals(11, preparation.sampleGeneration(90, 100));
    }

    /** 生成がすぐ終わった場合、途中まで表示した状態で転送へ進めます。 */
    @Test
    void fastPlacementCanEndWithoutShowingFinalFrame() {
        DungeonEntryPreparation preparation = new DungeonEntryPreparation(12);
        preparation.layoutReady();
        assertEquals(10, preparation.sampleGeneration(100, 100));

        preparation.hideGeneration();
        assertEquals(DungeonEntryPreparation.HIDDEN, preparation.sampleGeneration(100, 100));
    }

    /** 図が間に合わなくても、転送後の読み込み猶予とカウントダウンを通常どおり進めます。 */
    @Test
    void lateLayoutCannotResumePresentationOrDelayCountdown() {
        DungeonEntryPreparation preparation = new DungeonEntryPreparation(12);
        assertEquals(DungeonEntryPreparation.INTRO, preparation.sampleGeneration(100, 100));
        preparation.hideGeneration();
        assertEquals(DungeonEntryPreparation.HIDDEN, preparation.layoutReady());
        preparation.completeTransfers(SECOND);
        for (int interval = 0; interval < 15; interval++) {
            assertNull(preparation.advanceCountdown((1 + interval) * SECOND));
            assertEquals(DungeonEntryPreparation.HIDDEN, preparation.sampleGeneration(100, 100));
        }
        assertEquals(new ChallengeStartCountdown.Tick(ChallengeStartCountdown.Phase.COUNTDOWN, 10),
                preparation.advanceCountdown(16 * SECOND));
    }

    /** 適用済みの接続へだけ図を送り、文字と静止フレームは維持に必要な送信だけ行います。 */
    @Test
    void samplesCompatibleTitlesAndDoesNotResendUnchangedFrames() {
        SentTitle intro = SentTitle.next(null, DungeonEntryPreparation.INTRO, true, 0L);
        assertNotNull(intro);
        assertTrue(intro.usesGraphic());
        assertNull(SentTitle.next(intro, DungeonEntryPreparation.INTRO, true, SECOND));
        assertNotNull(SentTitle.next(intro, DungeonEntryPreparation.INTRO, true, 2 * SECOND));

        SentTitle text = SentTitle.next(null, DungeonEntryPreparation.INTRO, false, 0L);
        assertNotNull(text);
        assertFalse(text.usesGraphic());
        assertNull(SentTitle.next(text, 4, false, SECOND));
        SentTitle switchedToGraphic = SentTitle.next(text, 4, true, SECOND);
        assertNotNull(switchedToGraphic);
        assertTrue(switchedToGraphic.usesGraphic());
        assertNull(SentTitle.next(text, 11, false, SECOND));
        assertNull(SentTitle.next(switchedToGraphic, DungeonEntryPreparation.HIDDEN, true, 3 * SECOND));
    }

    /** 文字表示・図のどちらも、実際に送った表示が残り得る時間内だけ回収します。 */
    @Test
    void titleMayStillBeVisibleOnlyBeforeItsDeadline() {
        SentTitle graphic = SentTitle.next(null, 4, true, SECOND);
        SentTitle text = SentTitle.next(null, 4, false, SECOND);
        long lifetime = Duration.ofMillis(3_100).toNanos();
        for (SentTitle title : Set.of(graphic, text)) {
            assertFalse(title.mayStillBeVisible(SECOND - 1, lifetime));
            assertTrue(title.mayStillBeVisible(SECOND + lifetime - 1, lifetime));
            assertFalse(title.mayStillBeVisible(SECOND + lifetime, lifetime));
        }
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
