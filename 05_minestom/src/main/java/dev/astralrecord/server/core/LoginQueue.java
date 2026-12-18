package dev.astralrecord.server.core;

import java.util.ArrayDeque;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** tick 上でのみ操作する。装備・バッグ・完了を参加者ごとに連続する別の tick に割り当てる。 */
final class LoginQueue {
    private final Consumer<Runnable> nextTick;
    private final ArrayDeque<Runnable> pending = new ArrayDeque<>();
    private boolean running;

    LoginQueue(Consumer<Runnable> nextTick) {
        this.nextTick = nextTick;
    }

    void submit(BooleanSupplier apply, BooleanSupplier render, Runnable ready) {
        pending.addLast(stage(apply, stage(render, ready)));
        if (!running) {
            running = true;
            nextTick.accept(this::step);
        }
    }

    private Runnable stage(BooleanSupplier action, Runnable next) {
        return () -> {
            if (action.getAsBoolean()) pending.addFirst(next);
        };
    }

    private void step() {
        try {
            pending.removeFirst().run();
        } finally {
            if (pending.isEmpty()) running = false;
            else nextTick.accept(this::step);
        }
    }
}
