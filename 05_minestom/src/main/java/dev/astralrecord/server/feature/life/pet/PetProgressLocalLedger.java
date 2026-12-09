package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonObject;
import dev.astralrecord.server.shared.persistence.OperationRecords;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Durable intents for the isolated test only; a recovered intent permits receipt reads, not replaying a write. */
final class PetProgressLocalLedger {
    private final OperationRecords<PetProgressJournal.Pending> records = new OperationRecords<>();

    boolean recordBeforeSubmit(PetProgressJournal.Pending pending) throws IOException {
        validate(pending, pending.operation());
        return records.lock(() -> {
            var stored = records.read(pending.operation());
            if (stored != null) {
                if (!pending.equals(stored)) throw new IOException("ペットの保存操作がすでに使用されています");
                return false;
            }
            records.write(pending.operation(), pending);
            return true;
        });
    }

    List<PetProgressJournal.Pending> pending() throws IOException {
        var pending = new ArrayList<PetProgressJournal.Pending>();
        for (var id : records.operations()) {
            var row = records.lock(() -> records.read(id));
            if (row == null) continue;
            validate(row, id);
            pending.add(row);
        }
        return List.copyOf(pending);
    }

    boolean confirmOnly(PetProgressJournal.Pending pending, JsonObject receipt) throws IOException {
        validate(pending, pending.operation());
        return records.lock(() -> {
            var current = records.read(pending.operation());
            if (!pending.equals(current)) return false;
            if (!matches(pending, receipt)) return false;
            return records.remove(pending.operation());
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
