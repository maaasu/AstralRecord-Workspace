package dev.astralrecord.dev2.feature.challenge;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import org.junit.Test;
import static org.junit.Assert.*;

public class DungeonEmergencyJoinTest {
    @Test public void failedTravelRetainsInvitationButConcurrentClicksCannotTravelTwice() throws Exception {
        try (var fixture = new DungeonRunFixture()) {
            var leader = fixture.join("leader", UUID.randomUUID());
            var armed = new AtomicBoolean();
            var tries = new AtomicInteger();
            var firstTry = new CompletableFuture<Void>();
            var ally = fixture.join("ally", UUID.randomUUID(), ignored -> {}, (connection, profile) ->
                    new Player(connection, profile) {
                        @Override public CompletableFuture<Void> teleport(Pos target) {
                            if (armed.get() && tries.incrementAndGet() == 1) return firstTry;
                            return super.teleport(target);
                        }
                    });
            var run = fixture.start(3, 17, leader, ally);
            var target = invite(fixture, leader, run);
            armed.set(true);

            assertTrue(fixture.runs.joinEmergency(ally, run, target.id()));
            assertFalse(fixture.runs.joinEmergency(ally, run, target.id()));
            assertEquals(1, tries.get());
            firstTry.completeExceptionally(new IllegalStateException("fixture travel failed"));
            fixture.pulse();
            fixture.pulse();

            assertTrue("同じ招待で再試行できる", fixture.runs.joinEmergency(ally, run, target.id()));
            assertEquals(2, tries.get());
            fixture.await(() -> ally.getPosition().sameBlock(target.center()));
            fixture.pulse();
            assertFalse(fixture.runs.joinEmergency(ally, run, target.id()));
            assertEquals(2, tries.get());
        }
    }

    @Test public void failureDoesNotRestoreAnInvitationToAClearedRoom() throws Exception {
        try (var fixture = new DungeonRunFixture()) {
            var leader = fixture.join("leader", UUID.randomUUID());
            var fail = new CompletableFuture<Void>();
            var armed = new AtomicBoolean();
            var ally = fixture.join("ally", UUID.randomUUID(), ignored -> {}, (connection, profile) ->
                    new Player(connection, profile) {
                        @Override public CompletableFuture<Void> teleport(Pos target) {
                            return armed.get() ? fail : super.teleport(target);
                        }
                    });
            var run = fixture.start(3, 17, leader, ally);
            var target = invite(fixture, leader, run);
            armed.set(true);
            assertTrue(fixture.runs.joinEmergency(ally, run, target.id()));
            try {
                fixture.await(() -> {
                    run.instance().getEntities().stream().filter(entity -> entity.getEntityType() == EntityType.ZOMBIE)
                            .forEach(entity -> fixture.runs.defeated(entity, leader));
                    return fixture.runs.dungeonMap(leader, run).rooms().stream()
                            .anyMatch(room -> room.id() == target.id() && room.state() == DungeonMapRoomState.CLEARED);
                });
            } finally {
                fail.completeExceptionally(new IllegalStateException("fixture travel failed after clearing"));
            }
            fixture.pulse();
            assertFalse(fixture.runs.joinEmergency(ally, run, target.id()));
        }
    }

    private static ChallengeRuns.MapRoom invite(DungeonRunFixture fixture, Player leader, ChallengeRuns.Run run)
            throws InterruptedException {
        fixture.startCombat(run);
        var target = fixture.runs.dungeonMap(leader, run).rooms().stream()
                .filter(ChallengeRuns.MapRoom::emergencyTarget).findFirst().orElseThrow();
        var transfer = fixture.runs.emergency(leader, run, target.id());
        fixture.await(transfer::isDone);
        assertTrue(transfer.join());
        return target;
    }
}
