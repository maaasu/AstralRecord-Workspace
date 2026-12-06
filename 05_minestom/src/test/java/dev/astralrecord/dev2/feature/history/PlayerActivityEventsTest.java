package dev.astralrecord.dev2.feature.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.challenge.DungeonRunFixture;
import dev.astralrecord.dev2.feature.history.PlayerActivityHistoryService.ActivityBatch;
import dev.astralrecord.dev2.feature.history.PlayerActivityHistoryService.DungeonParticipant;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import org.junit.BeforeClass;
import org.junit.Test;

public class PlayerActivityEventsTest {
    @BeforeClass public static void registries() { MinecraftServer.init(); }

    @Test public void recordsOnlyFinitePositionChangesUpTo32MetersInTheRunningInstance() {
        var events = new PlayerActivityEvents(player -> null);
        var instances = MinecraftServer.getInstanceManager();
        var arena = instances.createInstanceContainer();
        var otherArena = instances.createInstanceContainer();
        try {
            var run = UUID.randomUUID();
            var first = player("first");
            var second = player("second");
            var origin = new Pos(0, 64, 0);
            events.admitted(run, List.of(first, second));
            events.moved(run, first.userUuid(), arena, origin, origin.add(2, 0, 0));
            events.started(run, arena);

            events.moved(run, first.userUuid(), arena, origin, origin.add(33, 0, 0));
            events.moved(run, first.userUuid(), otherArena, origin, origin.add(2, 0, 0));
            events.moved(run, first.userUuid(), arena, origin, new Pos(Double.NaN, 64, 0));
            events.moved(run, first.userUuid(), arena, origin, new Pos(0, 64, 0, 90, 0));
            events.moved(run, UUID.randomUUID(), arena, origin, origin.add(3, 0, 0));
            var atBoundary = origin.add(32, 0, 0);
            events.moved(run, first.userUuid(), arena, origin, atBoundary);
            events.moved(run, first.userUuid(), arena, atBoundary, atBoundary.add(0, 3, 4));

            var clear = events.cleared(run, "ruins", "遺跡");
            assertEquals(List.of(new DungeonParticipant(first, 37d, 3),
                    new DungeonParticipant(second, 0d, 1)), clear.participants());
            var batch = new ActivityBatch(UUID.randomUUID(), List.of(clear)).toJson();
            var serialized = batch.getAsJsonArray("dungeonClears").get(0).getAsJsonObject()
                    .getAsJsonArray("participants");
            assertEquals(37d, serialized.get(0).getAsJsonObject().get("distanceMeters").getAsDouble(), 0d);
            assertEquals(3, serialized.get(0).getAsJsonObject().get("movementSampleCount").getAsInt());
            assertEquals(0d, serialized.get(1).getAsJsonObject().get("distanceMeters").getAsDouble(), 0d);

            events.moved(run, second.userUuid(), arena, origin, origin.add(1, 0, 0));
            assertNull(events.cleared(run, "ruins", "遺跡"));
        } finally {
            instances.unregisterInstance(arena);
            instances.unregisterInstance(otherArena);
        }
    }

    @Test public void isolatesSimultaneousRunsAndDiscardsClosedOrUnstartedRuns() {
        var events = new PlayerActivityEvents(player -> null);
        var instances = MinecraftServer.getInstanceManager();
        var firstArena = instances.createInstanceContainer();
        var secondArena = instances.createInstanceContainer();
        try {
            var firstRun = UUID.randomUUID();
            var secondRun = UUID.randomUUID();
            var stoppedRun = UUID.randomUUID();
            var waitingRun = UUID.randomUUID();
            var first = player("first");
            var second = player("second");
            var origin = new Pos(0, 64, 0);

            events.admitted(firstRun, List.of(first));
            events.admitted(secondRun, List.of(second));
            events.admitted(stoppedRun, List.of(first));
            events.admitted(waitingRun, List.of(second));
            events.started(firstRun, firstArena);
            events.started(secondRun, secondArena);
            events.started(stoppedRun, firstArena);
            events.closed(stoppedRun);
            events.moved(stoppedRun, first.userUuid(), firstArena, origin, origin.add(8, 0, 0));
            events.moved(firstRun, first.userUuid(), firstArena, origin, origin.add(2, 0, 0));
            events.moved(secondRun, second.userUuid(), secondArena, origin, origin.add(6, 0, 0));
            events.moved(secondRun, first.userUuid(), secondArena, origin, origin.add(9, 0, 0));
            events.started(firstRun, firstArena);
            events.moved(firstRun, first.userUuid(), firstArena, origin, origin.add(1, 0, 0));

            assertNull(events.cleared(stoppedRun, "ruins", "遺跡"));
            assertNull(events.cleared(waitingRun, "ruins", "遺跡"));
            assertEquals(List.of(new DungeonParticipant(first, 3d, 3)),
                    events.cleared(firstRun, "ruins", "遺跡").participants());
            assertEquals(List.of(new DungeonParticipant(second, 6d, 2)),
                    events.cleared(secondRun, "ruins", "遺跡").participants());
        } finally {
            instances.unregisterInstance(firstArena);
            instances.unregisterInstance(secondArena);
        }
    }

    @Test public void ignoresSpectatorAndDeadPlayerMovementDuringDungeonCombat() throws Exception {
        try (var fixture = new DungeonRunFixture()) {
            var participant = player("participant");
            var member = fixture.join("participant", participant.userUuid());
            var run = fixture.start(3, 17, member);
            fixture.startCombat(run);
            var events = new PlayerActivityEvents(player -> null);
            events.admitted(run.id(), List.of(participant));
            events.started(run.id(), run.instance());

            var origin = member.getPosition();
            events.moved(run, member, run.instance(), origin, origin.add(2, 0, 0));
            member.setGameMode(GameMode.SPECTATOR);
            events.moved(run, member, run.instance(), origin, origin.add(4, 0, 0));
            member.setGameMode(GameMode.SURVIVAL);
            member.setHealth(0);
            assertTrue(member.isDead());
            events.moved(run, member, run.instance(), origin, origin.add(8, 0, 0));

            assertEquals(List.of(new DungeonParticipant(participant, 2d, 2)),
                    events.cleared(run.id(), "ruins", "遺跡").participants());
        }
    }

    @Test public void recordsMovementOnlyForPlayersStillPresentWhenDungeonStarts() {
        var events = new PlayerActivityEvents(player -> null);
        var instances = MinecraftServer.getInstanceManager();
        var arena = instances.createInstanceContainer();
        try {
            var run = UUID.randomUUID();
            var staying = player("staying");
            var leaving = player("leaving");
            var origin = new Pos(0, 64, 0);
            events.admitted(run, List.of(staying, leaving));
            events.started(run, arena, java.util.Set.of(staying.userUuid()));
            events.moved(run, leaving.userUuid(), arena, origin, origin.add(3, 0, 0));
            events.moved(run, staying.userUuid(), arena, origin, origin.add(2, 0, 0));
            assertEquals(List.of(new DungeonParticipant(staying, 2d, 2)),
                    events.cleared(run, "ruins", "ruins").participants());
        } finally {
            instances.unregisterInstance(arena);
        }
    }

    private static ActivityPlayerSnapshot player(String name) {
        return new ActivityPlayerSnapshot(UUID.randomUUID(), UUID.randomUUID(), name, name);
    }
}
