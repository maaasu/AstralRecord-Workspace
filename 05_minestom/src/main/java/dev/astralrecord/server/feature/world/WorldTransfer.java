package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.ServerExceptions;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minestom.server.coordinate.ChunkRange;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;

/** Wait for Minestom's destination range before allowing a normal world transfer to commit. */
final class WorldTransfer {
    private final Map<UUID, Request> pending = new ConcurrentHashMap<>();
    private final Consumer<Runnable> nextTick;
    private final long timeoutNanos;

    WorldTransfer(Consumer<Runnable> nextTick, long timeoutNanos) {
        this.nextTick = nextTick;
        this.timeoutNanos = timeoutNanos;
    }

    CompletableFuture<Void> move(Player player, InstanceContainer destination, Pos at, Pos respawn) {
        return move(player, destination, at, respawn, () -> true);
    }

    CompletableFuture<Void> move(Player player, InstanceContainer destination, Pos at, Pos respawn,
                                 BooleanSupplier permitted) {
        var request = new Request(player, player.getInstance(), destination, at, respawn, permitted,
                System.nanoTime() + timeoutNanos, new CompletableFuture<>());
        var previous = pending.put(player.getUuid(), request);
        if (previous != null) cancel(previous);
        nextTick.accept(() -> advance(request, null));
        return request.result();
    }

    void cancel(Player player) {
        var previous = pending.get(player.getUuid());
        if (previous != null && previous.player() == player) cancel(previous);
    }

    private void cancel(Request request) {
        finish(request, new CancellationException("ワールドの移動が取り消されました"));
    }

    private void advance(Request request, Throwable failure) {
        var player = request.player();
        if (pending.get(player.getUuid()) != request) return;
        if (request.result().isDone()) {
            pending.remove(player.getUuid(), request);
            return;
        }
        if (!player.isOnline() || player.isRemoved() || player.getInstance() != request.source()) {
            cancel(request);
            return;
        }
        if (failure != null) {
            finish(request, failure);
            return;
        }
        final var destination = request.destination();
        try {
            final CompletableFuture<Void> loaded;
            final CompletableFuture<Void> moved;
            final Pos spawn;
            // unloadChunk uses the same monitor. Do not let it invalidate the preflight before setInstance.
            synchronized (destination) {
                long remaining = request.deadline() - System.nanoTime();
                if (remaining <= 0) {
                    finish(request, new TimeoutException("移動先のワールドの読み込みがタイムアウトしました"));
                    return;
                }
                loaded = load(player, destination, request.at());
                if (loaded.isDone()) {
                    loaded.join();
                    if (request.deadline() - System.nanoTime() <= 0) {
                        finish(request, new TimeoutException("移動先のワールドの読み込みがタイムアウトしました"));
                        return;
                    }
                    if (pending.get(player.getUuid()) != request) return;
                    if (!player.isOnline() || player.isRemoved() || player.getInstance() != request.source()) {
                        cancel(request);
                        return;
                    }
                    if (!request.permitted().getAsBoolean()) {
                        cancel(request);
                        return;
                    }
                    if (!destination.isChunkLoaded(request.at())) {
                        finish(request, new IllegalStateException("移動先のチャンクを読み込めませんでした"));
                        return;
                    }
                    Pos landing = request.at();
                    spawn = request.respawn();
                    moved = player.getInstance() == destination ? player.teleport(landing)
                            : player.setInstance(destination, landing);
                    if (moved == null) {
                        cancel(request);
                        return;
                    }
                } else {
                    moved = null;
                    spawn = null;
                }
            }
            if (moved != null) {
                moved.whenComplete((unused, error) -> completeMove(request, spawn, error));
            } else {
                loaded.orTimeout(Math.max(1, request.deadline() - System.nanoTime()), TimeUnit.NANOSECONDS)
                        .whenComplete((unused, error) -> nextTick.accept(() -> advance(request, error)));
            }
        } catch (RuntimeException error) {
            finish(request, error);
        }
    }

    private static CompletableFuture<Void> load(Player player, Instance destination, Pos at) {
        int distance = Math.min(player.getSettings().viewDistance(), destination.viewDistance()) + 1;
        var chunks = new ArrayList<CompletableFuture<?>>();
        ChunkRange.chunksInRange(at, distance, (x, z) -> {
            var chunk = destination.loadOptionalChunk(x, z);
            if (!chunk.isDone() || chunk.isCompletedExceptionally()) chunks.add(chunk);
        });
        return CompletableFuture.allOf(chunks.toArray(CompletableFuture[]::new));
    }

    private void completeMove(Request request, Pos spawn, Throwable failure) {
        if (pending.get(request.player().getUuid()) != request) {
            if (failure != null) {
                Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
                if (!(cause instanceof CancellationException)) {
                    ServerExceptions.report("WorldTransfer#completeMove", cause);
                }
            }
            return;
        }
        if (failure == null && request.player().getInstance() == request.destination()) {
            if (spawn != null) request.player().setRespawnPoint(spawn);
            finish(request, null);
        } else {
            finish(request, failure != null ? failure : new CancellationException("ワールドの移動が取り消されました"));
        }
    }

    private void finish(Request request, Throwable failure) {
        pending.remove(request.player().getUuid(), request);
        // 移動失敗は呼び出し元へ返す future に伝播させ、呼び出し側で文脈付きログを記録する。
        if (failure == null) request.result().complete(null);
        else request.result().completeExceptionally(failure);
    }

    private record Request(Player player, Instance source, InstanceContainer destination, Pos at, Pos respawn,
                           BooleanSupplier permitted, long deadline, CompletableFuture<Void> result) {}
}
