package dev.astralrecord.server.feature.life.gathering;

import java.io.IOException;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Isolated verification adapter. A previously staged award is reconciled without another write. */
final class GatheringRewardSettlement {
    interface Backend {
        GatheringRewardJournal.Receipt submit(GatheringRewardJournal.Intent frozen) throws IOException;
        GatheringRewardJournal.Receipt receipt(UUID owner, UUID operation) throws IOException;
    }
    enum State { CONFIRMED, PENDING, INELIGIBLE }
    private final GatheringRewardJournal journal;
    private final Backend backend;

    GatheringRewardSettlement(GatheringRewardJournal journal, Backend backend) {
        this.journal = journal;
        this.backend = backend;
    }

    State first(GatheringRewardJournal.Intent intent, BooleanSupplier currentIdentity) throws IOException {
        if (!currentIdentity.getAsBoolean()) return State.INELIGIBLE;
        if (!journal.stage(intent)) return reconcile(intent);
        if (!currentIdentity.getAsBoolean()) return State.INELIGIBLE;
        GatheringRewardJournal.Receipt reply;
        try {
            reply = backend.submit(intent);
        } catch (IOException missing) {
            if (Thread.currentThread().isInterrupted()) throw missing;
            return reconcile(intent);
        }
        return valid(intent, reply) && journal.confirm(reply) ? State.CONFIRMED : State.PENDING;
    }

    GatheringRewardJournal.Intent existing(UUID operation) throws IOException { return journal.read(operation); }

    State reconcile(GatheringRewardJournal.Intent intent) throws IOException {
        var award = intent.award();
        if (journal.confirmed(award.operation())) return State.CONFIRMED;
        var reply = backend.receipt(award.account(), award.operation());
        return valid(intent, reply) && journal.confirm(reply) ? State.CONFIRMED : State.PENDING;
    }

    private static boolean valid(GatheringRewardJournal.Intent intent, GatheringRewardJournal.Receipt reply) {
        return reply != null && intent.award().account().equals(reply.account())
                && intent.award().operation().equals(reply.operation());
    }
}
