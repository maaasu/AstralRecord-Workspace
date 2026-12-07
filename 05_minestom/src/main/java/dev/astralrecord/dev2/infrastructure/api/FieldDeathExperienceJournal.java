package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

/** 再起動後は元の保存結果を照会するだけ。プレイヤー状態・再送本文・リーストークンは持たない。 */
final class FieldDeathExperienceJournal {
    record Pending(int format, UUID account, UUID operation, int expectedVersion, long revision) {
        Pending {
            if (format != 1 || account == null || account.equals(new UUID(0L, 0L))
                    || operation == null || operation.equals(new UUID(0L, 0L))
                    || expectedVersion < 1 || expectedVersion == Integer.MAX_VALUE
                    || revision != (long) expectedVersion + 1L)
                throw new IllegalArgumentException("invalid field death receipt key");
        }
    }

    enum Recovery { EMPTY, UNCONFIRMED, CONFIRMED }

    @FunctionalInterface
    interface Finder {
        boolean confirmed(UUID account, UUID operation, int expectedVersion, long revision) throws IOException;
    }

    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final Object FILE_UPDATE = new Object();
    private final Path directory;

    FieldDeathExperienceJournal(Path root) {
        directory = root.resolve("data").resolve("pending-field-death-experience");
    }

    Optional<Pending> read(UUID account) throws IOException {
        try {
            var body = SkillTreeCommitJournal.readVerified(path(account), 4_096);
            if (body.isEmpty()) return Optional.empty();
            var pending = JSON.fromJson(body.get(), Pending.class);
            if (!account.equals(pending.account())) throw new IOException("死亡時の経験値保留記録の対象が不正です");
            return Optional.of(pending);
        } catch (RuntimeException invalid) {
            throw new IOException("死亡時の経験値保留記録を読み込めません", invalid);
        }
    }

    void reserve(Pending pending) throws IOException {
        synchronized (FILE_UPDATE) {
            if (read(pending.account()).isPresent()) throw new IOException("前の死亡時の経験値保存確認が残っています");
            SkillTreeCommitJournal.writeVerified(path(pending.account()), JSON.toJsonTree(pending).getAsJsonObject());
        }
    }

    Recovery recover(UUID account, Finder finder) throws IOException {
        var found = read(account);
        if (found.isEmpty()) return Recovery.EMPTY;
        var pending = found.orElseThrow();
        if (!finder.confirmed(account, pending.operation(), pending.expectedVersion(), pending.revision()))
            return Recovery.UNCONFIRMED;
        release(pending);
        return Recovery.CONFIRMED;
    }

    void release(Pending pending) throws IOException {
        synchronized (FILE_UPDATE) {
            if (read(pending.account()).filter(pending::equals).isPresent())
                Files.deleteIfExists(path(pending.account()));
        }
    }

    private Path path(UUID account) { return directory.resolve(account + ".json"); }
}
