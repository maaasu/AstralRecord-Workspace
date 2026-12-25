package dev.astralrecord.server.infrastructure.scripting;

import dev.astralrecord.server.ServerExceptions;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.OperatingSystemMXBean;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.EnvironmentAccess;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.PolyglotAccess;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.ResourceLimits;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.io.IOAccess;

/** 信頼された開発者の JS を隔離ワーカーで評価する。ゲームオブジェクトをゲストに渡さない。 */
public final class GraalScriptRuntime implements AutoCloseable {
    public record Limits(int queueCapacity, Duration prepareTime, Duration callTime,
                         long statementLimit, int maxInputChars, int maxOutputChars) {
        public Limits {
            if (queueCapacity < 1 || statementLimit < 1 || maxInputChars < 1 || maxOutputChars < 1)
                throw new IllegalArgumentException("Script limits must be positive");
            if (prepareTime.toNanos() < 1 || callTime.toNanos() < 1)
                throw new IllegalArgumentException("Deadline must be positive");
        }
    }

    public record State(boolean ready, boolean closed, int queued, int active, long successfulCalls,
                        long failedCalls, long rejectedCalls) {}

    public static final class ScriptFailure extends RuntimeException {
        private ScriptFailure(String message) { super(message); }
    }

    private enum Phase { RUNNING, DONE, TIMED_OUT }

    private static final Source JSON_BRIDGE = Source.create("js", """
            (() => {
              const parse = JSON.parse, stringify = JSON.stringify, apply = Reflect.apply;
              return (handler, json) => {
                const output = apply(handler, undefined, [parse(json)]);
                if (output !== null && typeof output === "object" && typeof output.then === "function") {
                  throw new TypeError("Script handlers must complete synchronously");
                }
                return output === undefined ? "null" : stringify(output);
              };
            })()
            """);
    // 初回の同期発動で遅延ロードされる座標計算、配列への追加、オブジェクト展開と小数の JSON 変換を先に通す。
    // 実スキルの状態や乱数に触れないよう、バンドル読込前の独立した関数で行う。
    private static final Source BRIDGE_WARMUP = Source.create("js", """
            (ctx) => {
              const commands = [];
              const angle = Math.atan2(ctx.position.y, ctx.position.x);
              const direction = { x: Math.sin(angle), y: Math.asin(0.5), z: Math.cos(angle) };
              const ticks = Math.max(1, Math.min(8, Math.trunc(ctx.n)));
              commands.push({ ...direction, length: Math.hypot(direction.x, direction.z), duration: Math.round(ticks * 1.5) });
              return { accepted: Array.isArray(commands), commands };
            }
            """);
    private static final int BRIDGE_WARMUP_CALLS = 16;
    private static final int MAX_STACK_FRAMES = 6;
    private static final PerfSection SYNC_QUEUE = Perf.section("script.sync.queue");
    private static final List<GarbageCollectorMXBean> STW_GC_BEANS;
    private static final List<GarbageCollectorMXBean> CONCURRENT_GC_BEANS;
    private static final ThreadMXBean THREAD_BEAN = ManagementFactory.getThreadMXBean();
    private static final boolean THREAD_CPU_TIME_SUPPORTED = THREAD_BEAN.isThreadCpuTimeSupported();
    private static final MemoryMXBean MEMORY_BEAN = ManagementFactory.getMemoryMXBean();
    private static final OperatingSystemMXBean OS_BEAN = ManagementFactory.getOperatingSystemMXBean();
    private static final long GC_SUSPECT_MIN_MS = 50L;
    private static final long WATCHDOG_LAG_SUSPECT_MS = 100L;
    private static final long EARLY_RUNTIME_AGE_MS = 5_000L;

    static {
        var stw = new ArrayList<GarbageCollectorMXBean>();
        var concurrent = new ArrayList<GarbageCollectorMXBean>();
        for (var bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (isConcurrentGcBean(bean.getName())) {
                concurrent.add(bean);
            } else {
                stw.add(bean);
            }
        }
        STW_GC_BEANS = List.copyOf(stw);
        CONCURRENT_GC_BEANS = List.copyOf(concurrent);
    }

    private final Engine engine;
    private final Limits limits;
    private final boolean warmupOnly;
    private final AtomicBoolean closing = new AtomicBoolean();
    private final AtomicBoolean preparing = new AtomicBoolean();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicReference<Context> opened = new AtomicReference<>();
    private final ThreadPoolExecutor worker;
    private final ScheduledThreadPoolExecutor watchdog;
    private final CompletableFuture<Void> workerStopped = new CompletableFuture<>();
    private final CompletableFuture<Void> contextStopped = new CompletableFuture<>();
    private final LongAdder successful = new LongAdder(), failed = new LongAdder(), rejected = new LongAdder();
    private final Map<ScriptRegistry.Key, Map<String, Value>> functions = new HashMap<>();
    private final Map<ScriptRegistry.Key, Map<String, long[]>> callCounts = new HashMap<>();
    private final long createdAtNanos = System.nanoTime();
    private volatile boolean ready;
    private volatile long readyAtNanos;
    private volatile Thread workerThread;
    private volatile Job<?> activeJob;
    private volatile Map<ScriptRegistry.Key, Set<String>> catalog;
    private Value bridge;

    /** Engine の破棄は全ワーカーが停止した後に呼び出し元で行う。 */
    public GraalScriptRuntime(Engine sharedEngine, Limits limits) {
        this(sharedEngine, limits, false, "worker");
    }

    GraalScriptRuntime(Engine sharedEngine, Limits limits, boolean warmupOnly) {
        this(sharedEngine, limits, warmupOnly, warmupOnly ? "warmup" : "worker");
    }

    GraalScriptRuntime(Engine sharedEngine, Limits limits, String workerNameSuffix) {
        this(sharedEngine, limits, false, workerNameSuffix);
    }

    GraalScriptRuntime(Engine sharedEngine, Limits limits, boolean warmupOnly, String workerNameSuffix) {
        this.engine = Objects.requireNonNull(sharedEngine);
        this.limits = Objects.requireNonNull(limits);
        this.warmupOnly = warmupOnly;
        String suffix = (workerNameSuffix == null || workerNameSuffix.isBlank()) ? "worker" : workerNameSuffix.strip();
        String workerThreadName = "astral-script-" + suffix;
        String watchdogThreadName = "worker".equals(suffix)
                ? "astral-script-watchdog"
                : workerThreadName + "-watchdog";
        worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.NANOSECONDS,
                new ArrayBlockingQueue<>(limits.queueCapacity()),
                Thread.ofPlatform().daemon().name(workerThreadName).factory()) {
            @Override protected void terminated() {
                functions.clear();
                callCounts.clear();
                bridge = null;
                workerThread = null;
                activeJob = null;
                workerStopped.complete(null);
            }
        };
        watchdog = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon().name(watchdogThreadName).factory());
        watchdog.setRemoveOnCancelPolicy(true);
        watchdog.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    /** 事前検証済みサイズの Source を受け、ワーカーで読み込み・入口関数を検証する。一回限り。 */
    public CompletionStage<Map<ScriptRegistry.Key, Set<String>>> prepare(
            Map<ScriptRegistry.Key, Source> sources, Map<ScriptRegistry.Kind, Set<String>> allowedHooks) {
        return prepare(sources, allowedHooks, false);
    }

    /** 許可フックを1つ以上持つモジュールだけを選択的に読み込む（宣言型バンドルとの共存用）。 */
    public CompletionStage<Map<ScriptRegistry.Key, Set<String>>> prepareMatching(
            Map<ScriptRegistry.Key, Source> sources, Map<ScriptRegistry.Kind, Set<String>> allowedHooks) {
        return prepare(sources, allowedHooks, true);
    }

    private CompletionStage<Map<ScriptRegistry.Key, Set<String>>> prepare(
            Map<ScriptRegistry.Key, Source> sources, Map<ScriptRegistry.Kind, Set<String>> allowedHooks,
            boolean skipNonMatching) {
        var sourceCopy = Map.copyOf(sources);
        var hooks = new HashMap<ScriptRegistry.Kind, Set<String>>();
        allowedHooks.forEach((kind, names) -> hooks.put(Objects.requireNonNull(kind), Set.copyOf(names)));
        if (sourceCopy.isEmpty()) throw new IllegalArgumentException("Script bundle is empty");
        if (!preparing.compareAndSet(false, true)) throw new IllegalStateException("Runtime already prepared");
        return submit(null, null, sourceCopy.size(), -1, () -> load(sourceCopy, hooks, skipNonMatching), limits.prepareTime(), true);
    }

    /** ID/フックを照合し、JSON だけで結果を返す。呼び出し元はゲーム変更を別途検証して適用する。 */
    public CompletionStage<String> invoke(ScriptRegistry.Key key, String hook, String jsonInput) {
        return invoke(key, hook, jsonInput, false);
    }

    CompletionStage<String> invoke(ScriptRegistry.Key key, String hook, String jsonInput, boolean measureQueue) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(hook);
        Objects.requireNonNull(jsonInput);
        var ready = catalog;
        if (ready == null || !ready.getOrDefault(key, Set.of()).contains(hook))
            return reject("Runtime not ready or hook is absent");
        if (jsonInput.length() > limits.maxInputChars()) return reject("Script input exceeds size limit");
        int inputChars = jsonInput.length();
        Supplier<String> call = () -> {
            var context = opened.get();
            if (context == null) throw new ScriptFailure("Script runtime closed");
            setActiveStage("resetLimits");
            context.resetLimits();
            setActiveStage("bridgeExecute");
            var result = bridge.execute(functions.get(key).get(hook), jsonInput);
            setActiveStage("readOutput");
            if (!result.isString()) throw new ScriptFailure("Script did not return JSON");
            String json = result.asString();
            if (json.length() > limits.maxOutputChars()) throw new ScriptFailure("Script output exceeds size limit");
            return json;
        };
        if (warmupOnly) return submit(key, hook, -1, inputChars, call, limits.callTime(), false);
        // ワーカー上の JS 実行時間を async 区間として計測する（ティック側の待ち時間は呼び出し元で計測）。
        PerfSection section = Perf.scriptSection(key.kind().name().toLowerCase(Locale.ROOT), key.id());
        long submittedAt = measureQueue ? System.nanoTime() : 0L;
        return submit(key, hook, -1, inputChars, () -> {
            if (measureQueue) SYNC_QUEUE.recordAsyncNanos(System.nanoTime() - submittedAt);
            return section.call(call);
        }, limits.callTime(), false);
    }

    public State state() {
        return new State(catalog != null && !closing.get(), closing.get(), worker.getQueue().size(),
                worker.getActiveCount(), successful.sum(), failed.sum(), rejected.sum());
    }

    boolean isClosed() {
        return closing.get();
    }

    int queueLoad() {
        return inFlight.get();
    }

    /** 強制キャンセルを含めゲームスレッドを止めない。停止確認には termination() を使う。 */
    @Override public void close() { shutdown(); }

    public CompletionStage<Void> termination() {
        return workerStopped.thenCombine(contextStopped, (ignored1, ignored2) -> (Void) null).minimalCompletionStage();
    }

    private Map<ScriptRegistry.Key, Set<String>> load(Map<ScriptRegistry.Key, Source> sources,
                                                      Map<ScriptRegistry.Kind, Set<String>> allowedHooks,
                                                      boolean skipNonMatching) {
        setActiveStage("createContext");
        var context = Context.newBuilder("js").engine(engine)
                .allowAllAccess(false).allowHostAccess(HostAccess.NONE)
                .allowHostClassLookup(name -> false).allowHostClassLoading(false)
                .allowIO(IOAccess.NONE).allowNativeAccess(false).allowCreateThread(false)
                .allowCreateProcess(false).allowEnvironmentAccess(EnvironmentAccess.NONE)
                .allowPolyglotAccess(PolyglotAccess.NONE).allowValueSharing(false).useSystemExit(false)
                .in(InputStream.nullInputStream()).out(OutputStream.nullOutputStream()).err(OutputStream.nullOutputStream())
                .option("js.load", "false").option("js.print", "false").option("js.console", "false")
                .resourceLimits(ResourceLimits.newBuilder().statementLimit(limits.statementLimit(), null).build())
                .build();
        opened.set(context);
        if (closing.get()) {
            if (opened.compareAndSet(context, null)) context.close(true);
            throw new ScriptFailure("Script runtime closed");
        }
        setActiveStage("evalBridge");
        bridge = context.eval(JSON_BRIDGE);
        // 初回スキル発動時に JSON.parse/stringify とブリッジ関数の遅延初期化でティックが止まるのを防ぐため、
        // 読込ワーカー上で事前にウォームアップしておく。
        setActiveStage("warmup");
        var warmup = context.eval(BRIDGE_WARMUP);
        for (int i = 0; i < BRIDGE_WARMUP_CALLS; i++) {
            if (closing.get()) throw new ScriptFailure("Script runtime closed");
            context.resetLimits();
            bridge.execute(warmup, "{\"n\":" + i + ",\"position\":{\"x\":1,\"y\":0.5}}");
        }
        context.resetLimits();
        var loaded = new HashMap<ScriptRegistry.Key, Set<String>>();
        for (var item : sources.entrySet()) {
            var key = item.getKey();
            if (closing.get()) throw new ScriptFailure("Script runtime closed");
            setActiveStage("eval:" + key.kind().name() + "/" + key.id());
            var descriptor = context.eval(item.getValue());
            var id = descriptor.hasMembers() ? descriptor.getMember("id") : null;
            if (id == null || !id.isString() || !key.id().equals(id.asString()))
                throw new ScriptFailure("Script ID mismatch: " + key.id());
            var handlers = new HashMap<String, Value>();
            var allowed = allowedHooks.getOrDefault(key.kind(), Set.of());
            for (String name : descriptor.getMemberKeys()) {
                if (name.equals("id")) continue;
                if (!allowed.contains(name)) {
                    if (skipNonMatching) continue;
                    throw new ScriptFailure("Unexpected script hook: " + name);
                }
                var function = descriptor.getMember(name);
                if (function == null || !function.canExecute())
                    throw new ScriptFailure("Script hook must be a function: " + name);
                handlers.put(name, function);
            }
            if (handlers.isEmpty()) {
                if (skipNonMatching) continue;
                throw new ScriptFailure("Script has no registered hooks: " + key.id());
            }
            functions.put(key, Map.copyOf(handlers));
            loaded.put(key, Set.copyOf(handlers.keySet()));
        }
        if (closing.get()) throw new ScriptFailure("Script runtime closed");
        readyAtNanos = System.nanoTime();
        ready = true;
        catalog = Map.copyOf(loaded);
        return catalog;
    }

    private void setActiveStage(String stage) {
        Job<?> job = activeJob;
        if (job != null) job.stage = stage;
    }

    private <T> CompletionStage<T> submit(ScriptRegistry.Key key, String hook, int prepareCount,
                                          int inputChars, Supplier<T> action, Duration duration, boolean loading) {
        if (closing.get()) return reject("Script runtime closed");
        var task = new Job<>(key, hook, prepareCount, inputChars, action, duration, loading, System.nanoTime());
        inFlight.incrementAndGet();
        try {
            worker.execute(task);
        } catch (RejectedExecutionException full) {
            task.releaseInFlight();
            return reject("Script runtime is closed or its queue is full");
        }
        return task.result.minimalCompletionStage();
    }

    private <T> CompletionStage<T> reject(String reason) {
        rejected.increment();
        return CompletableFuture.<T>failedFuture(new RejectedExecutionException(reason)).minimalCompletionStage();
    }

    private final class Job<T> implements Runnable {
        private final ScriptRegistry.Key key;
        private final String hook;
        private final int prepareCount;
        private final int inputChars;
        private final Supplier<T> action;
        private final Duration duration;
        private final boolean loading;
        private final long submittedAtNanos;
        private final CompletableFuture<T> result = new CompletableFuture<>();
        private final AtomicReference<Phase> phase = new AtomicReference<>(Phase.RUNNING);
        private final AtomicBoolean inFlightReleased = new AtomicBoolean();
        private volatile boolean started;
        private volatile long startedAtNanos;
        private volatile long workerThreadId = -1L;
        private volatile long gcCountBefore = -1L;
        private volatile long gcTimeMsBefore = -1L;
        private volatile long gcConcurrentMsBefore = -1L;
        private volatile long workerCpuBeforeNanos = -1L;
        private volatile long callSeq;
        private volatile boolean firstCall;
        private volatile String stage = "init";

        private Job(ScriptRegistry.Key key, String hook, int prepareCount, int inputChars,
                    Supplier<T> action, Duration duration, boolean loading, long submittedAtNanos) {
            this.key = key;
            this.hook = hook;
            this.prepareCount = prepareCount;
            this.inputChars = inputChars;
            this.action = action;
            this.duration = duration;
            this.loading = loading;
            this.submittedAtNanos = submittedAtNanos;
        }

        private String formatTarget() {
            if (loading) return "prepare(" + prepareCount + " scripts)";
            return key.kind().name() + "/" + key.id() + "#" + hook;
        }

        @Override public void run() {
            try {
                if (closing.get()) { abandon(); return; }
                Thread current = Thread.currentThread();
                workerThread = current;
                workerThreadId = current.threadId();
                startedAtNanos = System.nanoTime();
                started = true;
                gcCountBefore = sumGcCount(STW_GC_BEANS);
                gcTimeMsBefore = sumGcTimeMs(STW_GC_BEANS);
                gcConcurrentMsBefore = sumGcTimeMs(CONCURRENT_GC_BEANS);
                workerCpuBeforeNanos = currentThreadCpuNanos();
                if (!loading) {
                    long[] counter = callCounts
                            .computeIfAbsent(key, ignored -> new HashMap<>())
                            .computeIfAbsent(hook, ignored -> new long[1]);
                    long seq = ++counter[0];
                    callSeq = seq;
                    firstCall = seq == 1L;
                }
                activeJob = this;
                ScheduledFuture<?> timer;
                try {
                    timer = watchdog.schedule(
                            ServerExceptions.guarded("GraalScriptRuntime#expire", this::expire),
                            duration.toNanos(), TimeUnit.NANOSECONDS);
                } catch (RejectedExecutionException closed) {
                    activeJob = null;
                    abandon();
                    return;
                }
                try {
                    T value = action.get();
                    if (phase.compareAndSet(Phase.RUNNING, Phase.DONE)) {
                        if (!loading && !warmupOnly) successful.increment();
                        result.complete(value);
                    }
                } catch (PolyglotException guest) {
                    if (loading || guest.isCancelled() || guest.isResourceExhausted()) shutdown();
                    String kind = guest.isResourceExhausted() ? "Script exceeded execution budget" : "Script evaluation failed";
                    finishFailure(new ScriptFailure(kind + ": " + bounded(guest.getMessage())));
                } catch (RuntimeException failure) {
                    if (loading) shutdown();
                    finishFailure(new ScriptFailure(bounded(failure.getMessage())));
                } catch (Error fatal) {
                    shutdown();
                    finishFailure(new ScriptFailure("Script runtime failed: " + fatal.getClass().getSimpleName()));
                    throw fatal;
                } finally {
                    activeJob = null;
                    timer.cancel(false);
                }
            } finally {
                releaseInFlight();
            }
        }

        private void expire() {
            if (!phase.compareAndSet(Phase.RUNNING, Phase.TIMED_OUT)) return;
            // context.close(true) 前に状態・スタック・GC/CPU 差分を採取する。
            // 診断処理が Error 等で失敗しても停止・キャンセル・Future 完了は必ず実行する。
            String message = null;
            try {
                message = buildTimeoutMessageSafe();
            } finally {
                String finalMessage = message != null
                        ? message
                        : "Script wall-clock deadline exceeded [target=" + formatTarget()
                                + ", stage=" + stage + ", diagnosticsError=unexpected]";
                shutdown();
                // Future の期限だけで済ませず、ゲスト実行を明示的に取り消す。
                if (!loading) failed.increment();
                try {
                    cancelContext();
                } finally {
                    result.completeExceptionally(new TimeoutException(finalMessage));
                }
            }
        }

        private String buildTimeoutMessageSafe() {
            try {
                return buildTimeoutMessage();
            } catch (Throwable failure) {
                ServerExceptions.report("GraalScriptRuntime#timeoutDiagnostics", failure);
                return "Script wall-clock deadline exceeded [target=" + formatTarget()
                        + ", stage=" + stage
                        + ", diagnosticsError=" + failure.getClass().getSimpleName() + "]";
            }
        }

        private String buildTimeoutMessage() {
            long now = System.nanoTime();
            long deadlineMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(duration.toNanos()));
            long wallMs = started ? Math.max(0L, TimeUnit.NANOSECONDS.toMillis(now - startedAtNanos)) : -1L;
            long watchdogLagMs = wallMs >= 0L ? Math.max(0L, wallMs - deadlineMs) : -1L;
            long queueWaitMs = started
                    ? Math.max(0L, TimeUnit.NANOSECONDS.toMillis(startedAtNanos - submittedAtNanos)) : -1L;
            long ageBase = (!loading && ready) ? readyAtNanos : createdAtNanos;
            long runtimeAgeMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(now - ageBase));

            long workerCpuAfter = threadCpuNanos(workerThreadId);
            long workerCpuMs = (workerCpuBeforeNanos >= 0L && workerCpuAfter >= workerCpuBeforeNanos)
                    ? TimeUnit.NANOSECONDS.toMillis(workerCpuAfter - workerCpuBeforeNanos) : -1L;

            long gcCountAfter = sumGcCount(STW_GC_BEANS);
            long gcTimeAfter = sumGcTimeMs(STW_GC_BEANS);
            long gcConcurrentAfter = sumGcTimeMs(CONCURRENT_GC_BEANS);
            long gcCountDelta = (gcCountBefore >= 0L && gcCountAfter >= gcCountBefore)
                    ? gcCountAfter - gcCountBefore : -1L;
            long gcMsDelta = (gcTimeMsBefore >= 0L && gcTimeAfter >= gcTimeMsBefore)
                    ? gcTimeAfter - gcTimeMsBefore : -1L;
            long gcConcurrentDelta = (gcConcurrentMsBefore >= 0L && gcConcurrentAfter >= gcConcurrentMsBefore)
                    ? gcConcurrentAfter - gcConcurrentMsBefore : -1L;

            // HotSpot の safepoint 待ちで cancelContext() が遅れるトレードオフはあるが、
            // 強制キャンセル前の実行箇所を特定できる利点を優先してここで採取する。
            Thread workerRef = workerThread;
            String workerState = workerRef != null ? workerRef.getState().name() : "n/a";
            String topFrame = summarizeStack(workerRef);

            String suspect = classifySuspect(loading, deadlineMs, watchdogLagMs, workerCpuMs, gcMsDelta,
                    firstCall, runtimeAgeMs);

            var sb = new StringBuilder(256);
            sb.append("Script wall-clock deadline exceeded [target=").append(formatTarget());
            sb.append(", stage=").append(stage);
            sb.append(", suspect=").append(suspect);
            sb.append(", wallMs=").append(wallMs);
            sb.append(", deadlineMs=").append(deadlineMs);
            sb.append(", watchdogLagMs=").append(watchdogLagMs);
            sb.append(", workerCpuMs=").append(workerCpuMs >= 0L ? workerCpuMs : "n/a");
            sb.append(", gcCount=").append(gcCountDelta >= 0L ? "+" + gcCountDelta : "n/a");
            sb.append(", gcMs=").append(gcMsDelta >= 0L ? "+" + gcMsDelta : "n/a");
            if (gcConcurrentDelta > 0L) {
                sb.append(", gcConcurrentMs=+").append(gcConcurrentDelta);
            }
            sb.append(", queueWaitMs=").append(queueWaitMs);
            if (!loading) {
                sb.append(", firstCall=").append(firstCall);
                sb.append(", callSeq=").append(callSeq);
            }
            if (inputChars >= 0) {
                sb.append(", inputChars=").append(inputChars);
            }
            sb.append(", runtimeAgeMs=").append(runtimeAgeMs);
            appendSystemMetrics(sb);
            sb.append(", workerState=").append(workerState);
            sb.append(", topFrame=").append(topFrame);
            sb.append(']');
            return sb.toString();
        }

        private void abandon() {
            releaseInFlight();
            finishFailure(new RejectedExecutionException("Script runtime is closed"));
        }

        private void releaseInFlight() {
            if (inFlightReleased.compareAndSet(false, true)) {
                inFlight.decrementAndGet();
            }
        }

        private void finishFailure(RuntimeException reason) {
            if (!phase.compareAndSet(Phase.RUNNING, Phase.DONE)) return;
            if (!loading) failed.increment();
            result.completeExceptionally(reason);
        }
    }

    private void shutdown() {
        if (!closing.compareAndSet(false, true)) return;
        worker.shutdown();
        var abandoned = new ArrayList<Runnable>();
        worker.getQueue().drainTo(abandoned);
        watchdog.execute(() -> {
            try {
                cancelContext();
                contextStopped.complete(null);
            } catch (RuntimeException failure) {
                contextStopped.completeExceptionally(new ScriptFailure(bounded(failure.getMessage())));
            } finally {
                watchdog.shutdown();
                for (var task : abandoned) ((Job<?>) task).abandon();
            }
        });
    }

    private void cancelContext() {
        var context = opened.getAndSet(null);
        if (context != null) context.close(true);
    }

    private static boolean isConcurrentGcBean(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return (lower.contains("concurrent") || lower.contains("cycles")) && !lower.contains("pause");
    }

    private static String classifySuspect(boolean loading, long deadlineMs, long watchdogLagMs,
                                          long workerCpuMs, long gcMsDelta, boolean firstCall, long runtimeAgeMs) {
        long gcThreshold = Math.min(Math.max(1L, deadlineMs / 2L), Math.max(GC_SUSPECT_MIN_MS, deadlineMs / 4L));
        boolean gcLikely = gcMsDelta >= gcThreshold;
        var suspects = new ArrayList<String>(5);
        if (gcLikely) suspects.add("gc_pause");
        if (watchdogLagMs >= WATCHDOG_LAG_SUSPECT_MS) suspects.add("watchdog_delayed");
        if (workerCpuMs >= 0L && workerCpuMs >= (deadlineMs * 6L) / 10L) {
            suspects.add("script_cpu_bound");
        } else if (workerCpuMs >= 0L && workerCpuMs < deadlineMs / 4L && !gcLikely) {
            suspects.add("cpu_contention_or_stall");
        }
        if (!loading && firstCall) suspects.add("first_call");
        if (!loading && runtimeAgeMs < EARLY_RUNTIME_AGE_MS) suspects.add("early_runtime");
        return suspects.isEmpty() ? "unknown" : String.join("+", suspects);
    }

    private static long sumGcCount(List<GarbageCollectorMXBean> beans) {
        long count = 0L;
        boolean hasValue = false;
        for (int i = 0; i < beans.size(); i++) {
            long c = beans.get(i).getCollectionCount();
            if (c >= 0L) {
                count += c;
                hasValue = true;
            }
        }
        return hasValue ? count : -1L;
    }

    private static long sumGcTimeMs(List<GarbageCollectorMXBean> beans) {
        long timeMs = 0L;
        boolean hasValue = false;
        for (int i = 0; i < beans.size(); i++) {
            long t = beans.get(i).getCollectionTime();
            if (t >= 0L) {
                timeMs += t;
                hasValue = true;
            }
        }
        return hasValue ? timeMs : -1L;
    }

    private static long currentThreadCpuNanos() {
        if (!THREAD_CPU_TIME_SUPPORTED || !THREAD_BEAN.isThreadCpuTimeEnabled()) return -1L;
        return THREAD_BEAN.getCurrentThreadCpuTime();
    }

    private static long threadCpuNanos(long threadId) {
        if (threadId <= 0L || !THREAD_CPU_TIME_SUPPORTED || !THREAD_BEAN.isThreadCpuTimeEnabled()) {
            return -1L;
        }
        return THREAD_BEAN.getThreadCpuTime(threadId);
    }

    private static void appendSystemMetrics(StringBuilder sb) {
        // procCpu / sysCpu は MXBean の直近観測区間平均のため参考値（初回は n/a になり得る）。
        if (OS_BEAN instanceof com.sun.management.OperatingSystemMXBean sunOs) {
            sb.append(", procCpu=").append(formatPercent(sunOs.getProcessCpuLoad()));
            sb.append(", sysCpu=").append(formatPercent(sunOs.getCpuLoad()));
        }
        MemoryUsage heap = MEMORY_BEAN.getHeapMemoryUsage();
        long usedMb = heap.getUsed() / (1024L * 1024L);
        long maxMb = heap.getMax() > 0L ? heap.getMax() / (1024L * 1024L) : -1L;
        sb.append(", heap=").append(usedMb);
        if (maxMb > 0L) sb.append('/').append(maxMb);
        sb.append("MB");
    }

    private static String formatPercent(double ratio) {
        return Double.isFinite(ratio) && ratio >= 0.0 ? Math.round(ratio * 100.0) + "%" : "n/a";
    }

    private static String summarizeStack(Thread thread) {
        if (thread == null) return "n/a";
        StackTraceElement[] frames = thread.getStackTrace();
        if (frames.length == 0) return "empty";
        int limit = Math.min(MAX_STACK_FRAMES, frames.length);
        var sb = new StringBuilder(160);
        for (int i = 0; i < limit; i++) {
            if (i > 0) sb.append(" -> ");
            StackTraceElement frame = frames[i];
            String className = frame.getClassName();
            int lastDot = className.lastIndexOf('.');
            String simpleClass = lastDot >= 0 ? className.substring(lastDot + 1) : className;
            sb.append(simpleClass).append('.').append(frame.getMethodName());
            int line = frame.getLineNumber();
            if (line >= 0) sb.append(':').append(line);
        }
        return sb.toString();
    }

    private static String bounded(String message) {
        return message == null ? "Unknown script error" : message.substring(0, Math.min(300, message.length()));
    }
}
