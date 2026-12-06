package dev.astralrecord.dev2.feature.fishing.service;

import dev.astralrecord.dev2.shared.persistence.LocalOperationRecords;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** ローカルファイルシステム用。複数ノードで共有する確定台帳の代替にはしない。 */
public final class FishingFileJournal implements FishingSettlement.Journal {
    private final LocalOperationRecords<FishingSettlement.Entry> records;

    public FishingFileJournal(Path root) throws IOException {
        records = new LocalOperationRecords<>(root, FishingSettlement.Entry.class, "claim");
    }

    @Override public FishingSettlement.Entry findOrCreate(FishingSettlement.Intent intent) throws IOException {
        return records.lock(intent.operation(), () -> {
            var present = read(intent.operation());
            if (present != null) return present;
            var initial = new FishingSettlement.Entry(intent, FishingSettlement.State.NEW, null);
            records.write(intent.operation(), initial);
            return initial;
        });
    }

    @Override public boolean replace(FishingSettlement.Entry expected, FishingSettlement.Entry next) throws IOException {
        if (!expected.intent().equals(next.intent())) throw new IOException("釣果台帳の操作が一致しません");
        var from = expected.state();
        var to = next.state();
        if (!(from == FishingSettlement.State.NEW
                && (to == FishingSettlement.State.PENDING || to == FishingSettlement.State.DISCARDED))
                && !(from == FishingSettlement.State.PENDING
                && (to == FishingSettlement.State.SAVED || to == FishingSettlement.State.REJECTED)))
            throw new IOException("釣果台帳の状態変更は許可されていません");
        UUID operation = expected.intent().operation();
        return records.lock(operation, () -> {
            if (!expected.equals(read(operation))) return false;
            records.write(operation, next);
            return true;
        });
    }

    /** 起動時に結果不明の操作だけを拾う。未送信と確定済みの釣果は再処理しない。 */
    public List<FishingSettlement.Intent> pendingIntents() throws IOException {
        var pending = new ArrayList<FishingSettlement.Intent>();
        for (var operation : records.operations()) {
            var entry = records.lock(operation, () -> read(operation));
            if (entry == null) throw new IOException("列挙した釣果の記録が見つかりません");
            if (entry.state() == FishingSettlement.State.PENDING) pending.add(entry.intent());
        }
        return List.copyOf(pending);
    }

    private FishingSettlement.Entry read(UUID operation) throws IOException {
        var entry = records.read(operation);
        if (entry != null && !operation.equals(entry.intent().operation()))
            throw new IOException("釣果台帳の操作が一致しません");
        return entry;
    }
}
