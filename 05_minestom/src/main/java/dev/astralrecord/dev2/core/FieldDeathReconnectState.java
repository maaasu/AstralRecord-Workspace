package dev.astralrecord.dev2.core;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.coordinate.Pos;

/** 通常死亡の短い残り時間だけを、新旧コネクションと無関係に保持する。プレイヤーへの適用は別に行う。 */
final class FieldDeathReconnectState {
    record Detached(UUID world, Pos position, long deadline) {}
    private record Owner(UUID player, UUID account) {}

    private final ConcurrentHashMap<Owner, Detached> pending = new ConcurrentHashMap<>();

    void remember(UUID player, UUID account, Detached detached, long now) {
        if (detached.deadline() - now <= 0) return;
        pending.merge(new Owner(player, account), detached,
                (old, next) -> next.deadline() - old.deadline() > 0 ? next : old);
    }

    Optional<Detached> find(UUID player, UUID account, long now) {
        var detached = pending.get(new Owner(player, account));
        return detached != null && detached.deadline() - now > 0 ? Optional.of(detached) : Optional.empty();
    }

    boolean claim(UUID player, UUID account, Detached expected, long now) {
        return expected.deadline() - now > 0 && pending.remove(new Owner(player, account), expected);
    }

    void purge(long now) {
        pending.entrySet().removeIf(entry -> entry.getValue().deadline() - now <= 0);
    }
}
