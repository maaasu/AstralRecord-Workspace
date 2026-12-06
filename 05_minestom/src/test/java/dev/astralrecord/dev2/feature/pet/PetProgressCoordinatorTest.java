package dev.astralrecord.dev2.feature.pet;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.PetProgressTransportFixture;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class PetProgressCoordinatorTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void confirmedFixtureWriteUsesOriginalOperationWhenItsResponseDisappears() throws Exception {
        var fixture = new PetProgressTransportFixture();
        var ledger = ledger("fresh");
        var service = coordinator(ledger, fixture);
        var pending = defeated(fixture);
        assertEquals(PetProgressCoordinator.Result.CONFIRMED, service.start(pending, () -> true));
        assertEquals(1, fixture.writes());
        assertTrue(ledger.pending().isEmpty());
    }

    @Test public void authorityLostBeforeSendingLeavesOnlyReadRecoveryAndNoResubmit() throws Exception {
        var fixture = new PetProgressTransportFixture();
        var ledger = ledger("revoke");
        var service = coordinator(ledger, fixture);
        var pending = defeated(fixture);
        assertEquals(PetProgressCoordinator.Result.INELIGIBLE, service.start(pending, () -> false));
        assertTrue(ledger.pending().isEmpty());
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(PetProgressCoordinator.Result.INELIGIBLE,
                service.start(pending, () -> checks.getAndIncrement() == 0));
        assertEquals(List.of(pending), ledger.pending());
        assertEquals(PetProgressCoordinator.Result.PENDING, service.start(pending, () -> true));
        assertEquals(List.of(pending), ledger.pending());
        assertEquals(0, fixture.writes());
    }

    private PetProgressLocalLedger ledger(String name) throws IOException {
        return new PetProgressLocalLedger(temporary.newFolder(name).toPath());
    }

    private PetProgressCoordinator coordinator(PetProgressLocalLedger ledger, PetProgressTransportFixture fixture)
            throws IOException {
        var api = fixture.connect(temporary.newFolder().toPath());
        return new PetProgressCoordinator(ledger, new PetProgressCoordinator.Transport() {
            @Override public JsonObject send(PetProgressJournal.Pending pending) throws IOException {
                return api.petRequest("POST", fixture.progressPath(), pending.payload());
            }

            @Override public JsonObject receipt(UUID account, UUID operation) throws IOException {
                try {
                    return api.petRequest("GET", "pet/accounts/" + account + "/operations/" + operation, null);
                } catch (AstralApi.RequestRejected missing) {
                    if (missing.status() == 404) return null;
                    throw missing;
                }
            }
        });
    }

    private static PetProgressJournal.Pending defeated(PetProgressTransportFixture fixture) {
        var journal = new PetProgressJournal(fixture.owner(), fixture.pet(), 17, 1d, false);
        journal.damage(0, true);
        return journal.snapshot(UUID.randomUUID());
    }
}
