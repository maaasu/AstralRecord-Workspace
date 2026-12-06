package dev.astralrecord.dev2.feature.fishing.service;

import static org.junit.Assert.*;
import static dev.astralrecord.dev2.feature.fishing.service.FishingSettlement.State.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class FishingRecoveryBatchTest {
    @Rule public final TemporaryFolder files = new TemporaryFolder();

    @Test public void anUnavailableReceiptDoesNotStarveOtherAccountsOrUnlockTheWrongBag() throws Exception {
        var original = new FishingFileJournal(files.getRoot().toPath());
        var alice = UUID.randomUUID();
        var bob = UUID.randomUUID();
        var first = pending(original, 1, alice);
        var second = pending(original, 2, bob);
        var third = pending(original, 3, alice);
        var queries = new ArrayList<UUID>();

        var restarted = new FishingFileJournal(files.getRoot().toPath());
        var batch = new FishingRecoveryBatch(restarted, new FishingSettlement.Transport() {
            @Override public FishingSettlement.Reply submit(FishingSettlement.Intent intent) {
                throw new AssertionError("recovery may not submit");
            }
            @Override public FishingReceipt find(FishingSettlement.Intent intent) throws IOException {
                queries.add(intent.operation());
                if (intent.equals(first)) throw new IOException("fixture unavailable");
                return new FishingReceipt(intent.operation(), Map.of(intent.item(), 1L), Map.of(), 2, true);
            }
        });
        assertTrue(batch.pendingFor(alice));
        assertTrue(batch.pendingFor(bob));
        assertFalse(batch.pendingFor(UUID.randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> batch.check(33));
        var firstPass = batch.check(1);
        assertEquals(1, firstPass.examined());
        assertEquals(1, firstPass.unavailable());
        assertEquals(3, firstPass.remaining());

        var otherPass = batch.check(2);
        assertEquals(List.of(second, third), otherPass.confirmed().stream().map(FishingSettlement.Entry::intent).toList());
        assertEquals(1, otherPass.remaining());
        assertEquals(List.of(first.operation(), second.operation(), third.operation()), queries);
        assertFalse(batch.pendingFor(bob));
        assertTrue(batch.pendingFor(alice));
        assertEquals(List.of(first), restarted.pendingIntents());
    }

    private static FishingSettlement.Intent pending(FishingFileJournal journal, long id, UUID account) throws IOException {
        var intent = new FishingSettlement.Intent(new UUID(0, id), account, UUID.randomUUID(), "10a00097", 1);
        assertTrue(journal.replace(journal.findOrCreate(intent), new FishingSettlement.Entry(intent, PENDING, null)));
        return intent;
    }
}
