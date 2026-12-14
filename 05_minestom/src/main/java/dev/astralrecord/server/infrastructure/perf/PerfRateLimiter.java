package dev.astralrecord.server.infrastructure.perf;

import java.util.ArrayDeque;

/** 最短間隔と、直近の一定時間あたりの上限件数で記録や起動を間引く。呼び出し側で排他する。 */
final class PerfRateLimiter {
    private final long minIntervalMillis;
    private final int maxPerWindow;
    private final long windowMillis;
    private final ArrayDeque<Long> accepted = new ArrayDeque<>();
    private long last = Long.MIN_VALUE;

    PerfRateLimiter(long minIntervalMillis, int maxPerWindow, long windowMillis) {
        this.minIntervalMillis = minIntervalMillis;
        this.maxPerWindow = maxPerWindow;
        this.windowMillis = windowMillis;
    }

    /** 許可できるかを確認し、許可した場合は記録する。 */
    boolean tryAcquire(long nowMillis) {
        if (!available(nowMillis)) return false;
        accepted.addLast(nowMillis);
        last = nowMillis;
        return true;
    }

    boolean available(long nowMillis) {
        while (!accepted.isEmpty() && nowMillis - accepted.peekFirst() >= windowMillis) accepted.removeFirst();
        if (last != Long.MIN_VALUE && nowMillis - last < minIntervalMillis) return false;
        return accepted.size() < maxPerWindow;
    }
}
