package dev.astralrecord.dev2.core;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class ShutdownSequence {
    interface Challenges {
        CompletableFuture<Void> suspend();
        void resume();
        void finish();
    }

    enum Result { STOPPING, HELD_CHALLENGES }

    private ShutdownSequence() {}

    static Result attempt(Challenges challenges, Runnable prepareSaves, Duration wait)
            throws InterruptedException {
        try {
            challenges.suspend().get(wait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | ExecutionException unfinished) {
            return Result.HELD_CHALLENGES;
        }

        prepareSaves.run();
        challenges.finish();
        return Result.STOPPING;
    }
}
