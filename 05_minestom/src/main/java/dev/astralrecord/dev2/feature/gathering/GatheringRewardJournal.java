package dev.astralrecord.dev2.feature.gathering;

import dev.astralrecord.dev2.shared.persistence.LocalOperationRecords;
import java.io.IOException;
import java.nio.file.Path;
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
    private final LocalOperationRecords<State> files;

    GatheringRewardJournal(Path path) throws IOException {
        files = new LocalOperationRecords<>(path, State.class, "gathering");
    }

    boolean stage(Intent intent) throws IOException {
        if (intent == null || intent.award() == null || intent.award().operation() == null
                || intent.award().account() == null || intent.event() == null || intent.resource() == null
                || intent.resource().isBlank() || intent.guideTargetId() == null || intent.guideTargetId().isBlank()
                || intent.occurredAt() < 0)
            throw new IOException("Invalid gathering award");
        UUID operation = intent.award().operation();
        return files.lock(operation, () -> {
            var previous = valid(files.read(operation), operation);
            if (previous != null) {
                if (!previous.intent().equals(intent)) throw new IOException("Gathering award has changed");
                return false;
            }
            files.write(operation, new State(intent, false, false));
            return true;
        });
    }

    List<Intent> pending() throws IOException {
        var result = new ArrayList<Intent>();
        for (var operation : files.operations()) {
            var state = files.lock(operation, () -> valid(files.read(operation), operation));
            if (state != null && !state.confirmed()) result.add(state.intent());
        }
        return List.copyOf(result);
    }

    Intent read(UUID operation) throws IOException {
        var state = files.lock(operation, () -> valid(files.read(operation), operation));
        return state == null ? null : state.intent();
    }

    boolean confirmed(UUID operation) throws IOException {
        var state = files.lock(operation, () -> valid(files.read(operation), operation));
        return state != null && state.confirmed();
    }

    boolean confirm(Receipt receipt) throws IOException {
        if (receipt == null || !receipt.committed() || receipt.operation() == null || receipt.account() == null) return false;
        return files.lock(receipt.operation(), () -> {
            var previous = valid(files.read(receipt.operation()), receipt.operation());
            if (previous == null || !receipt.account().equals(previous.intent().award().account())) return false;
            if (!previous.confirmed()) files.write(receipt.operation(), new State(previous.intent(), true, false));
            return true;
        });
    }

    /** Exposes only notices backed by a confirmed reward, scoped to the selected account. */
    List<GuideNotice> pendingGuide(UUID account) throws IOException {
        if (account == null) return List.of();
        var result = new ArrayList<GuideNotice>();
        for (var operation : files.operations()) {
            var candidate = files.lock(operation, () -> guideNotice(valid(files.read(operation), operation)));
            if (candidate != null && account.equals(candidate.account())) result.add(candidate);
        }
        return List.copyOf(result);
    }

    /** Called only after the guide consumer confirms its idempotent step update. */
    boolean acknowledgeGuide(GuideNotice notice) throws IOException {
        if (notice == null || notice.operation() == null) return false;
        return files.lock(notice.operation(), () -> {
            var state = valid(files.read(notice.operation()), notice.operation());
            if (!notice.equals(guideNotice(state))) return false;
            files.write(notice.operation(), new State(state.intent(), true, true));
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
