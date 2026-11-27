package io.github.maaasu.astralRecord.feature.inventory.service;

import io.github.maaasu.astralRecord.feature.inventory.state.InventoryPersistence;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryState;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryStateRegistry;
import io.github.maaasu.astralRecord.feature.mutation.model.PlayerStateAcknowledgementException;
import io.github.maaasu.astralRecord.feature.mutation.model.PlayerStateOutcomeUnknownException;
import io.github.maaasu.astralRecord.infrastructure.config.ConfigProperties;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.BiConsumer;

/**
 * 同一アカウントの即時インベントリ保存を直列化するコーディネーターです。
 * <p>
 * ストレージ GUI のクローズとログアウトが同時に発生しても、ログアウト保存は先行する
 * クローズ保存の完了後に実行されます。連続するクローズ保存は一件にまとめ、API 呼び出しを
 * Bukkit メインスレッドへ持ち込まないよう、指定された非同期 executor 上で処理します。
 */
public final class InventorySaveCoordinator {
    private static final int BOUNDARY_SAVE_ATTEMPTS = 3;

    private static final long EXTERNAL_SAVE_RETRY_INITIAL_MILLIS = 25L;
    private static final long EXTERNAL_SAVE_RETRY_MAX_MILLIS = 1_000L;
    private static final long DEFAULT_EXTERNAL_OPERATION_TIMEOUT_MILLIS = 60_000L;
    static final long AUTO_SAVE_DEBOUNCE_MILLIS = 200L;

    private final InventoryPersistence persistence;
    private final PlayerInventoryStateRegistry stateRegistry;
    private final Executor asyncExecutor;
    private final long externalOperationTimeoutMillis;
    private final Object laneLock = new Object();
    private final Map<UUID, SaveLane> lanes = new HashMap<>();
    private final Map<UUID, AutoSaveBatch> scheduledAutoSaves = new HashMap<>();
    private final Object retainedStateLock = new Object();
    private final Object unresolvedBoundaryLock = new Object();
    private final Map<UUID, RetainedStateSlot> retainedStates = new HashMap<>();
    /** accountごとに外部操作の所有者を保持し、古いcleanupが新しい操作を解除しないようにします。 */
    private final Map<UUID, UUID> unresolvedExternalOperations = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> backgroundRetries = ConcurrentHashMap.newKeySet();
    /** 復旧のため旧 state を破棄中の account。新しい保存要求を受け付けない。 */
    private final java.util.Set<UUID> recoveryAccounts = ConcurrentHashMap.newKeySet();
    /** 管理編集の最終保存へ向けて新規ローカル変更と外部操作を停止したaccount。 */
    private final java.util.Set<UUID> adminEditDrainingAccounts = ConcurrentHashMap.newKeySet();
    /** 旧 state の in-flight 操作と外部境界が終了した時点で完了する復旧破棄。 */
    private final Map<UUID, CompletableFuture<Void>> recoveryDisposals = new ConcurrentHashMap<>();
    /** account runtime cleanup まで含む再ロード開始バリア。 */
    private final Map<UUID, CompletableFuture<Void>> recoveryCompletionBarriers = new ConcurrentHashMap<>();
    private final ThreadLocal<UUID> criticalMutationAccount = new ThreadLocal<>();
    private volatile boolean closing;
    private volatile BiConsumer<UUID, String> mutationObserver = (ignoredAccount, ignoredOperation) -> { };

    /**
     * 保存コーディネーターを構築します。
     *
     * @param persistence インベントリ永続化
     * @param stateRegistry プレイヤー状態レジストリ
     * @param asyncExecutor API I/O を実行する非同期 executor
     */
    public InventorySaveCoordinator(
        @NotNull InventoryPersistence persistence,
        @NotNull PlayerInventoryStateRegistry stateRegistry,
        @NotNull Executor asyncExecutor
    ) {
        this(
            persistence,
            stateRegistry,
            asyncExecutor,
            configuredExternalOperationTimeoutMillis()
        );
    }

    /**
     * 保存コーディネーターを構築します。
     *
     * @param persistence インベントリ永続化
     * @param stateRegistry プレイヤー状態レジストリ
     * @param asyncExecutor API I/O を実行する非同期 executor
     * @param externalOperationTimeoutMillis 外部操作前後の保存再試行を許可する上限時間
     */
    public InventorySaveCoordinator(
        @NotNull InventoryPersistence persistence,
        @NotNull PlayerInventoryStateRegistry stateRegistry,
        @NotNull Executor asyncExecutor,
        long externalOperationTimeoutMillis
    ) {
        this.persistence = persistence;
        this.stateRegistry = stateRegistry;
        this.asyncExecutor = asyncExecutor;
        this.externalOperationTimeoutMillis = Math.max(1_000L, externalOperationTimeoutMillis);
    }

    private static long configuredExternalOperationTimeoutMillis() {
        long configured = ConfigProperties.getInstance().getApiOperationTimeout();
        return configured > 0L ? configured : DEFAULT_EXTERNAL_OPERATION_TIMEOUT_MILLIS;
    }

    /**
     * ローカル player-state 更新の直前に、発火元を記録する observer を設定します。
     *
     * @param observer account ID と mutation implementation class 名を受け取る observer
     */
    public void setMutationObserver(@NotNull BiConsumer<UUID, String> observer) {
        mutationObserver = observer;
    }

    /**
     * 現在登録されている state を即時保存します。同時期の要求は一件にまとめられます。
     *
     * @param accountId 対象アカウント ID
     * @return 保存に成功した場合 {@code true} となる future
     */
    public @NotNull CompletableFuture<Boolean> saveNow(@NotNull UUID accountId) {
        PlayerInventoryState state = stateRegistry.get(accountId);
        if (state == null) {
            Logger.warn(LogId.W_5254, accountId);
            return CompletableFuture.completedFuture(false);
        }
        state.markDirty();
        flushScheduledAuto(accountId);
        return enqueue(accountId, true, () -> {
            if (stateRegistry.get(accountId) != state) {
                return true;
            }
            if (unresolvedExternalOperations.containsKey(accountId)) {
                state.restoreDirty();
                return false;
            }
            boolean succeeded = persistence.saveNow(state);
            if (succeeded && persistence.hasPendingChanges(state))
                scheduleBackgroundSave(state);
            if (!succeeded) {
                scheduleBackgroundSave(state);
            }
            return succeeded;
        });
    }

    /**
     * チャンネル移動などの境界で、呼出時点の全プレイヤー状態を未保存差分がなくなるまで確定します。
     * 通常保存と同じ account lane 上で実行し、失敗時もセッション state は解放しません。
     *
     * @param accountId 対象アカウント ID
     * @return SQL ACK 済みで未保存差分がない場合だけ {@code true} となる future
     */
    public @NotNull CompletableFuture<Boolean> saveForBoundary(@NotNull UUID accountId) {
        PlayerInventoryState state = stateRegistry.get(accountId);
        if (state == null) {
            Logger.warn(LogId.W_5254, accountId);
            return CompletableFuture.completedFuture(false);
        }
        flushScheduledAuto(accountId);
        return enqueue(accountId, false, () -> {
            if (stateRegistry.get(accountId) != state
                || unresolvedExternalOperations.containsKey(accountId)) {
                state.restoreDirty();
                return false;
            }
            for (int attempt = 0; attempt < BOUNDARY_SAVE_ATTEMPTS; attempt++) {
                if (!persistence.saveNow(state)) {
                    scheduleBackgroundSave(state);
                    return false;
                }
                if (!persistence.hasPendingChanges(state)) {
                    return true;
                }
            }
            scheduleBackgroundSave(state);
            return false;
        });
    }

    /**
     * オートセーブを同一アカウントの即時保存・ログアウト保存と同じキューへ登録します。
     * <p>
     * キュー待機中に対象 state が旧セッションのものになった場合は保存を省略します。
     * 同時期の即時保存とは一件にまとめられ、即時保存が立てた dirty も同じ処理で保存されます。
     *
     * @param state オートセーブ対象として取得済みの state
     * @return 未保存変更を残さず処理できた場合 {@code true} となる future
     */
    public @NotNull CompletableFuture<Boolean> saveAuto(@NotNull PlayerInventoryState state) {
        UUID accountId = state.getAccountId();
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        if (recoveryAccounts.contains(accountId)) {
            result.complete(false);
            return result;
        }
        AutoSaveBatch batch;
        boolean schedule = false;
        synchronized (laneLock) {
            if (closing) {
                result.complete(false);
                return result;
            }
            batch = scheduledAutoSaves.get(accountId);
            if (batch == null) {
                batch = new AutoSaveBatch(state);
                scheduledAutoSaves.put(accountId, batch);
                schedule = true;
            } else {
                batch.state = state;
            }
            batch.results.add(result);
        }
        if (schedule) {
            AutoSaveBatch scheduled = batch;
            CompletableFuture.delayedExecutor(AUTO_SAVE_DEBOUNCE_MILLIS, TimeUnit.MILLISECONDS, asyncExecutor)
                .execute(() -> dispatchAutoSave(accountId, scheduled));
        }
        return result;
    }

    private void dispatchAutoSave(@NotNull UUID accountId, @NotNull AutoSaveBatch batch) {
        PlayerInventoryState state;
        List<CompletableFuture<Boolean>> results;
        synchronized (laneLock) {
            if (!scheduledAutoSaves.remove(accountId, batch)) return;
            state = batch.state;
            results = List.copyOf(batch.results);
        }
        CompletableFuture<Boolean> queued = enqueue(accountId, true, () -> {
            if (stateRegistry.get(accountId) != state) {
                return true;
            }
            if (unresolvedExternalOperations.containsKey(accountId)) {
                state.restoreDirty();
                return false;
            }
            persistence.save(state, InventoryPersistence.SaveTrigger.AUTO);
            boolean succeeded = !persistence.hasPendingChanges(state);
            if (!succeeded) scheduleBackgroundSave(state);
            return succeeded;
        });
        queued.whenComplete((succeeded, failure) -> results.forEach(result -> {
            if (failure == null) result.complete(succeeded);
            else result.completeExceptionally(failure);
        }));
    }

    private void flushScheduledAuto(@NotNull UUID accountId) {
        AutoSaveBatch batch;
        synchronized (laneLock) {
            batch = scheduledAutoSaves.get(accountId);
        }
        if (batch != null) dispatchAutoSave(accountId, batch);
    }

    /**
     * 現在の inventory state を保存した直後に、同じアカウント lane 内で外部の原子操作を実行します。
     * <p>
     * この job は coalesce されません。操作の supplier が戻るまで後続の auto-save / logout-save は
     * 開始されないため、API が直接更新した inventory entry を supplier 内で正本照合してから lane を
     * 解放できます。支払いのローカル先行消費は行わず、API transaction を唯一の消費正本にします。
     *
     * @param accountId 対象アカウント ID
     * @param operation 事前保存後に実行する原子操作と正本照合
     * @param <T> 操作結果型
     * @return 操作結果を返す future。事前保存失敗時または lane 実行失敗時は例外完了する
     */
    public <T> @NotNull CompletableFuture<T> executeExclusiveAfterSave(
        @NotNull UUID accountId,
        @NotNull Supplier<T> operation
    ) {
        UUID boundaryToken = claimExternalBoundary(accountId, null, false);
        if (boundaryToken == null) {
            return rejectedExternalOperation(accountId);
        }
        PlayerInventoryState expectedState = stateRegistry.get(accountId);
        CompletableFuture<T> operationResult = new CompletableFuture<>();
        if (expectedState == null) {
            releaseExternalBoundary(accountId, boundaryToken);
            operationResult.completeExceptionally(
                new IllegalStateException("Inventory state is not loaded for account " + accountId)
            );
            return operationResult;
        }

        expectedState.markDirty();
        // lane待機中もaccepted済み外部操作として扱い、shutdown/quitの先行snapshot保存を防ぐ。
        boolean boundaryAdded = true;
        AtomicBoolean operationStarted = new AtomicBoolean();
        AtomicReference<T> completedResult = new AtomicReference<>();
        CompletableFuture<Boolean> laneResult = enqueue(accountId, false, () -> {
            if (stateRegistry.get(accountId) != expectedState) {
                releaseExternalBoundary(accountId, boundaryToken);
                throw new IllegalStateException("Inventory state generation changed for account " + accountId);
            }
            if (!persistence.saveNow(expectedState) || persistence.hasPendingChanges(expectedState)) {
                releaseExternalBoundary(accountId, boundaryToken);
                Logger.warn(LogId.W_5255, accountId);
                throw new IllegalStateException("Failed to persist inventory before external operation");
            }

            operationStarted.set(true);
            T result = operation.get();
            completedResult.set(result);
            releaseExternalBoundary(accountId, boundaryToken);
            return true;
        });
        laneResult.whenComplete((succeeded, throwable) -> {
            if (!operationStarted.get()
                && (throwable != null || !Boolean.TRUE.equals(succeeded))) {
                releaseExternalBoundary(accountId, boundaryToken);
            }
            if (throwable != null) {
                operationResult.completeExceptionally(throwable);
            } else if (!Boolean.TRUE.equals(succeeded)) {
                operationResult.completeExceptionally(new IllegalStateException(
                    "Inventory save coordinator rejected external operation for account " + accountId
                ));
            } else {
                operationResult.complete(completedResult.get());
            }
        });
        return operationResult;
    }

    /**
     * 保存済み entry baseline を受け取る外部原子操作を、同一 account lane 内で実行します。
     * <p>
     * pre-save は保存中のローカル変更が無くなるまで繰り返し、最後に API が返した persisted rows を
     * operation へ渡します。operation はその baseline・現在のローカル state・API 正本を三者マージし、
     * 一度だけ結果を返してください。その後も dirty が安定して消えるまで保存を繰り返し、state monitor
     * 内で未解決境界を解除します。これにより API 待機中の報酬・消費を失わず、logout / shutdown save を
     * マージ済み状態の永続化より先へ進めません。
     *
     * @param accountId 対象アカウント ID
     * @param operation 保存済み baseline を受け取る原子操作と三者マージ
     * @param <T> 操作結果型
     * @return 操作結果を返す future
     */
    public <T> @NotNull CompletableFuture<T> executeExclusiveAfterSave(
        @NotNull UUID accountId,
        @NotNull Function<InventoryPersistence.PersistedInventoryBaseline, T> operation
    ) {
        return executeExclusiveAfterSaveInternal(accountId, null, operation, false);
    }

    /** 指定した外部 operation ID を境界所有者として保存 lane 内の原子操作を開始します。 */
    public <T> @NotNull CompletableFuture<T> executeExclusiveAfterSave(
        @NotNull UUID accountId,
        @NotNull UUID operationId,
        @NotNull Function<InventoryPersistence.PersistedInventoryBaseline, T> operation
    ) {
        return executeExclusiveAfterSaveInternal(accountId, operationId, operation, false);
    }

    /**
     * 既に未解決境界を保持している外部操作の recovery を、同じ account lane で実行します。
     * <p>通常の新規操作からは使用せず、同一 operation ID の正本照会だけに使用してください。</p>
     *
     * @param accountId 対象アカウント ID
     * @param operation 保存済み baseline を受け取る recovery 操作
     * @param <T> 操作結果型
     * @return recovery 結果を返す future
     */
    public <T> @NotNull CompletableFuture<T> executeExclusiveAfterSaveRecovery(
        @NotNull UUID accountId,
        @NotNull Function<InventoryPersistence.PersistedInventoryBaseline, T> operation
    ) {
        return executeExclusiveAfterSaveInternal(accountId, null, operation, true);
    }

    /** 同一 operation ID の保留操作を、所有者を変えずに recovery します。 */
    public <T> @NotNull CompletableFuture<T> executeExclusiveAfterSaveRecovery(
        @NotNull UUID accountId,
        @NotNull UUID operationId,
        @NotNull Function<InventoryPersistence.PersistedInventoryBaseline, T> operation
    ) {
        return executeExclusiveAfterSaveInternal(accountId, operationId, operation, true);
    }

    private <T> @NotNull CompletableFuture<T> executeExclusiveAfterSaveInternal(
        @NotNull UUID accountId,
        @Nullable UUID operationId,
        @NotNull Function<InventoryPersistence.PersistedInventoryBaseline, T> operation,
        boolean allowExistingBoundary
    ) {
        UUID boundaryToken = claimExternalBoundary(accountId, operationId, allowExistingBoundary);
        if (boundaryToken == null) {
            return rejectedExternalOperation(accountId);
        }
        PlayerInventoryState expectedState = stateRegistry.get(accountId);
        CompletableFuture<T> operationResult = new CompletableFuture<>();
        if (expectedState == null) {
            if (!allowExistingBoundary) {
                releaseExternalBoundary(accountId, boundaryToken);
            }
            operationResult.completeExceptionally(
                new IllegalStateException("Inventory state is not loaded for account " + accountId)
            );
            return operationResult;
        }

        expectedState.markDirty();
        boolean releaseBoundaryOnPreSaveFailure = !allowExistingBoundary;
        AtomicBoolean operationStarted = new AtomicBoolean();
        AtomicReference<T> completedResult = new AtomicReference<>();
        CompletableFuture<Boolean> laneResult = enqueue(accountId, false, () -> {
            if (stateRegistry.get(accountId) != expectedState) {
                if (releaseBoundaryOnPreSaveFailure) {
                    releaseExternalBoundary(accountId, boundaryToken);
                }
                throw new IllegalStateException("Inventory state generation changed for account " + accountId);
            }

            InventoryPersistence.PersistedInventoryBaseline baseline;
            try {
                baseline = awaitStablePreSave(accountId, expectedState);
            } catch (RuntimeException | Error preSaveFailure) {
                // operation.apply has not run, so no external transaction can be in doubt.
                if (releaseBoundaryOnPreSaveFailure) {
                    releaseExternalBoundary(accountId, boundaryToken);
                }
                throw preSaveFailure;
            }
            operationStarted.set(true);
            T result = operation.apply(baseline);
            completedResult.set(result);
            persistMergedStateUntilStable(accountId, expectedState, boundaryToken);
            return true;
        }, allowExistingBoundary);
        laneResult.whenComplete((succeeded, throwable) -> {
            if (releaseBoundaryOnPreSaveFailure && !operationStarted.get()
                && (throwable != null || !Boolean.TRUE.equals(succeeded))) {
                releaseExternalBoundary(accountId, boundaryToken);
            }
            if (throwable != null) {
                operationResult.completeExceptionally(throwable);
            } else if (!Boolean.TRUE.equals(succeeded)) {
                operationResult.completeExceptionally(new IllegalStateException(
                    "Inventory save coordinator rejected external operation for account " + accountId
                ));
            } else {
                operationResult.complete(completedResult.get());
            }
        });
        return operationResult;
    }

    /**
     * 外部原子操作の開始前に、同一 account の保存済み baseline だけを取得します。
     * <p>
     * 成功後も未解決境界は維持するため、呼び出し側は API 応答待機中に autosave や logout save が
     * 操作前 state を保存しないよう保護されます。取得した handle は
     * {@link #completePreparedExternalOperation(PreparedExternalOperation, Function)} で成功完了するか、
     * API が操作を受理していないと確定した場合に
     * {@link #abandonPreparedExternalOperation(PreparedExternalOperation)} で明示的に解除してください。
     * 通信失敗など API transaction の結果が不明な場合は、同じ handle を保持して結果照会または冪等再送を続けます。
     *
     * @param accountId 対象アカウント ID
     * @return 保存済み baseline と対象 state を保持する handle の future
     * @throws IllegalStateException 対象 state が未ロード、または pre-save を完了できない場合
     */
    public @NotNull CompletableFuture<PreparedExternalOperation> prepareExternalOperationAfterSave(
        @NotNull UUID accountId
    ) {
        UUID boundaryToken = claimExternalBoundary(accountId, null, false);
        if (boundaryToken == null) {
            CompletableFuture<PreparedExternalOperation> rejected = new CompletableFuture<>();
            rejected.completeExceptionally(new ExternalOperationPendingException(accountId));
            return rejected;
        }
        PlayerInventoryState expectedState = stateRegistry.get(accountId);
        CompletableFuture<PreparedExternalOperation> preparedResult = new CompletableFuture<>();
        if (expectedState == null) {
            releaseExternalBoundary(accountId, boundaryToken);
            preparedResult.completeExceptionally(
                new IllegalStateException("Inventory state is not loaded for account " + accountId)
            );
            return preparedResult;
        }

        expectedState.markDirty();
        boolean boundaryAdded = true;
        AtomicReference<InventoryPersistence.PersistedInventoryBaseline> baselineReference = new AtomicReference<>();
        CompletableFuture<Boolean> laneResult = enqueue(accountId, false, () -> {
            if (stateRegistry.get(accountId) != expectedState) {
                if (boundaryAdded) {
                    releaseExternalBoundary(accountId, boundaryToken);
                }
                throw new IllegalStateException("Inventory state generation changed for account " + accountId);
            }
            try {
                baselineReference.set(awaitStablePreSave(accountId, expectedState));
                return true;
            } catch (RuntimeException | Error preSaveFailure) {
                if (boundaryAdded) {
                    releaseExternalBoundary(accountId, boundaryToken);
                }
                throw preSaveFailure;
            }
        });
        laneResult.whenComplete((succeeded, throwable) -> {
            if (throwable != null) {
                if (boundaryAdded) {
                    releaseExternalBoundary(accountId, boundaryToken);
                }
                preparedResult.completeExceptionally(throwable);
            } else if (!Boolean.TRUE.equals(succeeded) || baselineReference.get() == null) {
                if (boundaryAdded) {
                    releaseExternalBoundary(accountId, boundaryToken);
                }
                preparedResult.completeExceptionally(new IllegalStateException(
                    "Inventory save coordinator rejected external operation for account " + accountId
                ));
            } else {
                preparedResult.complete(new PreparedExternalOperation(
                    accountId,
                    expectedState,
                    baselineReference.get(),
                    boundaryToken
                ));
            }
        });
        return preparedResult;
    }

    /**
     * 事前保存済み handle の同一 account lane で API 正本照合と再保存を完了します。
     * <p>
     * operation が例外になった場合は、API transaction が確定済みの可能性を保護するため未解決境界を
     * 解除しません。同じ handle と operation ID の API replay で再試行し、再同期と保存が成功した時だけ
     * 境界を解除します。operation が正常終了した後の保存失敗では、その結果を handle に保持し、
     * 再試行時は保存だけを行います。同一 handle の再試行には同じ処理と結果型を使用してください。
     *
     * @param prepared {@link #prepareExternalOperationAfterSave(UUID)} が返した handle
     * @param operation API 正本照合を行う処理
     * @param <T> 処理結果型
     * @return 再同期・保存を完了した結果 future
     * @throws IllegalStateException handle が無効、または対象 state 世代が変化した場合
     */
    public <T> @NotNull CompletableFuture<T> completePreparedExternalOperation(
        @NotNull PreparedExternalOperation prepared,
        @NotNull Function<InventoryPersistence.PersistedInventoryBaseline, T> operation
    ) {
        UUID accountId = prepared.accountId();
        CompletableFuture<T> operationResult = new CompletableFuture<>();
        if (!ownsExternalBoundary(accountId, prepared.boundaryToken())) {
            operationResult.completeExceptionally(new IllegalStateException(
                "External operation is no longer unresolved for account " + accountId
            ));
            return operationResult;
        }
        AtomicReference<T> completedResult = new AtomicReference<>();
        CompletableFuture<Boolean> laneResult = enqueue(accountId, false, () -> {
            if (!ownsExternalBoundary(accountId, prepared.boundaryToken())) {
                throw new IllegalStateException("External operation boundary changed for account " + accountId);
            }
            if (stateRegistry.get(accountId) != prepared.state()) {
                throw new IllegalStateException("Inventory state generation changed for account " + accountId);
            }
            T result = prepared.applyOnce(operation);
            completedResult.set(result);
            persistMergedStateUntilStable(accountId, prepared.state(), prepared.boundaryToken());
            return true;
        });
        laneResult.whenComplete((succeeded, throwable) -> {
            if (throwable != null) {
                operationResult.completeExceptionally(throwable);
            } else if (!Boolean.TRUE.equals(succeeded)) {
                operationResult.completeExceptionally(new IllegalStateException(
                    "Inventory save coordinator rejected external operation for account " + accountId
                ));
            } else {
                operationResult.complete(completedResult.get());
            }
        });
        return operationResult;
    }

    /**
     * API transaction が開始されていない、または拒否されたと確定した事前保存 handle を破棄します。
     * 結果不明の通信失敗では呼び出さず、結果照会または冪等再送まで境界を保持します。
     *
     * @param prepared 破棄する handle
     */
    public void abandonPreparedExternalOperation(@NotNull PreparedExternalOperation prepared) {
        if (stateRegistry.get(prepared.accountId()) == prepared.state()) {
            releaseExternalBoundary(prepared.accountId(), prepared.boundaryToken());
        }
    }

    private @NotNull InventoryPersistence.PersistedInventoryBaseline awaitStablePreSave(
        @NotNull UUID accountId,
        @NotNull PlayerInventoryState expectedState
    ) {
        long deadlineNanos = externalOperationDeadline();
        long retryDelayMillis = EXTERNAL_SAVE_RETRY_INITIAL_MILLIS;
        while (true) {
            if (stateRegistry.get(accountId) != expectedState) {
                throw new IllegalStateException("Inventory state generation changed for account " + accountId);
            }
            if (persistence.isPlayerStateBlocked(accountId)) {
                throw new PlayerStateAcknowledgementException(
                    new IllegalStateException("Player state acknowledgement is blocked"));
            }
            InventoryPersistence.PersistedInventoryBaseline baseline =
                persistence.saveNowWithBaseline(expectedState);
            if (baseline != null && baseline.accountId().equals(accountId)) {
                return baseline;
            }
            if (persistence.isPlayerStateBlocked(accountId)) {
                throw new PlayerStateAcknowledgementException(
                    new IllegalStateException("Player state acknowledgement became blocked"));
            }
            String phase = "処理前";
            ensureExternalOperationWithinDeadline(accountId, deadlineNanos, phase);
            if (persistence.hasPendingSnapshot(accountId)) {
                Logger.warn(LogId.W_5255, accountId);
            } else {
                Logger.debug(LogId.D_5260, accountId);
            }
            waitForExternalSaveRetry(accountId, retryDelayMillis, deadlineNanos, phase);
            retryDelayMillis = Math.min(EXTERNAL_SAVE_RETRY_MAX_MILLIS, retryDelayMillis * 2L);
        }
    }

    private void persistMergedStateUntilStable(
        @NotNull UUID accountId,
        @NotNull PlayerInventoryState expectedState,
        @NotNull UUID boundaryToken
    ) {
        long deadlineNanos = externalOperationDeadline();
        long retryDelayMillis = EXTERNAL_SAVE_RETRY_INITIAL_MILLIS;
        while (true) {
            if (stateRegistry.get(accountId) != expectedState) {
                throw new IllegalStateException(
                    "Inventory state generation changed after external operation for account " + accountId
                );
            }
            boolean saved = persistence.saveNow(expectedState);
            synchronized (expectedState) {
                if (stateRegistry.get(accountId) != expectedState) {
                    throw new IllegalStateException(
                        "Inventory state generation changed after external operation for account " + accountId
                    );
                }
                if (saved && !persistence.hasPendingChanges(expectedState)) {
                    releaseExternalBoundary(accountId, boundaryToken);
                    return;
                }
            }
            String phase = "処理後";
            ensureExternalOperationWithinDeadline(accountId, deadlineNanos, phase);
            if (saved) {
                Logger.debug(LogId.D_5260, accountId);
            } else {
                Logger.warn(LogId.W_5255, accountId);
            }
            waitForExternalSaveRetry(accountId, retryDelayMillis, deadlineNanos, phase);
            retryDelayMillis = Math.min(EXTERNAL_SAVE_RETRY_MAX_MILLIS, retryDelayMillis * 2L);
        }
    }

    private long externalOperationDeadline() {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(externalOperationTimeoutMillis);
    }

    private static void ensureExternalOperationWithinDeadline(
        @NotNull UUID accountId,
        long deadlineNanos,
        @NotNull String phase
    ) {
        if (System.nanoTime() >= deadlineNanos) {
            throw externalSaveTimedOut(accountId, phase);
        }
    }

    /** 期限内で次の保存を待機し、期限に達した場合は処理段階を記録して打ち切ります。 */
    private static void waitForExternalSaveRetry(
        @NotNull UUID accountId,
        long delayMillis,
        long deadlineNanos,
        @NotNull String phase
    ) {
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0L) {
            throw externalSaveTimedOut(accountId, phase);
        }
        long remainingMillis = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos));
        try {
            TimeUnit.MILLISECONDS.sleep(Math.min(Math.max(1L, delayMillis), remainingMillis));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                "Inventory reconciliation save interrupted for account " + accountId,
                interrupted
            );
        }
    }

    /** 保存再試行の期限切れを記録し、呼び出し元へ渡す例外を生成します。 */
    private static ExternalOperationTimeoutException externalSaveTimedOut(@NotNull UUID accountId, @NotNull String phase) {
        Logger.warn(LogId.W_5261, accountId, phase);
        return new ExternalOperationTimeoutException(accountId, phase);
    }

    /** 外部操作の正本境界を保ったまま、保存再試行を打ち切る例外です。 */
    public static final class ExternalOperationTimeoutException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        public ExternalOperationTimeoutException(@NotNull UUID accountId, @NotNull String phase) {
            super("External operation save timed out for account " + accountId + " (" + phase + ")");
        }
    }

    /**
     * ログアウト保存より前に完了させるセッション終了時の状態補償を、同一アカウントの保存キューへ登録します。
     * <p>
     * 呼び出し側は {@link #saveOnLogout(UUID, PlayerInventoryState, Runnable)} より先に登録してください。
     * 補償処理は非同期 executor 上で一件ずつ実行され、{@code false} の返却や例外で失敗しても
     * 後続のログアウト保存は継続します。例外は返却 future へ伝播します。
     *
     * @param accountId 対象アカウント ID
     * @param reconciliation セッション中の進行処理を確定または補償する処理
     * @return 補償処理の結果を返す future
     */
    public @NotNull CompletableFuture<Boolean> enqueueLogoutReconciliation(
        @NotNull UUID accountId,
        @NotNull Supplier<Boolean> reconciliation
    ) {
        return enqueue(accountId, false, reconciliation);
    }

    /**
     * ログアウト保存を、同一アカウントの先行保存完了後に実行します。
     * <p>
     * 保存成功時だけ state と永続化補助キャッシュを解放します。失敗時は dirty を戻して
     * state をレジストリへ残すため、後続のオートセーブで再試行できます。
     *
     * @param accountId 対象アカウント ID
     * @param expectedState ログアウトしたセッションの state。未ロード時は {@code null}
     * @param logoutSave API 永続化を行うログアウト保存処理
     * @return インベントリ変更を残さず保存できた場合 {@code true} となる future
     */
    public @NotNull CompletableFuture<Boolean> saveOnLogout(
        @NotNull UUID accountId,
        @Nullable PlayerInventoryState expectedState,
        @NotNull Runnable logoutSave
    ) {
        return saveOnLogoutWithResult(accountId, expectedState, () -> {
            logoutSave.run();
            return true;
        });
    }

    /**
     * 結果を返すログアウト保存を、同一アカウントの先行保存完了後に実行します。
     * <p>
     * インベントリ以外の保存結果も含めて成功判定を行うため、アカウント切替など、旧セッションの
     * 全保存成功を要求する処理から使用します。
     *
     * @param accountId 対象アカウント ID
     * @param expectedState ログアウトしたセッションの state。未ロード時は {@code null}
     * @param logoutSave API 永続化を行い、成功した場合 {@code true} を返すログアウト保存処理
     * @return すべての保存が成功した場合 {@code true} となる future
     */
    public @NotNull CompletableFuture<Boolean> saveOnLogoutWithResult(
        @NotNull UUID accountId,
        @Nullable PlayerInventoryState expectedState,
        @NotNull Supplier<Boolean> logoutSave
    ) {
        // debounce 待ちの通常保存を logout より前の lane job に確定し、
        // state 解放後に遅延 task だけが残ることを防ぎます。
        flushScheduledAuto(accountId);
        CompletableFuture<Boolean> future = enqueue(accountId, false, () -> {
            if (unresolvedExternalOperations.containsKey(accountId)) {
                if (expectedState != null) {
                    expectedState.restoreDirty();
                }
                return false;
            }
            boolean logoutSucceeded = Boolean.TRUE.equals(logoutSave.get());
            boolean inventorySucceeded = expectedState == null || !persistence.hasPendingChanges(expectedState);
            boolean succeeded = logoutSucceeded && inventorySucceeded;
            if (!succeeded) {
                if (expectedState != null) {
                    expectedState.restoreDirty();
                }
                Logger.warn(LogId.W_5256, accountId);
            }
            return succeeded;
        });
        future.whenComplete((succeeded, throwable) -> {
            if (throwable != null) {
                if (expectedState != null) {
                    expectedState.restoreDirty();
                    retainAfterFailure(accountId, expectedState);
                }
                return;
            }
            if (expectedState == null) {
                return;
            }
            if (!Boolean.TRUE.equals(succeeded)) {
                retainAfterFailure(accountId, expectedState);
                return;
            }
            releasePersistedState(accountId, expectedState);
        });
        return future;
    }

    /**
     * ログアウト保存失敗後の state がオートセーブで正常化した場合に遅延解放します。
     *
     * @param state オートセーブを終えた state
     */
    public void cleanupAfterRetry(@NotNull PlayerInventoryState state) {
        UUID accountId = state.getAccountId();
        if (unresolvedExternalOperations.containsKey(accountId) || persistence.hasPendingChanges(state)) {
            return;
        }
        boolean removed;
        synchronized (retainedStateLock) {
            RetainedStateSlot slot = retainedStates.get(accountId);
            if (slot == null || slot.state != state || slot.claimed) {
                return;
            }
            retainedStates.remove(accountId);
            removed = stateRegistry.remove(accountId, state);
        }
        if (removed) {
            persistence.clearAccount(accountId);
        }
    }

    /**
     * 呼び出し時点までに同一アカウントへ登録された保存の後ろへバリアを追加します。
     * 再ログイン時は、この future の完了後に永続化済み state を読み込んでください。
     *
     * @param accountId 対象アカウント ID
     * @return 先行保存がすべて完了したときに完了する future
     */
    public @NotNull CompletableFuture<Void> awaitQueuedSaves(@NotNull UUID accountId) {
        CompletableFuture<Void> recovery = recoveryCompletionBarriers.get(accountId);
        if (recovery != null) {
            return recovery;
        }
        flushScheduledAuto(accountId);
        CompletableFuture<Boolean> barrier = new CompletableFuture<>();
        synchronized (laneLock) {
            SaveLane lane = lanes.get(accountId);
            if (lane == null) {
                return CompletableFuture.completedFuture(null);
            }
            lane.jobs.addLast(new SaveJob(false, () -> true, barrier));
        }
        return barrier.thenApply(ignored -> null);
    }

    /**
     * 呼び出し時点までに同一アカウントへ登録された保存の後ろへ、失敗を伝播するバリアを追加します。
     * <p>
     * 通常の再ログインで使用する {@link #awaitQueuedSaves(UUID)} は、既存仕様どおり先行保存の
     * {@code false} を呼び出し側へ伝播しません。一方、アカウント切替では旧セッションを破棄するため、
     * 先行保存の {@code false} または例外を検知して切替を中止する必要があります。
     *
     * @param accountId 対象アカウント ID
     * @return 先行保存がすべて成功したときに完了し、失敗時は例外完了する future
     */
    public @NotNull CompletableFuture<Void> awaitQueuedSavesOrThrow(@NotNull UUID accountId) {
        flushScheduledAuto(accountId);
        CompletableFuture<Boolean> barrier = new CompletableFuture<>();
        List<CompletableFuture<Boolean>> priorResults;
        boolean startDrain = false;
        SaveLane lane;
        synchronized (laneLock) {
            lane = lanes.get(accountId);
            if (lane == null) {
                return CompletableFuture.completedFuture(null);
            }

            priorResults = new ArrayList<>();
            if (lane.inFlight != null) {
                priorResults.addAll(lane.inFlight.results);
            }
            for (SaveJob job : lane.jobs) {
                priorResults.addAll(job.results);
            }
            lane.jobs.addLast(new SaveJob(false, () -> {
                for (CompletableFuture<Boolean> priorResult : priorResults) {
                    if (!Boolean.TRUE.equals(priorResult.join())) {
                        throw new IllegalStateException(
                            "A prior account save failed for account " + accountId
                        );
                    }
                }
                return true;
            }, barrier));
            if (!lane.running) {
                lane.running = true;
                startDrain = true;
            }
        }
        if (startDrain) {
            SaveLane scheduledLane = lane;
            try {
                asyncExecutor.execute(() -> drain(accountId, scheduledLane));
            } catch (Throwable throwable) {
                failLane(accountId, scheduledLane, throwable);
            }
        }
        return barrier.thenApply(ignored -> null);
    }

    /**
     * API側の原子操作結果または正本照合が未確定で、ローカルstateを保存してはならないか返します。
     *
     * @param accountId 対象アカウントID
     * @return 未確定操作を保持している場合 {@code true}
     */
    public boolean hasUnresolvedExternalOperation(@NotNull UUID accountId) {
        return unresolvedExternalOperations.containsKey(accountId);
    }

    /**
     * 管理編集の退避保存へ向けて新規変更を停止します。
     * 実行中の外部操作は既存の所有トークンで完了できます。
     *
     * @param accountId 退避対象のアカウント
     */
    public void beginAdminEditDrain(@NotNull UUID accountId) {
        synchronized (unresolvedBoundaryLock) {
            adminEditDrainingAccounts.add(accountId);
        }
    }

    /** 管理編集セッションの終了後に、退避による変更停止を解除します。 */
    public void endAdminEditDrain(@NotNull UUID accountId) {
        synchronized (unresolvedBoundaryLock) {
            adminEditDrainingAccounts.remove(accountId);
        }
    }

    /**
     * 保存不能になった account の旧 runtime state を、進行中の外部操作が終了してから破棄します。
     * <p>
     * この呼出し以降、同じ account の新規保存・経済操作は受け付けません。すでに API I/O を
     * 実行している lane job または外部操作境界がある場合は、それらの終了を待ってから
     * {@link InventoryPersistence#discardBlockedAccount(UUID)} を呼びます。呼出し側は完了後に
     * 新しいログイン state を構築し、{@link #finishAccountRecovery(UUID)} で受付を再開してください。
     *
     * @param accountId 破棄する account ID
     * @return 旧 state と保存補助 cache の破棄が完了した future
     */
    public @NotNull CompletableFuture<Void> discardAccountForRecovery(@NotNull UUID accountId) {
        CompletableFuture<Void> requested = new CompletableFuture<>();
        CompletableFuture<Void> existing = recoveryDisposals.putIfAbsent(accountId, requested);
        if (existing != null) {
            return existing;
        }
        recoveryCompletionBarriers.putIfAbsent(accountId, new CompletableFuture<>());
        recoveryAccounts.add(accountId);

        List<CompletableFuture<Boolean>> cancelledResults = new ArrayList<>();
        synchronized (laneLock) {
            AutoSaveBatch scheduled = scheduledAutoSaves.remove(accountId);
            if (scheduled != null) {
                cancelledResults.addAll(scheduled.results);
            }
            SaveLane lane = lanes.get(accountId);
            if (lane != null) {
                for (SaveJob queued : lane.jobs) {
                    cancelledResults.addAll(queued.results);
                }
                lane.jobs.clear();
            }
        }
        cancelledResults.forEach(result -> result.complete(false));
        completeRecoveryDisposalIfReady(accountId);
        return requested;
    }

    /**
     * 復旧用の再ロード完了後に、対象 account の通常操作受付を再開します。
     *
     * @param accountId 復旧を終了する account ID
     */
    public void finishAccountRecovery(@NotNull UUID accountId) {
        recoveryAccounts.remove(accountId);
        recoveryDisposals.remove(accountId);
        CompletableFuture<Void> barrier = recoveryCompletionBarriers.remove(accountId);
        if (barrier != null) {
            barrier.complete(null);
        }
    }

    /**
     * 外部取引の受付と排他的に、通信を伴わないローカル変更を実行します。
     * @param accountId 更新対象アカウント
     * @param mutation 呼出元がstateロックを保持して実行する短い計算・変更
     * @return 変更の戻り値
     * @throws ExternalOperationPendingException 外部取引の確定待ちの場合
     */
    public <T> T executeLocalMutation(@NotNull UUID accountId, @NotNull Supplier<T> mutation) {
        synchronized (unresolvedBoundaryLock) {
            boolean ownsCriticalBoundary = accountId.equals(criticalMutationAccount.get());
            if (closing || recoveryAccounts.contains(accountId)
                || !ownsCriticalBoundary && adminEditDrainingAccounts.contains(accountId)
                || !ownsCriticalBoundary && unresolvedExternalOperations.containsKey(accountId)
                || persistence.isPlayerStateBlocked(accountId)) {
                throw new ExternalOperationPendingException(accountId);
            }
            notifyMutationObserver(accountId, mutation);
            return mutation.get();
        }
    }

    /** observer の失敗が player-state 操作を妨げないよう通知します。 */
    private void notifyMutationObserver(@NotNull UUID accountId, @NotNull Supplier<?> mutation) {
        try {
            mutationObserver.accept(accountId, mutation.getClass().getName());
        } catch (RuntimeException ignored) {
            // 診断の失敗でゲーム操作を失敗させない。
        }
    }

    /**
     * ローカル消費と結果を同一state lockで即時確定し、保存完了を待たずに返します。
     * 外部取引中・保存競合時は変更を拒否し、確定後の通信失敗ではローカル結果を取り消しません。
     * @param accountId 対象アカウント
     * @param mutation 通信・Bukkit APIを含まず、失敗時は自身で部分変更を復元する処理
     * @param <T> 結果型
     * @return ローカル確定済み結果、またはローカル検証失敗のfuture
     */
    public <T> @NotNull CompletableFuture<T> executeResponsiveMutation(
        @NotNull UUID accountId, @NotNull Supplier<T> mutation
    ) {
        PlayerInventoryState state = stateRegistry.get(accountId);
        if (state == null) return rejectedExternalOperation(accountId);
        final T result;
        try {
            synchronized (state) {
                result = executeLocalMutation(accountId, () -> {
                    if (stateRegistry.get(accountId) != state) {
                        throw new IllegalStateException("Player state generation changed: " + accountId);
                    }
                    return mutation.get();
                });
            }
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        try {
            saveAuto(state);
        } catch (RuntimeException schedulingFailure) {
            // 完成した状態はdirtyのまま保持し、次の保存境界へ渡す。
            Logger.warn(LogId.W_5252, accountId, failureReason(schedulingFailure));
        }
        return CompletableFuture.completedFuture(result);
    }

    /**
     * 重要操作を account lane で排他実行し、完成状態の SQL ACK 後にだけ結果を返します。
     * 通信失敗または確定した保存失敗では mutation が返した補償処理を同じ排他境界内で実行します。
     * SQL 完了後に ACK だけを確定できない場合は状態を維持して account を保留し、補償処理を実行しません。
     */
    public <T> @NotNull CompletableFuture<T> executeCriticalMutation(
        @NotNull UUID accountId,
        @NotNull Supplier<CriticalMutation<T>> mutation
    ) {
        UUID boundaryToken = claimExternalBoundary(accountId, null, false);
        if (boundaryToken == null || persistence.isPlayerStateBlocked(accountId)) {
            if (boundaryToken != null) releaseExternalBoundary(accountId, boundaryToken);
            return rejectedExternalOperation(accountId);
        }
        PlayerInventoryState expectedState = stateRegistry.get(accountId);
        if (expectedState == null) {
            releaseExternalBoundary(accountId, boundaryToken);
            return rejectedExternalOperation(accountId);
        }

        flushScheduledAuto(accountId);
        CompletableFuture<T> result = new CompletableFuture<>();
        AtomicReference<T> completed = new AtomicReference<>();
        CompletableFuture<Boolean> laneResult = enqueue(accountId, false, () -> {
            if (stateRegistry.get(accountId) != expectedState) {
                throw new IllegalStateException("Player state generation changed for account " + accountId);
            }
            // capture中に増えた通常変更も次便で確定し、補償点を安定したSQL保存状態にする。
            try {
                awaitStablePreSave(accountId, expectedState);
            } catch (RuntimeException preSaveFailure) {
                throw new CriticalPlayerStateSaveException(accountId, "pre-save failed", preSaveFailure);
            }

            CriticalMutation<T> change = null;
            criticalMutationAccount.set(accountId);
            try {
                change = mutation.get();
                if (change == null) {
                    throw new IllegalStateException("Critical mutation did not return a result");
                }
                if (!saveCriticalUntilResolved(expectedState)) {
                    change.rollback().run();
                    throw new CriticalPlayerStateSaveException(accountId, "commit save failed");
                }
                completed.set(change.result());
                return true;
            } catch (RuntimeException | Error failure) {
                if (change != null && !(failure instanceof CriticalPlayerStateSaveException)
                    && !(failure instanceof PlayerStateAcknowledgementException)
                    && !(failure instanceof PlayerStateOutcomeUnknownException)) {
                    try {
                        change.rollback().run();
                    } catch (RuntimeException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                    }
                }
                throw failure;
            } finally {
                criticalMutationAccount.remove();
            }
        });
        laneResult.whenComplete((succeeded, failure) -> {
            if (!(failure instanceof PlayerStateOutcomeUnknownException)) {
                releaseExternalBoundary(accountId, boundaryToken);
            }
            if (failure != null) result.completeExceptionally(failure);
            else if (!Boolean.TRUE.equals(succeeded)) {
                result.completeExceptionally(new CriticalPlayerStateSaveException(accountId, "lane rejected"));
            } else result.complete(completed.get());
        });
        return result;
    }

    /** 結果不明では同一snapshotを保持し、保存laneと外部操作境界を解放せず確定結果を回収します。 */
    private boolean saveCriticalUntilResolved(@NotNull PlayerInventoryState state) {
        while (true) {
            try {
                return persistence.saveCriticalNow(state);
            } catch (PlayerStateOutcomeUnknownException unresolved) {
                if (closing || Thread.currentThread().isInterrupted()) throw unresolved;
                try {
                    TimeUnit.MILLISECONDS.sleep(EXTERNAL_SAVE_RETRY_MAX_MILLIS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new PlayerStateOutcomeUnknownException(interrupted);
                }
            }
        }
    }

    private void scheduleBackgroundSave(@NotNull PlayerInventoryState expectedState) {
        UUID accountId = expectedState.getAccountId();
        if (closing || recoveryAccounts.contains(accountId) || persistence.isPlayerStateBlocked(accountId)
            || !backgroundRetries.add(accountId)) return;
        CompletableFuture.delayedExecutor(1L, TimeUnit.SECONDS, asyncExecutor).execute(() -> {
            backgroundRetries.remove(accountId);
            PlayerInventoryState state = stateRegistry.get(accountId);
            if (!closing && !recoveryAccounts.contains(accountId) && state == expectedState) saveAuto(state);
        });
    }

    /** ローカル保留ファイル廃止後の停止互換フックです。 */
    public @NotNull CompletableFuture<Void> flushLocalCheckpoints() {
        return CompletableFuture.completedFuture(null);
    }

    private @Nullable UUID claimExternalBoundary(
        @NotNull UUID accountId,
        @Nullable UUID requestedToken,
        boolean allowExistingBoundary
    ) {
        synchronized (unresolvedBoundaryLock) {
            if ((recoveryAccounts.contains(accountId) || adminEditDrainingAccounts.contains(accountId))
                && !allowExistingBoundary) {
                return null;
            }
            UUID currentToken = unresolvedExternalOperations.get(accountId);
            if (allowExistingBoundary) {
                // recovery は、先行 operation の pending 境界を再確認したうえで同じ境界を
                // 取り戻す。通常は既に存在するが、先行 lane の失敗処理と recovery の受付が
                // 競合して一瞬解除された場合も、同じ operation ID の回復を永久に拒否しない。
                if (currentToken != null
                    && (requestedToken == null || requestedToken.equals(currentToken))) {
                    return currentToken;
                }
                if (currentToken != null) return null;
                UUID recoveryToken = requestedToken == null ? UUID.randomUUID() : requestedToken;
                unresolvedExternalOperations.put(accountId, recoveryToken);
                return recoveryToken;
            }
            if (currentToken != null) {
                return null;
            }
            UUID boundaryToken = requestedToken == null ? UUID.randomUUID() : requestedToken;
            unresolvedExternalOperations.put(accountId, boundaryToken);
            return boundaryToken;
        }
    }

    private void releaseExternalBoundary(@NotNull UUID accountId, @NotNull UUID boundaryToken) {
        unresolvedExternalOperations.remove(accountId, boundaryToken);
        completeRecoveryDisposalIfReady(accountId);
    }

    /** 復旧中の account に旧 I/O が残っていなければ、旧 state を破棄します。 */
    private void completeRecoveryDisposalIfReady(@NotNull UUID accountId) {
        CompletableFuture<Void> disposal = recoveryDisposals.get(accountId);
        if (disposal == null || disposal.isDone() || unresolvedExternalOperations.containsKey(accountId)) {
            return;
        }
        synchronized (disposal) {
            if (disposal.isDone() || unresolvedExternalOperations.containsKey(accountId)) {
                return;
            }
            synchronized (laneLock) {
                SaveLane lane = lanes.get(accountId);
                if (lane != null && lane.inFlight != null) {
                    return;
                }
            }
            try {
                synchronized (retainedStateLock) {
                    retainedStates.remove(accountId);
                    stateRegistry.remove(accountId);
                }
                backgroundRetries.remove(accountId);
                persistence.discardBlockedAccount(accountId);
                disposal.complete(null);
            } catch (RuntimeException failure) {
                disposal.completeExceptionally(failure);
            }
        }
    }

    private boolean ownsExternalBoundary(@NotNull UUID accountId, @NotNull UUID boundaryToken) {
        return boundaryToken.equals(unresolvedExternalOperations.get(accountId));
    }

    private static <T> @NotNull CompletableFuture<T> rejectedExternalOperation(@NotNull UUID accountId) {
        CompletableFuture<T> rejected = new CompletableFuture<>();
        rejected.completeExceptionally(new ExternalOperationPendingException(accountId));
        return rejected;
    }

    /**
     * ログアウト保存に失敗して保持中の state を世代付き lease として取得します。
     * <p>
     * state 自体は保持一覧から外さず、同一アカウントの後続ログイン試行にも同じ state を渡します。
     * 後続試行が取得した時点で lease 世代が進むため、旧試行の解放処理は後続 lease を変更できません。
     *
     * @param accountId 対象アカウント ID
     * @return 引き継げる state の lease。保持中でなければ {@code null}
     */
    public @Nullable RetainedStateLease claimRetainedState(@NotNull UUID accountId) {
        synchronized (retainedStateLock) {
            RetainedStateSlot slot = retainedStates.get(accountId);
            if (slot == null) {
                return null;
            }
            if (stateRegistry.get(accountId) != slot.state) {
                retainedStates.remove(accountId);
                return null;
            }
            slot.generation++;
            slot.claimed = true;
            return new RetainedStateLease(accountId, slot.state, slot.generation);
        }
    }

    /**
     * 中断されたログイン試行の retained-state lease を解放します。
     * より新しい世代が取得済みの場合は何も変更しません。
     *
     * @param lease 解放する lease
     * @return 現在世代の lease を解放できた場合は {@code true}
     */
    public boolean releaseRetainedStateLease(@NotNull RetainedStateLease lease) {
        synchronized (retainedStateLock) {
            RetainedStateSlot slot = retainedStates.get(lease.accountId());
            if (!matchesClaimedLease(slot, lease)) {
                return false;
            }
            slot.claimed = false;
            return true;
        }
    }

    /**
     * ログイン反映に成功した retained-state lease を確定し、保持対象から外します。
     * registry 上の state はオンラインセッションの正本として維持します。
     *
     * @param lease 確定する lease
     * @return 現在世代の lease を確定できた場合は {@code true}
     */
    public boolean commitRetainedStateLease(@NotNull RetainedStateLease lease) {
        synchronized (retainedStateLock) {
            RetainedStateSlot slot = retainedStates.get(lease.accountId());
            if (!matchesClaimedLease(slot, lease)
                || stateRegistry.get(lease.accountId()) != lease.state()) {
                return false;
            }
            retainedStates.remove(lease.accountId());
            return true;
        }
    }

    private void retainAfterFailure(
        @NotNull UUID accountId,
        @NotNull PlayerInventoryState state
    ) {
        synchronized (retainedStateLock) {
            if (stateRegistry.get(accountId) != state) {
                return;
            }
            RetainedStateSlot current = retainedStates.get(accountId);
            if (current == null || current.state != state) {
                retainedStates.put(accountId, new RetainedStateSlot(state));
            }
        }
    }

    private void releasePersistedState(
        @NotNull UUID accountId,
        @NotNull PlayerInventoryState state
    ) {
        boolean removed;
        synchronized (retainedStateLock) {
            RetainedStateSlot slot = retainedStates.get(accountId);
            if (slot != null && (slot.state != state || slot.claimed)) {
                return;
            }
            if (slot != null) {
                retainedStates.remove(accountId);
            }
            removed = stateRegistry.remove(accountId, state);
        }
        if (removed) {
            persistence.clearAccount(accountId);
        }
    }

    private boolean matchesClaimedLease(
        @Nullable RetainedStateSlot slot,
        @NotNull RetainedStateLease lease
    ) {
        return slot != null
            && slot.claimed
            && slot.state == lease.state()
            && slot.generation == lease.generation();
    }

    /**
     * プラグイン停止時の保存 drain を開始し、以後の新規保存要求を拒否します。
     * <p>
     * 本メソッドより前に受理した要求はそのままキューで完了します。以後に各 enqueue API が
     * 受け取った要求は完了済み {@code false} の future を返し、新しい lane を作りません。
     * producer を停止してから本メソッドを呼び、その後に {@link #awaitPendingWrites(long)} で
     * 受理済み要求の完了を待機してください。複数回呼び出しても状態は変わりません。
     */
    public void beginClosing() {
        synchronized (laneLock) {
            closing = true;
        }
    }

    /**
     * プラグイン停止前に、登録済みの保存キューが空になるまで待機します。
     *
     * @param timeoutMillis 最大待機時間
     * @return 期限内に全キューが完了した場合 {@code true}
     */
    public boolean awaitPendingWrites(long timeoutMillis) {
        List<UUID> scheduledAccountIds;
        synchronized (laneLock) {
            scheduledAccountIds = List.copyOf(scheduledAutoSaves.keySet());
        }
        scheduledAccountIds.forEach(this::flushScheduledAuto);
        long deadlineNanos = System.nanoTime()
            + TimeUnit.MILLISECONDS.toNanos(Math.max(1L, timeoutMillis));
        List<UUID> accountIds;
        synchronized (laneLock) {
            accountIds = List.copyOf(lanes.keySet());
        }
        if (accountIds.isEmpty()) {
            return true;
        }
        CompletableFuture<?>[] barriers = accountIds.stream()
            .map(this::awaitQueuedSaves)
            .toArray(CompletableFuture[]::new);
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0L) {
            accountIds.forEach(accountId ->
                Logger.warn(LogId.W_5257, accountId)
            );
            return false;
        }
        try {
            CompletableFuture.allOf(barriers).get(remainingNanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException timeout) {
            accountIds.forEach(accountId ->
                Logger.warn(LogId.W_5257, accountId)
            );
            return false;
        } catch (Exception failure) {
            accountIds.forEach(accountId ->
                Logger.warn(LogId.W_5252, accountId, failureReason(failure))
            );
            return false;
        }
        return true;
    }

    private @NotNull CompletableFuture<Boolean> enqueue(
        @NotNull UUID accountId,
        boolean coalesced,
        @NotNull Supplier<Boolean> operation
    ) {
        return enqueue(accountId, coalesced, operation, false);
    }

    private @NotNull CompletableFuture<Boolean> enqueue(
        @NotNull UUID accountId,
        boolean coalesced,
        @NotNull Supplier<Boolean> operation,
        boolean allowDuringRecovery
    ) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        boolean startDrain = false;
        SaveLane lane;
        synchronized (laneLock) {
            if (closing || recoveryAccounts.contains(accountId) && !allowDuringRecovery) {
                result.complete(false);
                return result;
            }
            lane = lanes.computeIfAbsent(accountId, ignored -> new SaveLane());
            SaveJob coalescingTarget = coalesced ? lane.pendingCoalescedJob() : null;
            if (coalescingTarget == null) {
                lane.jobs.addLast(new SaveJob(coalesced, operation, result));
            } else {
                coalescingTarget.results.add(result);
            }
            if (!lane.running) {
                lane.running = true;
                startDrain = true;
            }
        }
        if (startDrain) {
            SaveLane scheduledLane = lane;
            try {
                asyncExecutor.execute(() -> drain(accountId, scheduledLane));
            } catch (Throwable throwable) {
                failLane(accountId, scheduledLane, throwable);
            }
        }
        return result;
    }

    private void failLane(@NotNull UUID accountId, @NotNull SaveLane lane, @NotNull Throwable throwable) {
        List<SaveJob> failedJobs;
        synchronized (laneLock) {
            failedJobs = new ArrayList<>(lane.jobs);
            lane.jobs.clear();
            lane.running = false;
            lanes.remove(accountId, lane);
        }
        Logger.warn(LogId.W_5252, accountId, failureReason(throwable));
        failedJobs.forEach(job ->
            job.results.forEach(result -> result.completeExceptionally(throwable))
        );
    }

    private void drain(@NotNull UUID accountId, @NotNull SaveLane lane) {
        while (true) {
            SaveJob job;
            synchronized (laneLock) {
                job = lane.jobs.pollFirst();
                if (job == null) {
                    lane.running = false;
                    lanes.remove(accountId, lane);
                    return;
                }
                lane.inFlight = job;
            }
            try {
                boolean succeeded = job.operation.get();
                job.results.forEach(result -> result.complete(succeeded));
            } catch (Throwable throwable) {
                Logger.warn(LogId.W_5252, accountId, failureReason(throwable));
                job.results.forEach(result -> result.completeExceptionally(throwable));
            } finally {
                synchronized (laneLock) {
                    if (lane.inFlight == job) {
                        lane.inFlight = null;
                    }
                }
                completeRecoveryDisposalIfReady(accountId);
            }
        }
    }

    private static @NotNull String failureReason(@NotNull Throwable throwable) {
        Throwable cause = throwable;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        return message == null || message.isBlank() ? cause.getClass().getSimpleName() : message;
    }

    private static final class SaveLane {
        private final ArrayDeque<SaveJob> jobs = new ArrayDeque<>();
        private boolean running;
        private SaveJob inFlight;

        private SaveJob pendingCoalescedJob() {
            SaveJob tail = jobs.peekLast();
            return tail != null && tail.coalesced ? tail : null;
        }
    }

    private static final class AutoSaveBatch {
        private PlayerInventoryState state;
        private final List<CompletableFuture<Boolean>> results = new ArrayList<>();

        private AutoSaveBatch(@NotNull PlayerInventoryState state) {
            this.state = state;
        }
    }

    /**
     * 保存失敗後に保持した inventory state の所有世代です。
     *
     * @param accountId 対象アカウント ID
     * @param state 引き継ぐ inventory state
     * @param generation lease 世代
     */
    public record RetainedStateLease(
        @NotNull UUID accountId,
        @NotNull PlayerInventoryState state,
        long generation
    ) {
    }

    /**
     * API 呼び出し前の保存済み baseline と、その間に保持する state 世代です。
     *
     */
    public static final class PreparedExternalOperation {
        private final UUID accountId;
        private final PlayerInventoryState state;
        private final InventoryPersistence.PersistedInventoryBaseline baseline;
        private final UUID boundaryToken;
        /** 同一 account lane 内だけで読み書きする、正常終了済みの反映結果。 */
        private boolean applied;
        private Object appliedResult;

        /**
         * 事前保存と外部操作境界を関連付けます。
         * @param accountId 対象アカウント ID
         * @param state 事前保存時から同一である必要がある state
         * @param baseline API 正本照合に使う保存済み entry
         * @param boundaryToken 外部操作境界の所有 token
         */
        public PreparedExternalOperation(@NotNull UUID accountId, @NotNull PlayerInventoryState state,
                                         @NotNull InventoryPersistence.PersistedInventoryBaseline baseline,
                                         @NotNull UUID boundaryToken) {
            this.accountId = accountId;
            this.state = state;
            this.baseline = baseline;
            this.boundaryToken = boundaryToken;
        }

        /** @return 対象アカウント ID */
        public @NotNull UUID accountId() { return accountId; }

        /** @return 事前保存時の state 世代 */
        public @NotNull PlayerInventoryState state() { return state; }

        /** @return 事前保存済みの比較元 */
        public @NotNull InventoryPersistence.PersistedInventoryBaseline baseline() { return baseline; }

        /** @return 外部操作境界の所有 token */
        public @NotNull UUID boundaryToken() { return boundaryToken; }

        /**
         * 同一 account lane 内で反映を一度だけ行い、保存再試行には正常終了済みの値を返します。
         * operation 自体が例外になった場合は未反映のままとし、次回の照合を許可します。
         */
        @SuppressWarnings("unchecked")
        private <T> T applyOnce(Function<InventoryPersistence.PersistedInventoryBaseline, T> operation) {
            if (!applied) {
                appliedResult = operation.apply(baseline);
                applied = true;
            }
            return (T) appliedResult;
        }
    }

    /** 重要操作の成功値と、SQL未確定時に呼ぶ操作前状態への補償です。 */
    public record CriticalMutation<T>(@NotNull T result, @NotNull Runnable rollback) {
    }

    public static final class CriticalPlayerStateSaveException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        private CriticalPlayerStateSaveException(@NotNull UUID accountId, @NotNull String detail) {
            super("Critical player state persistence failed for account " + accountId + ": " + detail);
        }

        private CriticalPlayerStateSaveException(
            @NotNull UUID accountId,
            @NotNull String detail,
            @NotNull Throwable cause
        ) {
            super("Critical player state persistence failed for account " + accountId + ": " + detail, cause);
        }
    }

    /** 同一 account に未確定の外部操作が残っているため、新規操作を拒否したことを表します。 */
    public static final class ExternalOperationPendingException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        /** @param accountId 外部操作または保存不整合の解消待ちアカウント */
        public ExternalOperationPendingException(@NotNull UUID accountId) {
            super("An external operation is still unresolved for account " + accountId);
        }
    }

    private static final class RetainedStateSlot {
        private final PlayerInventoryState state;
        private long generation;
        private boolean claimed;

        private RetainedStateSlot(@NotNull PlayerInventoryState state) {
            this.state = state;
        }
    }

    private static final class SaveJob {
        private final boolean coalesced;
        private final Supplier<Boolean> operation;
        private final List<CompletableFuture<Boolean>> results = new ArrayList<>();

        private SaveJob(
            boolean coalesced,
            @NotNull Supplier<Boolean> operation,
            @NotNull CompletableFuture<Boolean> result
        ) {
            this.coalesced = coalesced;
            this.operation = operation;
            this.results.add(result);
        }
    }
}
