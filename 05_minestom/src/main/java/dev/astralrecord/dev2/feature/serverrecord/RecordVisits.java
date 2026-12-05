package dev.astralrecord.dev2.feature.serverrecord;

import dev.astralrecord.dev2.feature.textdisplay.DisplayDataFile;
import dev.astralrecord.dev2.feature.textdisplay.DisplayLocation;
import dev.astralrecord.dev2.feature.world.Worlds;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** 訪問元を保存してから移動し、帰還に成功した接続の位置だけを消去する。 */
public final class RecordVisits implements AutoCloseable {
    public static final String WORLD = "server_record";

    public enum Result {
        NONE, NEED_BASE, UNAVAILABLE, CANNOT_SAVE, FAILED, RETURNED, RETURNED_TO_SPAWN
    }

    private final Worlds worlds;
    private final DisplayDataFile file;
    private final Map<UUID, Player> pending = new HashMap<>();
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

    public CompletableFuture<Result> enter(Player player) {
        synchronized (this) {
            if (closed || pending.containsKey(player.getUuid()) || isRecordWorld(player.getInstance())) {
                return result(Result.NONE);
            }
            String origin = player.getInstance() == null ? null : worlds.id(player.getInstance());
            if (origin == null || !worlds.isBase(origin)) return result(Result.NEED_BASE);
            if (!worlds.contains(WORLD)) return result(Result.UNAVAILABLE);
            if (!rememberEntry(player)) return result(Result.CANNOT_SAVE);
            pending.put(player.getUuid(), player);
        }
        return travel(player, WORLD, worlds.spawn(WORLD), false, false);
    }

    public synchronized boolean rememberEntry(Player player) {
        if (closed || !available) return false;
        if (pending.get(player.getUuid()) == player) return true;
        String origin = player.getInstance() == null ? null : worlds.id(player.getInstance());
        if (origin == null || WORLD.equals(origin)) return true;
        var location = new DisplayLocation(worlds.paperWorldName(origin), player.getPosition());
        if (location.equals(returns.get(player.getUuid()))) return true;
        var next = new LinkedHashMap<>(returns);
        next.put(player.getUuid(), location);
        return save(next);
    }

    public CompletableFuture<Result> back(Player player) {
        String target;
        Pos position;
        boolean fallback;
        synchronized (this) {
            if (closed || pending.containsKey(player.getUuid()) || !isRecordWorld(player.getInstance())) {
                return result(Result.NONE);
            }
            if (!available) return result(Result.CANNOT_SAVE);
            var saved = returns.get(player.getUuid());
            target = saved == null ? null : worlds.resolve(saved.world());
            fallback = target == null || WORLD.equals(target) || !worlds.contains(target);
            if (fallback) {
                target = Worlds.FIRST_WORLD;
                if (!worlds.contains(target)) return result(Result.UNAVAILABLE);
                position = worlds.spawn(target);
            } else {
                position = saved.position();
            }
            pending.put(player.getUuid(), player);
        }
        return travel(player, target, position, true, fallback);
    }

    public synchronized void disconnect(Player player) {
        pending.remove(player.getUuid(), player);
    }

    @Override
    public synchronized void close() {
        closed = true;
        pending.clear();
    }

    private CompletableFuture<Result> travel(Player player, String target, Pos position, boolean back, boolean fallback) {
        try {
            var moving = worlds.travel(player, target, position);
            if (moving != null) {
                return moving.handle((ignored, error) -> finish(player, target, back, fallback, error == null));
            }
        } catch (RuntimeException failure) {
            return result(finish(player, target, back, fallback, false));
        }
        return result(finish(player, target, back, fallback, false));
    }

    private synchronized Result finish(Player player, String target, boolean back, boolean fallback, boolean successful) {
        if (closed || !pending.remove(player.getUuid(), player)) return Result.NONE;
        if (!successful || !player.isOnline() || player.getInstance() == null
                || !target.equals(worlds.id(player.getInstance()))) return Result.FAILED;
        if (!back) return Result.NONE;
        var next = new LinkedHashMap<>(returns);
        next.remove(player.getUuid());
        if (!save(next)) return Result.CANNOT_SAVE;
        return fallback ? Result.RETURNED_TO_SPAWN : Result.RETURNED;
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
