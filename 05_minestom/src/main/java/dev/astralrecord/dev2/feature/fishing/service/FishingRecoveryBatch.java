package dev.astralrecord.dev2.feature.fishing.service;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 起動後の復旧ワーカー専用。1回の照会数を制限し、未確定を次回の最後尾へ送る。 */
public final class FishingRecoveryBatch {
    private final FishingSettlement settlement;
    private final ArrayDeque<FishingSettlement.Intent> awaiting;
    private final Map<UUID, Integer> accounts = new ConcurrentHashMap<>();

    public record Progress(int examined, List<FishingSettlement.Entry> confirmed, int remaining, int unavailable) {
        public Progress { confirmed = List.copyOf(confirmed); }
    }

    public FishingRecoveryBatch(FishingFileJournal journal, FishingSettlement.Transport transport) throws IOException {
        this.settlement = new FishingSettlement(journal, transport);
        this.awaiting = new ArrayDeque<>(Objects.requireNonNull(journal).pendingIntents());
        awaiting.forEach(intent -> accounts.merge(intent.account(), 1, Integer::sum));
    }

    public boolean pendingFor(UUID account) {
        return accounts.containsKey(account);
    }

    /** 呼び出しは同じ復旧ワーカーに限定し、tickやログインのイベント内で通信しない。 */
    public synchronized Progress check(int limit) {
        if (limit < 1 || limit > 32) throw new IllegalArgumentException("Invalid fishing recovery batch limit");
        int count = Math.min(limit, awaiting.size());
        int unavailable = 0;
        var confirmed = new ArrayList<FishingSettlement.Entry>();
        for (int i = 0; i < count; i++) {
            var intent = awaiting.removeFirst();
            try {
                var result = settlement.recover(intent);
                if (result.state() == FishingSettlement.State.SAVED) {
                    confirmed.add(result);
                    accounts.compute(intent.account(), (account, outstanding) -> outstanding == 1 ? null : outstanding - 1);
                } else if (result.state() == FishingSettlement.State.REJECTED
                        || result.state() == FishingSettlement.State.DISCARDED) {
                    accounts.compute(intent.account(), (account, outstanding) -> outstanding == 1 ? null : outstanding - 1);
                } else {
                    awaiting.addLast(intent);
                }
            } catch (IOException | RuntimeException failure) {
                unavailable++;
                awaiting.addLast(intent);
            }
        }
        return new Progress(count, confirmed, awaiting.size(), unavailable);
    }
}
