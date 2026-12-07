package dev.astralrecord.dev2.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;

/** 秘密値・決済内容は記録しない。確定応答が失われても操作UUIDを再利用する。 */
final class WebPaidPurchaseJournal {
    private final Path directory;

    WebPaidPurchaseJournal(Path serverRoot) throws IOException {
        directory = serverRoot.resolve("data").resolve("pending-web-astrald-purchases");
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Web購入の復旧ディレクトリが不正です");
    }

    synchronized List<WebPaidPurchasePoller.Pending> pending() throws IOException {
        try (var paths = Files.list(directory)) {
            var markers = paths.filter(p -> p.getFileName().toString().endsWith(".pending")).sorted().limit(4097).toList();
            if (markers.size() > 4096) throw new IOException("Web購入の復旧件数が上限を超えています");
            var result = new java.util.ArrayList<WebPaidPurchasePoller.Pending>();
            for (Path marker : markers) {
                String name = marker.getFileName().toString();
                result.add(new WebPaidPurchasePoller.Pending(read(marker), id(name.substring(0, name.length() - 8))));
            }
            return List.copyOf(result);
        }
    }

    synchronized boolean begin(WebPaidPurchasePoller.Pending operation) throws IOException {
        Path marker = marker(operation.account());
        if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) {
            if (!operation.operation().equals(read(marker))) throw new IOException("別のWeb購入の照合が残っています");
            return false;
        }
        if (operation.operation().equals(new UUID(0L, 0L))) throw new IOException("Web購入の操作IDが不正です");
        Path temp = Files.createTempFile(directory, ".writing-", ".tmp");
        try {
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                var bytes = ByteBuffer.wrap(operation.operation().toString().getBytes(StandardCharsets.US_ASCII));
                while (bytes.hasRemaining()) channel.write(bytes);
                channel.force(true);
            }
            // 同じプロセスからのみ使用し、部分的に書いたマーカーは公開しない。
            Files.move(temp, marker, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    synchronized void finish(WebPaidPurchasePoller.Pending operation) throws IOException {
        Path marker = marker(operation.account());
        if (!operation.operation().equals(read(marker))) throw new IOException("Web購入の照合IDが一致しません");
        Files.delete(marker);
    }

    private Path marker(UUID account) { return directory.resolve(account + ".pending"); }
    private static UUID read(Path marker) throws IOException {
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) || Files.size(marker) != 36)
            throw new IOException("Web購入の復旧マーカーが不正です");
        return id(Files.readString(marker, StandardCharsets.US_ASCII));
    }
    private static UUID id(String raw) throws IOException {
        try {
            UUID parsed = UUID.fromString(raw);
            if (!parsed.toString().equals(raw) || parsed.equals(new UUID(0L, 0L))) throw new IllegalArgumentException();
            return parsed;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Web購入の復旧UUIDが不正です");
        }
    }
}
