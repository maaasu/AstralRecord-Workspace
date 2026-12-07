package dev.astralrecord.dev2.core;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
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
import java.util.Set;
import java.util.UUID;

/** 受領が確定するまで討伐と踏破の内容を所有者・アカウント別に保存する。 */
final class ChallengeJournal {
    enum Stage { FULL, SPLIT, ITEMS }

    record Event(UUID operation, UUID owner, UUID account, long createdAt, String subject, String category,
                 long experience, List<Reward> drops, long gold, boolean morgrasScripture, Stage stage) {
        Event {
            drops = List.copyOf(drops);
            if (stage == null) stage = Stage.FULL;
        }

        Event(UUID operation, UUID owner, UUID account, long createdAt, String subject, String category,
              long experience, List<Reward> drops, long gold) {
            this(operation, owner, account, createdAt, subject, category, experience, drops, gold, false, Stage.FULL);
        }

        Event withStage(Stage stage) {
            return new Event(operation, owner, account, createdAt, subject, category, experience, drops, gold, morgrasScripture, stage);
        }
    }

    record Pending(List<Event> events, boolean retryRead) {}

    private static final class InvalidEntry extends IOException {
        InvalidEntry(String reason) {
            super(reason);
        }

        InvalidEntry(String reason, Throwable cause) {
            super(reason, cause);
        }
    }

    private static final Gson GSON = new Gson();
    private static final String JSON_EXTENSION = ".json";
    private static final String SPLIT_EXTENSION = ".split";
    private final Path directory;

    ChallengeJournal(Path root) {
        directory = root.resolve("data").resolve("challenge-progress");
    }

    /** 同じ操作IDでは最初に記録した抽選結果を保持する。 */
    synchronized void append(Event event) throws IOException {
        Path full = fullPath(event);
        Path split = splitPath(full);
        Files.createDirectories(full.getParent());
        if (Files.exists(full) || Files.exists(split)) return;
        write(event.stage() == Stage.FULL ? full : split, event, StandardCopyOption.ATOMIC_MOVE);
    }

    synchronized Event advance(Event event, Stage stage) throws IOException {
        Path full = fullPath(event);
        Path split = splitPath(full);
        Path currentFile = split;
        Event current;
        try {
            current = readEvent(split, event.owner(), event.account());
        } catch (NoSuchFileException missingSplit) {
            currentFile = full;
            try {
                current = readEvent(full, event.owner(), event.account());
            } catch (NoSuchFileException missingFull) {
                return event;
            }
        }

        boolean advances = stage.ordinal() == current.stage().ordinal() + 1;
        if (currentFile.equals(full) && (current.stage() != Stage.FULL || advances)) {
            // 段階を書き換える前に旧版の走査対象から外す。改名直後の内容は SPLIT として読める。
            Files.move(full, split, StandardCopyOption.ATOMIC_MOVE);
        }
        if (!advances) return current;
        Event updated = current.withStage(stage);
        write(split, updated, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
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
            var files = paths.filter(path -> isSplit(path) || path.getFileName().toString().endsWith(JSON_EXTENSION))
                    .sorted().toList();
            var listed = Set.copyOf(files);
            var events = new ArrayList<Event>(files.size());
            boolean retryRead = false;
            for (Path file : files) {
                boolean split = isSplit(file);
                if (!split && listed.contains(splitPath(file))) {
                    quarantine(file, "分割済みの記録と重複しています");
                    continue;
                }
                try {
                    Event event = readEvent(file, owner, account);
                    if (!split && event.stage() != Stage.FULL) {
                        Files.move(file, splitPath(file), StandardCopyOption.ATOMIC_MOVE);
                    }
                    events.add(event);
                } catch (InvalidEntry malformed) {
                    quarantine(file, malformed.getMessage());
                } catch (IOException unavailable) {
                    System.err.println("挑戦の保留記録を読み込めないため後で再試行します　" + file);
                    retryRead = true;
                }
            }
            events.sort(Comparator.comparingLong(Event::createdAt).thenComparing(Event::operation));
            return new Pending(List.copyOf(events), retryRead);
        } catch (UncheckedIOException unavailable) {
            throw unavailable.getCause();
        }
    }

    private static Event readEvent(Path file, UUID owner, UUID account) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        String content;
        try {
            content = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException malformed) {
            throw new InvalidEntry("UTF-8として読めません", malformed);
        }

        JsonObject json;
        try {
            var parsed = JsonParser.parseString(content);
            if (!parsed.isJsonObject()) throw new InvalidEntry("JSONを解析できません");
            json = parsed.getAsJsonObject();
        } catch (RuntimeException malformed) {
            throw new InvalidEntry("JSONを解析できません", malformed);
        }
        var scripture = json.get("morgrasScripture");
        if (scripture != null && (!scripture.isJsonPrimitive() || !scripture.getAsJsonPrimitive().isBoolean()))
            throw new InvalidEntry("ネクサスの聖典の抽選結果が不正です");
        boolean split = isSplit(file);
        json.addProperty("stage", readStage(json, split).name());

        Event event;
        try {
            // drops の欠落や null 要素は Event の構築時に検出される。
            event = GSON.fromJson(json, Event.class);
        } catch (RuntimeException malformed) {
            throw new InvalidEntry("JSONを解析できません", malformed);
        }
        String reason = invalidReason(event, owner, account, file, split ? SPLIT_EXTENSION : JSON_EXTENSION);
        if (reason != null) throw new InvalidEntry(reason);
        return event;
    }

    private static Stage readStage(JsonObject json, boolean split) throws InvalidEntry {
        var value = json.get("stage");
        Stage initial = split ? Stage.SPLIT : Stage.FULL;
        if (value == null) return initial;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new InvalidEntry("段階が不正です");
        return switch (value.getAsString()) {
            case "FULL" -> initial;
            case "SPLIT" -> Stage.SPLIT;
            case "ITEMS" -> Stage.ITEMS;
            default -> throw new InvalidEntry("段階が不正です");
        };
    }

    private static String invalidReason(Event event, UUID owner, UUID account, Path file, String extension) {
        if (event == null) return "記録が空です";
        if (event.operation() == null) return "操作IDがありません";
        if (!owner.equals(event.owner()) || !account.equals(event.account())) return "所有者またはアカウントが一致しません";
        if (!file.getFileName().toString().equals(event.operation() + extension)) return "ファイル名が操作IDと一致しません";
        if (event.subject() == null || event.subject().isBlank() || event.subject().length() > 100) return "討伐または踏破の対象が不正です";
        if (event.category() != null && !"ENEMY".equals(event.category()) && !"BOSS".equals(event.category())) return "分類が不正です";
        if (event.morgrasScripture() && (!MorgrasScriptureDrop.isEligibleDefeat(event.subject(), event.category())
                || event.stage() != Stage.FULL || event.experience() != 0 || event.gold() != 0 || !event.drops().isEmpty()))
            return "ネクサスの聖典の専用記録が不正です";
        if (event.experience() < 0 || event.gold() < 0) return "経験値またはゴールドが不正です";
        for (Reward drop : event.drops()) {
            if (drop.itemId() == null || drop.itemId().isBlank() || drop.amount() <= 0) return "ドロップのアイテムIDまたは数量が不正です";
        }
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
        Path full = fullPath(event);
        Files.deleteIfExists(full);
        Files.deleteIfExists(splitPath(full));
    }

    private Path fullPath(Event event) {
        return accountFolder(event.owner(), event.account()).resolve(event.operation() + JSON_EXTENSION);
    }

    private static Path splitPath(Path full) {
        String name = full.getFileName().toString();
        return full.resolveSibling(name.substring(0, name.length() - JSON_EXTENSION.length()) + SPLIT_EXTENSION);
    }

    private static boolean isSplit(Path file) {
        return file.getFileName().toString().endsWith(SPLIT_EXTENSION);
    }

    private Path accountFolder(UUID owner, UUID account) {
        return directory.resolve(owner.toString()).resolve(account.toString());
    }
}
