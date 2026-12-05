package dev.astralrecord.dev2.core;

import com.google.gson.Gson;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** 受領が確定するまで討伐と踏破の内容を所有者・アカウント別に保存する。 */
final class ChallengeJournal {
    enum Stage { FULL, SPLIT, ITEMS }

    record Event(UUID operation, UUID owner, UUID account, long createdAt, String subject, String category,
                 long experience, List<Reward> drops, long gold, Stage stage) {
        Event {
            drops = List.copyOf(drops);
            if (stage == null) stage = Stage.FULL;
        }

        Event(UUID operation, UUID owner, UUID account, long createdAt, String subject, String category,
              long experience, List<Reward> drops, long gold) {
            this(operation, owner, account, createdAt, subject, category, experience, drops, gold, Stage.FULL);
        }

        Event withStage(Stage stage) {
            return new Event(operation, owner, account, createdAt, subject, category, experience, drops, gold, stage);
        }
    }

    record Pending(List<Event> events, boolean retryRead) {}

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
        write(file, event, StandardCopyOption.ATOMIC_MOVE);
    }

    synchronized Event advance(Event event, Stage stage) throws IOException {
        Path file = file(event.owner(), event.account(), event.operation());
        String content;
        try {
            content = Files.readString(file);
        } catch (NoSuchFileException missing) {
            return event;
        }
        Event current = GSON.fromJson(content, Event.class);
        String reason = invalidReason(current, event.owner(), event.account(), file);
        if (reason != null) throw new IOException("挑戦の保留記録の段階を更新できません　" + file + "　理由: " + reason);
        if (stage.ordinal() != current.stage().ordinal() + 1) return current;
        Event updated = current.withStage(stage);
        write(file, updated, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        return updated;
    }

    private void write(Path file, Event event, StandardCopyOption... options) throws IOException {
        Path draft = Files.createTempFile(file.getParent(), "event-", ".tmp");
        try {
            var data = ByteBuffer.wrap(GSON.toJson(event).getBytes(StandardCharsets.UTF_8));
            try (var writer = FileChannel.open(draft, StandardOpenOption.WRITE)) {
                while (data.hasRemaining()) writer.write(data);
                writer.force(true);
            }
            Files.move(draft, file, options);
        } finally {
            Files.deleteIfExists(draft);
        }
    }

    List<Event> pending(UUID owner, UUID account) throws IOException {
        return scanPending(owner, account).events();
    }

    synchronized Pending scanPending(UUID owner, UUID account) throws IOException {
        var folder = accountFolder(owner, account);
        if (Files.notExists(folder)) return new Pending(List.of(), false);
        try (var paths = Files.list(folder)) {
            var files = paths.filter(path -> path.getFileName().toString().endsWith(".json")).toList();
            var events = new ArrayList<Event>(files.size());
            boolean retryRead = false;
            for (Path file : files) {
                String content;
                try {
                    content = Files.readString(file);
                } catch (IOException unavailable) {
                    System.err.println("挑戦の保留記録を読み込めないため後で再試行します　" + file);
                    retryRead = true;
                    continue;
                }
                Event event;
                try {
                    event = GSON.fromJson(content, Event.class);
                } catch (RuntimeException malformed) {
                    quarantine(file, "JSONを解析できません");
                    continue;
                }
                String reason = invalidReason(event, owner, account, file);
                if (reason != null) {
                    quarantine(file, reason);
                    continue;
                }
                events.add(event);
            }
            events.sort(Comparator.comparingLong(Event::createdAt).thenComparing(Event::operation));
            return new Pending(List.copyOf(events), retryRead);
        } catch (UncheckedIOException unavailable) {
            throw unavailable.getCause();
        }
    }

    private String invalidReason(Event event, UUID owner, UUID account, Path file) {
        if (event == null) return "記録が空です";
        if (event.operation() == null) return "操作IDがありません";
        if (!owner.equals(event.owner()) || !account.equals(event.account())) return "所有者またはアカウントが一致しません";
        if (!file.getFileName().toString().equals(event.operation() + ".json")) return "ファイル名が操作IDと一致しません";
        return null;
    }

    private void quarantine(Path file, String reason) {
        String name = file.getFileName() + ".corrupt-" + System.currentTimeMillis();
        int suffix = 0;
        while (true) {
            Path target = file.resolveSibling(suffix == 0 ? name : name + "-" + suffix);
            try {
                Files.move(file, target);
                System.err.println("挑戦の保留記録が壊れているため退避しました　" + file + " -> " + target + "　理由: " + reason);
                return;
            } catch (FileAlreadyExistsException collision) {
                suffix++;
            } catch (IOException failure) {
                System.err.println("壊れた挑戦の保留記録を退避できません　" + file + "　理由: " + failure.getMessage());
                return;
            }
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
