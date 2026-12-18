package dev.astralrecord.server.infrastructure.scripting;

import dev.astralrecord.server.ServerExceptions;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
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
    private static final PerfSection SYNC_QUEUE = Perf.section("script.sync.queue");

    private final Engine engine;
    private final Limits limits;
    private final boolean warmupOnly;
    private final AtomicBoolean closing = new AtomicBoolean();
    private final AtomicBoolean preparing = new AtomicBoolean();
    private final AtomicReference<Context> opened = new AtomicReference<>();
    private final ThreadPoolExecutor worker;
    private final ScheduledThreadPoolExecutor watchdog;
    private final CompletableFuture<Void> workerStopped = new CompletableFuture<>();
    private final CompletableFuture<Void> contextStopped = new CompletableFuture<>();
    private final LongAdder successful = new LongAdder(), failed = new LongAdder(), rejected = new LongAdder();
    private final Map<ScriptRegistry.Key, Map<String, Value>> functions = new HashMap<>();
    private volatile Map<ScriptRegistry.Key, Set<String>> catalog;
    private Value bridge;

    /** Engine の破棄は全ワーカーが停止した後に呼び出し元で行う。 */
    public GraalScriptRuntime(Engine sharedEngine, Limits limits) {
        this(sharedEngine, limits, false);
    }

    GraalScriptRuntime(Engine sharedEngine, Limits limits, boolean warmupOnly) {
        this.engine = Objects.requireNonNull(sharedEngine);
        this.limits = Objects.requireNonNull(limits);
        this.warmupOnly = warmupOnly;
        worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.NANOSECONDS,
                new ArrayBlockingQueue<>(limits.queueCapacity()),
                Thread.ofPlatform().daemon().name("astral-script-worker").factory()) {
            @Override protected void terminated() {
                functions.clear();
                bridge = null;
                workerStopped.complete(null);
            }
        };
        watchdog = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon().name("astral-script-watchdog").factory());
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
        return submit(() -> load(sourceCopy, hooks, skipNonMatching), limits.prepareTime(), true);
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
        Supplier<String> call = () -> {
            var context = opened.get();
            if (context == null) throw new ScriptFailure("Script runtime closed");
            context.resetLimits();
            var result = bridge.execute(functions.get(key).get(hook), jsonInput);
            if (!result.isString()) throw new ScriptFailure("Script did not return JSON");
            String json = result.asString();
            if (json.length() > limits.maxOutputChars()) throw new ScriptFailure("Script output exceeds size limit");
            return json;
        };
        if (warmupOnly) return submit(call, limits.callTime(), false);
        // ワーカー上の JS 実行時間を async 区間として計測する（ティック側の待ち時間は呼び出し元で計測）。
        PerfSection section = Perf.scriptSection(key.kind().name().toLowerCase(Locale.ROOT), key.id());
        long submittedAt = measureQueue ? System.nanoTime() : 0L;
        return submit(() -> {
            if (measureQueue) SYNC_QUEUE.recordAsyncNanos(System.nanoTime() - submittedAt);
            return section.call(call);
        }, limits.callTime(), false);
    }

    public State state() {
        return new State(catalog != null && !closing.get(), closing.get(), worker.getQueue().size(),
                worker.getActiveCount(), successful.sum(), failed.sum(), rejected.sum());
    }

    /** 強制キャンセルを含めゲームスレッドを止めない。停止確認には termination() を使う。 */
    @Override public void close() { shutdown(); }

    public CompletionStage<Void> termination() {
        return workerStopped.thenCombine(contextStopped, (ignored1, ignored2) -> (Void) null).minimalCompletionStage();
    }

    private Map<ScriptRegistry.Key, Set<String>> load(Map<ScriptRegistry.Key, Source> sources,
                                                      Map<ScriptRegistry.Kind, Set<String>> allowedHooks,
                                                      boolean skipNonMatching) {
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
        bridge = context.eval(JSON_BRIDGE);
        // 初回スキル発動時に JSON.parse/stringify とブリッジ関数の遅延初期化でティックが止まるのを防ぐため、
        // 読込ワーカー上で事前にウォームアップしておく。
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
        catalog = Map.copyOf(loaded);
        return catalog;
    }

    private <T> CompletionStage<T> submit(Supplier<T> action, Duration duration, boolean loading) {
        if (closing.get()) return reject("Script runtime closed");
        var task = new Job<>(action, duration, loading);
        try {
            worker.execute(task);
        } catch (RejectedExecutionException full) {
            return reject("Script runtime is closed or its queue is full");
        }
        return task.result.minimalCompletionStage();
    }

    private <T> CompletionStage<T> reject(String reason) {
        rejected.increment();
        return CompletableFuture.<T>failedFuture(new RejectedExecutionException(reason)).minimalCompletionStage();
    }

    private final class Job<T> implements Runnable {
        private final Supplier<T> action;
        private final Duration duration;
        private final boolean loading;
        private final CompletableFuture<T> result = new CompletableFuture<>();
        private final AtomicReference<Phase> phase = new AtomicReference<>(Phase.RUNNING);

        private Job(Supplier<T> action, Duration duration, boolean loading) {
            this.action = action;
            this.duration = duration;
            this.loading = loading;
        }

        @Override public void run() {
            if (closing.get()) { abandon(); return; }
            ScheduledFuture<?> timer;
            try {
                timer = watchdog.schedule(
                        ServerExceptions.guarded("GraalScriptRuntime#expire", this::expire),
                        duration.toNanos(), TimeUnit.NANOSECONDS);
            } catch (RejectedExecutionException closed) {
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
                timer.cancel(false);
            }
        }

        private void expire() {
            if (!phase.compareAndSet(Phase.RUNNING, Phase.TIMED_OUT)) return;
            shutdown();
            // Future の期限だけで済ませず、ゲスト実行を明示的に取り消す。
            if (!loading) failed.increment();
            try {
                cancelContext();
            } finally {
                result.completeExceptionally(new TimeoutException("Script wall-clock deadline exceeded"));
            }
        }

        private void abandon() {
            finishFailure(new RejectedExecutionException("Script runtime is closed"));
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

    private static String bounded(String message) {
        return message == null ? "Unknown script error" : message.substring(0, Math.min(300, message.length()));
    }
}
