package dev.astralrecord.server.feature.life.fishing.service;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 釣果を参加元の権限と同じ操作IDで確定する。 */
public final class FishingSettlement {
    public record Intent(UUID operation, UUID account, UUID lease, String item, long amount) {
        public Intent {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(account);
            Objects.requireNonNull(lease);
            if (item == null || item.isBlank() || amount <= 0) throw new IllegalArgumentException("釣果が不正です");
        }
    }

    public enum State { NEW, PENDING, SAVED, DISCARDED, REJECTED }
    public record Entry(Intent intent, State state, FishingReceipt receipt) {
        public Entry {
            Objects.requireNonNull(intent);
            Objects.requireNonNull(state);
            if ((state == State.SAVED || state == State.DISCARDED) != (receipt != null)) throw new IllegalArgumentException("保存結果が不正です");
        }
    }

    /** 同じ操作の状態遷移を直列化する。同じ操作 ID と違う Intent は上書きしない。 */
    public interface Journal {
        Entry findOrCreate(Intent intent) throws IOException;
        boolean replace(Entry expected, Entry next) throws IOException;
    }

    public record Reply(boolean notSubmitted, FishingReceipt receipt) {
        public Reply {
            if (notSubmitted && receipt != null) throw new IllegalArgumentException("保存結果が競合しています");
        }
    }

    public interface Transport {
        /** notSubmitted はリクエストを送出していないと確認できる場合に限る。 */
        Reply submit(Intent intent) throws IOException;
        /** 一致する確定結果のみ返す。404 は null とし、否定の証拠とはしない。 */
        FishingReceipt find(Intent intent) throws IOException;
    }

    private final Journal journal;
    private final Transport transport;

    public FishingSettlement(Journal journal, Transport transport) {
        this.journal = Objects.requireNonNull(journal);
        this.transport = Objects.requireNonNull(transport);
    }

    public Entry reserveIntent(Intent intent) throws IOException {
        return current(intent);
    }

    /** 満杯による未付与は保存応答と区別し、同じ釣果を再計画しない。 */
    public Entry discardFullBag(Intent intent, UUID activeLease, int freeSlots) throws IOException {
        var entry = current(intent);
        if (entry.state() != State.NEW || !intent.lease().equals(activeLease)) return entry;
        var receipt = checked(intent, new FishingReceipt(intent.operation(), Map.of(),
                Map.of(intent.item(), intent.amount()), freeSlots, false));
        return update(entry, State.DISCARDED, receipt);
    }

    /** 結果が不明な間は保存状況の照会だけを許可する。 */
    public Entry recover(FishingSettlement.Intent intent) throws IOException {
        return advance(intent, null);
    }

    public Entry advance(Intent intent, UUID activeLease) throws IOException {
        var entry = current(intent);
        return switch (entry.state()) {
            case SAVED, DISCARDED, REJECTED -> entry;
            case PENDING -> {
                var receipt = transport.find(intent);
                if (receipt != null) yield update(entry, State.SAVED, checked(intent, receipt));
                if (!intent.lease().equals(activeLease)) yield entry;
                yield submit(entry);
            }
            case NEW -> {
                if (!intent.lease().equals(activeLease)) yield entry;
                var pending = new Entry(intent, State.PENDING, null);
                if (!journal.replace(entry, pending)) yield current(intent);
                yield submit(pending);
            }
        };
    }

    private Entry submit(Entry pending) throws IOException {
        var intent = pending.intent();
        var reply = transport.submit(intent);
        if (reply.notSubmitted()) return update(pending, State.REJECTED, null);
        return reply.receipt() == null ? pending : update(pending, State.SAVED, checked(intent, reply.receipt()));
    }

    private Entry current(Intent intent) throws IOException {
        var value = journal.findOrCreate(intent);
        if (!value.intent().equals(intent)) throw new IOException("釣果の操作 ID が別の要求と一致しました");
        return value;
    }

    private Entry update(Entry old, State state, FishingReceipt receipt) throws IOException {
        var replacement = new Entry(old.intent(), state, receipt);
        return journal.replace(old, replacement) ? replacement : current(old.intent());
    }

    private static FishingReceipt checked(Intent intent, FishingReceipt receipt) throws IOException {
        long accepted = receipt.accepted().getOrDefault(intent.item(), 0L);
        long discarded = receipt.discarded().getOrDefault(intent.item(), 0L);
        if (!intent.operation().equals(receipt.operation())
                || receipt.remainingBagSlots() < 0 || accepted < 0 || discarded < 0
                || accepted > intent.amount() || discarded != intent.amount() - accepted
                || receipt.accepted().keySet().stream().anyMatch(key -> !key.equals(intent.item()))
                || receipt.discarded().keySet().stream().anyMatch(key -> !key.equals(intent.item())))
            throw new IOException("釣果の保存結果が要求と一致しません");
        return receipt;
    }
}
