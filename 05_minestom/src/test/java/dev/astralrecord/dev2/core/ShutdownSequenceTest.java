package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import org.junit.Test;

public class ShutdownSequenceTest {
    @Test
    public void reopensChallengesWhenSavesAreHeldAndFinishesOnRetry() throws InterruptedException {
        var challenges = new FakeChallenges(CompletableFuture.completedFuture(null));

        assertEquals(ShutdownSequence.Result.HELD_SAVES,
                ShutdownSequence.attempt(challenges, () -> challenges.prepareSaves(false), Duration.ofSeconds(1)));
        assertEquals(List.of("suspend", "flush", "prepareSaves", "resume"), challenges.calls);
        assertTrue(challenges.open);

        challenges.calls.clear();
        assertEquals(ShutdownSequence.Result.STOPPING,
                ShutdownSequence.attempt(challenges, () -> challenges.prepareSaves(true), Duration.ofSeconds(1)));
        assertEquals(List.of("suspend", "flush", "prepareSaves", "finish"), challenges.calls);
        assertFalse(challenges.open);
    }

    @Test
    public void holdsShutdownAndReopensChallengesWhenJournalWritesRemain() throws InterruptedException {
        var challenges = new FakeChallenges(CompletableFuture.completedFuture(null));
        challenges.journalWritten = false;

        assertEquals(ShutdownSequence.Result.HELD_JOURNAL,
                ShutdownSequence.attempt(challenges, () -> challenges.prepareSaves(true), Duration.ofSeconds(1)));
        assertEquals(List.of("suspend", "flush", "resume"), challenges.calls);
        assertTrue(challenges.open);
    }

    @Test
    public void waitsForClaimsBeforeClosingVenuesAndThenWaitsForReclamation() {
        var process = MinecraftServer.updateProcess();
        try {
            var scheduler = MinecraftServer.getSchedulerManager();
            var claiming = new AtomicBoolean(true);
            var calls = new ArrayList<String>();
            var reclaimed = new CompletableFuture<Void>();
            var stopped = new CompletableFuture<Void>();
            scheduler.scheduleNextTick(() -> ChallengeActions.suspendRuns(claiming::get, () -> {
                calls.add("shutdown");
                return reclaimed;
            }, stopped));

            scheduler.processTick();
            scheduler.processTick();
            assertTrue(calls.isEmpty());
            assertFalse(stopped.isDone());

            claiming.set(false);
            scheduler.processTick();
            assertEquals(List.of("shutdown"), calls);
            assertFalse(stopped.isDone());

            reclaimed.complete(null);
            assertTrue(stopped.isDone());
            stopped.join();
        } finally {
            process.stop();
        }
    }

    @Test
    public void holdsShutdownAndKeepsChallengesClosedWhileVenuesAreStopping() throws InterruptedException {
        var challenges = new FakeChallenges(new CompletableFuture<>());

        assertEquals(ShutdownSequence.Result.HELD_CHALLENGES,
                ShutdownSequence.attempt(challenges, () -> challenges.prepareSaves(true), Duration.ZERO));
        assertEquals(List.of("suspend"), challenges.calls);
        assertFalse(challenges.open);
    }

    @Test
    public void holdsShutdownAndKeepsChallengesClosedWhenSuspendingFails() throws InterruptedException {
        var challenges = new FakeChallenges(CompletableFuture.failedFuture(new IllegalStateException()));

        assertEquals(ShutdownSequence.Result.HELD_CHALLENGES,
                ShutdownSequence.attempt(challenges, () -> challenges.prepareSaves(true), Duration.ofSeconds(1)));
        assertEquals(List.of("suspend"), challenges.calls);
        assertFalse(challenges.open);
    }

    private static final class FakeChallenges implements ShutdownSequence.Challenges {
        private final List<String> calls = new ArrayList<>();
        private final CompletableFuture<Void> suspended;
        private boolean journalWritten = true;
        private boolean open = true;

        private FakeChallenges(CompletableFuture<Void> suspended) {
            this.suspended = suspended;
        }

        @Override
        public CompletableFuture<Void> suspend() {
            calls.add("suspend");
            open = false;
            return suspended;
        }

        @Override
        public boolean flush() {
            calls.add("flush");
            return journalWritten;
        }

        private boolean prepareSaves(boolean ready) {
            calls.add("prepareSaves");
            assertFalse(open);
            return ready;
        }

        @Override
        public void resume() {
            calls.add("resume");
            open = true;
        }

        @Override
        public void finish() {
            calls.add("finish");
        }
    }
}
