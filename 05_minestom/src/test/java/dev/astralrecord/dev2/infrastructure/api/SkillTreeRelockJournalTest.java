package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SkillTreeRelockJournalTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void rereadsOnlyReceiptIdentityAndNeverOverwritesAnUnresolvedRelock() throws Exception {
        var root = folder.getRoot().toPath();
        var account = UUID.randomUUID();
        var expected = new SkillTreeRelockReceipt(account,UUID.randomUUID(),2,2,Set.of(UUID.randomUUID()),
                Map.of(UUID.randomUUID(),false,UUID.randomUUID(),true));
        var writer = new SkillTreeRelockJournal(root);
        writer.writeNew(expected);
        var next = new SkillTreeRelockJournal(root);
        var path = root.resolve("data/pending-skill-tree-relock/" + account + ".json");
        String body = Files.readString(path);
        assertFalse(body.contains("accountLeaseToken"));
        assertFalse(body.contains("unlockedNodes"));
        assertEquals(expected,next.read(account).orElseThrow());
        var different = new SkillTreeRelockReceipt(account,UUID.randomUUID(),3,3,Set.of(),Map.of());
        assertThrows(IOException.class, () -> next.writeNew(different));
        next.clear(different);
        assertEquals(expected,next.read(account).orElseThrow());
        Files.writeString(path,body.replace(expected.operation().toString(),different.operation().toString()));
        assertThrows(IOException.class, () -> next.read(account));
    }
}
