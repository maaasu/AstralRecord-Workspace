package dev.astralrecord.dev2.feature.player;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.function.Consumer;

/** POST の応答が失われても、同じ捕捉を照会できるようアカウント別に保管する。 */
final class PlayTimeJournal {
    record Pending(UUID snapshotId, long deltaSeconds, UUID leaseId) {}
    record Entry(int version, UUID accountId, UUID playerId, Pending pending, long unsentSeconds) {}

    private static final Gson GSON = new GsonBuilder().setStrictness(Strictness.STRICT).serializeNulls().create();
    private static final System.Logger LOG = System.getLogger(PlayTimeJournal.class.getName());
    private final Path directory;

    PlayTimeJournal(Path root) {
        directory = root.resolve("data").resolve("pending-play-time");
    }

    void write(Entry entry) throws IOException {
        Files.createDirectories(directory);
        var draft = Files.createTempFile(directory, "play-time-", ".tmp");
        try {
            var bytes = ByteBuffer.wrap(GSON.toJson(entry).getBytes(StandardCharsets.UTF_8));
            try (var writer = FileChannel.open(draft, StandardOpenOption.WRITE)) {
                while (bytes.hasRemaining()) writer.write(bytes);
                writer.force(true);
            }
            Files.move(draft, file(entry.accountId()), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(draft);
        }
    }

    void delete(UUID accountId) throws IOException {
        Files.deleteIfExists(file(accountId));
    }

    private Path file(UUID accountId) {
        return directory.resolve(accountId + ".json");
    }

    void loadAll(Consumer<Entry> restore) {
        if (Files.notExists(directory)) return;
        try (var paths = Files.newDirectoryStream(directory, "*.json")) {
            for (var path : paths) {
                try {
                    var entry = read(path);
                    if (entry != null) restore.accept(entry);
                } catch (IOException | RuntimeException failure) {
                    LOG.log(System.Logger.Level.WARNING, "プレイ時間の保留記録を読み込めませんでした " + path, failure);
                }
            }
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "プレイ時間の保留記録を列挙できませんでした " + directory, failure);
        }
    }

    Entry load(UUID accountId) throws IOException {
        var path = file(accountId);
        return Files.notExists(path) ? null : read(path);
    }

    private Entry read(Path path) throws IOException {
        try {
            var data = GSON.fromJson(Files.readString(path), JsonObject.class);
            if (data == null || seconds(data, "version") != 1) throw new IllegalArgumentException("version");
            var account = uuid(data, "accountId");
            if (!path.equals(file(account))) throw new IllegalArgumentException("accountId");
            var player = uuid(data, "playerId");
            long unsent = seconds(data, "unsentSeconds");
            Pending pending = null;
            if (data.has("pending") && !data.get("pending").isJsonNull()) {
                var item = data.getAsJsonObject("pending");
                long delta = seconds(item, "deltaSeconds");
                if (delta == 0) throw new IllegalArgumentException("deltaSeconds");
                Math.addExact(unsent, delta);
                pending = new Pending(uuid(item, "snapshotId"), delta, uuid(item, "leaseId"));
            }
            if (pending == null && unsent == 0) throw new IllegalArgumentException("空の保留記録");
            return new Entry(1, account, player, pending, unsent);
        } catch (CharacterCodingException | RuntimeException malformed) {
            var backup = path.resolveSibling(path.getFileName() + ".corrupt-" + System.currentTimeMillis());
            try {
                Files.move(path, backup);
            } catch (IOException | RuntimeException failure) {
                failure.addSuppressed(malformed);
                throw failure;
            }
            LOG.log(System.Logger.Level.WARNING, "プレイ時間の保留記録が不正です " + path, malformed);
        }
        return null;
    }

    private static long seconds(JsonObject data, String key) {
        var value = data.getAsJsonPrimitive(key);
        if (value == null || !value.isNumber()) throw new IllegalArgumentException(key);
        long number = value.getAsBigDecimal().longValueExact();
        if (number < 0) throw new IllegalArgumentException(key);
        return number;
    }

    private static UUID uuid(JsonObject data, String key) {
        var value = data.getAsJsonPrimitive(key);
        if (value == null || !value.isString()) throw new IllegalArgumentException(key);
        var id = UUID.fromString(value.getAsString());
        if (!id.toString().equalsIgnoreCase(value.getAsString())) throw new IllegalArgumentException(key);
        return id;
    }
}
