package dev.astralrecord.server.feature.life.fishing.service;

import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/** 管理側の通信ワーカーで新しい釣りマスターを検証し、成功した最新要求だけゲームに公開する。 */
public final class FishingCatalogPublication {
    private final Executor worker;
    private long latestRequest;
    private volatile FishingGeneration published;

    public FishingCatalogPublication(Executor worker) {
        this.worker = Objects.requireNonNull(worker);
    }

    public FishingGeneration current() { return published; }

    public CompletableFuture<Boolean> refresh(MasterData.Source source, FishingGeneration.RewardItems items) {
        final long ticket;
        synchronized (this) { ticket = ++latestRequest; }
        return CompletableFuture.supplyAsync(() -> {
            final FishingGeneration prepared;
            try {
                prepared = FishingGeneration.read(source,items);
            } catch (IOException failure) {
                throw new CompletionException(failure);
            }
            return publish(ticket,prepared);
        },worker);
    }

    private synchronized boolean publish(long ticket, FishingGeneration generation) {
        if (ticket != latestRequest) return false;
        published = generation;
        return true;
    }
}
