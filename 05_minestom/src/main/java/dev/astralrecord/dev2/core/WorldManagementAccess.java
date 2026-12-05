package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerCommandEvent;

/** 管理コマンドと配置ツールの操作ごとに実効権限を照会する。 */
final class WorldManagementAccess {
    private static final Set<String> ADMIN_COMMANDS = Set.of("mob", "npc", "dummy", "gathering");

    @FunctionalInterface
    interface Administrator {
        boolean test(UUID userId) throws IOException;
    }

    private final PlayerSessions sessions;
    private final Administrator administrator;
    private final MessageCatalog messages;

    WorldManagementAccess(PlayerSessions sessions, Administrator administrator, MessageCatalog messages) {
        this.sessions = sessions;
        this.administrator = administrator;
        this.messages = messages;
    }

    void registerCommands() {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerCommandEvent.class, this::command);
    }

    private void command(PlayerCommandEvent event) {
        if (event.isCancelled()) return;
        String input = event.getCommand().strip();
        if (input.startsWith("/")) input = input.substring(1);
        if (!ADMIN_COMMANDS.contains(input.split("\\s+", 2)[0].toLowerCase(Locale.ROOT))) return;

        event.setCancelled(true);
        Player player = event.getPlayer();
        String command = input;
        authorize(player, () -> {
            // 最初の PlayerCommandEvent で受け取った入力を権限確認後に実行する。
            var execution = MinecraftServer.getCommandManager().parseCommand(player, command).executable();
            if (execution != null) execution.execute(player);
        });
    }

    void authorize(Player player, Runnable action) {
        var session = sessions.get(player);
        if (!sessions.worldManagementReady(player)) {
            send(player, "request_pending");
            return;
        }
        var instance = player.getInstance();
        long generation = session.characterGeneration;
        boolean queued = sessions.submit(session, () -> {
            if (!sessions.isCurrent(player, session)) return;
            String error = permissionError(player.getUuid());
            sessions.onTick(player, session, () -> {
                if (!sessions.worldManagementReady(player) || player.getInstance() != instance
                        || session.characterGeneration != generation) return;
                player.refreshCommands();
                if (error == null) action.run();
                else send(player, error);
            });
        });
        if (!queued) send(player, "request_pending");
    }

    private String permissionError(UUID userId) {
        try {
            return administrator.test(userId) ? null : "world_management_denied";
        } catch (IOException | RuntimeException unavailable) {
            return "world_management_permission_unavailable";
        }
    }

    private void send(Player player, String key) {
        messages.sendSystem(player, sessions.language(player), key);
    }
}
