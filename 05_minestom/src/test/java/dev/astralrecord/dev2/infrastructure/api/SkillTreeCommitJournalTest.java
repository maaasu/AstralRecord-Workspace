package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SkillTreeCommitJournalTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void pendingOperationPersistsAndCannotBeOverwrittenOrClearedByAnotherOperation() throws Exception {
        var root = folder.getRoot().toPath();
        var account = UUID.randomUUID();
        var first = new SkillTreeCommitJournal.Entry(1, account, UUID.randomUUID(), 2, 2);
        var second = new SkillTreeCommitJournal.Entry(1, account, UUID.randomUUID(), 3, 3);
        var journal = new SkillTreeCommitJournal(root);
        journal.writeNew(first);
        var reopened = new SkillTreeCommitJournal(root);
        assertEquals(first, reopened.read(account).orElseThrow());
        assertThrows(IOException.class, () -> reopened.writeNew(second));
        reopened.clear(second);
        assertEquals(first, reopened.read(account).orElseThrow());
        reopened.clear(first);
        assertTrue(journal.read(account).isEmpty());
    }

    @Test public void damagedRecordDoesNotBecomePermissionToPostAgain() throws Exception {
        var root = folder.getRoot().toPath();
        var account = UUID.randomUUID();
        var journal = new SkillTreeCommitJournal(root);
        var pending = new SkillTreeCommitJournal.Entry(1, account, UUID.randomUUID(), 2, 2);
        journal.writeNew(pending);
        var raw = root.resolve("data/pending-skill-tree").resolve(account + ".json");
        Files.writeString(raw, Files.readString(raw).replace("\"format\":1", "\"format\":2"));
        assertThrows(IOException.class, () -> journal.read(account));
        assertThrows(IOException.class, () -> journal.writeNew(pending));
        assertTrue(Files.exists(raw));
    }
}
