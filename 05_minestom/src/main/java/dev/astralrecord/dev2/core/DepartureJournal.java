package dev.astralrecord.dev2.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryMemory;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 退出した接続の未確定分を、同一の操作IDで再開できる形で残す。 */
final class DepartureJournal {
    record Character(UUID playerId, UUID accountId, int mode) {
        static Character from(CharacterState state) {
            return state == null ? null : new Character(state.playerId(), state.accountId(), state.mode());
        }

        CharacterState restore() {
            return new CharacterState(playerId, accountId, "", 0, mode, 1, 0, "", "", 1, 0,
                    0, 0, 0, 0, false, Map.of(), List.of(), Map.of(), List.of(), List.of(),
                    new CharacterHealth(0, Map.of()));
        }
    }

    record Entry(UUID user, UUID id, long createdAt, Character character, UUID leaseAccount, UUID leaseId,
                 InventoryMemory.DepartureBatch inventory, PlayerSettings.Departure settings,
                 PlayerControls.Departure controls) {}

    interface Reader { void restore(Entry entry) throws IOException; }

    private static final Gson GSON = new GsonBuilder().setStrictness(Strictness.STRICT)
            .enableComplexMapKeySerialization().serializeNulls().create();
    private final Path directory;

    DepartureJournal(Path root) {
        directory = root.resolve("data").resolve("pending-departures");
    }

    private Path file(UUID user, UUID id) {
        return directory.resolve(user.toString()).resolve(id + ".json");
    }

    void write(Entry entry) throws IOException {
        Path path = file(entry.user(), entry.id());
        Files.createDirectories(path.getParent());
        Path draft = Files.createTempFile(path.getParent(), "departure-", ".tmp");
        try {
            var body = GSON.toJsonTree(entry).getAsJsonObject();
            body.addProperty("sha256", checksum(body));
            var data = ByteBuffer.wrap(GSON.toJson(body).getBytes(StandardCharsets.UTF_8));
            try (var writer = FileChannel.open(draft, StandardOpenOption.WRITE)) {
                while (data.hasRemaining()) writer.write(data);
                writer.force(true);
            }
            Files.move(draft, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (RuntimeException malformed) {
            throw new IOException("退出時の保留記録を書き込めません", malformed);
        } finally {
            Files.deleteIfExists(draft);
        }
    }

    void remove(UUID user, UUID id) throws IOException {
        Files.deleteIfExists(file(user, id));
    }

    void restore(Reader reader) {
        if (Files.notExists(directory)) return;
        try (var folders = Files.newDirectoryStream(directory)) {
            for (var folder : folders) {
                if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) continue;
                try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.json")) {
                    for (Path path : files) {
                        try {
                            read(path, reader);
                        } catch (IOException failure) {
                            report(path, failure);
                        }
                    }
                } catch (IOException | java.nio.file.DirectoryIteratorException failure) {
                    report(folder, failure);
                }
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException failure) {
            report(directory, failure);
        }
    }

    private void read(Path path, Reader reader) throws IOException {
        try {
            var body = GSON.fromJson(Files.readString(path), JsonObject.class);
            var checksum = body.remove("sha256");
            if (checksum == null || !checksum(body).equals(checksum.getAsString()))
                throw new IOException("退出時の保留記録のチェックサムが一致しません");
            var entry = GSON.fromJson(body, Entry.class);
            if (entry == null || entry.id() == null || entry.user() == null || entry.createdAt() <= 0
                    || !path.equals(file(entry.user(), entry.id()))
                    || (entry.leaseAccount() == null) != (entry.leaseId() == null)
                    || entry.character() != null && (!entry.user().equals(entry.character().playerId())
                        || entry.character().accountId() == null)
                    || entry.leaseAccount() != null && (entry.character() == null
                        || !entry.leaseAccount().equals(entry.character().accountId()))
                    || entry.inventory() == null && entry.settings() == null && entry.controls() == null)
                throw new IOException("退出時の保留記録の識別子または内容が不正です");
            reader.restore(entry);
        } catch (RuntimeException malformed) {
            throw new IOException("退出時の保留記録を読み込めません", malformed);
        }
    }

    // 版やキーの欠落が、Gson の既定値や新規行として再送されるのを防ぐ。
    private static String checksum(JsonObject body) {
        try {
            var hash = MessageDigest.getInstance("SHA-256").digest(GSON.toJson(body).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static void report(Path path, Exception error) {
        System.err.println("退出時の保留記録の復元に失敗しました " + path + " " + error);
    }
}
