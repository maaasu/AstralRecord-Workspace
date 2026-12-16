package dev.astralrecord.server.core;

import dev.astralrecord.server.ServerExceptions;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class ShutdownSequence {
    public interface Challenges {
        CompletableFuture<Void> suspend();
        void finish();
    }

    public enum Result { STOPPING, HELD_CHALLENGES }

    private ShutdownSequence() {}

    public static Result attempt(Challenges challenges, Runnable prepareSaves, Duration wait)
            throws InterruptedException {
        try {
            challenges.suspend().get(wait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | ExecutionException unfinished) {
            ServerExceptions.report("ShutdownSequence#attempt", unfinished);
            return Result.HELD_CHALLENGES;
        }

        prepareSaves.run();
        challenges.finish();
        return Result.STOPPING;
    }
}
