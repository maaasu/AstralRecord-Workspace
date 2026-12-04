package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.quest.gui.QuestMenus;
import dev.astralrecord.dev2.feature.quest.service.QuestService;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;

final class QuestActions {
    final QuestMenus menus;
    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;

    QuestActions(Path root, AstralApi api, MasterData masters, PlayerSessions sessions)
            throws IOException {
        this.api = api;
        this.masters = masters;
        this.sessions = sessions;
        this.menus = new QuestMenus(root, new QuestService(masters, api), this::submitQuest);
    }

    void visitBoard(Worlds worlds, Player player, Entity entity, String click) {
        JsonObject npc = worlds.npc(entity);
        if (npc == null || !near(player, entity)) return;
        String template = npc.get("template").getAsString();
        String board = masters.snapshot().boardForNpc(template, click);
        if (board != null) menus.openBoard(player, board, template, () -> near(player, entity));
    }

    private static boolean near(Player player, Entity entity) {
        return player.isOnline()
                && entity.isActive()
                && player.getInstance() == entity.getInstance()
                && player.getDistanceSquared(entity) <= 36.0;
    }

    private void submitQuest(Player player, QuestMenus.Work work) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        CharacterState character = session.character;
        if (character == null || !character.gameplay()) {
            player.sendMessage(
                    Component.text(api.message(session.language, "quest_character_required")));
            return;
        }
        boolean accepted =
                sessions.submit(
                        session,
                        () -> {
                            if (!sessions.isCurrent(player, session)
                                    || session.character != character) return;
                            try {
                                UUID lease =
                                        api.hasCharacterRuntime(
                                                        player.getUuid(),
                                                        character.accountId(),
                                                        session.leaseId)
                                                ? session.leaseId
                                                : null;
                                Runnable display =
                                        work.run(
                                                player.getUuid(),
                                                character.accountId(),
                                                lease,
                                                character.questLimit(),
                                                session.language);
                                sessions.onTick(
                                        player,
                                        session,
                                        () -> {
                                            if (display != null && session.character == character)
                                                display.run();
                                        });
                            } catch (Exception error) {
                                sessions.onTick(
                                        player,
                                        session,
                                        () ->
                                                player.sendMessage(
                                                        Component.text(
                                                                api.message(
                                                                        session.language,
                                                                        "quest_unavailable"))));
                                System.err.println(
                                        "クエスト操作を完了できませんでした　" + error.getClass().getSimpleName());
                            }
                        });
        if (!accepted)
            player.sendMessage(Component.text(api.message(session.language, "request_pending")));
    }
}
