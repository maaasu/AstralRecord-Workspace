package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.mail.MailMenus;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.nio.file.Path;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Player;

final class MailActions {
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final MailMenus menus;

    MailActions(Path root, AstralApi api, PlayerSessions sessions, MasterData masters) throws IOException {
        this.api = api;
        this.sessions = sessions;
        this.menus = new MailMenus(root, api.mailService(), this::submit, id -> masters.snapshot().item(id),
                player -> {
                    var session = sessions.get(player);
                    return session != null && session.guiPackReady;
                });
    }

    void open(Player player) {
        open(player, null);
    }

    void open(Player player, Runnable back) {
        var session = sessions.get(player);
        if (session == null || session.reloading || session.transferring) return;
        var character = session.character;
        if (session.joining || character == null) {
            player.sendMessage(Component.text(api.message(session.language, "inventory_loading")));
            return;
        }
        if (!character.gameplay()) {
            player.sendMessage(Component.text(api.message(session.language, "mail_gameplay_required")));
            return;
        }
        var context = new MailMenus.Context(
                character.accountId(),
                character.playerId(),
                session.language,
                () -> sessions.isCurrent(player, session)
                        && session.character == character && !session.joining && !session.reloading && !session.transferring);
        menus.openList(player, context, back);
    }

    private boolean submit(Player player, MailMenus.Work work) {
        var session = sessions.get(player);
        if (session == null || session.joining || session.reloading || session.transferring) return false;
        return sessions.submit(session, () -> {
            if (!sessions.isCurrent(player, session)) return;
            Runnable display = work.run();
            if (display != null) sessions.onTick(player, session, display);
        });
    }
}
