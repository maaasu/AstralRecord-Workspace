package dev.astralrecord.dev2.core;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

final class ShutdownSequence {
    interface Challenges {
        CompletableFuture<Void> suspend();
        void flush();
        void resume();
        void finish();
    }

    enum Result { STOPPING, HELD_CHALLENGES, HELD_SAVES }

    private ShutdownSequence() {}

    static Result attempt(Challenges challenges, BooleanSupplier prepareSaves, Duration wait)
            throws InterruptedException {
        try {
            challenges.suspend().get(wait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | ExecutionException unfinished) {
            return Result.HELD_CHALLENGES;
        }

        challenges.flush();
        if (!prepareSaves.getAsBoolean()) {
            challenges.resume();
            return Result.HELD_SAVES;
        }
        challenges.finish();
        return Result.STOPPING;
    }
}
