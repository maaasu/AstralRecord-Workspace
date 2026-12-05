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
