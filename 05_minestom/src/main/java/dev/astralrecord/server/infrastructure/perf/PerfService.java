package dev.astralrecord.server.infrastructure.perf;

import com.google.gson.JsonObject;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.server.ServerTickMonitorEvent;

/**
 * パフォーマンス計測（ティック集計・区間集計・スパイク・JFR プロファイル）の組み立てと停止を担う。
 *
 * <p>記録はローカルテレメトリの {@code perf} ストリームへ流す。PROD / DEV 共通で常時有効。
 */
public final class PerfService implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(PerfService.class.getName());

    /** 記録の受け口（{@code perf} ストリームへの非ブロッキング投入）。 */
    @FunctionalInterface
    public interface Sink {
        void accept(Instant timestamp, JsonObject payload);
    }

    private final ScheduledThreadPoolExecutor recorder = executor("astral-perf-recorder");
    private final ScheduledThreadPoolExecutor profilerThread = executor("astral-perf-profiler");
    private final JfrProfiler profiler;
    private final TickPerfMonitor monitor;
    private final EventNode<net.minestom.server.event.Event> listener = EventNode.all("astral-perf");
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    public PerfService(Path telemetryRoot, String serverId, Sink sink) {
        Consumer<JsonObject> records = payload -> {
            try {
                sink.accept(Instant.parse(payload.get("ts").getAsString()), payload);
            } catch (RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "パフォーマンス記録を投入できませんでした: {0}", failure.getMessage());
            }
        };
        TickPerfMonitor[] monitorRef = new TickPerfMonitor[1];
        this.profiler = new JfrProfiler(telemetryRoot, serverId, profilerThread, records,
                (from, to) -> monitorRef[0].msptBetween(from, to));
        this.monitor = new TickPerfMonitor(serverId, records, recorder, profiler);
        monitorRef[0] = monitor;
    }

    /** ティック監視と JFR の連続記録を開始する。停止時の解除は {@link #close()}。 */
    public void start() {
        if (closed.get() || !started.compareAndSet(false, true)) return;
        recorder.execute(monitor::primeGcBaseline);
        profiler.start();
        listener.addListener(ServerTickMonitorEvent.class, event -> {
            try {
                monitor.onTick(event.getTickMonitor().getTickTime());
            } catch (RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "ティック計測に失敗しました（処理は継続します）。", failure);
            }
        });
        MinecraftServer.getGlobalEventHandler().addChild(listener);
    }

    /** 直近 1 分の集計。まだ 1 分経っていなければ null。 */
    TickPerfMonitor.MinuteReport lastMinute() {
        return monitor.lastReport();
    }

    boolean profilerAvailable() {
        return profiler.available();
    }

    String activeProfileId() {
        return profiler.activeProfileId();
    }

    /**
     * 手動プロファイルを要求する。
     *
     * @param done 完了時（記録スレッド上）に呼ばれる。引数はプロファイル ID・サンプル数・要約ファイル（失敗時 null）
     * @return 受け付けたプロファイル ID。実行中または無効なら null
     */
    String requestManualProfile(int seconds, String requestedBy, BiConsumer<String, ProfileOutcome> done) {
        return profiler.requestManual(seconds, requestedBy,
                result -> done.accept(result.profileId(),
                        new ProfileOutcome(result.samples(), result.file(), result.failure())));
    }

    /** 手動プロファイルの結果。file が null なら失敗。 */
    record ProfileOutcome(int samples, String file, String failure) {}

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            MinecraftServer.getGlobalEventHandler().removeChild(listener);
        } catch (RuntimeException ignored) {
            // 停止処理中にイベントハンドラーが使えない場合は無視する。
        }
        profiler.close();
        recorder.shutdown();
        profilerThread.shutdownNow();
        try {
            recorder.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static ScheduledThreadPoolExecutor executor(String name) {
        var executor = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().name(name).daemon(true).priority(Thread.MIN_PRIORITY).factory());
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return executor;
    }
}
