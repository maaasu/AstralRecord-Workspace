package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.ServerExceptions;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import net.minestom.server.coordinate.ChunkRange;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.InstanceContainer;

/** 通常の差分配信で再要求されない足元付近の欠落を、解放処理と同じ tick で補う。 */
public final class WorldChunkRecovery {
    private static final int INTERVAL_TICKS = 10;
    private static final int RADIUS = 2;
    private static final int MAX_PENDING = 8;
    private static final int RETRY_TICKS = 20 * 10;
    // 通常送信のコールバックは別スレッドでも動く。復旧待ちの座標だけを接続ごとに照合する。
    private static final Map<Target, Map<Integer, Chunk>> QUEUED = new ConcurrentHashMap<>();

    private record Target(InstanceContainer instance, int x, int z) {
        String context() {
            return "WorldChunkRecovery world=" + instance.getUuid() + " chunk=(" + x + "," + z + ")";
        }
    }

    private final Map<Target, CompletableFuture<Chunk>> pending = new HashMap<>();
    private final Map<Target, Long> retryAfter = new HashMap<>();
    private final Set<Target> ready = new HashSet<>();

    WorldChunkRecovery() {}

    /** PlayerChunkLoadEvent は送信キューを取り出した後なので、キュー投入時点で記録する。 */
    public static void noteSending(Player player, Chunk chunk) {
        if (QUEUED.isEmpty() || !(chunk.getInstance() instanceof InstanceContainer instance)) return;
        var queued = QUEUED.get(new Target(instance, chunk.getChunkX(), chunk.getChunkZ()));
        if (queued != null) queued.put(player.getEntityId(), chunk);
    }

    void tick(long tick, Supplier<List<Worlds.ManagedWorld>> worlds) {
        if (!pending.isEmpty()) finishLoads(tick);
        if ((tick - 1) % INTERVAL_TICKS != 0) return;
        retryAfter.entrySet().removeIf(entry -> {
            var target = entry.getKey();
            var instance = target.instance();
            // 復旧待ちが期限切れでも、共有している実際の読込は遅れて完了し得る。
            var chunk = instance.getChunk(target.x(), target.z());
            if (!instance.isRegistered()) {
                QUEUED.remove(target);
                return true;
            }
            if (pending.size() >= MAX_PENDING) return false;
            if (chunk != null && chunk.isLoaded()) {
                pending.put(target, CompletableFuture.completedFuture(chunk));
            } else {
                if (entry.getValue() > tick) return false;
                // 近距離を離れても視野内なら、通常の差分配信は来ない。進行中の読込に再合流する。
                if (instance.getPlayers().stream().anyMatch(player -> present(player, instance)
                        && WorldChunkUnloader.inView(player, target.x(), target.z()))) {
                    startLoad(target);
                } else {
                    QUEUED.remove(target);
                }
            }
            return true;
        });
        for (var world : worlds.get()) {
            var instance = world.instance();
            if (!instance.isRegistered()) continue;
            for (Player player : instance.getPlayers()) {
                if (pending.size() >= MAX_PENDING) return;
                if (!present(player, instance)) continue;
                int radius = Math.min(RADIUS, player.effectiveViewDistance());
                ChunkRange.chunksInRange(player.getPosition(), radius, (x, z) -> request(instance, x, z));
            }
        }
    }

    private void request(InstanceContainer instance, int x, int z) {
        if (pending.size() >= MAX_PENDING || instance.isChunkLoaded(x, z)) return;
        var target = new Target(instance, x, z);
        if (pending.containsKey(target) || retryAfter.containsKey(target)) return;
        QUEUED.put(target, new ConcurrentHashMap<>());
        if (instance.isChunkLoaded(x, z)) {
            QUEUED.remove(target);
            return;
        }
        startLoad(target);
    }

    private void startLoad(Target target) {
        try {
            // 通常世界の AnvilLoader は非同期。共有する読込をキャンセルせず、復旧待ちだけに期限を設ける。
            pending.put(target, target.instance().loadChunk(target.x(), target.z()).copy().orTimeout(15, TimeUnit.SECONDS));
        } catch (RuntimeException error) {
            pending.put(target, CompletableFuture.failedFuture(error));
        }
    }

    private void finishLoads(long tick) {
        var it = pending.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var future = entry.getValue();
            if (!future.isDone()) continue;
            var target = entry.getKey();
            // 同じ読込を待つ Minestom の通常送信を優先するため、成功時はもう1tick待つ。
            if (!future.isCompletedExceptionally() && ready.add(target)) continue;
            ready.remove(target);
            it.remove();
            var instance = target.instance();
            try {
                var chunk = future.getNow(null);
                if (chunk == null) throw new IllegalStateException("チャンクの読込結果がありません");
                var queued = QUEUED.remove(target);
                if (!instance.isRegistered() || !chunk.isLoaded()
                        || instance.getChunk(target.x(), target.z()) != chunk) continue;
                // 退出・移動後の古い接続へ送らず、現在の閲覧者の標準配信キューに戻す。
                for (Player player : instance.getPlayers()) {
                    if (present(player, instance) && WorldChunkUnloader.inView(player, target.x(), target.z())
                            && (queued == null || queued.get(player.getEntityId()) != chunk)) {
                        player.sendChunk(chunk);
                    }
                }
            } catch (RuntimeException error) {
                retryAfter.put(target, tick + RETRY_TICKS);
                ServerExceptions.reportAsync(target.context(), error);
            }
        }
    }

    private static boolean present(Player player, InstanceContainer instance) {
        return player.isOnline() && !player.isRemoved() && player.getInstance() == instance;
    }

    void clear() {
        pending.forEach((target, future) -> ServerExceptions.observe(target.context(), future));
        pending.keySet().forEach(QUEUED::remove);
        retryAfter.keySet().forEach(QUEUED::remove);
        ready.clear();
        pending.clear();
        retryAfter.clear();
    }
}
