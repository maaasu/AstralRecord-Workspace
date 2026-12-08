package dev.astralrecord.dev2.shared.persistence;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** ローカル検証用の記録 I/O。台帳と保存計画が同じ同期・破損時停止の規則を使う。 */
public final class LocalOperationRecords<T> {
    private static final Gson JSON = new Gson();
    private static final Object[] JVM_LOCKS = new Object[64];
    static { Arrays.setAll(JVM_LOCKS, i -> new Object()); }

    @FunctionalInterface public interface Locked<T> { T run() throws IOException; }
    private final Path root;
    private final Class<T> type;
    private final String suffix;

    public LocalOperationRecords(Path root, Class<T> type, String suffix) throws IOException {
        this.root = Objects.requireNonNull(root).toRealPath();
        this.type = Objects.requireNonNull(type);
        this.suffix = Objects.requireNonNull(suffix);
        if (!Files.isDirectory(this.root) || !suffix.matches("[a-z]+"))
            throw new IOException("操作の記録先が不正です");
    }

    public T read(UUID operation) throws IOException {
        try {
            var result = JSON.fromJson(Files.readString(path(operation), StandardCharsets.UTF_8), type);
            if (result == null) throw new IOException("操作の記録が空です");
            return result;
        } catch (NoSuchFileException missing) {
            return null;
        } catch (RuntimeException invalid) {
            throw new IOException("操作の記録を読み取れません", invalid);
        }
    }

    /** 起動時の検証用。ファイル名が操作IDと一致する記録だけを列挙する。 */
    public List<UUID> operations() throws IOException {
        var operations = new ArrayList<UUID>();
        String ending = "." + suffix + ".json";
        try (var files = Files.newDirectoryStream(root, "*" + ending)) {
            for (var file : files) {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("操作の記録ファイルが不正です");
                String name = file.getFileName().toString();
                try {
                    var operation = UUID.fromString(name.substring(0, name.length() - ending.length()));
                    if (!name.equals(operation + ending)) throw new IllegalArgumentException("Non-canonical operation ID");
                    operations.add(operation);
                } catch (IllegalArgumentException invalid) {
                    throw new IOException("操作の記録ファイル名が不正です", invalid);
                }
            }
        }
        operations.sort(UUID::compareTo);
        return List.copyOf(operations);
    }

    /** 呼び出し側は同一操作のロック中にのみ書き込む。 */
    public void write(UUID operation, T record) throws IOException {
        var draft = Files.createTempFile(root, ".operation-", ".tmp");
        try {
            var bytes = ByteBuffer.wrap(JSON.toJson(record).getBytes(StandardCharsets.UTF_8));
            try (var stream = FileChannel.open(draft, StandardOpenOption.WRITE)) {
                while (bytes.hasRemaining()) stream.write(bytes);
                stream.force(true);
            }
            Files.move(draft, path(operation), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            syncDirectory();
        } finally {
            Files.deleteIfExists(draft);
        }
    }

    /** 呼び出し側は同一操作をロックし、確定の確認を済ませてから削除する。 */
    public boolean remove(UUID operation) throws IOException {
        if (!Files.deleteIfExists(path(operation))) return false;
        syncDirectory();
        return true;
    }

    public void syncDirectory() throws IOException {
        try (var folder = FileChannel.open(root, StandardOpenOption.READ)) {
            folder.force(true);
        }
    }

    public <R> R lock(UUID operation, Locked<R> body) throws IOException {
        var name = operation + "." + suffix;
        var file = root.resolve(name + ".lock");
        int stripe = Math.floorMod(file.hashCode(), JVM_LOCKS.length);
        // 同じ JVM 内のロック待ちと、同一ホスト上の別プロセスのロックを揃える。
        synchronized (JVM_LOCKS[stripe]) {
            try (var lockFile = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var lock = lockFile.lock()) {
                return body.run();
            }
        }
    }

    private Path path(UUID operation) { return root.resolve(operation + "." + suffix + ".json"); }
}
