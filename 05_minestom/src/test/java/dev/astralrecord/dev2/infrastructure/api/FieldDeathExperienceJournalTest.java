package dev.astralrecord.dev2.infrastructure.api;

import dev.astralrecord.dev2.infrastructure.api.FieldDeathExperienceJournal.Pending;
import dev.astralrecord.dev2.infrastructure.api.FieldDeathExperienceJournal.Recovery;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class FieldDeathExperienceJournalTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void restartKeepsAnUnknownDeathReservedUntilItsExactReceiptAppears() throws Exception {
        var root = folder.getRoot().toPath();
        var account = UUID.randomUUID();
        var pending = new Pending(1, account, UUID.randomUUID(), 7, 8);
        new FieldDeathExperienceJournal(root).reserve(pending);

        var recovered = new FieldDeathExperienceJournal(root);
        var later = new Pending(1, account, UUID.randomUUID(), 8, 9);
        assertThrows(IOException.class, () -> recovered.reserve(later));
        assertEquals(Recovery.UNCONFIRMED, recovered.recover(account, (who, operation, version, revision) -> {
            assertEquals(account, who);
            assertEquals(pending.operation(), operation);
            assertEquals(7, version);
            assertEquals(8, revision);
            return false;
        }));
        assertThrows(IOException.class, () -> recovered.recover(account, (who, operation, version, revision) -> {
            throw new IOException("fake invalid receipt");
        }));
        assertEquals(pending, recovered.read(account).orElseThrow());
        assertEquals(Recovery.CONFIRMED, recovered.recover(account,
                (who, operation, version, revision) -> pending.operation().equals(operation)));
        assertEquals(Recovery.EMPTY, recovered.recover(account, (who, operation, version, revision) -> {
            fail("Must not look up a receipt without an operation");
            return false;
        }));

        recovered.reserve(later);
        recovered.release(pending);
        assertEquals(later, recovered.read(account).orElseThrow());
    }

    @Test public void rejectsTamperingAndNeverReadsAnotherAccountsOperation() throws Exception {
        var root = folder.getRoot().toPath();
        var account = UUID.randomUUID();
        var other = UUID.randomUUID();
        var journal = new FieldDeathExperienceJournal(root);
        journal.reserve(new Pending(1, account, UUID.randomUUID(), 7, 8));
        assertTrue(journal.read(other).isEmpty());

        var dir = root.resolve("data").resolve("pending-field-death-experience");
        var stored = dir.resolve(account + ".json");
        Files.copy(stored, dir.resolve(other + ".json"));
        assertThrows(IOException.class, () -> journal.read(other));
        Files.writeString(stored, Files.readString(stored).replace("\"expectedVersion\":7", "\"expectedVersion\":6"));
        assertThrows(IOException.class, () -> journal.read(account));
        assertThrows(IOException.class, () -> journal.reserve(new Pending(1, account, UUID.randomUUID(), 8, 9)));
    }
}
