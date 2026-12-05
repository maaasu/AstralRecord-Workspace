package dev.astralrecord.dev2.feature.inventory.persistence;

import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 表示中の所持品と保存済みの版を分け、API 応答を待つ間の操作も保持する。 */
public final class InventoryMemory {
    private record Batch(View baseline, View contents, UUID id) {}
    private record Confirmation(Batch batch, View confirmed) {}

    private View baseline;
    private View current;
    private View savedContents;
    private Batch pending;
    private boolean saveQueued;
    private boolean blocked;
    private boolean saveFailure;
    private boolean reportedConflict;
    private boolean staleVersion;
    private long lastRecovery;
    private long recoveryRevision;

    public synchronized void initialize(View loaded) {
        initialize(loaded, true);
    }

    public synchronized void initialize(View loaded, boolean writable) {
        View displayed;
        try {
            displayed = writable ? InventoryStore.normalizeBag(loaded) : loaded;
        } catch (IOException invalid) {
            throw new IllegalArgumentException("バッグの表示状態を作成できません", invalid);
        }
        baseline = loaded;
        savedContents = loaded;
        current = displayed;
        pending = null;
        blocked = false;
        saveFailure = false;
        reportedConflict = false;
        staleVersion = false;
    }

    public synchronized View view() { return current; }
    public synchronized boolean dirty() { return pending != null || savedContents != current; }
    public synchronized boolean blocked() { return blocked; }
    public synchronized long recoveryRevision() { return recoveryRevision; }

    public synchronized void replace(View expected, View result) throws IOException {
        if (blocked || current == null || current != expected
                || !current.accountId().equals(result.accountId()) || !current.playerId().equals(result.playerId()))
            throw new IOException("所持品の表示が更新されました");
        current = result;
    }

    public synchronized boolean queueSave() {
        if (saveQueued || !dirty()
                || staleVersion && System.nanoTime() - lastRecovery < TimeUnit.SECONDS.toNanos(15)) return false;
        saveQueued = true;
        return true;
    }

    public synchronized void clearSaveQueue() { saveQueued = false; }

    /** 状態が同じである間、定期再試行のたびに同じ通知を出さない。 */
    public synchronized boolean noteSaveFailure() {
        boolean first = !saveFailure || blocked && !reportedConflict;
        saveFailure = true;
        reportedConflict = blocked;
        return first;
    }

    /** I/O は接続の直列キュー上で実行する。保存中に加わった変更は次のバッチに残る。 */
    public void saveOne(InventoryStore store, UUID lease, MasterData.Snapshot masters) throws IOException {
        Batch batch;
        boolean retry;
        boolean stale;
        synchronized (this) {
            if (!dirty()) return;
            retry = pending != null;
            if (pending == null) pending = new Batch(baseline, current, UUID.randomUUID());
            batch = pending;
            stale = staleVersion;
        }
        Confirmation confirmation;
        try {
            confirmation = stale
                    ? reconcile(store, lease, masters, batch)
                    : saveOrReconcile(store, lease, masters, batch, retry);
        } catch (AstralApi.SnapshotConflict conflict) {
            synchronized (this) {
                blocked = true;
                staleVersion |= conflict.staleInventoryVersion();
            }
            throw conflict;
        }
        synchronized (this) {
            baseline = confirmation.confirmed();
            savedContents = confirmation.batch().contents();
            pending = null;
            blocked = false;
            saveFailure = false;
            reportedConflict = false;
            staleVersion = false;
        }
    }

    private Confirmation saveOrReconcile(InventoryStore store, UUID lease, MasterData.Snapshot masters,
                                         Batch batch, boolean retry) throws IOException {
        try {
            return new Confirmation(batch, store.save(batch.baseline(), batch.contents(), lease, batch.id(), retry));
        } catch (AstralApi.SnapshotConflict conflict) {
            if (!conflict.staleInventoryVersion()) throw conflict;
            synchronized (this) {
                blocked = true;
                staleVersion = true;
            }
            return reconcile(store, lease, masters, batch);
        }
    }

    private Confirmation reconcile(InventoryStore store, UUID lease, MasterData.Snapshot masters, Batch batch)
            throws IOException {
        View local;
        synchronized (this) {
            lastRecovery = System.nanoTime();
            local = current;
        }
        var recorded = store.acknowledgeIfSaved(batch.baseline(), batch.contents(), batch.id());
        if (recorded != null) return new Confirmation(batch, recorded);

        // 受領台帳の404だけが、元のIDを確定済みとして扱わず別の版を試す根拠になる。
        var fresh = store.load(batch.baseline().playerId(), batch.baseline().accountId(), masters);
        var merged = InventoryStoreRebase.merge(batch.baseline(), local, fresh);
        var next = new Batch(merged.baseline(), merged.contents(), UUID.randomUUID());
        synchronized (this) {
            baseline = next.baseline();
            savedContents = next.baseline();
            current = next.contents();
            pending = next;
            staleVersion = false;
            recoveryRevision++;
        }
        return new Confirmation(next, store.save(next.baseline(), next.contents(), lease, next.id(), false));
    }
}
