package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Initial send requires current captured authority; restart recovery may read a receipt only. */
final class PetProgressCoordinator {
    interface Transport {
        JsonObject send(PetProgressJournal.Pending pending) throws IOException;
        JsonObject receipt(UUID account, UUID operation) throws IOException;
    }

    enum Result { CONFIRMED, PENDING, INELIGIBLE }

    private final PetProgressLocalLedger ledger;
    private final Transport transport;

    PetProgressCoordinator(PetProgressLocalLedger ledger, Transport transport) {
        this.ledger = java.util.Objects.requireNonNull(ledger);
        this.transport = java.util.Objects.requireNonNull(transport);
    }

    Result start(PetProgressJournal.Pending pending, BooleanSupplier capturedSessionCurrent) throws IOException {
        if (!capturedSessionCurrent.getAsBoolean()) return Result.INELIGIBLE;
        if (!ledger.recordBeforeSubmit(pending)) return recover(pending);
        if (!capturedSessionCurrent.getAsBoolean()) return Result.INELIGIBLE;
        JsonObject reply;
        try {
            reply = transport.send(pending);
        } catch (IOException unavailable) {
            if (Thread.currentThread().isInterrupted()) throw unavailable;
            return recover(pending);
        }
        return ledger.confirmOnly(pending, reply) ? Result.CONFIRMED : Result.PENDING;
    }

    Result recover(PetProgressJournal.Pending pending) throws IOException {
        JsonObject reply = transport.receipt(pending.account(), pending.operation());
        return ledger.confirmOnly(pending, reply) ? Result.CONFIRMED : Result.PENDING;
    }
}
