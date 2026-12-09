package dev.astralrecord.server.feature.life.gathering;

import dev.astralrecord.server.feature.quest.guide.GuideService.Signal;
import java.io.IOException;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Isolated outbox consumer. Normal startup does not construct this adapter. */
final class GatheringGuideDelivery {
    @FunctionalInterface
    interface Sink {
        /** True means this account's idempotent update is confirmed, not merely queued. */
        boolean apply(UUID account, Signal signal, BooleanSupplier current) throws IOException;
    }

    private final GatheringRewardJournal journal;

    GatheringGuideDelivery(GatheringRewardJournal journal) {
        this.journal = journal;
    }

    int deliver(UUID account, BooleanSupplier current, Sink sink) throws IOException {
        if (!current.getAsBoolean()) return 0;
        int acknowledged = 0;
        for (var notice : journal.pendingGuide(account)) {
            if (!current.getAsBoolean()) break;
            var signal = new Signal("GATHERING_COMPLETED", notice.targetId());
            if (sink.apply(account, signal, current) && journal.acknowledgeGuide(notice)) acknowledged++;
        }
        return acknowledged;
    }
}
