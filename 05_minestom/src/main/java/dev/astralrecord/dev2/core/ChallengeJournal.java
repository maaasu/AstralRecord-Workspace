package dev.astralrecord.dev2.core;

import com.google.gson.Gson;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** 受領が確定するまで討伐と踏破の内容を所有者・アカウント別に保存する。 */
final class ChallengeJournal {
    record Event(UUID operation, UUID owner, UUID account, long createdAt, String subject, String category,
                 long experience, List<Reward> drops, long gold) {
        Event {
            drops = List.copyOf(drops);
        }
    }

    private static final Gson GSON = new Gson();
    private final Path directory;

    ChallengeJournal(Path root) {
        directory = root.resolve("data").resolve("challenge-progress");
    }

    /** 同じ操作IDでは最初に記録した抽選結果を保持する。 */
    synchronized void append(Event event) throws IOException {
        Path file = file(event.owner(), event.account(), event.operation());
        Files.createDirectories(file.getParent());
        if (Files.exists(file)) return;
        Path draft = Files.createTempFile(file.getParent(), "event-", ".tmp");
        try {
            var data = ByteBuffer.wrap(GSON.toJson(event).getBytes(StandardCharsets.UTF_8));
            try (var writer = FileChannel.open(draft, StandardOpenOption.WRITE)) {
                while (data.hasRemaining()) writer.write(data);
                writer.force(true);
            }
            Files.move(draft, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(draft);
        }
    }

    synchronized List<Event> pending(UUID owner, UUID account) throws IOException {
        var folder = accountFolder(owner, account);
        if (Files.notExists(folder)) return List.of();
        try (var paths = Files.list(folder)) {
            var files = paths.filter(path -> path.getFileName().toString().endsWith(".json")).toList();
            var events = new java.util.ArrayList<Event>(files.size());
            for (Path file : files) {
                Event event;
                try {
                    event = GSON.fromJson(Files.readString(file), Event.class);
                } catch (RuntimeException malformed) {
                    throw new IOException("挑戦の保留記録を読み込めません", malformed);
                }
                if (event == null || !owner.equals(event.owner()) || !account.equals(event.account())
                        || event.operation() == null || !file.equals(file(owner, account, event.operation())))
                    throw new IOException("挑戦の保留記録の所有者が一致しません");
                events.add(event);
            }
            events.sort(Comparator.comparingLong(Event::createdAt).thenComparing(Event::operation));
            return List.copyOf(events);
        }
    }

    synchronized void acknowledge(Event event) throws IOException {
        Files.deleteIfExists(file(event.owner(), event.account(), event.operation()));
    }

    private Path file(UUID owner, UUID account, UUID operation) {
        return accountFolder(owner, account).resolve(operation + ".json");
    }

    private Path accountFolder(UUID owner, UUID account) {
        return directory.resolve(owner.toString()).resolve(account.toString());
    }
}
