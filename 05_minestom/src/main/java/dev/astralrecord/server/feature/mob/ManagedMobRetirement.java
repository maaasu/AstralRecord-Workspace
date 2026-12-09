package dev.astralrecord.server.feature.mob;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One opt-in boss body, with positive evidence of controller cleanup and native removal. */
final class ManagedMobRetirement {
    private final CompletableFuture<Void> receipt = new CompletableFuture<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private volatile boolean rejectedWithoutOwner;
    // Owner thread only. The receipt publishes the result to the coordinator.
    private boolean controllerClosed;
    private RuntimeException controllerFailure;

    CompletionStage<Void> request(BooleanSupplier hasOwner, Consumer<Runnable> schedule,
                                  BooleanSupplier onOwner, Runnable remove) {
        if (!receipt.isDone() && scheduled.compareAndSet(false, true)) {
            if (!hasOwner.getAsBoolean()) {
                // setInstance may already have stored an instance before its async chunk load fails.
                // A creator thread or non-null instance is not evidence that an owner can execute.
                rejectedWithoutOwner = true;
                failed(new IllegalStateException("管理対象の撤収を開始できません: 所属スレッドが未割当です"));
                return receipt.minimalCompletionStage();
            }
            try {
                schedule.accept(() -> {
                    try {
                        if (!onOwner.getAsBoolean()) throw new IllegalStateException("管理対象の撤収スレッドが一致しません");
                        if (!receipt.isDone()) remove.run();
                    } catch (RuntimeException failure) {
                        failed(failure);
                    }
                });
            } catch (RuntimeException refused) {
                failed(refused);
            }
        }
        return receipt.minimalCompletionStage();
    }

    boolean rejectedWithoutOwner() { return rejectedWithoutOwner; }

    /** Native removal may already be running when an external request arrives. */
    void beginPhysicalRemoval() { scheduled.set(true); }

    void controllerClosed() { controllerClosed = true; }

    void controllerFailed(RuntimeException failure) {
        controllerFailure = Objects.requireNonNull(failure);
    }

    void physicalRemoval(boolean removed) {
        if (controllerFailure != null) failed(controllerFailure);
        else if (controllerClosed && removed) receipt.complete(null);
        else failed(new IllegalStateException("管理対象の本体または挙動の撤収を確認できません"));
    }

    void failed(RuntimeException failure) { receipt.completeExceptionally(failure); }
}
