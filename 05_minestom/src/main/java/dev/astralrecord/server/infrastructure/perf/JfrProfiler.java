package dev.astralrecord.server.infrastructure.perf;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.zip.GZIPOutputStream;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

/**
 * JFR の連続記録を保持し、自動・手動の要求ごとに直近の窓を切り出してプロファイル要約を書き出す。
 *
 * <p>JFR の開始・切り出し・解析・圧縮・ファイル書込はすべて専用の低優先度スレッドで行い、
 * ティックスレッドは要求の受付だけを行う。失敗はログに残して握りつぶす。
 */
final class JfrProfiler implements AutoCloseable {
    static final Duration SAMPLE_PERIOD = Duration.ofMillis(20);
    static final Duration MAX_AGE = Duration.ofMinutes(5);
    static final int AUTO_WINDOW_SECONDS = 60;
    static final int MAX_SUMMARIES = 200;
    static final int MAX_JFR_FILES = 30;
    private static final int AFTER_SPIKE_SECONDS = 3;
    private static final Duration WAIT_THRESHOLD = Duration.ofMillis(20);
    private static final List<String> WAIT_EVENTS = List.of(
            "jdk.ThreadPark", "jdk.JavaMonitorEnter", "jdk.FileRead", "jdk.FileWrite",
            "jdk.SocketRead", "jdk.SocketWrite");
    private static final ZoneId ZONE = ZoneId.of("Asia/Tokyo");
    private static final DateTimeFormatter ID_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);
    private static final DateTimeFormatter YEAR = DateTimeFormatter.ofPattern("yyyy", Locale.ROOT);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MM", Locale.ROOT);
    private static final System.Logger LOG = System.getLogger(JfrProfiler.class.getName());

    /** プロファイル窓のティック時間を返す。 */
    interface MsptSource {
        TickPerfMonitor.Mspt between(long fromMillis, long toMillis);
    }

    /** 完了通知。失敗時は file が null で、failure に例外の種類が入る。 */
    record Result(String profileId, int samples, String file, String failure) {}

    private record Job(String profileId, String trigger, String reason, String requestedBy, Instant startedAt,
                       Instant endedAt, Consumer<Result> done) {}

    private final Path telemetryRoot;
    private final Path profilesRoot;
    private final String serverId;
    private final String serverSlug;
    private final boolean extendedDiagnostics;
    private final ScheduledExecutorService worker;
    private final Consumer<JsonObject> sink;
    private final MsptSource mspt;
    private final Object lock = new Object();
    private Recording recording;
    private volatile boolean available;
    private volatile boolean closed;
    private volatile String activeProfileId;
    private String lastBaseId;
    private int lastSuffix;

    JfrProfiler(Path telemetryRoot, String serverId, ScheduledExecutorService worker, Consumer<JsonObject> sink,
                MsptSource mspt) {
        this.telemetryRoot = telemetryRoot;
        this.profilesRoot = telemetryRoot.resolve("profiles");
        this.serverId = serverId;
        this.serverSlug = slug(serverId);
        this.extendedDiagnostics = "dev".equalsIgnoreCase(serverId) || "Dev2".equals(serverId);
        this.worker = worker;
        this.sink = sink;
        this.mspt = mspt;
    }

    /** 記録スレッドで連続記録を始め、保持数を整理する。 */
    void start() {
        submit(() -> {
            cleanupTemporaryFiles();
            enforceRetention();
            try {
                var started = new Recording();
                started.setName("astral-perf");
                started.setToDisk(true);
                started.setMaxAge(MAX_AGE);
                started.enable("jdk.ExecutionSample").withPeriod(SAMPLE_PERIOD).withStackTrace();
                started.enable("jdk.GarbageCollection");
                if (extendedDiagnostics) {
                    for (String event : WAIT_EVENTS) {
                        started.enable(event).withThreshold(WAIT_THRESHOLD).withStackTrace();
                    }
                }
                synchronized (lock) {
                    if (closed) {
                        started.close();
                        return;
                    }
                    started.start();
                    recording = started;
                    available = true;
                }
            } catch (RuntimeException | LinkageError unavailable) {
                LOG.log(System.Logger.Level.WARNING, "JFR の連続記録を開始できません。プロファイルは無効です。", unavailable);
            }
        });
    }

    boolean extendedDiagnostics() {
        return extendedDiagnostics;
    }

    boolean available() {
        return available && !closed;
    }

    boolean busy() {
        return activeProfileId != null;
    }

    String activeProfileId() {
        return activeProfileId;
    }

    /** 直近 60 秒を即座に切り出す。受け付けた場合はプロファイル ID を返す。 */
    String requestAuto(String reason) {
        Instant now = Instant.now();
        return request("auto", reason, null, now.minusSeconds(AUTO_WINDOW_SECONDS), now, 0, null);
    }

    /** 単発の遅延前後を連続記録から切り出す。 */
    String requestAutoSpike(Instant spikeAt, String reason) {
        return request("auto", reason, null, spikeAt.minusSeconds(AUTO_WINDOW_SECONDS),
                spikeAt.plusSeconds(AFTER_SPIKE_SECONDS), AFTER_SPIKE_SECONDS, null);
    }

    /** 指定秒数待ってから直近その秒数を切り出す。実行中・無効なら null。 */
    String requestManual(int seconds, String requestedBy, Consumer<Result> done) {
        Instant now = Instant.now();
        return request("manual", null, requestedBy, now, now.plusSeconds(seconds), seconds, done);
    }

    private String request(String trigger, String reason, String requestedBy, Instant startedAt, Instant endedAt,
                           int delaySeconds, Consumer<Result> done) {
        if (!available()) return null;
        String profileId;
        synchronized (lock) {
            if (activeProfileId != null || closed) return null;
            profileId = nextProfileId(startedAt);
            activeProfileId = profileId;
        }
        var job = new Job(profileId, trigger, reason, requestedBy, startedAt.truncatedTo(ChronoUnit.SECONDS),
                endedAt.truncatedTo(ChronoUnit.SECONDS), done);
        try {
            worker.schedule(ServerExceptions.guarded("JfrProfiler#capture", () -> capture(job)), delaySeconds, TimeUnit.SECONDS);
        } catch (RejectedExecutionException stopped) {
            if (!closed) ServerExceptions.report("JfrProfiler#request", stopped);
            activeProfileId = null;
            return null;
        }
        return profileId;
    }

    private String nextProfileId(Instant startedAt) {
        String base = ID_FORMAT.format(startedAt.atZone(ZONE)) + "-" + serverSlug;
        if (base.equals(lastBaseId)) {
            lastSuffix++;
            return base + "-" + lastSuffix;
        }
        lastBaseId = base;
        lastSuffix = 1;
        return base;
    }

    private void capture(Job job) {
        Path dump = null;
        try {
            Recording current;
            synchronized (lock) {
                current = recording;
            }
            if (current == null || closed) throw new IllegalStateException("JFR の記録が停止しています");
            Path directory = directoryFor(job.startedAt());
            Files.createDirectories(directory);
            String profileId = job.profileId();
            Path summaryPath = directory.resolve(profileId + ".json");
            if (Files.exists(summaryPath)) {
                profileId = profileId + "-" + Long.toString(System.nanoTime() & 0xffffL, 36);
                summaryPath = directory.resolve(profileId + ".json");
            }
            dump = directory.resolve(profileId + ".jfr.tmp");
            current.dump(dump);

            var summary = analyze(dump, job, profileId);
            writeAtomically(summaryPath, new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create()
                    .toJson(summary) + "\n");
            String jfrFile = null;
            try {
                Path gz = directory.resolve(profileId + ".jfr.gz");
                gzip(dump, gz);
                jfrFile = relative(gz);
            } catch (IOException failure) {
                LOG.log(System.Logger.Level.WARNING, "JFR ファイルの圧縮に失敗しました: {0}", failure.getMessage());
            }
            enforceRetention();
            String file = relative(summaryPath);
            sink.accept(profileRecord(summary, file, jfrFile));
            notify(job, new Result(profileId, summary.get("samples").getAsInt(), file, null));
        } catch (Exception | LinkageError failure) {
            LOG.log(System.Logger.Level.WARNING, "プロファイルの作成に失敗しました（" + job.profileId() + "）。", failure);
            notify(job, new Result(job.profileId(), 0, null, failure.getClass().getSimpleName()));
        } finally {
            if (dump != null) {
                try {
                    Files.deleteIfExists(dump);
                } catch (IOException ignored) {
                    // 次回起動時の整理で削除する。
                }
            }
            activeProfileId = null;
        }
    }

    private void notify(Job job, Result result) {
        if (job.done() == null) return;
        try {
            job.done().accept(result);
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "プロファイル完了通知に失敗しました。", failure);
        }
    }

    private JsonObject analyze(Path dump, Job job, String profileId) throws IOException {
        var analyzer = new ProfileAnalyzer();
        long gcCount = 0L;
        double gcTotalMs = 0.0;
        double gcMaxPauseMs = 0.0;
        Instant from = job.startedAt();
        Instant to = job.endedAt().plusSeconds(1);
        try (var file = new RecordingFile(dump)) {
            var frames = new ArrayList<String>(ProfileAnalyzer.MAX_STACK_DEPTH);
            while (file.hasMoreEvents()) {
                RecordedEvent event = file.readEvent();
                Instant at = event.getStartTime();
                if (at.isBefore(from) || !at.isBefore(to)) continue;
                String type = event.getEventType().getName();
                if (type.equals("jdk.ExecutionSample")) {
                    RecordedStackTrace stack = event.getStackTrace();
                    if (stack == null) continue;
                    RecordedThread thread = event.getThread("sampledThread");
                    String name = thread == null ? "" : thread.getJavaName();
                    if ((name == null || name.isEmpty()) && thread != null) name = thread.getOSName();
                    boolean virtual = thread != null && thread.isVirtual();
                    if (name == null || name.isEmpty()) name = virtual ? "virtual" : "unknown";
                    frames.clear();
                    for (RecordedFrame frame : stack.getFrames()) {
                        var method = frame.getMethod();
                        if (method == null) continue;
                        frames.add(method.getType().getName() + "." + method.getName());
                    }
                    if (frames.isEmpty()) continue;
                    analyzer.addSample(name, ProfileAnalyzer.threadGroup(name, virtual), frames, stack.isTruncated());
                } else if (type.equals("jdk.GarbageCollection")) {
                    gcCount++;
                    gcTotalMs += durationMillis(event, "sumOfPauses");
                    gcMaxPauseMs = Math.max(gcMaxPauseMs, durationMillis(event, "longestPause"));
                }
            }
        }

        var json = new JsonObject();
        json.addProperty("schemaVersion", 1);
        json.addProperty("profileId", profileId);
        json.addProperty("serverId", serverId);
        json.addProperty("trigger", job.trigger());
        addNullable(json, "reason", job.reason());
        addNullable(json, "requestedBy", job.requestedBy());
        json.addProperty("startedAt", job.startedAt().toString());
        json.addProperty("endedAt", job.endedAt().toString());
        json.addProperty("durationSec", Duration.between(job.startedAt(), job.endedAt()).toSeconds());
        json.addProperty("samplePeriodMs", SAMPLE_PERIOD.toMillis());
        json.addProperty("samples", analyzer.samples());
        var ticks = mspt.between(job.startedAt().toEpochMilli(), job.endedAt().toEpochMilli() + 999L);
        var msptJson = new JsonObject();
        msptJson.addProperty("avg", ticks.avg());
        msptJson.addProperty("max", ticks.max());
        json.add("mspt", msptJson);
        var gc = new JsonObject();
        gc.addProperty("count", gcCount);
        gc.addProperty("totalMs", PerfJson.round(gcTotalMs, 3));
        gc.addProperty("maxPauseMs", PerfJson.round(gcMaxPauseMs, 3));
        json.add("gc", gc);
        json.add("threads", analyzer.threadsJson());
        var hotspots = new JsonObject();
        hotspots.add("self", analyzer.entriesJson(analyzer.selfHotspots()));
        hotspots.add("total", analyzer.entriesJson(analyzer.totalHotspots()));
        json.add("hotspots", hotspots);
        var app = new JsonObject();
        app.add("self", analyzer.entriesJson(analyzer.appSelfHotspots()));
        app.add("total", analyzer.entriesJson(analyzer.appTotalHotspots()));
        json.add("appHotspots", app);
        var folded = analyzer.folded();
        var lines = new JsonArray();
        folded.lines().forEach(lines::add);
        json.add("folded", lines);
        json.addProperty("foldedTruncated", folded.truncated());
        return json;
    }

    private JsonObject profileRecord(JsonObject summary, String file, String jfrFile) {
        var json = PerfJson.envelope(Instant.now().truncatedTo(ChronoUnit.SECONDS), serverId, "profile");
        for (String key : List.of("profileId", "trigger", "reason", "requestedBy", "startedAt", "endedAt",
                "durationSec", "samples")) {
            json.add(key, summary.get(key));
        }
        json.addProperty("file", file);
        addNullable(json, "jfrFile", jfrFile);
        var top = new JsonArray();
        var self = summary.getAsJsonObject("appHotspots").getAsJsonArray("self");
        for (int i = 0; i < Math.min(5, self.size()); i++) {
            var source = self.get(i).getAsJsonObject();
            var item = new JsonObject();
            item.add("frame", source.get("frame"));
            item.add("selfPct", source.get("pct"));
            top.add(item);
        }
        json.add("topAppHotspots", top);
        return json;
    }

    private static double durationMillis(RecordedEvent event, String field) {
        try {
            Duration duration = event.getDuration(field);
            return duration == null ? 0.0 : duration.toNanos() / 1_000_000.0;
        } catch (IllegalArgumentException missing) {
            // イベント種別に対象フィールドがない場合は 0 として扱う。
            return 0.0;
        }
    }

    private static void addNullable(JsonObject json, String key, String value) {
        if (value == null) json.add(key, JsonNull.INSTANCE);
        else json.addProperty(key, value);
    }

    private Path directoryFor(Instant startedAt) {
        var zoned = startedAt.atZone(ZONE);
        return profilesRoot.resolve(YEAR.format(zoned)).resolve(MONTH.format(zoned));
    }

    private String relative(Path file) {
        return telemetryRoot.relativize(file).toString().replace('\\', '/');
    }

    /** 要約 JSON は最新 200 件、生 JFR は最新 30 件だけ残す（ファイル名は日時始まりのため名前順で古い順）。 */
    private void enforceRetention() {
        if (!Files.isDirectory(profilesRoot)) return;
        try (var walk = Files.walk(profilesRoot, 3)) {
            var files = walk.filter(Files::isRegularFile).toList();
            prune(files, ".json", MAX_SUMMARIES);
            prune(files, ".jfr.gz", MAX_JFR_FILES);
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "プロファイルの保持数整理に失敗しました: {0}", failure.getMessage());
        }
    }

    private static void prune(List<Path> files, String suffix, int keep) {
        var matched = new ArrayList<Path>();
        for (Path file : files) {
            if (file.getFileName().toString().endsWith(suffix)) matched.add(file);
        }
        if (matched.size() <= keep) return;
        matched.sort(Comparator.comparing(path -> path.getFileName().toString()));
        for (Path stale : matched.subList(0, matched.size() - keep)) {
            try {
                Files.deleteIfExists(stale);
            } catch (IOException failure) {
                LOG.log(System.Logger.Level.WARNING, "古いプロファイルを削除できません: {0}", stale.getFileName());
            }
        }
    }

    private void cleanupTemporaryFiles() {
        if (!Files.isDirectory(profilesRoot)) return;
        try (var walk = Files.walk(profilesRoot, 3)) {
            for (Path file : walk.filter(Files::isRegularFile).toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(".tmp")) Files.deleteIfExists(file);
            }
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "プロファイルの一時ファイル整理に失敗しました: {0}", failure.getMessage());
        }
    }

    private static void writeAtomically(Path target, String content) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            move(tmp, target);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void gzip(Path source, Path target) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            try (InputStream in = Files.newInputStream(source);
                 var out = new GZIPOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                in.transferTo(out);
            }
            move(tmp, target);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void move(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static String slug(String serverId) {
        String lower = serverId == null ? "" : serverId.toLowerCase(Locale.ROOT);
        var builder = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            builder.append((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' ? c : '-');
        }
        return builder.isEmpty() ? "server" : builder.toString();
    }

    private void submit(Runnable action) {
        try {
            worker.execute(action);
        } catch (RejectedExecutionException stopped) {
            // 停止中は何もしない。
        }
    }

    /** 記録を止める。解析中のジョブは記録スレッドの停止に任せる。 */
    @Override
    public void close() {
        synchronized (lock) {
            if (closed) return;
            closed = true;
            available = false;
            if (recording != null) {
                try {
                    recording.close();
                } catch (RuntimeException failure) {
                    LOG.log(System.Logger.Level.WARNING, "JFR の連続記録を停止できませんでした。", failure);
                }
                recording = null;
            }
        }
    }
}
