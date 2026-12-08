package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/** 受付が不明な操作は起動をまたいで照会のみ。旧リースのトークンも再送用本文も保持しない。 */
final class SkillTreeCommitJournal {
    record Entry(int format, UUID account, UUID operation, int minimumVersion, long revision) {
        Entry {
            if (format != 1 || account == null || operation == null || minimumVersion < 1 || revision < 1) {
                throw new IllegalArgumentException("invalid pending skill tree commit");
            }
        }
    }
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private final Path directory;

    SkillTreeCommitJournal(Path root) {
        directory = root.resolve("data").resolve("pending-skill-tree");
    }

    Optional<Entry> read(UUID account) throws IOException {
        try {
            var body = readVerified(file(account), 4_096);
            if (body.isEmpty()) return Optional.empty();
            var entry = JSON.fromJson(body.get(), Entry.class);
            if (!account.equals(entry.account())) throw new IOException("スキルツリーの保留記録の対象が不正です");
            return Optional.of(entry);
        } catch (RuntimeException invalid) {
            throw new IOException("スキルツリーの保留記録を読み込めません", invalid);
        }
    }

    void writeNew(Entry entry) throws IOException {
        if (read(entry.account()).isPresent()) throw new IOException("スキルツリーの保存確認が残っています");
        writeVerified(file(entry.account()), JSON.toJsonTree(entry).getAsJsonObject());
    }

    static Optional<JsonObject> readVerified(Path file, long maximum) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > maximum)
            throw new IOException("スキルツリーの保留記録が不正です");
        try {
            var body = JSON.fromJson(Files.readString(file), JsonObject.class);
            var hash = body.remove("sha256");
            if (hash == null || !digest(body).equals(hash.getAsString()))
                throw new IOException("スキルツリーの保留記録が破損しています");
            return Optional.of(body);
        } catch (RuntimeException invalid) {
            throw new IOException("スキルツリーの保留記録を読み込めません", invalid);
        }
    }

    static void writeVerified(Path file, JsonObject source) throws IOException {
        Path directory = file.getParent();
        Files.createDirectories(directory);
        var temporary = Files.createTempFile(directory, "receipt-", ".tmp");
        try {
            var body = source.deepCopy();
            body.addProperty("sha256", digest(body));
            var data = ByteBuffer.wrap(JSON.toJson(body).getBytes(StandardCharsets.UTF_8));
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                while (data.hasRemaining()) channel.write(data);
                channel.force(true);
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    void clear(Entry entry) throws IOException {
        if (read(entry.account()).filter(entry::equals).isPresent()) Files.deleteIfExists(file(entry.account()));
    }

    private Path file(UUID account) {
        return directory.resolve(account + ".json");
    }

    private static String digest(JsonObject body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(JSON.toJson(body).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }
}
