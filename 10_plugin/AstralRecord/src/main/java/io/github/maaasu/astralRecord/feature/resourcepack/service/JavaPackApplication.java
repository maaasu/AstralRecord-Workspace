package io.github.maaasu.astralRecord.feature.resourcepack.service;

import net.kyori.adventure.resource.ResourcePackStatus;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

/** 一つの構成接続に送った Java 版パック要求と、その最初の最終応答を保持します。 */
final class JavaPackApplication {
    private static final long CONNECTION_CHECK_NANOS = TimeUnit.SECONDS.toNanos(1);

    private final UUID packId = UUID.randomUUID();
    private final CompletableFuture<ResourcePackStatus> result = new CompletableFuture<>();

    UUID packId() {
        return packId;
    }

    boolean record(UUID responseId, ResourcePackStatus status) {
        if (!packId.equals(responseId)) return false;
        return status.intermediate() ? !result.isDone() : result.complete(status);
    }

    @Nullable ResourcePackStatus await(Duration timeout, BooleanSupplier connected) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            while (connected.getAsBoolean()) {
                long remaining = deadline - System.nanoTime();
                try {
                    return result.get(Math.min(remaining, CONNECTION_CHECK_NANOS), TimeUnit.NANOSECONDS);
                } catch (TimeoutException exception) {
                    if (remaining <= CONNECTION_CHECK_NANOS) return null;
                }
            }
            return null;
        } catch (ExecutionException exception) {
            throw new IllegalStateException(exception.getCause());
        } finally {
            result.cancel(false);
        }
    }
}
