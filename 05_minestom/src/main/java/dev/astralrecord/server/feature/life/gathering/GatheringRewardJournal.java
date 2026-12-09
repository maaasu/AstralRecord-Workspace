package dev.astralrecord.server.feature.life.gathering;

import dev.astralrecord.server.shared.persistence.OperationRecords;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Retains the exact isolated award and its completion to make repeat delivery a no-op. */
final class GatheringRewardJournal {
    record Intent(UUID event, String resource, String guideTargetId, long occurredAt, GatheringRewardPlan.Award award) {}
    record Receipt(UUID operation, UUID account, boolean committed) {}
    record GuideNotice(UUID operation, UUID account, String targetId) {}
    private record State(Intent intent, boolean confirmed, boolean guideAcknowledged) {}
    private final OperationRecords<State> records = new OperationRecords<>();

    boolean stage(Intent intent) throws IOException {
        if (intent == null || intent.award() == null || intent.award().operation() == null
                || intent.award().account() == null || intent.event() == null || intent.resource() == null
                || intent.resource().isBlank() || intent.guideTargetId() == null || intent.guideTargetId().isBlank()
                || intent.occurredAt() < 0)
            throw new IOException("Invalid gathering award");
        UUID operation = intent.award().operation();
        return records.lock(() -> {
            var previous = valid(records.read(operation), operation);
            if (previous != null) {
                if (!previous.intent().equals(intent)) throw new IOException("Gathering award has changed");
                return false;
            }
            records.write(operation, new State(intent, false, false));
            return true;
        });
    }

    List<Intent> pending() throws IOException {
        var result = new ArrayList<Intent>();
        for (var operation : records.operations()) {
            var state = records.lock(() -> valid(records.read(operation), operation));
            if (state != null && !state.confirmed()) result.add(state.intent());
        }
        return List.copyOf(result);
    }

    Intent read(UUID operation) throws IOException {
        var state = records.lock(() -> valid(records.read(operation), operation));
        return state == null ? null : state.intent();
    }

    boolean confirmed(UUID operation) throws IOException {
        var state = records.lock(() -> valid(records.read(operation), operation));
        return state != null && state.confirmed();
    }

    boolean confirm(Receipt receipt) throws IOException {
        if (receipt == null || !receipt.committed() || receipt.operation() == null || receipt.account() == null) return false;
        return records.lock(() -> {
            var previous = valid(records.read(receipt.operation()), receipt.operation());
            if (previous == null || !receipt.account().equals(previous.intent().award().account())) return false;
            if (!previous.confirmed()) records.write(receipt.operation(), new State(previous.intent(), true, false));
            return true;
        });
    }

    /** Exposes only notices backed by a confirmed reward, scoped to the selected account. */
    List<GuideNotice> pendingGuide(UUID account) throws IOException {
        if (account == null) return List.of();
        var result = new ArrayList<GuideNotice>();
        for (var operation : records.operations()) {
            var candidate = records.lock(() -> guideNotice(valid(records.read(operation), operation)));
            if (candidate != null && account.equals(candidate.account())) result.add(candidate);
        }
        return List.copyOf(result);
    }

    /** Called only after the guide consumer confirms its idempotent step update. */
    boolean acknowledgeGuide(GuideNotice notice) throws IOException {
        if (notice == null || notice.operation() == null) return false;
        return records.lock(() -> {
            var state = valid(records.read(notice.operation()), notice.operation());
            if (!notice.equals(guideNotice(state))) return false;
            records.write(notice.operation(), new State(state.intent(), true, true));
            return true;
        });
    }

    private static GuideNotice guideNotice(State state) {
        if (state == null || !state.confirmed() || state.guideAcknowledged()) return null;
        var intent = state.intent();
        return new GuideNotice(intent.award().operation(), intent.award().account(), intent.guideTargetId());
    }

    private static State valid(State state, UUID operation) throws IOException {
        if (state != null && (state.intent() == null || state.intent().award() == null
                || !Objects.equals(operation, state.intent().award().operation())
                || state.intent().guideTargetId() == null || state.intent().guideTargetId().isBlank()
                || (state.guideAcknowledged() && !state.confirmed())))
            throw new IOException("Invalid gathering journal operation");
        return state;
    }
}
