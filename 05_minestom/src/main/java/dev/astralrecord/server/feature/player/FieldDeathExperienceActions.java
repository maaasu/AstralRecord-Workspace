package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.infrastructure.api.AstralApi.ConfirmedFieldDeathExperience;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.PlayerSessions;

/** 通常死亡が受理された時だけ、キャラクターの保存を既存の直列キューへ渡す。 */
public final class FieldDeathExperienceActions {
    @FunctionalInterface
    public interface Store {
        Optional<ConfirmedFieldDeathExperience> apply(UUID player, UUID account, UUID lease,
                                                        UUID operation, BooleanSupplier current) throws IOException;
    }

    private static final System.Logger LOG = System.getLogger(FieldDeathExperienceActions.class.getName());
    private final PlayerSessions sessions;
    private final Store store;

    public FieldDeathExperienceActions(PlayerSessions sessions, Store store) {
        this.sessions = sessions;
        this.store = store;
    }

    public void start(Player player) {
        var session = sessions.gameplay(player);
        if (session == null) return;
        var owner = session.character;
        var lease = session.leaseId;
        if (owner == null || lease == null) return;
        long generation = session.characterGeneration;
        var operation = UUID.randomUUID();
        BooleanSupplier current = () -> {
            var selected = session.character;
            return sessions.gameplay(player) == session && selected != null
                    && session.characterGeneration == generation && owner.accountId().equals(selected.accountId())
                    && Objects.equals(lease, session.leaseId);
        };
        if (!sessions.submit(session, () -> {
            if (!current.getAsBoolean()) return;
            try {
                store.apply(player.getUuid(), owner.accountId(), lease, operation, current).ifPresent(confirmed ->
                        sessions.onTick(player, session, () -> {
                            synchronized (session) {
                                var selected = session.character;
                                if (!current.getAsBoolean() || selected == null || selected.level() != confirmed.level()
                                        || selected.rebirth() != confirmed.rebirth()
                                        || selected.experience() != owner.experience() || confirmed.experience() < 0) return;
                                var updated = selected.withExperience(confirmed.experience());
                                session.character = updated;
                                player.setExp(updated.experienceProgress());
                            }
                        }));
            } catch (IOException | RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "通常死亡時の経験値保存を確認できませんでした", failure);
            }
        })) LOG.log(System.Logger.Level.WARNING, "通常死亡時の経験値を保存キューに追加できませんでした");
    }
}
