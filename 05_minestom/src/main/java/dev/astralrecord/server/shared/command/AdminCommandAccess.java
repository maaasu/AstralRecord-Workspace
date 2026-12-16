package dev.astralrecord.server.shared.command;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.user.UserAccess;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.UUID;
import java.util.function.Consumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.condition.CommandCondition;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.PlayerSessions;

/** その接続に対する現在の管理権限を確認し、許可された処理をサーバー tick へ戻す。 */
public final class AdminCommandAccess {
    private static final int GAME_MASTER_LEVEL = 2;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final UserAccess users;

    public AdminCommandAccess(AstralApi api, PlayerSessions sessions, UserAccess users) {
        this.api = api;
        this.sessions = sessions;
        this.users = users;
    }

    public void run(Player player, Consumer<Session> action) {
        run(player, "world_admin_denied", "world_admin_permission_unavailable", action);
    }

    public void runBuilder(Player player, Consumer<Session> action) {
        runBuilder(player, "world_admin_denied", "world_admin_permission_unavailable", action);
    }

    public void runWorld(Player player, Runnable action) {
        if (!sessions.worldManagementReady(player)) {
            send(player, sessions.get(player), "request_pending");
            return;
        }
        run(player, session -> {
            if (sessions.worldManagementReady(player)) action.run();
        });
    }

    public void run(Player player, String denied, String unavailable, Consumer<Session> action) {
        runChecked(player, false, denied, unavailable, action);
    }

    public void runBuilder(Player player, String denied, String unavailable, Consumer<Session> action) {
        runChecked(player, true, denied, unavailable, action);
    }

    private void runChecked(Player player, boolean builderAllowed, String denied, String unavailable,
                            Consumer<Session> action) {
        Session session = sessions.get(player);
        if (!ready(player, session)) {
            send(player, session, "inventory_loading");
            return;
        }
        long generation = session.characterGeneration;
        var instance = player.getInstance();
        if (!sessions.submit(session, () -> {
            if (!ready(player, session) || generation != session.characterGeneration
                    || instance != player.getInstance()) return;
            String error = builderAllowed
                    ? permissionErrorBuilder(player, denied, unavailable)
                    : permissionError(player, denied, unavailable);
            sessions.onTick(player, session, () -> {
                if (!ready(player, session) || generation != session.characterGeneration
                        || instance != player.getInstance()) return;
                boolean permitted = builderAllowed ? maySuggestBuilder(player) : maySuggest(player);
                if (error == null && permitted) action.accept(session);
                else send(player, session, error == null ? denied : error);
            });
        })) {
            send(player, session, "request_pending");
        }
    }

    public boolean ready(Player player, Session session) {
        return session != null && sessions.isCurrent(player, session) && player.isOnline()
                && !session.joining && !session.transferring && !session.reloading;
    }

    public boolean maySuggest(Player player) {
        return maySuggest(player, false);
    }

    public boolean maySuggestBuilder(Player player) {
        return player.isOnline() && users.maySuggestBuilder(player.getUuid());
    }

    /** 切断イベント中（player.isOnline() == false）でも参照できるキャッシュ済みビルダー／管理者判定。 */
    public boolean cachedBuilder(UUID userId) {
        return users.maySuggestBuilder(userId);
    }

    /** キャッシュはコマンドツリーの表示だけに使い、入力の実行は run で照会する。 */
    public CommandCondition condition(boolean consoleAllowed) {
        return condition(consoleAllowed, false);
    }

    public CommandCondition conditionBuilder(boolean consoleAllowed) {
        return (sender, input) -> sender instanceof Player player && (input != null || maySuggestBuilder(player))
                || consoleAllowed && sender instanceof ConsoleSender;
    }

    public CommandCondition condition(boolean consoleAllowed, boolean permissionCommand) {
        return (sender, input) -> sender instanceof Player player && (input != null || maySuggest(player, permissionCommand))
                || consoleAllowed && sender instanceof ConsoleSender;
    }

    public boolean maySuggest(Player player, boolean permissionCommand) {
        return player.isOnline() && users.maySuggest(player.getUuid(), permissionCommand);
    }

    public void start() {
        var task = MinecraftServer.getSchedulerManager().scheduleTask(
                () -> sessions.forEach((player, session) -> {
                    if (ready(player, session)) sessions.submit(session, () -> {
                        if (ready(player, session)) permissionError(player, "world_admin_denied",
                                "world_admin_permission_unavailable");
                    });
                }), TaskSchedule.seconds(5), TaskSchedule.seconds(5));
        MinecraftServer.getSchedulerManager().buildShutdownTask(task::cancel);
    }

    /** すでに接続キュー上で実行する処理も、同じ実効権限を使う。 */
    public String permissionError(Player player, String denied, String unavailable) {
        return permissionError(player, false, denied, unavailable);
    }

    public String permissionErrorBuilder(Player player, String denied, String unavailable) {
        var session = sessions.get(player);
        if (session == null || !sessions.isCurrent(player, session) || !player.isOnline()) return denied;
        try {
            boolean allowed = users.isBuilderOrAdmin(player.getUuid());
            return allowed && sessions.isCurrent(player, session) && player.isOnline() ? null : denied;
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("AdminCommandAccess#permissionErrorBuilder", failure);
            return unavailable;
        } finally {
            sessions.onTick(player, session, () -> syncClient(player, session));
        }
    }

    public String permissionError(Player player, boolean permissionCommand, String denied, String unavailable) {
        var session = sessions.get(player);
        if (session == null || !sessions.isCurrent(player, session) || !player.isOnline()) return denied;
        try {
            boolean allowed = permissionCommand ? users.canChangePermission(player.getUuid())
                    : users.isAdministrator(player.getUuid());
            return allowed && sessions.isCurrent(player, session) && player.isOnline() ? null : denied;
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("AdminCommandAccess#permissionError", failure);
            return unavailable;
        } finally {
            sessions.onTick(player, session, () -> syncClient(player, session));
        }
    }

    public void syncClient(Player player, Session session) {
        if (!sessions.isCurrent(player, session) || !player.isOnline()) return;
        boolean admin = maySuggest(player);
        boolean builder = maySuggestBuilder(player);
        boolean permission = users.maySuggest(player.getUuid(), true);
        int level = builder ? GAME_MASTER_LEVEL : 0;
        if (player.getPermissionLevel() != level) player.setPermissionLevel(level);
        if (!builder && sessions.adminCharacter(player) && player.getGameMode() != GameMode.ADVENTURE) {
            player.setGameMode(GameMode.ADVENTURE);
        }
        if (admin != session.adminCommandsVisible
                || builder != session.builderCommandsVisible
                || permission != session.permissionCommandsVisible) {
            session.adminCommandsVisible = admin;
            session.builderCommandsVisible = builder;
            session.permissionCommandsVisible = permission;
            player.refreshCommands();
        }
    }

    private void send(Player player, Session session, String key) {
        api.messages().sendSystem(player, session == null ? "ja" : session.language, key);
    }
}
