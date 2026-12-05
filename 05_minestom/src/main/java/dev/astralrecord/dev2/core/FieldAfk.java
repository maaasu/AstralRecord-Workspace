package dev.astralrecord.dev2.core;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** 前後左右の入力を伴う移動を活動として記録する。 */
final class FieldAfk {
    private static final long AFK_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(5);

    private record Activity(Instance world, Pos anchor, long lastActive) {}

    private final ConcurrentHashMap<Player, Activity> states = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    FieldAfk(LongSupplier clock) {
        this.clock = clock;
    }

    void spawn(Player player, boolean firstSpawn) {
        var world = player.getInstance();
        // 参加時だけ活動扱いにする。ワールド移動は Paper と同じく基準位置の更新だけ。
        states.compute(player, (ignored, old) -> firstSpawn || old == null
                ? new Activity(world, player.getPosition(), clock.getAsLong())
                : new Activity(world, player.getPosition(), old.lastActive()));
    }

    void disconnect(Player player) {
        states.remove(player);
    }

    void move(Player player, Pos position, boolean teleport) {
        var world = player.getInstance();
        var input = player.inputs();
        boolean directional = input.forward() || input.backward() || input.left() || input.right();
        states.computeIfPresent(player, (ignored, old) -> {
            if (teleport || !directional || old.world() != world) return new Activity(world, position, old.lastActive());
            return old.anchor().distanceSquared(position) >= 1d
                    ? new Activity(world, position, clock.getAsLong()) : old;
        });
    }

    boolean isAfk(Player player) {
        var state = states.get(player);
        return state != null && clock.getAsLong() - state.lastActive() >= AFK_TIMEOUT_MS;
    }
}
