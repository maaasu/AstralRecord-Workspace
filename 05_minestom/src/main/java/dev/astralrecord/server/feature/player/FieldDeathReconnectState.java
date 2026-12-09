package dev.astralrecord.server.feature.player;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.coordinate.Pos;

/** 通常死亡の短い残り時間だけを、新旧コネクションと無関係に保持する。プレイヤーへの適用は別に行う。 */
public final class FieldDeathReconnectState {
    public record Detached(UUID world, Pos position, long deadline) {}
    private record Owner(UUID player, UUID account) {}

    private final ConcurrentHashMap<Owner, Detached> pending = new ConcurrentHashMap<>();

    public void remember(UUID player, UUID account, Detached detached, long now) {
        if (detached.deadline() - now <= 0) return;
        pending.merge(new Owner(player, account), detached,
                (old, next) -> next.deadline() - old.deadline() > 0 ? next : old);
    }

    public Optional<Detached> find(UUID player, UUID account, long now) {
        var detached = pending.get(new Owner(player, account));
        return detached != null && detached.deadline() - now > 0 ? Optional.of(detached) : Optional.empty();
    }

    public boolean claim(UUID player, UUID account, Detached expected, long now) {
        return expected.deadline() - now > 0 && pending.remove(new Owner(player, account), expected);
    }

    public void purge(long now) {
        pending.entrySet().removeIf(entry -> entry.getValue().deadline() - now <= 0);
    }
}
