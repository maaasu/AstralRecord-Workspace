package dev.astralrecord.dev2.feature.pet;

import dev.astralrecord.dev2.shared.persistence.LocalOperationRecords;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** A synthetic pet EXP writer. Recovered requests consult a receipt, never resend a mutation. */
final class PetGatheringSettlement {
    enum Result { CONFIRMED, PENDING, INELIGIBLE }
    record Receipt(UUID operation, UUID account, UUID pet, long version, double health) {}
    interface Backend {
        Receipt submit(PetGatheringExperience.Candidate frozen) throws IOException;
        Receipt receipt(UUID account, UUID operation) throws IOException;
    }
    private record State(PetGatheringExperience.Candidate candidate, boolean confirmed) {}
    private final LocalOperationRecords<State> files;
    private final Backend backend;

    PetGatheringSettlement(Path folder, Backend backend) throws IOException {
        files = new LocalOperationRecords<>(folder, State.class, "petgather");
        this.backend = backend;
    }

    Result begin(PetGatheringExperience.Candidate candidate, BooleanSupplier current) throws IOException {
        if (candidate == null || !current.getAsBoolean()) return Result.INELIGIBLE;
        return files.lock(candidate.operation(), () -> {
            var previous = files.read(candidate.operation());
            if (previous != null) {
                if (!candidate.equals(previous.candidate()))
                    throw new IOException("Pet gathering award differs from frozen request");
                return reconcile(previous);
            }
            var state = new State(candidate, false);
            files.write(candidate.operation(), state);
            if (!current.getAsBoolean()) return Result.INELIGIBLE;
            Receipt reply;
            try {
                reply = backend.submit(candidate);
            } catch (IOException uncertain) {
                if (Thread.currentThread().isInterrupted()) throw uncertain;
                return reconcile(state);
            }
            return confirm(state, reply);
        });
    }

    Result recover(UUID account, UUID operation) throws IOException {
        return files.lock(operation, () -> {
            var previous = files.read(operation);
            if (previous == null || !account.equals(previous.candidate().account())
                    || !operation.equals(previous.candidate().operation())) return Result.INELIGIBLE;
            return reconcile(previous);
        });
    }

    private Result reconcile(State state) throws IOException {
        if (state.confirmed()) return Result.CONFIRMED;
        var frozen = state.candidate();
        return confirm(state, backend.receipt(frozen.account(), frozen.operation()));
    }

    private Result confirm(State state, Receipt reply) throws IOException {
        var frozen = state.candidate();
        if (reply == null || !frozen.operation().equals(reply.operation()) || !frozen.account().equals(reply.account())
                || !frozen.pet().equals(reply.pet()) || reply.version() <= frozen.version()
                || reply.health() != frozen.health()) return Result.PENDING;
        files.write(frozen.operation(), new State(frozen, true));
        return Result.CONFIRMED;
    }
}
