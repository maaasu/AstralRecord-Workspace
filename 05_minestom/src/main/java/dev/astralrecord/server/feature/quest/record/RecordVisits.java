package dev.astralrecord.server.feature.quest.record;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.feature.world.textdisplay.DisplayLocation;
import dev.astralrecord.server.feature.world.Worlds;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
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
    private static final Gson JSON = new Gson();
    private final Consumer<Player> scheduleSave;
    private final Map<UUID, Transfer> pending = new HashMap<>();
    private boolean closed;

    public RecordVisits(Worlds worlds, Consumer<Player> scheduleSave) {
        this.worlds = worlds;
        this.scheduleSave = scheduleSave;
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
        if (closed) return false;
        var transfer = pending.get(player.getUuid());
        if (transfer != null && transfer.player == player && transfer.switching) return true;
        String origin = worlds.id(player.getInstance());
        if (origin == null || WORLD.equals(origin)) return true;
        var location = new DisplayLocation(worlds.paperWorldName(origin), player.getPosition());
        return save(player, JSON.toJson(location.toRow()));
    }

    public synchronized CompletableFuture<Result> back(Player player, BooleanSupplier ready) {
        if (!canStart(player, ready) || !isRecordWorld(player.getInstance())) return result(Result.NONE);
        var settings = player.getTag(PlayerSettings.TAG);
        if (settings == null) return result(Result.CANNOT_SAVE);
        DisplayLocation saved;
        try {
            var value = JsonParser.parseString(settings.value(PlayerSettingKey.SERVER_RECORD_RETURN)).getAsJsonObject();
            saved = value.isEmpty() ? null : DisplayLocation.read(JSON.fromJson(value, Map.class), true);
        } catch (RuntimeException malformed) {
            ServerExceptions.report("RecordVisits#back", malformed);
            return result(Result.CANNOT_SAVE);
        }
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
            ServerExceptions.report("RecordVisits#start", failure);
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
                .whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
                        if (!(cause instanceof CancellationException)) {
                            ServerExceptions.report("RecordVisits#awaitChunks", cause);
                        }
                    }
                    MinecraftServer.getSchedulerManager()
                            .scheduleNextTick(() -> moveIfCurrent(transfer, failure));
                });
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
                ServerExceptions.observe("RecordVisits#moveIfCurrent", loading);
                complete(transfer, Result.FAILED);
                return;
            }
            if (!loading.isDone()) {
                awaitChunks(transfer, loading);
                return;
            }
            transfer.switching = true;
            var moving = worlds.travel(player, transfer.target, transfer.position);
            moving.whenComplete((ignored, failure) -> {
                if (failure != null) {
                    Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
                    if (!(cause instanceof CancellationException)) {
                        ServerExceptions.report("RecordVisits#moveIfCurrent", cause);
                    }
                }
                finish(transfer, failure == null);
            });
        } catch (RuntimeException failure) {
            ServerExceptions.report("RecordVisits#moveIfCurrent", failure);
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
        complete(transfer, !save(player, "{}") ? Result.CANNOT_SAVE
                : transfer.fallback ? Result.RETURNED_TO_SPAWN : Result.RETURNED);
    }

    private void complete(Transfer transfer, Result result) {
        if (pending.remove(transfer.player.getUuid(), transfer)) transfer.completed.complete(result);
    }

    private boolean save(Player player, String json) {
        var settings = player.getTag(PlayerSettings.TAG);
        if (settings == null) return false;
        if (!json.equals(settings.value(PlayerSettingKey.SERVER_RECORD_RETURN))) {
            settings.edit(Map.of(PlayerSettingKey.SERVER_RECORD_RETURN, json));
            scheduleSave.accept(player);
        }
        return true;
    }

    private static CompletableFuture<Result> result(Result result) {
        return CompletableFuture.completedFuture(result);
    }
}
