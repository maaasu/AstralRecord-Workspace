package dev.astralrecord.server.infrastructure.scripting;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.infrastructure.perf.Perf;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.Source;

/**
 * TypeScript で記述されたスキル・モブ・ボスの実行バンドル（dist/current.json）を監視し、
 * サーバー再起動なしで原子的に世代切替・実行するホットリロード対応ランタイム。
 */
public final class DynamicContentRuntime implements AutoCloseable {
    public static final Map<ScriptRegistry.Kind, Set<String>> ALLOWED_HOOKS = Map.of(
            ScriptRegistry.Kind.SKILL, Set.of(
                    "onCast", "onTimer", "onProjectileHit", "onZoneTick", "onSummonTick",
                    "onNormalAttack", "onDamaged", "onBeforeDamaged", "onDodge", "onKill",
                    "onSkillCast", "onTick", "onDeactivate"),
            ScriptRegistry.Kind.MOB, Set.of(
                    "onStart", "onThink", "onDamaged", "onTimer", "onProjectileHit", "onZoneTick", "onEnd"),
            ScriptRegistry.Kind.BOSS, Set.of(
                    "onStart", "onThink", "onDamaged", "onHealthChanged", "onTimer", "onProjectileHit", "onZoneTick", "onEnd")
    );

    public static final GraalScriptRuntime.Limits DEFAULT_LIMITS = new GraalScriptRuntime.Limits(
            128,
            Duration.ofSeconds(5),
            Duration.ofMillis(500),
            200_000L,
            256 * 1024,
            256 * 1024
    );

    private static final int DEFAULT_ASYNC_QUEUE_CAPACITY = 256;
    private static final GraalScriptRuntime.Limits DEFAULT_ASYNC_LIMITS =
            withQueueCapacity(DEFAULT_LIMITS, DEFAULT_ASYNC_QUEUE_CAPACITY);
    private static final Duration TERMINATION_TIMEOUT = Duration.ofSeconds(5);

    public record Generation(String fingerprint, GraalScriptRuntime runtime,
                             Map<ScriptRegistry.Key, Set<String>> catalog) {
        public boolean supports(ScriptRegistry.Kind kind, String id, String hook) {
            var hooks = catalog.get(new ScriptRegistry.Key(kind, id));
            return hooks != null && hooks.contains(hook);
        }

        public boolean has(ScriptRegistry.Kind kind, String id) {
            return catalog.containsKey(new ScriptRegistry.Key(kind, id));
        }

        public Set<String> ids(ScriptRegistry.Kind kind) {
            return catalog.keySet().stream()
                    .filter(key -> key.kind() == kind)
                    .map(ScriptRegistry.Key::id)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
        }
    }

    private record GenerationSlot(Generation generation, RuntimeGroup group) {}

    /** 1世代分の同期専用レーンと非同期ワーカープールを束ね、準備・選択・終了待機を一元化する。 */
    private static final class RuntimeGroup {
        private final GraalScriptRuntime syncRuntime;
        private final List<GraalScriptRuntime> asyncWorkers;
        private final List<GraalScriptRuntime> allRuntimes;
        private final AtomicInteger nextAsyncIndex = new AtomicInteger();

        private RuntimeGroup(GraalScriptRuntime syncRuntime, List<GraalScriptRuntime> asyncWorkers) {
            this.syncRuntime = syncRuntime;
            this.asyncWorkers = List.copyOf(asyncWorkers);
            var all = new ArrayList<GraalScriptRuntime>(1 + this.asyncWorkers.size());
            all.add(syncRuntime);
            all.addAll(this.asyncWorkers);
            this.allRuntimes = List.copyOf(all);
        }

        static RuntimeGroup create(Engine engine, GraalScriptRuntime.Limits syncLimits,
                                   GraalScriptRuntime.Limits asyncLimits, int asyncWorkerCount) {
            GraalScriptRuntime sync = null;
            var asyncWorkers = new ArrayList<GraalScriptRuntime>(asyncWorkerCount);
            try {
                sync = new GraalScriptRuntime(engine, syncLimits, "sync");
                for (int i = 0; i < asyncWorkerCount; i++) {
                    asyncWorkers.add(new GraalScriptRuntime(engine, asyncLimits, "async-" + i));
                }
                return new RuntimeGroup(sync, asyncWorkers);
            } catch (Exception | Error failure) {
                if (sync != null) safeClose(sync);
                for (var worker : asyncWorkers) {
                    safeClose(worker);
                }
                throw failure;
            }
        }

        Map<ScriptRegistry.Key, Set<String>> prepareAll(Map<ScriptRegistry.Key, Source> sources,
                                                        long timeoutMillis) throws Exception {
            var futures = new ArrayList<CompletableFuture<Map<ScriptRegistry.Key, Set<String>>>>(allRuntimes.size());
            var completion = new CompletableFuture<Void>();
            var remaining = new AtomicInteger(allRuntimes.size());
            for (var runtime : allRuntimes) {
                var future = runtime.prepareMatching(sources, ALLOWED_HOOKS).toCompletableFuture();
                futures.add(future);
                future.whenComplete((ignored, error) -> {
                    if (error != null) {
                        completion.completeExceptionally(error);
                    } else if (remaining.decrementAndGet() == 0) {
                        completion.complete(null);
                    }
                });
            }
            completion.get(Math.max(1L, timeoutMillis), TimeUnit.MILLISECONDS);
            Map<ScriptRegistry.Key, Set<String>> syncCatalog = futures.getFirst().join();
            for (int i = 1; i < futures.size(); i++) {
                if (!syncCatalog.equals(futures.get(i).join())) {
                    throw new IllegalStateException("Script catalog mismatch across runtime workers");
                }
            }
            return syncCatalog;
        }

        GraalScriptRuntime syncRuntime() {
            return syncRuntime;
        }

        GraalScriptRuntime selectAsync() {
            int size = asyncWorkers.size();
            int start = Math.floorMod(nextAsyncIndex.getAndIncrement(), size);
            GraalScriptRuntime best = null;
            int bestLoad = Integer.MAX_VALUE;
            for (int i = 0; i < size; i++) {
                GraalScriptRuntime candidate = asyncWorkers.get((start + i) % size);
                if (candidate.isClosed()) continue;
                int load = candidate.queueLoad();
                if (load < bestLoad) {
                    bestLoad = load;
                    best = candidate;
                    if (load == 0) return candidate;
                }
            }
            return best;
        }

        boolean hasClosedRuntime() {
            for (var runtime : allRuntimes) {
                if (runtime.isClosed()) return true;
            }
            return false;
        }

        void closeAll() {
            for (var runtime : allRuntimes) {
                safeClose(runtime);
            }
        }

        void closeAndAwait(Duration timeout, String context) {
            closeAll();
            var terminations = allRuntimes.stream()
                    .map(runtime -> runtime.termination().toCompletableFuture())
                    .toArray(CompletableFuture[]::new);
            try {
                CompletableFuture.allOf(terminations).get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                ServerExceptions.report(context + "中断", interrupted);
            } catch (Exception failure) {
                ServerExceptions.report(context, failure);
            }
        }

        private static void safeClose(GraalScriptRuntime runtime) {
            try {
                runtime.close();
            } catch (RuntimeException failure) {
                ServerExceptions.report("DynamicContentRuntime#closeWorker", failure);
            }
        }
    }

    private static final Gson GSON = new Gson();
    private final Object lifecycleLock = new Object();
    private final Path distDirectory;
    private final Engine engine;
    private final GraalScriptRuntime.Limits limits;
    private final GraalScriptRuntime.Limits asyncLimits;
    private final int asyncWorkerCount;
    private final AtomicReference<GenerationSlot> active = new AtomicReference<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean recovering = new AtomicBoolean();
    private volatile long nextRecoveryAllowedNanos;
    private volatile ScriptBundle lastBundle;
    private final ScriptBundleWatcher watcher;
    private final Consumer<Generation> onReload;
    private final Consumer<Exception> onFailure;

    public DynamicContentRuntime(Path distDirectory, GraalScriptRuntime.Limits limits,
                                 Consumer<Generation> onReload, Consumer<Exception> onFailure) throws IOException {
        this.limits = Objects.requireNonNull(limits);
        this.asyncLimits = defaultAsyncLimitsFor(limits);
        this.asyncWorkerCount = defaultAsyncWorkerCount();
        this.onReload = Objects.requireNonNull(onReload);
        this.onFailure = Objects.requireNonNull(onFailure);
        this.engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
        Path normalized = Objects.requireNonNull(distDirectory).toAbsolutePath().normalize();
        this.distDirectory = normalized;
        Files.createDirectories(normalized);
        if (Files.isRegularFile(normalized.resolve("current.json"))) {
            try {
                loadAndSwap(ScriptBundle.read(normalized), true);
            } catch (Exception e) {
                onFailure.accept(e);
            }
        }
        this.watcher = new ScriptBundleWatcher(normalized, Duration.ofMillis(200), this::loadAndSwap, onFailure);
    }

    /** 監視なしで直接 ScriptBundle を読み込むテスト・埋め込み向けコンストラクタ。 */
    public DynamicContentRuntime(GraalScriptRuntime.Limits limits) {
        this.distDirectory = null;
        this.limits = Objects.requireNonNull(limits);
        this.asyncLimits = defaultAsyncLimitsFor(limits);
        this.asyncWorkerCount = defaultAsyncWorkerCount();
        this.onReload = ignored -> {};
        this.onFailure = ignored -> {};
        this.engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
        this.watcher = null;
    }

    private static int defaultAsyncWorkerCount() {
        return Math.clamp(Runtime.getRuntime().availableProcessors() / 4, 2, 4);
    }

    private static GraalScriptRuntime.Limits defaultAsyncLimitsFor(GraalScriptRuntime.Limits limits) {
        return limits.equals(DEFAULT_LIMITS) ? DEFAULT_ASYNC_LIMITS : limits;
    }

    private static GraalScriptRuntime.Limits withQueueCapacity(GraalScriptRuntime.Limits base, int queueCapacity) {
        return new GraalScriptRuntime.Limits(
                queueCapacity,
                base.prepareTime(),
                base.callTime(),
                base.statementLimit(),
                base.maxInputChars(),
                base.maxOutputChars()
        );
    }

    public static Optional<Path> resolveDistDirectory(Path serverRoot) {
        String configured = System.getProperty("astral.content.scripts.dir");
        if (configured == null || configured.isBlank()) {
            configured = System.getenv("ASTRAL_CONTENT_SCRIPTS_DIR");
        }
        if (configured != null && !configured.isBlank()) {
            Path candidate = Path.of(configured).toAbsolutePath().normalize();
            if (Files.isDirectory(candidate)) return Optional.of(candidate);
        }
        Path localDist = serverRoot.resolve("scripts").resolve("dist").toAbsolutePath().normalize();
        if (Files.isDirectory(localDist)) return Optional.of(localDist);
        return Optional.empty();
    }

    /** 起動時にディレクトリが存在しない場合でも自動作成し、稼働中の即時リロードを受け付けられるようにする。 */
    public static Optional<DynamicContentRuntime> startOrCreate(
            Path serverRoot, Consumer<Generation> onReload, Consumer<Exception> onFailure) {
        Path dir = resolveDistDirectory(serverRoot)
                .orElseGet(() -> serverRoot.resolve("scripts").resolve("dist").toAbsolutePath().normalize());
        try {
            return Optional.of(new DynamicContentRuntime(dir, DEFAULT_LIMITS, onReload, onFailure));
        } catch (IOException e) {
            onFailure.accept(e);
            return Optional.empty();
        }
    }

    public static Optional<DynamicContentRuntime> startIfAvailable(
            Path serverRoot, Consumer<Generation> onReload, Consumer<Exception> onFailure) {
        var dir = resolveDistDirectory(serverRoot);
        if (dir.isEmpty()) return Optional.empty();
        try {
            return Optional.of(new DynamicContentRuntime(dir.get(), DEFAULT_LIMITS, onReload, onFailure));
        } catch (IOException e) {
            onFailure.accept(e);
            return Optional.empty();
        }
    }

    /** ファイル監視のデバウンスを待たずに dist/current.json を即座に再読込し、現在の世代を返す。 */
    public Optional<Generation> reloadNow() throws Exception {
        synchronized (lifecycleLock) {
            if (closed.get() || distDirectory == null) return Optional.ofNullable(current());
            if (!Files.isRegularFile(distDirectory.resolve("current.json"))) {
                return Optional.ofNullable(current());
            }
            loadAndSwap(ScriptBundle.read(distDirectory));
            return Optional.ofNullable(current());
        }
    }

    public Path distDirectory() {
        return distDirectory;
    }

    public void loadAndSwap(ScriptBundle bundle) throws Exception {
        loadAndSwap(bundle, false);
    }

    private void loadAndSwap(ScriptBundle bundle, boolean startup) throws Exception {
        synchronized (lifecycleLock) {
            if (closed.get()) return;
            var currentSlot = active.get();
            if (currentSlot != null && !currentSlot.group().hasClosedRuntime()
                    && currentSlot.generation().fingerprint().equals(bundle.fingerprint())) return;

            var sources = new HashMap<ScriptRegistry.Key, Source>();
            for (var entry : bundle.entries()) {
                var kind = switch (entry.kind()) {
                    case SKILL -> ScriptRegistry.Kind.SKILL;
                    case BOSS -> ScriptRegistry.Kind.BOSS;
                    case MOB -> ScriptRegistry.Kind.MOB;
                };
                var key = new ScriptRegistry.Key(kind, entry.id());
                sources.put(key, Source.newBuilder("js", entry.source(), kind.name().toLowerCase() + "/" + entry.id() + ".js")
                        .cached(true).buildLiteral());
            }
            if (sources.isEmpty()) {
                var previous = active.getAndSet(null);
                if (previous != null) {
                    previous.group().closeAndAwait(TERMINATION_TIMEOUT, "旧スクリプト世代の終了確認");
                }
                return;
            }
            if (startup) warmCasts(sources);
            var nextGroup = RuntimeGroup.create(engine, limits, asyncLimits, asyncWorkerCount);
            Map<ScriptRegistry.Key, Set<String>> catalog;
            try {
                catalog = nextGroup.prepareAll(sources, limits.prepareTime().toMillis() + 1000L);
            } catch (Exception | Error failure) {
                nextGroup.closeAndAwait(TERMINATION_TIMEOUT, "スクリプト世代準備失敗時の終了確認");
                throw failure;
            }
            if (closed.get()) {
                nextGroup.closeAndAwait(TERMINATION_TIMEOUT, "スクリプト世代終了確認");
                return;
            }
            var nextGen = new Generation(bundle.fingerprint(), nextGroup.syncRuntime(), catalog);
            var nextSlot = new GenerationSlot(nextGen, nextGroup);
            lastBundle = bundle;
            var previous = active.getAndSet(nextSlot);
            if (previous != null) {
                previous.group().closeAndAwait(TERMINATION_TIMEOUT, "旧スクリプト世代の終了確認");
            }
            onReload.accept(nextGen);
        }
    }

    /** 監視開始時だけ、同じ Engine と Source で初回発動を予熱する。状態・乱数と返却コマンドは持ち越さない。 */
    private void warmCasts(Map<ScriptRegistry.Key, Source> sources) {
        var skills = new HashMap<ScriptRegistry.Key, Source>();
        sources.forEach((key, source) -> {
            if (key.kind() == ScriptRegistry.Kind.SKILL) skills.put(key, source);
        });
        if (skills.isEmpty()) return;
        long deadline = System.nanoTime() + limits.prepareTime().toNanos();
        var runtime = new GraalScriptRuntime(engine, limits, true);
        try (runtime) {
            var catalog = runtime.prepareMatching(skills, Map.of(ScriptRegistry.Kind.SKILL, Set.of("onCast")))
                    .toCompletableFuture().get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            var payload = JsonParser.parseString("""
                    {"caster":{"position":{"x":10.2,"y":60.8,"z":1.2},"eyePosition":{"x":10.2,"y":62.42,"z":1.2},
                    "direction":{"x":0.8,"y":0,"z":0.6}},"sigils":[],"params":{},"stats":{},
                    "nearbyEnemies":[],"nearbyAllies":[],"weaponTag":""}
                    """).getAsJsonObject();
            for (var key : catalog.keySet()) {
                if (System.nanoTime() - deadline >= 0) throw new TimeoutException("スキル予熱時間の上限に達しました");
                payload.addProperty("skillId", key.id());
                try {
                    runtime.invoke(key, "onCast", GSON.toJson(payload)).toCompletableFuture()
                            .get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                } catch (ExecutionException failure) {
                    ServerExceptions.report("スキル予熱/" + key.id(), failure.getCause());
                    if (runtime.state().closed()) break;
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            ServerExceptions.report("スキル予熱中断", interrupted);
        } catch (Exception failure) {
            ServerExceptions.report("スキル予熱", failure);
        } finally {
            try {
                runtime.termination().toCompletableFuture().get(1, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                ServerExceptions.report("スキル予熱の終了確認中断", interrupted);
            } catch (Exception failure) {
                ServerExceptions.report("スキル予熱の終了確認", failure);
            }
        }
    }

    /** タイムアウト等で閉鎖状態になったランタイムをバックグラウンドで自動再生成する。 */
    private void scheduleRecoveryIfClosed(GenerationSlot failedSlot) {
        if (closed.get() || failedSlot == null || !failedSlot.group().hasClosedRuntime()) return;
        if (active.get() != failedSlot) return;
        long allowedAt = nextRecoveryAllowedNanos;
        if (allowedAt != 0L && System.nanoTime() - allowedAt < 0L) return;
        if (!recovering.compareAndSet(false, true)) return;
        Thread.ofVirtual().name("astral-script-recover").start(() -> {
            try {
                synchronized (lifecycleLock) {
                    if (closed.get() || active.get() != failedSlot) return;
                    ScriptBundle bundle = lastBundle;
                    if (bundle == null && distDirectory != null && Files.isRegularFile(distDirectory.resolve("current.json"))) {
                        bundle = ScriptBundle.read(distDirectory);
                    }
                    if (bundle == null) return;
                    loadAndSwap(bundle);
                    var recovered = active.get();
                    if (recovered != null && recovered != failedSlot && !recovered.group().hasClosedRuntime()) {
                        nextRecoveryAllowedNanos = 0L;
                        String fingerprint = recovered.generation().fingerprint();
                        System.err.println("[TS Script] 閉鎖されたスクリプトランタイムを自動復旧しました (fingerprint="
                                + fingerprint.substring(0, Math.min(8, fingerprint.length())) + ")");
                    }
                }
            } catch (Exception failure) {
                nextRecoveryAllowedNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                onFailure.accept(failure);
            } finally {
                recovering.set(false);
            }
        });
    }

    public Generation current() {
        var slot = active.get();
        return slot == null ? null : slot.generation();
    }

    public boolean has(ScriptRegistry.Kind kind, String id) {
        var gen = current();
        return gen != null && id != null && gen.has(kind, id);
    }

    public boolean supports(ScriptRegistry.Kind kind, String id, String hook) {
        var gen = current();
        return gen != null && id != null && gen.supports(kind, id, hook);
    }

    public CompletionStage<Optional<JsonObject>> invokeAsync(
            ScriptRegistry.Kind kind, String id, String hook, JsonObject payload) {
        var slot = active.get();
        if (slot == null || closed.get() || !slot.generation().supports(kind, id, hook)) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        if (slot.group().hasClosedRuntime()) {
            scheduleRecoveryIfClosed(slot);
        }
        var worker = slot.group().selectAsync();
        if (worker == null) {
            scheduleRecoveryIfClosed(slot);
            return CompletableFuture.completedFuture(Optional.empty());
        }
        var key = new ScriptRegistry.Key(kind, id);
        String json = GSON.toJson(payload);
        return worker.invoke(key, hook, json)
                .thenApply(DynamicContentRuntime::parseResult)
                .whenComplete((ignored, err) -> {
                    if (err != null && (worker.isClosed() || slot.group().hasClosedRuntime())) {
                        scheduleRecoveryIfClosed(slot);
                    }
                });
    }

    public Optional<JsonObject> invokeSync(
            ScriptRegistry.Kind kind, String id, String hook, JsonObject payload, Duration timeout) {
        var slot = active.get();
        if (slot == null || closed.get() || !slot.generation().supports(kind, id, hook)) {
            return Optional.empty();
        }
        if (slot.group().hasClosedRuntime()) {
            scheduleRecoveryIfClosed(slot);
        }
        var syncWorker = slot.group().syncRuntime();
        if (syncWorker.isClosed()) {
            return Optional.empty();
        }
        // 同期呼び出しはティックスレッドを待たせるため、待ち時間を含めて呼び出し側の区間として計測する。
        var section = Perf.scriptSection(kind.name().toLowerCase(Locale.ROOT), id);
        long started = section.start();
        try {
            var key = new ScriptRegistry.Key(kind, id);
            var future = syncWorker.invoke(key, hook, GSON.toJson(payload), true).toCompletableFuture();
            future.whenComplete((ignored, err) -> {
                if (err != null && (syncWorker.isClosed() || slot.group().hasClosedRuntime())) {
                    scheduleRecoveryIfClosed(slot);
                }
            });
            String raw = future.get(Math.max(1L, timeout.toMillis()), TimeUnit.MILLISECONDS);
            return parseResult(raw);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception failure) {
            if (syncWorker.isClosed() || slot.group().hasClosedRuntime()) {
                scheduleRecoveryIfClosed(slot);
            }
            String detail = failure.getMessage() != null && !failure.getMessage().isBlank()
                    ? failure.getClass().getSimpleName() + ": " + failure.getMessage()
                    : failure.getClass().getSimpleName();
            System.err.println("[TS Script] " + kind + "/" + id + "#" + hook + " 実行エラー: " + detail);
            return Optional.empty();
        } finally {
            section.stop(started);
        }
    }

    private static Optional<JsonObject> parseResult(String raw) {
        if (raw == null || raw.isBlank() || "null".equals(raw)) return Optional.empty();
        JsonElement parsed = JsonParser.parseString(raw);
        return parsed.isJsonObject() ? Optional.of(parsed.getAsJsonObject()) : Optional.empty();
    }

    @Override
    public void close() {
        synchronized (lifecycleLock) {
            if (!closed.compareAndSet(false, true)) return;
            if (watcher != null) {
                try {
                    watcher.close();
                } catch (IOException ignored) {
                    // 終了時の監視クローズ失敗は無視する。
                }
            }
            var previous = active.getAndSet(null);
            if (previous != null) {
                previous.group().closeAndAwait(TERMINATION_TIMEOUT, "スクリプトランタイムの終了確認");
            }
            engine.close();
        }
    }
}
