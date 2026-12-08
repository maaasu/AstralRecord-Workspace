package dev.astralrecord.dev2.feature.pet;

import org.junit.Test;
import java.util.UUID;
import static org.junit.Assert.*;

public final class PetProgressJournalTest {
    @org.junit.Rule public final org.junit.rules.TemporaryFolder root = new org.junit.rules.TemporaryFolder();

    @Test public void retriesSameBodyAndQueuesLaterDefeatBehindConfirmedWound() {
        var account = UUID.randomUUID();
        var pet = UUID.randomUUID();
        var operation = UUID.randomUUID();
        var next = UUID.randomUUID();
        var journal = new PetProgressJournal(account, pet, 17, 1, false);
        assertNull(journal.snapshot(operation));
        journal.damage(.5, false);
        var wound = journal.snapshot(operation);
        assertEquals(.5, wound.payload().get("healthRatio").getAsDouble(), 0);
        assertFalse(wound.payload().get("isDead").getAsBoolean());
        journal.damage(0, true);
        assertSame(wound, journal.snapshot(next));
        assertEquals(operation.toString(), journal.snapshot(next).payload().get("operationId").getAsString());
        assertFalse(journal.accept(operation, account, pet, 18, 0, true));
        assertTrue(journal.accept(operation, account, pet, 18, .5, false));
        var defeat = journal.snapshot(next);
        assertEquals(18, defeat.version());
        assertTrue(defeat.dead());
        assertEquals(0, defeat.payload().get("healthRatio").getAsDouble(), 0);
        assertFalse(journal.accept(operation, account, pet, 19, 0, true));
        assertTrue(journal.accept(next, account, pet, 19, 0, true));
        assertNull(journal.snapshot(UUID.randomUUID()));
    }

    @Test public void lostReplyRecoversThroughExistingPetApiAndReloadSeesDefeatedPet() throws Exception {
        var transport = new dev.astralrecord.dev2.infrastructure.api.PetProgressTransportFixture();
        var api = transport.connect(root.getRoot().toPath());
        var journal = new PetProgressJournal(transport.owner(), transport.pet(), 17, 1, false);
        var operation = UUID.randomUUID();
        journal.damage(0, true);
        var pending = journal.snapshot(operation);
        try {
            api.petRequest("POST", transport.progressPath(), pending.payload());
            fail("reply should be lost after the write");
        } catch (java.io.IOException expected) {
            assertSame(pending, journal.snapshot(UUID.randomUUID()));
        }
        var receipt = api.petRequest("GET", transport.accountPath() + "/operations/" + operation, null);
        assertTrue(journal.accept(operation, receipt));
        assertNull(journal.snapshot(UUID.randomUUID()));
        assertEquals(1, transport.writes());
        var master = PetData.Master.parse(new com.google.gson.JsonObject());
        var loaded = PetData.Account.parse(master, transport.owner(), api.petRequest("GET", transport.accountPath(), null));
        assertEquals(18, loaded.selected().version());
        assertTrue(loaded.selected().dead());
        assertEquals(0, loaded.selected().health(), 0);
    }

    @Test public void rejectsWrongOwnerStaleReceiptOrAttemptedLocalResurrection() {
        var owner = UUID.randomUUID();
        var pet = UUID.randomUUID();
        var op = UUID.randomUUID();
        var journal = new PetProgressJournal(owner, pet, 9, .75, false);
        journal.damage(0, true);
        journal.damage(.99, false);
        var frozen = journal.snapshot(op);
        assertFalse(journal.accept(op, UUID.randomUUID(), pet, 10, 0, true));
        assertFalse(journal.accept(op, owner, UUID.randomUUID(), 10, 0, true));
        assertFalse(journal.accept(op, owner, pet, 9, 0, true));
        assertSame(frozen, journal.snapshot(UUID.randomUUID()));
        assertTrue(frozen.dead());
    }
}
