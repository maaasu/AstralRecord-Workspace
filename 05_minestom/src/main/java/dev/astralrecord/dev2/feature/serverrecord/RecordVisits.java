package dev.astralrecord.dev2.feature.serverrecord;

import dev.astralrecord.dev2.feature.textdisplay.DisplayDataFile;
import dev.astralrecord.dev2.feature.textdisplay.DisplayLocation;
import dev.astralrecord.dev2.feature.world.Worlds;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.ChunkRange;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** 訪問元を保存してから移動し、帰還に成功した接続の位置だけを消去する。 */
public final class RecordVisits implements AutoCloseable {
    public static final String WORLD = "server_record";
    private static final long PRELOAD_NANOS = TimeUnit.SECONDS.toNanos(15);

    public enum Result {
        NONE, NEED_BASE, UNAVAILABLE, CANNOT_SAVE, FAILED, RETURNED, RETURNED_TO_SPAWN
    }

    private static final class Transfer {
        final Player player;
        final Instance source;
        final Instance destination;
        final String target;
        final Pos position;
        final boolean back;
        final boolean fallback;
        final BooleanSupplier ready;
        final long deadline = System.nanoTime() + PRELOAD_NANOS;
        final CompletableFuture<Result> completed = new CompletableFuture<>();
        boolean switching;

        Transfer(Player player, Instance destination, String target, Pos position, boolean back, boolean fallback,
                 BooleanSupplier ready) {
            this.player = player;
            source = player.getInstance();
            this.destination = destination;
            this.target = target;
            this.position = position;
            this.back = back;
            this.fallback = fallback;
            this.ready = ready;
        }
    }

    private final Worlds worlds;
    private final DisplayDataFile file;
    private final Map<UUID, Transfer> pending = new HashMap<>();
    private Map<UUID, DisplayLocation> returns = new LinkedHashMap<>();
    private boolean available;
    private boolean closed;

    public RecordVisits(Worlds worlds, DisplayDataFile file) {
        this.worlds = worlds;
        this.file = file;
    }

    public synchronized void load() throws IOException {
        returns = file.read(RecordVisits::decode);
        available = true;
    }

    public boolean isRecordWorld(Instance instance) {
        return instance != null && WORLD.equals(worlds.id(instance));
    }

    public synchronized CompletableFuture<Result> enter(Player player, BooleanSupplier ready) {
        if (!canStart(player, ready) || isRecordWorld(player.getInstance())) return result(Result.NONE);
        String origin = worlds.id(player.getInstance());
        if (origin == null || !worlds.isBase(origin)) return result(Result.NEED_BASE);
        if (!worlds.contains(WORLD)) return result(Result.UNAVAILABLE);
        if (!rememberEntry(player)) return result(Result.CANNOT_SAVE);
        return start(player, WORLD, worlds.spawn(WORLD), false, false, ready);
    }

    public synchronized boolean rememberEntry(Player player) {
        if (closed || !available) return false;
        var transfer = pending.get(player.getUuid());
        if (transfer != null && transfer.player == player && transfer.switching) return true;
        String origin = worlds.id(player.getInstance());
        if (origin == null || WORLD.equals(origin)) return true;
        var location = new DisplayLocation(worlds.paperWorldName(origin), player.getPosition());
        if (location.equals(returns.get(player.getUuid()))) return true;
        var next = new LinkedHashMap<>(returns);
        next.put(player.getUuid(), location);
        return save(next);
    }

    public synchronized CompletableFuture<Result> back(Player player, BooleanSupplier ready) {
        if (!canStart(player, ready) || !isRecordWorld(player.getInstance())) return result(Result.NONE);
        if (!available) return result(Result.CANNOT_SAVE);
        var saved = returns.get(player.getUuid());
        String target = saved == null ? null : worlds.resolve(saved.world());
        boolean fallback = target == null || WORLD.equals(target) || !worlds.contains(target);
        if (fallback) {
            target = Worlds.FIRST_WORLD;
            if (!worlds.contains(target)) return result(Result.UNAVAILABLE);
        }
        return start(player, target, fallback ? worlds.spawn(target) : saved.position(), true, fallback, ready);
    }

    /** 次のワールド移動が始まった接続では、前読込中の古い記録ワールド移動を失効させる。 */
    public synchronized void beforeTravel(Player player, String target) {
        var transfer = pending.get(player.getUuid());
        if (transfer != null && transfer.player == player
                && (!transfer.switching || !transfer.target.equals(target))) discard(player);
    }

    public synchronized void discard(Player player) {
        var transfer = pending.get(player.getUuid());
        if (transfer != null && transfer.player == player) complete(transfer, Result.NONE);
    }

    @Override
    public synchronized void close() {
        closed = true;
        pending.values().forEach(transfer -> transfer.completed.complete(Result.NONE));
        pending.clear();
    }

    private boolean canStart(Player player, BooleanSupplier ready) {
        return !closed && !pending.containsKey(player.getUuid()) && player.getInstance() != null
                && ready.getAsBoolean() && !player.isDead() && !player.isRemoved();
    }

    private CompletableFuture<Result> start(
            Player player, String target, Pos position, boolean back, boolean fallback, BooleanSupplier ready) {
        var transfer = new Transfer(player, worlds.instance(target), target, position, back, fallback, ready);
        pending.put(player.getUuid(), transfer);
        try {
            awaitChunks(transfer, loadChunks(transfer));
        } catch (RuntimeException failure) {
            complete(transfer, Result.FAILED);
        }
        return transfer.completed;
    }

    /** setInstance が内部で待つチャンクを先に要求する。 */
    private static CompletableFuture<Void> loadChunks(Transfer transfer) {
        int distance = Math.min(transfer.player.getSettings().viewDistance(), transfer.destination.viewDistance()) + 1;
        var waiting = new ArrayList<CompletableFuture<?>>();
        ChunkRange.chunksInRange(transfer.position, distance, (x, z) -> {
            var chunk = transfer.destination.loadOptionalChunk(x, z);
            if (!chunk.isDone() || chunk.isCompletedExceptionally()) waiting.add(chunk);
        });
        return CompletableFuture.allOf(waiting.toArray(CompletableFuture[]::new));
    }

    private void awaitChunks(Transfer transfer, CompletableFuture<Void> loaded) {
        loaded.orTimeout(Math.max(1, transfer.deadline - System.nanoTime()), TimeUnit.NANOSECONDS)
                .whenComplete((ignored, failure) -> MinecraftServer.getSchedulerManager()
                        .scheduleNextTick(() -> moveIfCurrent(transfer, failure)));
    }

    private synchronized void moveIfCurrent(Transfer transfer, Throwable loadFailure) {
        var player = transfer.player;
        if (closed || pending.get(player.getUuid()) != transfer) return;
        if (!transfer.ready.getAsBoolean() || player.isDead() || player.isRemoved()
                || player.getInstance() != transfer.source) {
            complete(transfer, Result.NONE);
            return;
        }
        if (loadFailure != null || System.nanoTime() - transfer.deadline >= 0
                || !transfer.destination.isChunkLoaded(transfer.position)) {
            complete(transfer, Result.FAILED);
            return;
        }
        try {
            // 前読込中の表示距離変更やチャンク解放があっても、未完了のチャンクを実転送へ持ち越さない。
            var loading = loadChunks(transfer);
            if (loading.isCompletedExceptionally()) {
                complete(transfer, Result.FAILED);
                return;
            }
            if (!loading.isDone()) {
                awaitChunks(transfer, loading);
                return;
            }
            transfer.switching = true;
            var moving = worlds.travel(player, transfer.target, transfer.position);
            moving.whenComplete((ignored, failure) -> finish(transfer, failure == null));
        } catch (RuntimeException failure) {
            complete(transfer, Result.FAILED);
        }
    }

    private synchronized void finish(Transfer transfer, boolean successful) {
        var player = transfer.player;
        if (closed || pending.get(player.getUuid()) != transfer) return;
        if (!successful || !transfer.ready.getAsBoolean() || player.isDead() || player.isRemoved()
                || player.getInstance() != transfer.destination) {
            complete(transfer, Result.FAILED);
            return;
        }
        if (!transfer.back) {
            complete(transfer, Result.NONE);
            return;
        }
        var next = new LinkedHashMap<>(returns);
        next.remove(player.getUuid());
        complete(transfer, !save(next) ? Result.CANNOT_SAVE
                : transfer.fallback ? Result.RETURNED_TO_SPAWN : Result.RETURNED);
    }

    private void complete(Transfer transfer, Result result) {
        if (pending.remove(transfer.player.getUuid(), transfer)) transfer.completed.complete(result);
    }

    private boolean save(Map<UUID, DisplayLocation> next) {
        var rows = new LinkedHashMap<String, Map<String, Object>>();
        next.forEach((id, location) -> rows.put(id.toString(), location.toRow()));
        try {
            file.write(Map.of("returns", rows));
            returns = next;
            return true;
        } catch (IOException | RuntimeException failure) {
            System.err.println("サーバーレコードの帰還先を保存できませんでした。");
            return false;
        }
    }

    static Map<UUID, DisplayLocation> decode(Map<?, ?> root) {
        var result = new LinkedHashMap<UUID, DisplayLocation>();
        if (root.isEmpty()) return result;
        if (!(root.get("returns") instanceof Map<?, ?> rows)) {
            throw new IllegalArgumentException("帰還先のマッピングが必要です。");
        }
        for (var entry : rows.entrySet()) {
            if (!(entry.getKey() instanceof String id) || !(entry.getValue() instanceof Map<?, ?> row)
                    || result.putIfAbsent(UUID.fromString(id), DisplayLocation.read(row, true)) != null) {
                throw new IllegalArgumentException("帰還先が重複しているか無効です。");
            }
        }
        return result;
    }

    private static CompletableFuture<Result> result(Result result) {
        return CompletableFuture.completedFuture(result);
    }
}
