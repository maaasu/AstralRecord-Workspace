package dev.astralrecord.server.feature.account.history.telemetry;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * サーバーローカルの {@code <root>/telemetry/YYYY/MM/YYYY-MM-DD.<stream>.jsonl} へ
 * 非同期・単一ライタースレッドで追記するテレメトリライター。
 *
 * <p>過去日の完了済みファイルは起動時および日付切替時に自動で {@code .jsonl.gz} へ圧縮し、
 * マスターデータエディタ側の参照・差分同期に使う {@code manifest.json} を更新する。
 */
public final class LocalTelemetryWriter implements AutoCloseable {
    public static final int SCHEMA_VERSION = 1;
    public static final ZoneId PARTITION_ZONE = ZoneId.of("Asia/Tokyo");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter YEAR_FORMAT = DateTimeFormatter.ofPattern("yyyy", Locale.ROOT);
    private static final DateTimeFormatter MONTH_FORMAT = DateTimeFormatter.ofPattern("MM", Locale.ROOT);
    private static final Pattern JSONL_NAME = Pattern.compile("^(\\d{4}-\\d{2}-\\d{2})\\.([a-z0-9_-]+)\\.jsonl$");
    private static final int QUEUE_CAPACITY = 32_768;
    private static final int MAX_BATCH_DRAIN = 256;
    private static final long FLUSH_INTERVAL_MILLIS = 2_000L;
    private static final long MANIFEST_INTERVAL_MILLIS = 10_000L;
    private static final long SHUTDOWN_JOIN_MILLIS = 5_000L;
    private static final System.Logger LOG = System.getLogger(LocalTelemetryWriter.class.getName());
    private static final Gson COMPACT_GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY_GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    public enum Stream {
        COMBAT("combat"),
        CHAT("chat"),
        CHALLENGE("challenge"),
        ACTIVITY("activity"),
        SNAPSHOT("snapshot"),
        PERF("perf");

        private final String fileSuffix;

        Stream(String fileSuffix) {
            this.fileSuffix = fileSuffix;
        }

        public String fileSuffix() {
            return fileSuffix;
        }
    }

    private record QueuedRecord(Stream stream, Instant timestamp, JsonObject payload) {}
    private static final QueuedRecord SHUTDOWN_SIGNAL = new QueuedRecord(null, null, null);
    private static final Object SALT_LOCK = new Object();

    private static final class OpenWriter {
        final LocalDate date;
        final Path path;
        final BufferedWriter writer;
        boolean dirty;

        OpenWriter(LocalDate date, Path path, BufferedWriter writer) {
            this.date = date;
            this.path = path;
            this.writer = writer;
        }
    }

    private final Path telemetryRoot;
    private final Path saltFile;
    private final String serverId;
    private final String channelName;
    private final ArrayBlockingQueue<QueuedRecord> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicLong droppedEvents = new AtomicLong();
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean stopping = new AtomicBoolean();
    private final Instant startedAt = Instant.now();
    private volatile Instant lastWriteAt;
    private volatile byte[] ipSalt;
    private volatile Thread writerThread;

    public LocalTelemetryWriter(Path serverRoot, String serverId, String channelName) {
        Objects.requireNonNull(serverRoot, "serverRoot");
        this.telemetryRoot = serverRoot.resolve("telemetry");
        this.saltFile = serverRoot.resolve("data").resolve("telemetry-ip-salt.key");
        this.serverId = sanitizeLabel(serverId, "Unknown");
        this.channelName = sanitizeLabel(channelName, this.serverId);
    }

    public Path telemetryRoot() {
        return telemetryRoot;
    }

    public String serverId() {
        return serverId;
    }

    public String channelName() {
        return channelName;
    }

    public long droppedEvents() {
        return droppedEvents.get();
    }

    public void start() {
        if (!started.compareAndSet(false, true)) return;
        try {
            Files.createDirectories(telemetryRoot);
            ipSalt = loadOrCreateSalt(saltFile);
            writeManifest();
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.WARNING, "ローカルテレメトリの初期化に失敗しました。", failure);
        }
        writerThread = Thread.ofPlatform()
                .name("astral-telemetry-writer")
                .daemon(true)
                .start(this::runWriterLoop);
    }

    /** ティックやイベントスレッドから非ブロッキングで投入する。満杯時は黙ってカウントのみ加算する。 */
    public boolean enqueue(Stream stream, Instant timestamp, JsonObject payload) {
        if (stream == null || payload == null || stopping.get()) return false;
        Instant at = timestamp == null ? Instant.now() : timestamp;
        if (!queue.offer(new QueuedRecord(stream, at, payload))) {
            long total = droppedEvents.incrementAndGet();
            if (total == 1 || total % 1000 == 0) {
                LOG.log(System.Logger.Level.WARNING,
                        "ローカルテレメトリキューが満杯のためイベントを破棄しました（累計 {0} 件）。", total);
            }
            return false;
        }
        return true;
    }

    /** 生 IP を残さず同 IP 判定するための HMAC-SHA256 ハッシュ（128bit 相当 32 桁 hex）を返す。 */
    public String hashIp(String rawIp) {
        if (rawIp == null) return null;
        String normalized = rawIp.strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) return null;
        byte[] salt = this.ipSalt;
        if (salt == null) return null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt, "HmacSHA256"));
            byte[] digest = mac.doFinal(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (GeneralSecurityException failure) {
            LOG.log(System.Logger.Level.WARNING, "IP ハッシュ計算に失敗しました。", failure);
            return null;
        }
    }

    @Override
    public void close() {
        if (stopping.compareAndSet(false, true)) {
            // NIO チャネルへ ClosedByInterruptException を起こさないよう interrupt() は使わず終了合図で起床させる。
            queue.offer(SHUTDOWN_SIGNAL);
        }
        Thread thread = this.writerThread;
        if (thread != null && thread != Thread.currentThread()) {
            try {
                thread.join(SHUTDOWN_JOIN_MILLIS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void runWriterLoop() {
        Map<Stream, OpenWriter> writers = new EnumMap<>(Stream.class);
        LocalDate lastRolloverCheckDate = LocalDate.now(PARTITION_ZONE);
        compressPastFiles(lastRolloverCheckDate);
        long lastFlushNanos = System.nanoTime();
        long lastManifestNanos = lastFlushNanos;
        boolean manifestDirty = false;
        var batch = new java.util.ArrayList<QueuedRecord>(MAX_BATCH_DRAIN);

        try {
            while (!stopping.get() || !queue.isEmpty()) {
                try {
                    batch.clear();
                    QueuedRecord first = null;
                    try {
                        first = stopping.get() ? queue.poll() : queue.poll(200L, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException ignored) {
                        // 割り込みフラグは解除済み。stopping フラグと残キューを確認してドレインを続ける。
                    }
                    if (first != null && first != SHUTDOWN_SIGNAL) {
                        batch.add(first);
                    }
                    if (first != null) {
                        var drained = new java.util.ArrayList<QueuedRecord>(MAX_BATCH_DRAIN - 1);
                        queue.drainTo(drained, MAX_BATCH_DRAIN - 1);
                        for (QueuedRecord item : drained) {
                            if (item != SHUTDOWN_SIGNAL) batch.add(item);
                        }
                    }

                    LocalDate today = LocalDate.now(PARTITION_ZONE);
                    if (!today.equals(lastRolloverCheckDate)) {
                        closeOutdatedWriters(writers, today);
                        compressPastFiles(today);
                        lastRolloverCheckDate = today;
                    }

                    if (!batch.isEmpty()) {
                        for (QueuedRecord item : batch) {
                            writeRecord(writers, item, today);
                        }
                        lastWriteAt = Instant.now();
                        manifestDirty = true;
                    }

                    long nowNanos = System.nanoTime();
                    if (batch.isEmpty() || TimeUnit.NANOSECONDS.toMillis(nowNanos - lastFlushNanos) >= FLUSH_INTERVAL_MILLIS) {
                        flushAll(writers);
                        lastFlushNanos = nowNanos;
                    }
                    if (manifestDirty && TimeUnit.NANOSECONDS.toMillis(nowNanos - lastManifestNanos) >= MANIFEST_INTERVAL_MILLIS) {
                        writeManifestSafely();
                        lastManifestNanos = nowNanos;
                        manifestDirty = false;
                    }
                } catch (RuntimeException failure) {
                    LOG.log(System.Logger.Level.WARNING, "テレメトリライターループで予期せぬエラーが発生しました（処理を継続します）。", failure);
                }
            }
        } finally {
            // 念のため割り込み状態を解除してから、残存キューと manifest.json を安全に書き切る。
            Thread.interrupted();
            QueuedRecord tail;
            LocalDate today = LocalDate.now(PARTITION_ZONE);
            while ((tail = queue.poll()) != null) {
                if (tail == SHUTDOWN_SIGNAL) continue;
                writeRecord(writers, tail, today);
                lastWriteAt = Instant.now();
            }
            closeAll(writers);
            writeManifestSafely();
        }
    }

    private void writeRecord(Map<Stream, OpenWriter> writers, QueuedRecord item, LocalDate today) {
        LocalDate recordDate = item.timestamp().atZone(PARTITION_ZONE).toLocalDate();
        // 既に圧縮済みの過去日へ後追い書込が発生した場合は、既存 .gz を壊さないよう当日ファイルへ逃がす。
        Path gzipPath = partitionPath(recordDate, item.stream(), true);
        LocalDate targetDate = recordDate.isBefore(today) && Files.exists(gzipPath) ? today : recordDate;
        try {
            OpenWriter current = writers.get(item.stream());
            if (current != null && !current.date.equals(targetDate)) {
                closeWriter(current);
                writers.remove(item.stream());
                current = null;
            }
            if (current == null) {
                Path targetPath = partitionPath(targetDate, item.stream(), false);
                Files.createDirectories(targetPath.getParent());
                BufferedWriter bw = Files.newBufferedWriter(
                        targetPath,
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND,
                        StandardOpenOption.WRITE);
                current = new OpenWriter(targetDate, targetPath, bw);
                writers.put(item.stream(), current);
            }
            current.writer.write(COMPACT_GSON.toJson(item.payload()));
            current.writer.write('\n');
            current.dirty = true;
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING,
                    "テレメトリファイルへの書き込みに失敗しました ({0}): {1}",
                    item.stream().fileSuffix(), failure.getMessage());
            OpenWriter broken = writers.remove(item.stream());
            if (broken != null) closeWriter(broken);
        }
    }

    private Path partitionPath(LocalDate date, Stream stream, boolean gzip) {
        String year = YEAR_FORMAT.format(date);
        String month = MONTH_FORMAT.format(date);
        String name = DATE_FORMAT.format(date) + "." + stream.fileSuffix() + (gzip ? ".jsonl.gz" : ".jsonl");
        return telemetryRoot.resolve(year).resolve(month).resolve(name);
    }

    private void flushAll(Map<Stream, OpenWriter> writers) {
        for (OpenWriter open : writers.values()) {
            if (!open.dirty) continue;
            try {
                open.writer.flush();
                open.dirty = false;
            } catch (IOException failure) {
                LOG.log(System.Logger.Level.WARNING, "テレメトリのフラッシュに失敗しました: {0}", failure.getMessage());
            }
        }
    }

    private void closeOutdatedWriters(Map<Stream, OpenWriter> writers, LocalDate today) {
        var iterator = writers.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getValue().date.isBefore(today)) {
                closeWriter(entry.getValue());
                iterator.remove();
            }
        }
    }

    private void closeAll(Map<Stream, OpenWriter> writers) {
        for (OpenWriter open : writers.values()) {
            closeWriter(open);
        }
        writers.clear();
    }

    private void closeWriter(OpenWriter open) {
        try {
            open.writer.flush();
            open.writer.close();
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.WARNING, "テレメトリファイルのクローズに失敗しました: {0}", failure.getMessage());
        }
    }

    private void compressPastFiles(LocalDate today) {
        if (!Files.isDirectory(telemetryRoot)) return;
        try (var walk = Files.walk(telemetryRoot, 3)) {
            var candidates = walk.filter(Files::isRegularFile).toList();
            for (Path file : candidates) {
                String name = file.getFileName().toString();
                Matcher matcher = JSONL_NAME.matcher(name);
                if (!matcher.matches()) continue;
                LocalDate fileDate;
                try {
                    fileDate = LocalDate.parse(matcher.group(1), DATE_FORMAT);
                } catch (DateTimeParseException ignored) {
                    continue;
                }
                if (!fileDate.isBefore(today)) continue;
                compressSingleFile(file);
            }
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "過去テレメトリの圧縮走査に失敗しました: {0}", failure.getMessage());
        }
    }

    private void compressSingleFile(Path source) {
        Path gzTarget = source.resolveSibling(source.getFileName() + ".gz");
        Path tmp = source.resolveSibling(source.getFileName() + ".gz.tmp");
        try {
            if (Files.exists(gzTarget)) {
                // 既に .gz が存在する場合はデータを失わないよう削除しない。
                return;
            }
            try (InputStream in = Files.newInputStream(source);
                 var out = new GZIPOutputStream(new BufferedOutputStream(Files.newOutputStream(
                         tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)))) {
                in.transferTo(out);
            }
            atomicMove(tmp, gzTarget);
            Files.deleteIfExists(source);
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING,
                    "テレメトリの gzip 圧縮に失敗しました ({0}): {1}", source.getFileName(), failure.getMessage());
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {}
        }
    }

    private void writeManifestSafely() {
        try {
            writeManifest();
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "telemetry/manifest.json の更新に失敗しました: {0}", failure.getMessage());
        }
    }

    private void writeManifest() throws IOException {
        Files.createDirectories(telemetryRoot);
        var manifest = new JsonObject();
        manifest.addProperty("schemaVersion", SCHEMA_VERSION);
        manifest.addProperty("serverId", serverId);
        manifest.addProperty("channelName", channelName);
        manifest.addProperty("timezone", PARTITION_ZONE.getId());
        manifest.addProperty("startedAt", startedAt.toString());
        if (lastWriteAt != null) manifest.addProperty("lastWriteAt", lastWriteAt.toString());
        manifest.addProperty("droppedEvents", droppedEvents.get());
        var streams = new JsonArray();
        for (Stream s : Stream.values()) streams.add(s.fileSuffix());
        manifest.add("streams", streams);

        Path target = telemetryRoot.resolve("manifest.json");
        Path tmp = telemetryRoot.resolve("manifest.json.tmp");
        Files.writeString(tmp, PRETTY_GSON.toJson(manifest) + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        atomicMove(tmp, target);
    }

    private static void atomicMove(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static byte[] loadOrCreateSalt(Path path) throws IOException {
        synchronized (SALT_LOCK) {
            if (Files.isRegularFile(path)) {
                byte[] existing = Files.readAllBytes(path);
                if (existing.length >= 16) return existing;
            }
            Files.createDirectories(path.getParent());
            byte[] generated = new byte[32];
            new SecureRandom().nextBytes(generated);
            try {
                Files.write(path, generated, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                return generated;
            } catch (FileAlreadyExistsException raced) {
                byte[] existing = Files.readAllBytes(path);
                if (existing.length >= 16) return existing;
                Path tmp = path.resolveSibling(path.getFileName() + "." + java.util.UUID.randomUUID() + ".tmp");
                try {
                    Files.write(tmp, generated, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                    atomicMove(tmp, path);
                    return generated;
                } finally {
                    try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
                }
            }
        }
    }

    private static String sanitizeLabel(String raw, String fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        return raw.strip();
    }
}
