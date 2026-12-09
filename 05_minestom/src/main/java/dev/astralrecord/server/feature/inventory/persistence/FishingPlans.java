package dev.astralrecord.server.feature.inventory.persistence;

import java.io.IOException;
import java.util.UUID;

/** ローカル検証用。送出前に変更計画を記録し、応答の照合に再利用する。 */
public final class FishingPlans implements FishingSnapshotTransport.SavedPlans {
    private FishingInventorySnapshot frozen;

    public synchronized void freeze(FishingInventorySnapshot snapshot) throws IOException {
        if (frozen != null && !frozen.equals(snapshot))
            throw new IOException("同じ釣果に別の保存計画を関連付けられません");
        frozen = snapshot;
    }

    @Override public synchronized FishingInventorySnapshot read(UUID operation) throws IOException {
        if (frozen != null && !operation.equals(frozen.operation()))
            throw new IOException("釣果の保存計画が要求と一致しません");
        return frozen;
    }
}
