package dev.astralrecord.dev2.feature.inventory.persistence;

import dev.astralrecord.dev2.shared.persistence.LocalOperationRecords;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

/** ローカル検証用。送出前に変更計画を記録し、応答の照合に再利用する。 */
public final class FishingSnapshotFiles implements FishingSnapshotTransport.SavedPlans {
    private final LocalOperationRecords<FishingInventorySnapshot> records;

    public FishingSnapshotFiles(Path root) throws IOException {
        records = new LocalOperationRecords<>(root, FishingInventorySnapshot.class, "plan");
    }

    public void freeze(FishingInventorySnapshot snapshot) throws IOException {
        var operation = snapshot.operation();
        records.lock(operation, () -> {
            var existing = read(operation);
            if (existing == null) records.write(operation, snapshot);
            else if (!existing.equals(snapshot))
                throw new IOException("同じ釣果に別の保存計画を関連付けられません");
            else records.syncDirectory();
            return null;
        });
    }

    @Override public FishingInventorySnapshot read(UUID operation) throws IOException {
        var plan = records.read(operation);
        if (plan != null && !operation.equals(plan.operation()))
            throw new IOException("釣果の保存計画が要求と一致しません");
        return plan;
    }
}
