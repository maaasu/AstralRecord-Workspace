package dev.astralrecord.dev2.feature.pet;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.shared.persistence.LocalOperationRecords;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Durable intents for the isolated test only; a recovered intent permits receipt reads, not replaying a write. */
final class PetProgressLocalLedger {
    private final LocalOperationRecords<PetProgressJournal.Pending> files;

    PetProgressLocalLedger(Path path) throws IOException {
        files = new LocalOperationRecords<>(path, PetProgressJournal.Pending.class, "petprogress");
    }

    boolean recordBeforeSubmit(PetProgressJournal.Pending pending) throws IOException {
        validate(pending, pending.operation());
        return files.lock(pending.operation(), () -> {
            var stored = files.read(pending.operation());
            if (stored != null) {
                if (!pending.equals(stored)) throw new IOException("ペットの保存操作がすでに使用されています");
                return false;
            }
            files.write(pending.operation(), pending);
            return true;
        });
    }

    List<PetProgressJournal.Pending> pending() throws IOException {
        var pending = new ArrayList<PetProgressJournal.Pending>();
        for (var id : files.operations()) {
            var row = files.lock(id, () -> files.read(id));
            if (row == null) continue;
            validate(row, id);
            pending.add(row);
        }
        return List.copyOf(pending);
    }

    boolean confirmOnly(PetProgressJournal.Pending pending, JsonObject receipt) throws IOException {
        validate(pending, pending.operation());
        return files.lock(pending.operation(), () -> {
            var current = files.read(pending.operation());
            if (!pending.equals(current)) return false;
            if (!matches(pending, receipt)) return false;
            return files.remove(pending.operation());
        });
    }

    private static boolean matches(PetProgressJournal.Pending pending, JsonObject receipt) {
        // Reuse the same validation used for a running client, including receipt owner, pet, version and state.
        var journal = new PetProgressJournal(pending.account(), pending.pet(), pending.version(), 1d, false);
        journal.damage(pending.health(), pending.dead());
        var staged = journal.snapshot(pending.operation());
        return pending.equals(staged) && journal.accept(pending.operation(), receipt);
    }

    private static void validate(PetProgressJournal.Pending row, UUID id) throws IOException {
        if (row.account() == null || row.pet() == null || !id.equals(row.operation()) || row.version() < 0
                || !Double.isFinite(row.health()) || row.health() < 0 || row.health() >= 1
                || row.dead() != (row.health() == 0))
            throw new IOException("ペットの保留記録が不正です");
    }
}
