package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;

public final class DefenseChallengesTest {
    @Rule public final TemporaryFolder files = new TemporaryFolder();

    @Test
    public void scheduledTimeRemainsUtcWhenTheDatabaseDropsTheOffset() {
        var utc = java.time.Instant.parse("2026-12-05T09:00:00Z");
        assertEquals(utc, DefenseChallenges.scheduledAt("2026-12-05T09:00:00"));
        assertEquals(utc, DefenseChallenges.scheduledAt("2026-12-05T09:00:00Z"));
        assertEquals(utc, DefenseChallenges.scheduledAt("2026-12-05T18:00:00+09:00"));
    }

    @Test
    public void defenseLevelAndWaveFollowElapsedTimeAndConfiguredLimits() {
        var settings = new DefenseSettings("arena", null, null, List.of(), 100, 0,
                6, 4, 9, 2, 11, .1, .2, .3, .4, .5, 30, 5, 10, 5, 3, 4, 13);
        assertEquals(1, DefenseSettings.level(0));
        assertEquals(1, DefenseSettings.level(29));
        assertEquals(2, DefenseSettings.level(30));
        assertEquals(6, settings.waveSize(10, 0));
        assertEquals(9, settings.waveSize(30, 0));
        assertEquals(1, settings.waveSize(30, 10));
        assertEquals(0, settings.waveSize(30, 11));
        assertEquals(4.2, settings.multiplier(15, 8, 6, .2, .55), .00001);
        assertEquals(List.of(5, 7), DefenseChallenges.closest(List.of(
                new DefenseChallenges.Candidate(new JsonObject(), 5),
                new DefenseChallenges.Candidate(new JsonObject(), 7),
                new DefenseChallenges.Candidate(new JsonObject(), 10)
        ), 6).stream().map(DefenseChallenges.Candidate::level).toList());
    }

    @Test
    public void journalPreservesRewardAndInterruptionIdsAcrossRepeatedRestarts() throws Exception {
        var path = files.getRoot().toPath().resolve("defense-runtime-state.json");
        UUID instance = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        var reward = delivery(run, instance, "rewards");
        var interrupted = delivery(run, instance, "report");
        interrupted.body().addProperty("event", "ABORTED");
        interrupted.body().addProperty("reason", "SERVER_RESTARTED");

        new DefenseJournal(path, "dev2").update(List.of(reward), interrupted);
        var restarted = new DefenseJournal(path, "dev2");
        assertEquals(List.of(reward, interrupted), restarted.batch());
        var restartedAgain = new DefenseJournal(path, "dev2");
        assertEquals(List.of(reward, interrupted), restartedAgain.batch());
        restartedAgain.acknowledge(List.of(reward));
        assertEquals(List.of(interrupted), new DefenseJournal(path, "dev2").batch());
    }

    private static DefenseJournal.Delivery delivery(UUID run, UUID instance, String action) {
        var body = new JsonObject();
        body.addProperty("operationId", UUID.randomUUID().toString());
        body.addProperty("instanceId", instance.toString());
        return new DefenseJournal.Delivery(run, action, body);
    }
}
