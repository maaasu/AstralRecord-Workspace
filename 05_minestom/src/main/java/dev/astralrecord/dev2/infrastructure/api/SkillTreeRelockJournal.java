package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** 解除の応答が不明なら同じ操作IDの照会だけを行う。参加トークンも再送本文も書かない。 */
final class SkillTreeRelockJournal {
    private record Entry(int format, SkillTreeRelockReceipt receipt) {
        Entry {
            if (format != 1) throw new IllegalArgumentException("invalid relock receipt format");
            Objects.requireNonNull(receipt);
        }
    }

    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private final Path directory;

    SkillTreeRelockJournal(Path root) {
        directory = root.resolve("data").resolve("pending-skill-tree-relock");
    }

    Optional<SkillTreeRelockReceipt> read(UUID account) throws IOException {
        var body = SkillTreeCommitJournal.readVerified(file(account),65_536);
        if (body.isEmpty()) return Optional.empty();
        try {
            var entry = JSON.fromJson(body.get(),Entry.class);
            if (!account.equals(entry.receipt().account())) throw new IOException("解除の保留記録の対象が不正です");
            return Optional.of(entry.receipt());
        } catch (RuntimeException malformed) {
            throw new IOException("解除の保留記録が不正です", malformed);
        }
    }

    synchronized void writeNew(SkillTreeRelockReceipt receipt) throws IOException {
        if (read(receipt.account()).isPresent()) throw new IOException("前の解除の保存確認が残っています");
        SkillTreeCommitJournal.writeVerified(file(receipt.account()),JSON.toJsonTree(new Entry(1,receipt)).getAsJsonObject());
    }

    synchronized void clear(SkillTreeRelockReceipt receipt) throws IOException {
        if (read(receipt.account()).filter(receipt::equals).isPresent()) Files.deleteIfExists(file(receipt.account()));
    }

    private Path file(UUID account) { return directory.resolve(account + ".json"); }
}
