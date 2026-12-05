package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;

/** その接続に対する現在の管理権限を確認し、許可された処理をサーバー tick へ戻す。 */
final class AdminCommandAccess {
    private static final Tag<Long> SUGGESTIONS_UNTIL = Tag.Transient("astralrecord.admin_suggestions_until");
    private final AstralApi api;
    private final PlayerSessions sessions;

    AdminCommandAccess(AstralApi api, PlayerSessions sessions) {
        this.api = api;
        this.sessions = sessions;
    }

    void run(Player player, Consumer<Session> action) {
        Session session = sessions.get(player);
        if (!ready(player, session)) {
            send(player, session, "inventory_loading");
            return;
        }
        if (!sessions.submit(session, () -> check(player, session, action))) {
            send(player, session, "request_pending");
        }
    }

    boolean ready(Player player, Session session) {
        return session != null && sessions.isCurrent(player, session) && player.isOnline()
                && !session.joining && !session.transferring && !session.reloading;
    }

    /** 補完に限り直近の成功を使う。操作の認可では毎回 API を照会する。 */
    boolean recentlyAuthorized(Player player) {
        Long until = player.getTag(SUGGESTIONS_UNTIL);
        return until != null && until - System.nanoTime() > 0 && ready(player, sessions.get(player));
    }

    private void check(Player player, Session session, Consumer<Session> action) {
        if (!ready(player, session)) {
            sessions.onTick(player, session, () -> send(player, session, "inventory_loading"));
            return;
        }
        String error = denial(player);
        sessions.onTick(player, session, () -> {
            if (!ready(player, session)) send(player, session, "inventory_loading");
            else if (error != null) {
                player.removeTag(SUGGESTIONS_UNTIL);
                send(player, session, error);
            } else {
                player.setTag(SUGGESTIONS_UNTIL, System.nanoTime() + TimeUnit.MINUTES.toNanos(2));
                action.accept(session);
            }
        });
    }

    private String denial(Player player) {
        try {
            return api.hasAdministratorPermission(player.getUuid()) ? null : "world_admin_denied";
        } catch (IOException | RuntimeException unavailable) {
            return "world_admin_permission_unavailable";
        }
    }

    private void send(Player player, Session session, String key) {
        api.messages().sendSystem(player, session == null ? "ja" : session.language, key);
    }
}
