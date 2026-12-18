package dev.astralrecord.server.infrastructure.perf;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.Instance;

/**
 * {@code ServerTickMonitorEvent} ごとに呼ばれ、1 分ごとの {@code tick_minute} / {@code section_minute}、
 * 50ms 超の {@code tick_spike} を作る。ティック側では数値の加算と取り出しだけを行い、
 * JSON の組み立てと MXBean の読み取りは記録用スレッドで行う。
 */
final class TickPerfMonitor {
    static final double SPIKE_THRESHOLD_MS = 50.0;
    static final double SLOW_TICK_MS = 50.0;
    static final double SEVERE_TICK_MS = 100.0;
    static final int SPIKE_TOP_SECTIONS = 15;
    static final int MINUTE_MAX_SECTIONS = 200;
    static final int STATUS_TOP_SECTIONS = 10;
    static final int AUTO_WINDOW_TICKS = 200;
    static final double AUTO_THRESHOLD_MS = 40.0;
    static final int AUTO_SPIKE_BURST_COUNT = 5;
    static final double AUTO_SINGLE_SPIKE_MS = 150.0;
    static final String AUTO_SINGLE_SPIKE_REASON = "tick>=150ms";
    static final String AUTO_REASON = "msptAvg10s>40ms";
    static final String AUTO_SPIKE_REASON = "ticksOver50ms10s>=5";
    private static final long MINUTE_MILLIS = 60_000L;
    private static final int HISTORY_CAPACITY = 300 * 20;
    private static final System.Logger LOG = System.getLogger(TickPerfMonitor.class.getName());

    record SectionLine(String name, String kind, long calls, double totalMs, double avgMs, double p95Ms,
                       double maxMs, Double sharePct) {}

    record MinuteReport(Instant end, long windowSec, long ticks, double tps, double msptAvg, double msptP95,
                        double msptMax, List<SectionLine> sections) {}

    record Mspt(double avg, double max) {}

    private final String serverId;
    private final Consumer<JsonObject> sink;
    private final ExecutorService recorder;
    private final JfrProfiler profiler;
    private final List<GarbageCollectorMXBean> collectors = ManagementFactory.getGarbageCollectorMXBeans();

    // ここから下はティックスレッドだけが触る。
    private long windowStartMillis;
    private long windowMinute = Long.MIN_VALUE;
    private long ticks;
    private long tickNanos;
    private long maxTickNanos;
    private long over50;
    private long over100;
    private final PerfHistogram tickHistogram = new PerfHistogram();
    private final double[] recent = new double[AUTO_WINDOW_TICKS];
    private int recentIndex;
    private int recentFilled;
    private double recentSum;
    private int recentOver50;
    private long lastGcMillis = -1L;
    private final PerfRateLimiter spikeLimiter = new PerfRateLimiter(5_000L, 120, 3_600_000L);
    private final PerfRateLimiter autoLimiter = new PerfRateLimiter(600_000L, 3, 3_600_000L);

    // 記録用スレッドだけが触る。
    private long windowGcCount = -1L;
    private long windowGcMillis = -1L;

    // プロファイル要約用の直近 5 分のティック時間（ティックスレッドで書き、解析スレッドで読む）。
    private final long[] historyAt = new long[HISTORY_CAPACITY];
    private final double[] historyMs = new double[HISTORY_CAPACITY];
    private int historyIndex;
    private int historySize;

    private volatile MinuteReport lastReport;

    TickPerfMonitor(String serverId, Consumer<JsonObject> sink, ExecutorService recorder, JfrProfiler profiler) {
        this.serverId = serverId;
        this.sink = sink;
        this.recorder = recorder;
        this.profiler = profiler;
    }

    MinuteReport lastReport() {
        return lastReport;
    }

    /** ティックスレッドから、1 ティックの処理時間（ミリ秒）ごとに呼ぶ。 */
    void onTick(double tickMs) {
        if (!Double.isFinite(tickMs) || tickMs < 0.0) tickMs = 0.0;
        long nowMillis = System.currentTimeMillis();
        long minute = Math.floorDiv(nowMillis, MINUTE_MILLIS);
        if (windowMinute == Long.MIN_VALUE) {
            windowMinute = minute;
            windowStartMillis = nowMillis;
        } else if (minute != windowMinute) {
            flushWindow(minute * MINUTE_MILLIS);
            windowMinute = minute;
            windowStartMillis = minute * MINUTE_MILLIS;
        }

        long nanos = (long) (tickMs * 1_000_000.0);
        ticks++;
        tickNanos += nanos;
        maxTickNanos = Math.max(maxTickNanos, nanos);
        tickHistogram.add(nanos);
        if (tickMs > SLOW_TICK_MS) over50++;
        if (tickMs > SEVERE_TICK_MS) over100++;
        remember(nowMillis, tickMs);

        long gcMillis = totalGcMillis();
        double gcDelta = lastGcMillis < 0L || gcMillis < 0L ? -1.0 : gcMillis - lastGcMillis;
        if (gcMillis >= 0L) lastGcMillis = gcMillis;

        long attributed = Perf.drainAttributedTickNanos();
        boolean emitSpike = tickMs > SPIKE_THRESHOLD_MS && spikeLimiter.tryAcquire(nowMillis);
        List<PerfSection.TickSample> samples = emitSpike ? Perf.drainTick() : List.of();
        if (!emitSpike) Perf.clearTick();

        double evicted = recent[recentIndex];
        if (recentFilled == AUTO_WINDOW_TICKS && evicted > SLOW_TICK_MS) recentOver50--;
        if (tickMs > SLOW_TICK_MS) recentOver50++;
        recentSum += tickMs - evicted;
        recent[recentIndex] = tickMs;
        recentIndex = (recentIndex + 1) % AUTO_WINDOW_TICKS;
        if (recentFilled < AUTO_WINDOW_TICKS) recentFilled++;
        String autoReason = null;
        if (recentFilled == AUTO_WINDOW_TICKS) {
            if (recentSum / AUTO_WINDOW_TICKS > AUTO_THRESHOLD_MS) {
                autoReason = AUTO_REASON;
            } else if (recentOver50 >= AUTO_SPIKE_BURST_COUNT) {
                autoReason = AUTO_SPIKE_REASON;
            }
        }
        boolean singleSpike = profiler.extendedDiagnostics() && tickMs >= AUTO_SINGLE_SPIKE_MS;
        if ((singleSpike || autoReason != null) && profiler.available()
                && !profiler.busy() && autoLimiter.available(nowMillis)) {
            String profileId = singleSpike
                    ? profiler.requestAutoSpike(Instant.ofEpochMilli(nowMillis), AUTO_SINGLE_SPIKE_REASON)
                    : profiler.requestAuto(autoReason);
            if (profileId != null) autoLimiter.tryAcquire(nowMillis);
        }

        if (emitSpike) {
            sink.accept(spikeRecord(Instant.ofEpochMilli(nowMillis), tickMs, gcDelta, samples, attributed));
        }
    }

    private JsonObject spikeRecord(Instant at, double tickMs, double gcDelta, List<PerfSection.TickSample> samples,
                                   long attributedNanos) {
        var json = PerfJson.envelope(at, serverId, "tick_spike");
        json.addProperty("tickMs", PerfJson.round(tickMs, 3));
        json.addProperty("thresholdMs", (int) SPIKE_THRESHOLD_MS);
        json.addProperty("players", MinecraftServer.getConnectionManager().getOnlinePlayerCount());
        json.addProperty("entities", countEntities());
        if (gcDelta >= 0.0) json.addProperty("gcMs", PerfJson.round(gcDelta, 3));
        var sorted = new ArrayList<>(samples);
        sorted.sort(Comparator.comparingLong(PerfSection.TickSample::nanos).reversed());
        var sections = new JsonArray();
        for (int i = 0; i < Math.min(SPIKE_TOP_SECTIONS, sorted.size()); i++) {
            var sample = sorted.get(i);
            var item = new JsonObject();
            item.addProperty("name", sample.section().name());
            item.addProperty("kind", "tick");
            item.addProperty("ms", PerfJson.millis(sample.nanos()));
            item.addProperty("calls", sample.calls());
            sections.add(item);
        }
        json.add("sections", sections);
        json.addProperty("unattributedMs", PerfJson.round(Math.max(0.0, tickMs - attributedNanos / 1_000_000.0), 3));
        String profileId = profiler.activeProfileId();
        if (profileId != null) json.addProperty("profileId", profileId);
        return json;
    }

    private void flushWindow(long endMillis) {
        long windowSec = Math.max(1L, Math.round((endMillis - windowStartMillis) / 1000.0));
        var tickWindow = new TickWindow(Instant.ofEpochMilli(endMillis), windowSec, ticks, tickNanos, maxTickNanos,
                over50, over100, tickHistogram.drain(),
                MinecraftServer.getConnectionManager().getOnlinePlayerCount(), worldCounts());
        ticks = 0L;
        tickNanos = 0L;
        maxTickNanos = 0L;
        over50 = 0L;
        over100 = 0L;
        try {
            recorder.execute(() -> writeWindow(tickWindow));
        } catch (RejectedExecutionException stopped) {
            // 停止中は記録しない。
        }
    }

    private record WorldCounts(int instances, long entities, long chunks) {}

    private record TickWindow(Instant end, long windowSec, long ticks, long tickNanos, long maxTickNanos,
                              long over50, long over100, long[] histogram, int players, WorldCounts world) {}

    private void writeWindow(TickWindow window) {
        try {
            double avgMs = window.ticks() == 0L ? 0.0 : window.tickNanos() / 1_000_000.0 / window.ticks();
            double tps = (double) window.ticks() / window.windowSec();
            double p95 = PerfHistogram.percentileNanos(window.histogram(), 0.95) / 1_000_000.0;
            double maxMs = window.maxTickNanos() / 1_000_000.0;
            var tick = PerfJson.envelope(window.end(), serverId, "tick_minute");
            tick.addProperty("windowSec", window.windowSec());
            tick.addProperty("ticks", window.ticks());
            tick.addProperty("tps", PerfJson.round(tps, 3));
            tick.addProperty("msptAvg", PerfJson.round(avgMs, 3));
            tick.addProperty("msptP50", PerfJson.round(
                    Math.min(maxMs, PerfHistogram.percentileNanos(window.histogram(), 0.50) / 1_000_000.0), 3));
            tick.addProperty("msptP95", PerfJson.round(Math.min(maxMs, p95), 3));
            tick.addProperty("msptP99", PerfJson.round(
                    Math.min(maxMs, PerfHistogram.percentileNanos(window.histogram(), 0.99) / 1_000_000.0), 3));
            tick.addProperty("msptMax", PerfJson.round(maxMs, 3));
            tick.addProperty("ticksOver50ms", window.over50());
            tick.addProperty("ticksOver100ms", window.over100());
            tick.addProperty("players", window.players());
            tick.addProperty("instances", window.world().instances());
            tick.addProperty("entities", window.world().entities());
            tick.addProperty("chunks", window.world().chunks());
            addJvm(tick);
            sink.accept(tick);

            List<SectionLine> lines = sectionLines(window.tickNanos());
            var sectionRecord = PerfJson.envelope(window.end(), serverId, "section_minute");
            sectionRecord.addProperty("windowSec", window.windowSec());
            sectionRecord.addProperty("tickTotalMs", PerfJson.millis(window.tickNanos()));
            var array = new JsonArray();
            for (var line : lines) {
                var item = new JsonObject();
                item.addProperty("name", line.name());
                item.addProperty("kind", line.kind());
                item.addProperty("calls", line.calls());
                item.addProperty("totalMs", line.totalMs());
                item.addProperty("avgMs", line.avgMs());
                item.addProperty("p95Ms", line.p95Ms());
                item.addProperty("maxMs", line.maxMs());
                if (line.sharePct() != null) item.addProperty("sharePct", line.sharePct());
                array.add(item);
            }
            sectionRecord.add("sections", array);
            sink.accept(sectionRecord);

            lastReport = new MinuteReport(window.end(), window.windowSec(), window.ticks(), PerfJson.round(tps, 2),
                    PerfJson.round(avgMs, 2), PerfJson.round(Math.min(maxMs, p95), 2), PerfJson.round(maxMs, 2),
                    List.copyOf(lines.subList(0, Math.min(STATUS_TOP_SECTIONS, lines.size()))));
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "パフォーマンス集計の書き出しに失敗しました。", failure);
        }
    }

    private List<SectionLine> sectionLines(long tickTotalNanos) {
        var lines = new ArrayList<SectionLine>();
        for (var section : Perf.sections()) {
            for (boolean tickKind : new boolean[] {true, false}) {
                var window = section.drainWindow(tickKind);
                if (window.calls() == 0L) continue;
                double total = window.totalNanos() / 1_000_000.0;
                double max = window.maxNanos() / 1_000_000.0;
                double p95 = Math.min(max, PerfHistogram.percentileNanos(window.histogram(), 0.95) / 1_000_000.0);
                Double share = tickKind && tickTotalNanos > 0L
                        ? PerfJson.round(window.totalNanos() * 100.0 / tickTotalNanos, 2) : null;
                lines.add(new SectionLine(section.name(), tickKind ? "tick" : "async", window.calls(),
                        PerfJson.round(total, 3), PerfJson.round(total / window.calls(), 3), PerfJson.round(p95, 3),
                        PerfJson.round(max, 3), share));
            }
        }
        lines.sort(Comparator.comparingDouble(SectionLine::totalMs).reversed().thenComparing(SectionLine::name));
        return lines.size() > MINUTE_MAX_SECTIONS ? new ArrayList<>(lines.subList(0, MINUTE_MAX_SECTIONS)) : lines;
    }

    private void addJvm(JsonObject json) {
        var memory = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        json.addProperty("heapUsedMb", PerfJson.round(memory.getUsed() / 1048576.0, 1));
        long max = memory.getMax() > 0L ? memory.getMax() : memory.getCommitted();
        json.addProperty("heapMaxMb", PerfJson.round(max / 1048576.0, 1));
        long count = 0L;
        long millis = 0L;
        for (var collector : collectors) {
            count += Math.max(0L, collector.getCollectionCount());
            millis += Math.max(0L, collector.getCollectionTime());
        }
        json.addProperty("gcCount", windowGcCount < 0L ? 0L : Math.max(0L, count - windowGcCount));
        json.addProperty("gcMs", windowGcMillis < 0L ? 0.0 : (double) Math.max(0L, millis - windowGcMillis));
        windowGcCount = count;
        windowGcMillis = millis;
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            double load = os.getProcessCpuLoad();
            if (load >= 0.0) json.addProperty("processCpuPct", PerfJson.round(load * 100.0, 1));
        }
        json.addProperty("threads", ManagementFactory.getThreadMXBean().getThreadCount());
    }

    /** 記録用スレッドで GC の基準値を取り、最初の窓の差分を正しくする。 */
    void primeGcBaseline() {
        long count = 0L;
        long millis = 0L;
        for (var collector : collectors) {
            count += Math.max(0L, collector.getCollectionCount());
            millis += Math.max(0L, collector.getCollectionTime());
        }
        windowGcCount = count;
        windowGcMillis = millis;
    }

    private long totalGcMillis() {
        long total = 0L;
        for (var collector : collectors) {
            long time = collector.getCollectionTime();
            if (time < 0L) return -1L;
            total += time;
        }
        return total;
    }

    private static WorldCounts worldCounts() {
        int instances = 0;
        long entities = 0L;
        long chunks = 0L;
        for (Instance instance : MinecraftServer.getInstanceManager().getInstances()) {
            instances++;
            entities += instance.getEntities().size();
            chunks += instance.getChunks().size();
        }
        return new WorldCounts(instances, entities, chunks);
    }

    private static long countEntities() {
        long entities = 0L;
        for (Instance instance : MinecraftServer.getInstanceManager().getInstances()) {
            entities += instance.getEntities().size();
        }
        return entities;
    }

    private synchronized void remember(long atMillis, double tickMs) {
        historyAt[historyIndex] = atMillis;
        historyMs[historyIndex] = tickMs;
        historyIndex = (historyIndex + 1) % HISTORY_CAPACITY;
        if (historySize < HISTORY_CAPACITY) historySize++;
    }

    /** 指定窓に終わったティックの平均・最大 MSPT。該当がなければ 0。 */
    synchronized Mspt msptBetween(long fromMillis, long toMillis) {
        double sum = 0.0;
        double max = 0.0;
        int count = 0;
        for (int i = 0; i < historySize; i++) {
            long at = historyAt[i];
            if (at < fromMillis || at > toMillis) continue;
            sum += historyMs[i];
            max = Math.max(max, historyMs[i]);
            count++;
        }
        return count == 0 ? new Mspt(0.0, 0.0) : new Mspt(PerfJson.round(sum / count, 3), PerfJson.round(max, 3));
    }
}
