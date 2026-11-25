package io.github.maaasu.astralRecord.feature.dungeon.service;

import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonLayout;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonRoomShape;
import io.github.maaasu.astralRecord.feature.dungeon.service.DungeonEntryPreparation.SentTitle;
import io.github.maaasu.astralRecord.feature.dungeon.view.DungeonGenerationCutin;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeStartCountdown;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DungeonEntryPreparationTest {
    private static final long SECOND = Duration.ofSeconds(1).toNanos();

    /** 全員の到着と開始地点の準備の直後に10を返し、二度表示せずに共通カウントを進めます。 */
    @Test
    void startsImmediatelyAfterTransfersAndCountsEachSecondOnce() {
        DungeonEntryPreparation preparation = new DungeonEntryPreparation(12);
        assertNull(preparation.advanceCountdown());
        assertFalse(preparation.countdownStarted());

        preparation.completeTransfers();
        for (int left = ChallengeStartCountdown.DEFAULT_SECONDS; left > 0; left--) {
            assertEquals(new ChallengeStartCountdown.Tick(ChallengeStartCountdown.Phase.COUNTDOWN, left),
                    preparation.advanceCountdown());
        }
        assertTrue(preparation.countdownStarted());
        assertEquals(ChallengeStartCountdown.Phase.START, preparation.advanceCountdown().phase());
        assertEquals(ChallengeStartCountdown.Phase.COMPLETED, preparation.advanceCountdown().phase());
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

    /** 図が間に合わなくても10から始め、遅れて図を受け取ってもハブ演出を再開しません。 */
    @Test
    void lateLayoutCannotResumeHubPresentationOrDelayCountdown() {
        DungeonEntryPreparation preparation = new DungeonEntryPreparation(12);
        assertEquals(DungeonEntryPreparation.INTRO, preparation.sampleGeneration(100, 100));
        preparation.completeTransfers();

        assertEquals(10, preparation.advanceCountdown().remainingSeconds());
        assertEquals(DungeonEntryPreparation.HIDDEN, preparation.layoutReady());
        assertEquals(DungeonEntryPreparation.HIDDEN, preparation.sampleGeneration(100, 100));
        assertEquals(9, preparation.advanceCountdown().remainingSeconds());
    }

    /** 同じ生成図のフレームを使い、残り3秒で完成図に切り替えて開始まで保持します。 */
    @Test
    void dungeonCountdownReusesConstructionFramesAndKeepsCompletedMapFromThree() {
        DungeonLayout.Room start = new DungeonLayout.Room(1, new DungeonLayout.Rect(0, 0, 6, 6),
                DungeonRoomShape.RECTANGLE, DungeonLayout.RoomRole.START, 0);
        DungeonLayout.Room boss = new DungeonLayout.Room(2, new DungeonLayout.Rect(27, 11, 33, 17),
                DungeonRoomShape.CYLINDER, DungeonLayout.RoomRole.BOSS, 1);
        DungeonLayout.Connection route = new DungeonLayout.Connection(1, 1, 2,
                List.of(new DungeonLayout.Point(20, 3), new DungeonLayout.Point(20, 14)));
        DungeonGenerationCutin cutin = DungeonGenerationCutin.create(
                new DungeonLayout(0L, 36, 20, 0, 8, List.of(start, boss), List.of(route), 1, 2));

        assertSame(cutin.frame(0), cutin.countdownFrame(10));
        for (int seconds = 10; seconds > 3; seconds--) {
            assertNotEquals(cutin.countdownFrame(seconds), cutin.countdownFrame(seconds - 1));
        }
        assertSame(cutin.frame(DungeonGenerationCutin.FRAME_COUNT - 1), cutin.countdownFrame(3));
        assertSame(cutin.countdownFrame(3), cutin.countdownFrame(2));
        assertSame(cutin.countdownFrame(3), cutin.countdownFrame(1));
        assertNull(cutin.countdownFrame(0));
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
