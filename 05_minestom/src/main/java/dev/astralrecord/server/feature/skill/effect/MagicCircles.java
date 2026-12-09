package dev.astralrecord.server.feature.skill.effect;

import java.util.ArrayList;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** 発動者の魔法陣と対応タスクを一緒に終了させる。 */
public final class MagicCircles {
    private final ConcurrentHashMap<UUID, Set<Circle>> circles = new ConcurrentHashMap<>();

    public int count(SkillEffects.Cast cast) {
        var current = circles.get(cast.player().getUuid());
        if (current == null) return 0;
        return (int) current.stream().filter(circle -> circle.sameOwner(cast) && circle.active()).count();
    }

    public boolean affects(SkillEffects.Cast cast, Player recipient) {
        var current = circles.get(cast.player().getUuid());
        return current != null && current.stream().anyMatch(circle -> circle.sameOwner(cast) && circle.active()
                && circle.influence != null && circle.influence.test(recipient));
    }

    public Circle open(SkillEffects.Cast cast, String scope, Predicate<Player> influence, Runnable onClose) {
        var circle = new Circle(cast, scope, influence, onClose);
        var replaced = new ArrayList<Circle>();
        circles.compute(cast.player().getUuid(), (owner, field) -> {
            var active = field == null ? ConcurrentHashMap.<Circle>newKeySet() : field;
            if (scope != null) {
                for (var current : active) {
                    if (current.sameOwner(cast) && Objects.equals(current.scope, scope) && active.remove(current)) {
                        replaced.add(current);
                    }
                }
            }
            active.add(circle);
            return active;
        });
        replaced.forEach(Circle::close);
        return circle;
    }

    public final class Circle implements AutoCloseable {
        private final SkillEffects.Cast cast;
        private final String scope;
        private final Predicate<Player> influence;
        private final Runnable onClose;
        private final AtomicBoolean open = new AtomicBoolean(true);
        private volatile Task task;

        private Circle(SkillEffects.Cast cast, String scope, Predicate<Player> influence, Runnable onClose) {
            this.cast = cast;
            this.scope = scope;
            this.influence = influence;
            this.onClose = onClose;
        }

        public boolean sameOwner(SkillEffects.Cast other) {
            return cast.player() == other.player() && cast.instance() == other.instance();
        }

        public boolean active() {
            return open.get() && cast.present();
        }

        public void repeat(int frames, int interval, IntPredicate action) {
            try {
                task = cast.instance().scheduler().scheduleTask(new Supplier<>() {
                    private int frame;

                    @Override public TaskSchedule get() {
                        try {
                            if (active() && action.test(frame++) && frame < frames) return TaskSchedule.tick(interval);
                            close();
                            return TaskSchedule.stop();
                        } catch (RuntimeException | Error failure) {
                            close();
                            throw failure;
                        }
                    }
                }, TaskSchedule.nextTick());
                if (!open.get()) task.cancel();
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        @Override public void close() {
            if (!open.compareAndSet(true, false)) return;
            var running = task;
            if (running != null) running.cancel();
            circles.computeIfPresent(cast.player().getUuid(), (owner, registered) -> {
                registered.remove(this);
                return registered.isEmpty() ? null : registered;
            });
            if (onClose != null) onClose.run();
        }
    }
}
