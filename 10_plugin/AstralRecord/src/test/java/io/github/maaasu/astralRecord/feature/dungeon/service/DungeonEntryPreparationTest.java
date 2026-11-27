package io.github.maaasu.astralRecord.feature.dungeon.service;

import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonLayout;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonRoomShape;
import io.github.maaasu.astralRecord.feature.dungeon.view.DungeonGenerationCutin;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeStartCountdown;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DungeonEntryPreparationTest {

    /** 全員の到着と開始地点の準備の直後に10を返し、二度表示せずに共通カウントを進めます。 */
    @Test
    void startsImmediatelyAfterTransfersAndCountsEachSecondOnce() {
        DungeonEntryPreparation preparation = new DungeonEntryPreparation();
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
