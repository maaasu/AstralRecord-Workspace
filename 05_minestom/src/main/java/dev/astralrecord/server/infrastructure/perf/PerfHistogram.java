package dev.astralrecord.server.infrastructure.perf;

import java.util.concurrent.atomic.AtomicLongArray;

/**
 * マイクロ秒単位の対数バケット（1 オクターブを 4 分割、誤差おおむね 12% 以内）で処理時間を数える。
 *
 * <p>加算はロックなしでどのスレッドからでも行える。{@link #drain()} は値を取り出しながら 0 に戻すため、
 * 窓の切り替えと並行して加算された 1 件が次の窓へずれることはあるが、件数自体は失われない。
 */
public final class PerfHistogram {
    static final int BUCKETS = 160;
    private final AtomicLongArray counts = new AtomicLongArray(BUCKETS);

    public void add(long nanos) {
        counts.incrementAndGet(bucket(nanos));
    }

    /** 現在の度数を取り出して 0 に戻す。 */
    public long[] drain() {
        long[] snapshot = new long[BUCKETS];
        for (int i = 0; i < BUCKETS; i++) {
            if (counts.get(i) != 0L) snapshot[i] = counts.getAndSet(i, 0L);
        }
        return snapshot;
    }

    static int bucket(long nanos) {
        long micros = Math.max(0L, nanos) / 1_000L;
        if (micros < 4L) return (int) micros;
        int msb = 63 - Long.numberOfLeadingZeros(micros);
        int sub = (int) ((micros >>> (msb - 2)) & 3L);
        return Math.min(BUCKETS - 1, (msb - 1) * 4 + sub);
    }

    /** バケットの代表値（区間の中央、ナノ秒）。 */
    static long representativeNanos(int bucket) {
        if (bucket < 4) return bucket * 1_000L + 500L;
        int msb = bucket / 4 + 1;
        int sub = bucket % 4;
        long width = 1L << (msb - 2);
        long lower = (4L + sub) * width;
        return (lower * 2L + width) * 500L;
    }

    /** 度数配列から分位点（0〜1）を近似する。件数 0 なら 0。 */
    static long percentileNanos(long[] counts, double quantile) {
        long total = 0L;
        for (long count : counts) total += count;
        if (total == 0L) return 0L;
        long rank = Math.max(1L, (long) Math.ceil(quantile * total));
        long cumulative = 0L;
        for (int i = 0; i < counts.length; i++) {
            cumulative += counts[i];
            if (cumulative >= rank) return representativeNanos(i);
        }
        return representativeNanos(counts.length - 1);
    }
}
