package dev.astralrecord.server.feature.inventory.persistence;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation.Modifier;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** 表示中の所持品と保存済みの版を分け、API 応答を待つ間の操作も保持する。 */
public final class InventoryMemory {
    private record LoginBonus(LocalDate date, long revision) {}
    private record ConfirmedReward(JsonObject quest, JsonObject adventure, JsonObject progress, JsonObject mailClaim,
                                   LoginBonus loginBonus, Set<UUID> existingMailEquipment,
                                   Consumer<View> applied, Runnable rejected) {}
    private record SkillBatch(AstralApi.SkillWrite change, CompletableFuture<SkillLoadout> applied) {}

    private record Batch(View baseline, View contents, UUID id, ConfirmedReward confirmedReward,
                         String waystone, SkillBatch skill) {
        Batch(View baseline, View contents, UUID id) { this(baseline, contents, id, null, null, null); }
    }
    private record Confirmation(Batch batch, View confirmed) {}

    @FunctionalInterface
    public interface BeforeSave { void record() throws IOException; }
    private BeforeSave beforeSave;

    public void beforeDepartureSave(BeforeSave record) { beforeSave = record; }

    private View baseline;
    private View current;
    private View savedContents;
    private Map<String, Modifier> treeBonuses = Map.of();
    private Batch pending;
    private boolean saveQueued;
    private boolean blocked;
    private boolean questRewardReserved;
    private boolean waystoneReserved;
    private boolean saveFailure;
    private boolean reportedConflict;
    private boolean staleVersion;
    private long lastRecovery;
    private long recoveryRevision;

    public synchronized void initialize(View loaded) {
        initialize(loaded, true);
    }

    /** 正規化で表示が変わっても、保存の基準は読み込んだ版のままにする。 */
    public static final class Initial {
        private final View loaded;
        private final View displayed;

        public Initial(View loaded, boolean writable) {
            this.loaded = loaded;
            try {
                displayed = writable ? InventoryStore.normalizeBag(loaded) : loaded;
            } catch (IOException invalid) {
                throw new IllegalArgumentException("バッグの表示状態を作成できません", invalid);
            }
        }

        public View view() { return displayed; }
    }

    public synchronized void initialize(View loaded, boolean writable) {
        install(new Initial(loaded, writable));
    }

    public synchronized void install(Initial initial) {
        if (initial.loaded == null) {
            treeBonuses = Map.of();
            baseline = null;
            savedContents = null;
            current = null;
        } else {
            if (!initial.loaded.treeBonuses().isEmpty()) {
                treeBonuses = initial.loaded.treeBonuses();
            } else if (baseline == null || !baseline.accountId().equals(initial.loaded.accountId())) {
                treeBonuses = Map.of();
            }
            View loaded = applyTreeBonuses(initial.loaded);
            View displayed = initial.displayed == initial.loaded ? loaded : applyTreeBonuses(initial.displayed);
            baseline = loaded;
            savedContents = loaded;
            current = displayed;
        }
        pending = null;
        blocked = false;
        questRewardReserved = false;
        waystoneReserved = false;
        saveFailure = false;
        reportedConflict = false;
        staleVersion = false;
    }

    public synchronized View view() { return current; }
    public synchronized boolean dirty() { return pending != null || savedContents != current || staleVersion; }
    public synchronized boolean blocked() { return blocked || questRewardReserved || waystoneReserved || skillPending(); }
    public synchronized boolean hasPendingSave() { return pending != null; }
    public synchronized UUID pendingSnapshotId() { return pending == null ? null : pending.id(); }
    public synchronized boolean skillPending() { return pending != null && pending.skill() != null; }
    public synchronized long recoveryRevision() { return recoveryRevision; }

    public synchronized boolean needsInventoryRefresh() { return staleVersion && pending == null; }

    public synchronized View settlementBaseline(View expected) throws IOException {
        if (current == null || current != expected || blocked() || dirty())
            throw new IOException("所持品の表示が更新されました");
        return baseline;
    }

    public synchronized void replace(View expected, View result) throws IOException {
        if (blocked() || current == null || current != expected
                || !current.accountId().equals(result.accountId()) || !current.playerId().equals(result.playerId()))
            throw new IOException("所持品の表示が更新されました");
        current = result;
    }

    /** スキルツリー補正の変化を保持中の表示版へ同期し、更新後の現在表示を返す。 */
    public synchronized View updateTreeBonuses(Map<String, Modifier> bonuses) throws IOException {
        treeBonuses = bonuses == null ? Map.of() : Map.copyOf(bonuses);
        View prevBaseline = baseline;
        View prevSaved = savedContents;
        View prevCurrent = current;
        View nextBaseline = prevBaseline == null ? null : prevBaseline.withTreeBonuses(treeBonuses);
        View nextSaved = prevSaved == null ? null
                : prevSaved == prevBaseline ? nextBaseline : prevSaved.withTreeBonuses(treeBonuses);
        View nextCurrent = prevCurrent == null ? null
                : prevCurrent == prevSaved ? nextSaved
                : prevCurrent == prevBaseline ? nextBaseline : prevCurrent.withTreeBonuses(treeBonuses);
        baseline = nextBaseline;
        savedContents = nextSaved;
        current = nextCurrent;
        if (pending != null) {
            View pBase = pending.baseline() == prevBaseline ? nextBaseline : pending.baseline().withTreeBonuses(treeBonuses);
            View pCont = pending.contents() == prevCurrent ? nextCurrent
                    : pending.contents() == prevSaved ? nextSaved
                    : pending.contents() == prevBaseline ? nextBaseline
                    : pending.contents().withTreeBonuses(treeBonuses);
            pending = new Batch(pBase, pCont, pending.id(), pending.confirmedReward(), pending.waystone(), pending.skill());
        }
        return current;
    }

    private View applyTreeBonuses(View view) {
        if (view == null || treeBonuses.equals(view.treeBonuses())) return view;
        try {
            return view.withTreeBonuses(treeBonuses);
        } catch (IOException unexpected) {
            throw new IllegalStateException("スキルツリー補正の同期に失敗しました", unexpected);
        }
    }

    /** 外部の確定済み決済（スキルツリー解除など）で進んだ所持品の版を、baseline・savedContents・current へ一括反映する。 */
    public synchronized void adoptSettled(View expectedBaseline, View confirmed) throws IOException {
        if (blocked() || dirty() || baseline == null || baseline != expectedBaseline || confirmed == null
                || !baseline.accountId().equals(confirmed.accountId())
                || !baseline.playerId().equals(confirmed.playerId()))
            throw new IOException("所持品の表示が更新されました");
        var synced = applyTreeBonuses(confirmed);
        baseline = synced;
        savedContents = synced;
        current = synced;
        saveFailure = false;
        reportedConflict = false;
        staleVersion = false;
    }

    public synchronized boolean reserveQuestReward() {
        if (blocked() || current == null) return false;
        questRewardReserved = true;
        return true;
    }

    public synchronized View questRewardBaseline() throws IOException {
        if (!questRewardReserved || dirty() || baseline == null)
            throw new IOException("クエスト報酬の配布先を確定できません");
        return baseline;
    }

    public synchronized boolean questRewardPending() {
        return pending != null && pending.confirmedReward() != null;
    }

    public synchronized void releaseQuestReward() {
        if (pending == null || pending.confirmedReward() == null) questRewardReserved = false;
    }

    public void saveQuestReward(InventoryStore store, MasterData.Snapshot masters, View working,
                                UUID lease, UUID operation, JsonObject quest, JsonObject progress,
                                Consumer<View> applied) throws IOException {
        saveConfirmedReward(store, masters, working, lease, operation,
                new ConfirmedReward(quest, null, progress, null, null, Set.of(), applied, () -> {}));
    }

    public void saveAdventureReward(InventoryStore store, MasterData.Snapshot masters, View working,
                                    UUID lease, UUID operation, JsonObject adventure, JsonObject progress,
                                    Consumer<View> applied, Runnable rejected) throws IOException {
        saveConfirmedReward(store, masters, working, lease, operation,
                new ConfirmedReward(null, adventure, progress, null, null, Set.of(), applied, rejected));
    }

    public void saveProgressReward(InventoryStore store, MasterData.Snapshot masters, View working, UUID lease,
                                   UUID operation, JsonObject progress, Consumer<View> applied) throws IOException {
        saveProgressReward(store, masters, working, lease, operation, progress, applied, () -> {});
    }

    public void saveProgressReward(InventoryStore store, MasterData.Snapshot masters, View working, UUID lease,
                                   UUID operation, JsonObject progress, Consumer<View> applied, Runnable rejected)
            throws IOException {
        saveConfirmedReward(store, masters, working, lease, operation,
                new ConfirmedReward(null, null, progress, null, null, Set.of(), applied, rejected));
    }

    public void saveMailClaim(InventoryStore store, MasterData.Snapshot masters, View working,
                              UUID lease, UUID operation, JsonObject mailClaim, Set<UUID> existingMailEquipment,
                              Consumer<View> applied, Runnable rejected) throws IOException {
        saveConfirmedReward(store, masters, working, lease, operation,
                new ConfirmedReward(null, null, null, mailClaim.deepCopy(), null, Set.copyOf(existingMailEquipment), applied, rejected));
    }

    public void saveLoginBonus(InventoryStore store, MasterData.Snapshot masters, View working,
                               UUID lease, UUID operation, LocalDate date, long revision,
                               Consumer<View> applied, Runnable rejected) throws IOException {
        saveConfirmedReward(store, masters, working, lease, operation,
                new ConfirmedReward(null, null, null, null, new LoginBonus(date, revision), Set.of(), applied, rejected));
    }

    public void saveChallengeLoot(InventoryStore store, MasterData.Snapshot masters, View working,
                                  UUID lease, UUID operation, Consumer<View> applied, Runnable rejected)
            throws IOException {
        saveConfirmedReward(store, masters, working, lease, operation,
                new ConfirmedReward(null, null, null, null, null, Set.of(), applied, rejected));
    }

    public synchronized boolean rewardPending(UUID operation) {
        return pending != null && pending.confirmedReward() != null && pending.id().equals(operation);
    }

    private void saveConfirmedReward(InventoryStore store, MasterData.Snapshot masters, View working,
                                     UUID lease, UUID operation, ConfirmedReward reward) throws IOException {
        Batch batch;
        synchronized (this) {
            batch = new Batch(questRewardBaseline(), working, operation, reward, null, null);
            pending = batch;
        }
        saveConfirmedReward(store, lease, masters, batch, false);
    }

    public synchronized boolean reserveWaystoneUnlock() {
        if (blocked() || current == null) return false;
        waystoneReserved = true;
        return true;
    }

    public synchronized void releaseWaystoneUnlock() {
        if (pending == null || pending.waystone() == null) waystoneReserved = false;
    }

    public synchronized boolean waystoneUnlockPending() {
        return pending != null && pending.waystone() != null;
    }

    /** 保存待ちの所持品を確定した後、減算と解放を同じ操作 ID で一括保存する。 */
    public void saveWaystoneUnlock(InventoryStore store, UUID lease, MasterData.Snapshot masters,
                                   View expected, View paid, String waystone) throws IOException {
        Batch batch;
        synchronized (this) {
            if (!waystoneReserved || blocked || dirty() || current == null || current != expected)
                throw new IOException("ウェイストーンの支払い内容を確定できません");
            batch = new Batch(baseline, paid, UUID.randomUUID(), null, waystone, null);
            pending = batch;
        }
        saveWaystoneUnlock(store, lease, masters, batch, false);
    }

    /** 所持品を据え置いたまま、素材と習得更新を唯一の送信バッチとして予約する。 */
    public synchronized CompletableFuture<SkillLoadout> stageSkill(View expected, AstralApi.SkillWrite change,
            UUID operation) throws IOException {
        if (blocked() || pending != null || current == null || current != expected
                || !current.accountId().equals(change.inventory().accountId())
                || !current.playerId().equals(change.inventory().playerId())) {
            throw new IOException("習得操作に使う所持品が更新されました");
        }
        var applied = new CompletableFuture<SkillLoadout>();
        pending = new Batch(baseline, change.inventory(), operation, null, null, new SkillBatch(change, applied));
        return applied;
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
        View reload;
        boolean retry;
        boolean stale;
        synchronized (this) {
            if (!dirty()) return;
            retry = pending != null;
            stale = staleVersion;
            reload = needsInventoryRefresh() ? baseline : null;
            if (reload == null && pending == null) pending = new Batch(baseline, current, UUID.randomUUID());
            batch = pending;
        }
        if (reload != null) {
            refreshInventory(store, masters, reload);
            return;
        }
        if (batch.confirmedReward() != null) {
            saveConfirmedReward(store, lease, masters, batch, retry);
            return;
        }
        if (batch.waystone() != null) {
            saveWaystoneUnlock(store, lease, masters, batch, retry);
            return;
        }
        if (batch.skill() != null) {
            saveSkill(store, lease, batch);
            return;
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
            baseline = applyTreeBonuses(confirmation.confirmed());
            savedContents = pending != null && pending.id().equals(confirmation.batch().id())
                    ? pending.contents()
                    : applyTreeBonuses(confirmation.batch().contents());
            pending = null;
            blocked = false;
            saveFailure = false;
            reportedConflict = false;
            staleVersion = false;
        }
    }

    private void saveConfirmedReward(InventoryStore store, UUID lease, MasterData.Snapshot masters,
                                 Batch batch, boolean retry)
            throws IOException {
        var reward = batch.confirmedReward();
        View confirmed;
        try {
            if (reward.quest() != null) {
                confirmed = store.saveQuestReward(batch.baseline(), batch.contents(), lease, batch.id(),
                        reward.quest(), reward.progress(), retry);
            } else if (reward.adventure() != null) {
                confirmed = store.saveAdventureReward(batch.baseline(), batch.contents(), lease, batch.id(),
                        reward.adventure(), reward.progress(), retry);
            } else if (reward.progress() != null) {
                var prepared = store.prepareGatheringReward(
                        batch.baseline(), batch.contents(), batch.id(), null, reward.progress());
                confirmed = retry ? prepared.reconcile() : null;
                if (confirmed == null) confirmed = prepared.submit(lease);
            } else if (reward.mailClaim() != null) {
                confirmed = store.saveMailClaim(batch.baseline(), batch.contents(), lease, batch.id(),
                        reward.mailClaim(), reward.existingMailEquipment(), retry);
            } else if (reward.loginBonus() != null) {
                confirmed = store.saveLoginBonus(batch.baseline(), batch.contents(), lease, batch.id(),
                        reward.loginBonus().date(), reward.loginBonus().revision(), retry);
            } else {
                confirmed = store.save(batch.baseline(), batch.contents(), lease, batch.id(), retry);
            }
        } catch (AstralApi.SnapshotConflict | AstralApi.RequestRejected rejected) {
            boolean stale = rejected instanceof AstralApi.SnapshotConflict conflict && conflict.staleInventoryVersion();
            synchronized (this) {
                pending = null;
                questRewardReserved = false;
                staleVersion = stale;
                blocked = stale;
            }
            if (stale) {
                // 報酬は確定拒否済み。所持品だけを最新に戻し、改めて報告されたときに計画し直す。
                try {
                    refreshInventory(store, masters, batch.baseline());
                } catch (IOException unavailable) {
                    rejected.addSuppressed(unavailable);
                }
            }
            reward.rejected().run();
            throw rejected;
        }
        View synced;
        synchronized (this) {
            synced = applyTreeBonuses(confirmed);
            current = synced;
            baseline = synced;
            savedContents = synced;
            pending = null;
            questRewardReserved = false;
            saveFailure = false;
            reportedConflict = false;
        }
        reward.applied().accept(synced);
    }

    private void saveWaystoneUnlock(InventoryStore store, UUID lease, MasterData.Snapshot masters,
                                    Batch batch, boolean retry) throws IOException {
        View confirmed;
        try {
            confirmed = store.saveWaystoneUnlock(batch.baseline(), batch.contents(), lease, batch.id(), batch.waystone(),
                    retry);
        } catch (AstralApi.SnapshotConflict | AstralApi.RequestRejected rejected) {
            boolean stale = rejected instanceof AstralApi.SnapshotConflict conflict && conflict.staleInventoryVersion();
            synchronized (this) {
                pending = null;
                waystoneReserved = false;
                staleVersion = stale;
                blocked = stale;
            }
            if (stale) {
                try {
                    refreshInventory(store, masters, batch.baseline());
                } catch (IOException unavailable) {
                    rejected.addSuppressed(unavailable);
                }
            }
            throw rejected;
        }
        synchronized (this) {
            var synced = applyTreeBonuses(confirmed);
            current = synced;
            baseline = synced;
            savedContents = synced;
            pending = null;
            waystoneReserved = false;
            saveFailure = false;
            reportedConflict = false;
            if (retry) recoveryRevision++;
        }
    }

    private void refreshInventory(InventoryStore store, MasterData.Snapshot masters, View previous)
            throws IOException {
        synchronized (this) {
            lastRecovery = System.nanoTime();
        }
        var loaded = store.load(previous.playerId(), previous.accountId(), masters)
                .withTreeBonuses(previous.treeBonuses());
        synchronized (this) {
            initialize(loaded, false);
            recoveryRevision++;
        }
    }

    private void saveSkill(InventoryStore store, UUID lease, Batch batch) throws IOException {
        var skill = batch.skill();
        View confirmed;
        try {
            confirmed = store.saveSkill(batch.baseline(), batch.contents(), lease, batch.id(), skill.change());
        } catch (AstralApi.SnapshotConflict | AstralApi.RequestRejected rejected) {
            boolean stale = rejected instanceof AstralApi.SnapshotConflict conflict && conflict.staleInventoryVersion();
            synchronized (this) {
                pending = null;
                if (stale) {
                    blocked = true;
                    staleVersion = true;
                    // 素材計画だけを破棄し、既存の未保存変更は共通の版再照合へ渡す。
                    if (savedContents != current) pending = new Batch(baseline, current, UUID.randomUUID());
                }
            }
            skill.applied().completeExceptionally(rejected);
            throw rejected;
        }
        synchronized (this) {
            var synced = applyTreeBonuses(confirmed);
            baseline = synced;
            savedContents = synced;
            current = synced;
            pending = null;
            blocked = false;
            saveFailure = false;
            reportedConflict = false;
            staleVersion = false;
            recoveryRevision++;
        }
        skill.applied().complete(skill.change().result());
    }

    private Confirmation saveOrReconcile(InventoryStore store, UUID lease, MasterData.Snapshot masters,
                                         Batch batch, boolean retry) throws IOException {
        if (beforeSave != null) {
            if (retry) {
                var receipt = store.acknowledgeIfSaved(batch.baseline(), batch.contents(), batch.id());
                if (receipt != null) return new Confirmation(batch, receipt);
            }
            beforeSave.record();
            retry = false;
        }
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
        if (beforeSave != null) beforeSave.record();
        var fresh = store.load(batch.baseline().playerId(), batch.baseline().accountId(), masters)
                .withTreeBonuses(batch.baseline().treeBonuses());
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
        if (beforeSave != null) beforeSave.record();
        return new Confirmation(next, store.save(next.baseline(), next.contents(), lease, next.id(), false));
    }
}
