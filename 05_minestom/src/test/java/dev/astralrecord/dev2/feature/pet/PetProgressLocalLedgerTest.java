package dev.astralrecord.dev2.feature.pet;

import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.PetProgressTransportFixture;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class PetProgressLocalLedgerTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void readsOnlyOnRestartWithSavedReceiptOrGenuinelyUnknownOutcome() throws Exception {
        var folder = temporary.newFolder("ledger").toPath();
        var transport = new PetProgressTransportFixture();
        var api = transport.connect(temporary.newFolder("synthetic").toPath());
        var journal = new PetProgressJournal(transport.owner(), transport.pet(), 17, 1d, false);
        journal.damage(0, true);
        var pending = journal.snapshot(UUID.randomUUID());
        var before = new PetProgressLocalLedger(folder);
        before.recordBeforeSubmit(pending);

        var restarted = new PetProgressLocalLedger(folder);
        assertEquals(List.of(pending), restarted.pending());
        try {
            api.petRequest("GET", transport.accountPath() + "/operations/" + pending.operation(), null);
            fail("the server has no receipt yet");
        } catch (AstralApi.RequestRejected missing) {
            assertEquals(404, missing.status());
        }
        assertFalse(restarted.confirmOnly(pending, null));
        assertEquals(List.of(pending), restarted.pending());
        assertEquals(0, transport.writes());

        try {
            api.petRequest("POST", transport.progressPath(), pending.payload());
            fail("fixture loses this response after commit");
        } catch (IOException expected) {
            assertEquals(1, transport.writes());
        }
        var after = new PetProgressLocalLedger(folder);
        var completed = api.petRequest("GET", transport.accountPath() + "/operations/" + pending.operation(), null);
        assertTrue(after.confirmOnly(pending, completed));
        assertTrue(new PetProgressLocalLedger(folder).pending().isEmpty());
        assertEquals(1, transport.writes());
    }
}
