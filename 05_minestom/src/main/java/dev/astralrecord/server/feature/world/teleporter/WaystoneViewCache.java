package dev.astralrecord.server.feature.world.teleporter;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.LongSupplier;
import java.util.concurrent.TimeUnit;

/** 表示専用キャッシュ。呼出しはゲームスレッドで直列化する。 */
public final class WaystoneViewCache<P, K> {
    private static final long RETRY = TimeUnit.SECONDS.toNanos(5);
    private static final long FRESH = TimeUnit.SECONDS.toNanos(30);
    private final LongSupplier now;
    private final Map<P, Read<K>> reads = new HashMap<>();

    public static final class Read<K> {
        private final K key;
        private Set<String> ids;
        private boolean pending;
        private long nextRead;

        private Read(K key, long now) {
            this.key = key;
            nextRead = now;
        }
    }

    public WaystoneViewCache(LongSupplier now) {
        this.now = now;
    }

    public Set<String> resolve(P player, K key, BiPredicate<P, Read<K>> start) {
        long time = now.getAsLong();
        Read<K> read = reads.compute(player, (ignored, previous) ->
                previous == null || !previous.key.equals(key) ? new Read<>(key, time) : previous);
        if (!read.pending && time - read.nextRead >= 0) {
            read.pending = true;
            if (!start.test(player, read)) complete(player, read, null);
        }
        return read.ids;
    }

    public void complete(P player, Read<K> read, Set<String> confirmed) {
        if (reads.get(player) != read) return;
        read.pending = false;
        read.ids = confirmed == null ? null : Set.copyOf(confirmed);
        read.nextRead = now.getAsLong() + (confirmed == null ? RETRY : FRESH);
    }

    public void prune(BiPredicate<P, K> current) {
        reads.entrySet().removeIf(entry -> !current.test(entry.getKey(), entry.getValue().key));
    }

    public void invalidate(P player) {
        reads.remove(player);
    }

    public void clear() {
        reads.clear();
    }
}
