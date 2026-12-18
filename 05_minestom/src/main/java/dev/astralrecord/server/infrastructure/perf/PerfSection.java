package dev.astralrecord.server.infrastructure.perf;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 名前付きの計測区間。{@link Perf#section(String)} で取得し、フィールドに保持して使い回す。
 *
 * <p>計測したスレッドが Minestom のティック系なら {@code tick}、それ以外なら {@code async} として別々に集計する。
 * ティック系の計測は 1 ティック内の内訳（スパイク解析用）にも加算する。
 */
public final class PerfSection {
    private final String name;
    private final Stats tick = new Stats();
    private final Stats async = new Stats();
    private final LongAdder currentTickNanos = new LongAdder();
    private final LongAdder currentTickCalls = new LongAdder();
    private final AtomicBoolean touchedThisTick = new AtomicBoolean();

    PerfSection(String name) {
        this.name = Objects.requireNonNull(name);
    }

    public String name() {
        return name;
    }

    /** 処理を計測して実行する。例外はそのまま呼び出し元へ伝える。 */
    public void run(Runnable action) {
        long started = start();
        try {
            action.run();
        } finally {
            stop(started);
        }
    }

    /** 戻り値のある処理を計測して実行する。 */
    public <T> T call(Supplier<T> action) {
        long started = start();
        try {
            return action.get();
        } finally {
            stop(started);
        }
    }

    /** 登録時に包むための Runnable を返す（スケジューラーのタスクなど）。 */
    public Runnable wrap(Runnable action) {
        Objects.requireNonNull(action);
        return () -> run(action);
    }

    /** 登録時に包むための Supplier を返す（{@code Supplier<TaskSchedule>} のタスクなど）。 */
    public <T> Supplier<T> wrapSupplier(Supplier<T> action) {
        Objects.requireNonNull(action);
        return () -> call(action);
    }

    /** イベントリスナーなどを包むための Consumer を返す。 */
    public <T> Consumer<T> wrapConsumer(Consumer<T> action) {
        Objects.requireNonNull(action);
        return value -> {
            long started = start();
            try {
                action.accept(value);
            } finally {
                stop(started);
            }
        };
    }

    /**
     * 計測開始時刻を返す。必ず try/finally で {@link #stop(long)} と対にする。
     *
     * @return {@link System#nanoTime()} の値
     */
    public long start() {
        if (Perf.onTickThread()) Perf.enter();
        return System.nanoTime();
    }

    public void stop(long startedNanos) {
        long elapsed = System.nanoTime() - startedNanos;
        if (Perf.onTickThread()) {
            boolean outermost = Perf.exit();
            recordTick(elapsed, outermost);
        } else {
            async.add(Math.max(0L, elapsed));
        }
    }

    /** スレッドをまたぐ待ち時間を async に記録する。tick の内訳には二重計上しない。 */
    public void recordAsyncNanos(long nanos) {
        async.add(Math.max(0L, nanos));
    }

    private void recordTick(long nanos, boolean outermost) {
        long value = Math.max(0L, nanos);
        tick.add(value);
        currentTickNanos.add(value);
        currentTickCalls.increment();
        if (outermost) Perf.addAttributedTickNanos(value);
        if (!touchedThisTick.get() && touchedThisTick.compareAndSet(false, true)) Perf.touched(this);
    }

    /** ティック終了時に呼び、今ティックの内訳を取り出して 0 に戻す。 */
    TickSample drainTick() {
        touchedThisTick.set(false);
        return new TickSample(this, currentTickNanos.sumThenReset(), currentTickCalls.sumThenReset());
    }

    /** 通常ティック終了時に割り当てなしで今ティックの内訳を 0 に戻す。 */
    void clearTick() {
        touchedThisTick.set(false);
        currentTickNanos.reset();
        currentTickCalls.reset();
    }

    Window drainWindow(boolean tickKind) {
        return (tickKind ? tick : async).drain();
    }

    record TickSample(PerfSection section, long nanos, long calls) {}

    record Window(long calls, long totalNanos, long maxNanos, long[] histogram) {}

    private static final class Stats {
        private final LongAdder calls = new LongAdder();
        private final LongAdder totalNanos = new LongAdder();
        private final AtomicLong maxNanos = new AtomicLong();
        private final PerfHistogram histogram = new PerfHistogram();

        void add(long nanos) {
            totalNanos.add(nanos);
            histogram.add(nanos);
            long max = maxNanos.get();
            while (nanos > max && !maxNanos.compareAndSet(max, nanos)) max = maxNanos.get();
            calls.increment();
        }

        Window drain() {
            long count = calls.sumThenReset();
            if (count == 0L) return new Window(0L, 0L, 0L, null);
            return new Window(count, totalNanos.sumThenReset(), maxNanos.getAndSet(0L), histogram.drain());
        }
    }
}
