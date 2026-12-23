package dev.astralrecord.server.feature.quest;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.social.channelboost.ChannelBoosts;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.quest.gui.QuestMenus;
import dev.astralrecord.server.feature.quest.hud.QuestTrackingHud;
import dev.astralrecord.server.feature.quest.service.QuestCatalog;
import dev.astralrecord.server.feature.quest.service.QuestService;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;

public final class QuestActions {
    public record Tracking(UUID account, QuestService.Page page, Component display, Component resourcePackDisplay,
                    String bedrockDisplay) {}
    public record GuideOverlay(Tracking tracking, QuestTrackingHud.Guide guide, String language, Component output) {}
    private record Defeat(UUID operation, String mobId, int level, long occurredAt) {}

    public final QuestMenus menus;
    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;
    private final QuestService service;
    private final MessageCatalog messages;
    private InventoryActions inventories;
    private ChannelBoosts boosts;
    private BiConsumer<Player, JsonObject> guideProgress;
    private volatile BiConsumer<Player, String> questCompleted;

    public void onQuestComplete(BiConsumer<Player, String> listener) {
        this.questCompleted = listener;
    }

    public QuestActions(Path root, AstralApi api, MasterData masters, PlayerSessions sessions)
            throws IOException {
        this.api = api;
        this.masters = masters;
        this.sessions = sessions;
        this.service = new QuestService(masters, api);
        this.messages = MessageCatalog.load(root);
        this.menus = new QuestMenus(root, service, this::submitQuest, this::cache,
                player -> (operation, questState, quest) ->
                        saveReward(player, operation, questState, quest));
    }

    public void bindInventory(InventoryActions inventory, ChannelBoosts boosts,
                       BiConsumer<Player, JsonObject> guideProgress) {
        this.inventories = inventory;
        this.boosts = boosts;
        this.guideProgress = guideProgress;
    }

    private void saveReward(Player player, UUID operation, JsonObject state, QuestCatalog.Quest quest)
            throws IOException {
        if (inventories == null) throw new QuestService.RewardUnavailable("reward_pending");
        long experience = Math.round(quest.exp() * boosts.rates().exp());
        inventories.saveQuestReward(player, operation, state, quest, experience, () -> {
            refreshTracking(player);
            var completed = this.questCompleted;
            if (completed != null) completed.accept(player, quest.id());
        });
    }

    public Component tracking(Player player) {
        Tracking tracking = visibleTracking(player);
        return tracking == null ? Component.empty() : tracking.display();
    }

    public String bedrockTracking(Player player) {
        var tracking = visibleTracking(player);
        return tracking == null ? " " : tracking.bedrockDisplay();
    }

    public Component resourcePackTracking(Player player) {
        Tracking tracking = visibleTracking(player);
        return tracking == null ? Component.empty() : tracking.resourcePackDisplay();
    }

    public Component resourcePackTracking(Player player, boolean showQuests, QuestTrackingHud.Guide guide) {
        var current = showQuests ? visibleTracking(player) : null;
        if (guide == null) return current == null ? Component.empty() : current.resourcePackDisplay();
        var session = sessions.get(player);
        if (session == null) return Component.empty();
        String language = session.language;
        var old = session.questGuideOverlay;
        if (old != null && old.tracking() == current && old.guide().equals(guide)
                && old.language().equals(language)) return old.output();
        var rendered = QuestTrackingHud.render(current == null ? null : current.page(), messages, language, guide);
        session.questGuideOverlay = new GuideOverlay(current, guide, language, rendered);
        return rendered;
    }

    private Tracking visibleTracking(Player player) {
        Session session = sessions.get(player);
        if (session == null || session.joining || session.transferring || session.reloading)
            return null;
        var character = session.character;
        var tracking = session.questTracking;
        return character != null && tracking != null && character.gameplay()
                && character.accountId().equals(tracking.account()) ? tracking : null;
    }

    public void refreshTracking(Player player) {
        Session session = sessions.get(player);
        CharacterState character = session == null ? null : session.character;
        if (character == null || !character.gameplay()) return;
        long generation = session.characterGeneration;
        if (!sessions.submit(session, () -> {
            if (!sameCharacter(player, session, character.accountId()) || session.characterGeneration != generation) return;
            try {
                cache(player, service.load(character.accountId(), SkillBuffs.slots(player, "QUEST_LIMIT", character.questLimit(), Integer.MAX_VALUE)));
            } catch (IOException unavailable) {
                if (session.questTracking == null)
                    reportUnavailable(player, session, character.accountId(), generation, unavailable);
                else ServerExceptions.report("QuestActions#refreshTracking", unavailable);
            }
        })) {
            MinecraftServer.getSchedulerManager().buildTask(() -> {
                if (sameCharacter(player, session, character.accountId())) refreshTracking(player);
            }).delay(TaskSchedule.tick(2)).schedule();
        }
    }

    public void recordKill(Player player, UUID defeatId, String mobId, int mobLevel) {
        long occurredAt = System.currentTimeMillis();
        Session session = sessions.get(player);
        CharacterState character = session == null ? null : session.character;
        if (character == null || !character.gameplay() || session.joining || session.transferring) return;
        var tracking = session.questTracking;
        var account = character.accountId();
        if (tracking != null && account.equals(tracking.account())
                && !tracking.page().tracksKill(mobId, mobLevel, occurredAt)) return;
        UUID operation = UUID.nameUUIDFromBytes((account + ":quest-kill:" + defeatId)
                .getBytes(StandardCharsets.UTF_8));
        queueKill(player, session, account, session.leaseId, new Defeat(operation, mobId, mobLevel, occurredAt));
    }

    private void queueKill(Player player, Session session, UUID account, UUID lease, Defeat defeat) {
        if (!sameCharacter(player, session, account) || !api.hasCharacterRuntime(player.getUuid(), account, lease)) return;
        long generation = session.characterGeneration;
        if (!sessions.submit(session, () -> {
            var character = session.character;
            // 討伐を受理済みなら、同じ接続の退出処理が保存権限を閉じる前に進行を記録する。
            if (character == null || !character.gameplay() || !account.equals(character.accountId())
                    || !lease.equals(session.leaseId) || !api.hasCharacterRuntime(player.getUuid(), account, lease))
                return;
            try {
                var page = service.recordKill(player.getUuid(), account, lease, SkillBuffs.slots(player, "QUEST_LIMIT", character.questLimit(), Integer.MAX_VALUE),
                        defeat.operation(), defeat.mobId(), defeat.level(), defeat.occurredAt());
                cache(player, page);
                if ("stale".equals(page.notice()) && page.tracksKill(defeat.mobId(), defeat.level(), defeat.occurredAt()))
                    retryKill(player, session, account, lease, defeat, 2);
            } catch (AstralApi.RequestRejected rejected) {
                reportUnavailable(player, session, account, generation, rejected);
            } catch (IOException unavailable) {
                ServerExceptions.report("QuestActions#queueKill", unavailable);
                retryKill(player, session, account, lease, defeat, 20);
            } catch (RuntimeException invalidState) {
                reportUnavailable(player, session, account, generation, invalidState);
            }
        })) retryKill(player, session, account, lease, defeat, 2);
    }

    private void retryKill(Player player, Session session, UUID account, UUID lease, Defeat defeat, int ticks) {
        MinecraftServer.getSchedulerManager().buildTask(() ->
                queueKill(player, session, account, lease, defeat))
                .delay(TaskSchedule.tick(ticks)).schedule();
    }

    public void recordGathering(Player player, UUID nodeId, String gatheringId, long occurredAt) {
        if (nodeId == null || gatheringId == null || gatheringId.isBlank()) return;
        Session session = sessions.get(player);
        CharacterState character = session == null ? null : session.character;
        if (character == null || !character.gameplay() || session.joining || session.transferring) return;
        var tracking = session.questTracking;
        var account = character.accountId();
        if (tracking != null && account.equals(tracking.account())
                && !tracking.page().tracksGathering(gatheringId, occurredAt)) return;
        UUID operation = UUID.nameUUIDFromBytes((account + ":quest-gathering:" + nodeId)
                .getBytes(StandardCharsets.UTF_8));
        queueGathering(player, session, account, session.leaseId, operation, gatheringId, occurredAt);
    }

    private void queueGathering(Player player, Session session, UUID account, UUID lease,
                                UUID operation, String gatheringId, long occurredAt) {
        if (!sameCharacter(player, session, account) || !api.hasCharacterRuntime(player.getUuid(), account, lease)) return;
        long generation = session.characterGeneration;
        if (!sessions.submit(session, () -> {
            var character = session.character;
            if (character == null || !character.gameplay() || !account.equals(character.accountId())
                    || !lease.equals(session.leaseId) || !api.hasCharacterRuntime(player.getUuid(), account, lease))
                return;
            try {
                var page = service.recordGathering(player.getUuid(), account, lease,
                        SkillBuffs.slots(player, "QUEST_LIMIT", character.questLimit(), Integer.MAX_VALUE),
                        operation, gatheringId, occurredAt);
                cache(player, page);
                if ("stale".equals(page.notice()) && page.tracksGathering(gatheringId, occurredAt))
                    retryGathering(player, session, account, lease, operation, gatheringId, occurredAt, 2);
            } catch (AstralApi.RequestRejected rejected) {
                reportUnavailable(player, session, account, generation, rejected);
            } catch (IOException unavailable) {
                ServerExceptions.report("QuestActions#queueGathering", unavailable);
                retryGathering(player, session, account, lease, operation, gatheringId, occurredAt, 20);
            } catch (RuntimeException invalidState) {
                reportUnavailable(player, session, account, generation, invalidState);
            }
        })) retryGathering(player, session, account, lease, operation, gatheringId, occurredAt, 2);
    }

    private void retryGathering(Player player, Session session, UUID account, UUID lease,
                                UUID operation, String gatheringId, long occurredAt, int ticks) {
        MinecraftServer.getSchedulerManager().buildTask(() ->
                queueGathering(player, session, account, lease, operation, gatheringId, occurredAt))
                .delay(TaskSchedule.tick(ticks)).schedule();
    }

    private boolean sameCharacter(Player player, Session session, UUID account) {
        var character = session.character;
        return sessions.isCurrent(player, session) && character != null
                && character.gameplay() && account.equals(character.accountId());
    }

    private void cache(Player player, QuestService.Page page) {
        Session session = sessions.get(player);
        UUID account = UUID.fromString(page.state().get("accountId").getAsString());
        if (session == null || !sameCharacter(player, session, account)) return;
        var previous = session.questTracking;
        String language = session.language;
        session.questTracking = new Tracking(account, page, display(page, language),
                QuestTrackingHud.render(page, messages, language),
                dev.astralrecord.server.shared.gui.BedrockInventoryBridge.isBedrock(player)
                        ? QuestTrackingHud.renderBedrock(page, messages, language) : " ");
        var state = page.state();
        if (guideProgress != null && (previous == null || !account.equals(previous.account())
                || !questIds(state).equals(questIds(previous.page().state()))
                || !state.get("completions").equals(previous.page().state().get("completions"))))
            guideProgress.accept(player, state);
    }

    private static java.util.Set<String> questIds(JsonObject state) {
        var ids = new java.util.HashSet<String>();
        for (var quest : state.getAsJsonArray("activeQuests"))
            ids.add(quest.getAsJsonObject().get("questId").getAsString());
        return ids;
    }

    private Component display(QuestService.Page page, String language) {
        for (var value : page.state().getAsJsonArray("activeQuests")) {
            var active = value.getAsJsonObject();
            var quest = page.catalog().quest(active.get("questId").getAsString());
            if (quest == null) continue;
            if (active.get("readyToTurnIn").getAsBoolean())
                return colored(messages.format(language, "tracking_ready", "quest", quest.name()));
            for (var goal : quest.objectives()) {
                int current = QuestService.progress(active, goal.id());
                if (current < goal.amount())
                    return colored(messages.format(language, "tracking", "quest", quest.name(),
                            "label", goal.label(), "current", current, "required", goal.amount()));
            }
        }
        return Component.empty();
    }

    private static Component colored(String value) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(value.replace('§', '&'));
    }

    public void visitBoard(Worlds worlds, Player player, Entity entity, String click) {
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

    public void submitQuest(Player player, QuestMenus.Work work) {
        Session session = sessions.get(player);
        if (session == null || session.joining || session.reloading || session.transferring) return;
        CharacterState character = session.character;
        if (character == null || !character.gameplay()) {
            api.messages().sendSystem(player, session.language, "quest_character_required");
            return;
        }
        long generation = session.characterGeneration;
        boolean accepted =
                sessions.submit(
                        session,
                        () -> {
                            if (!currentQuestRequest(player, session, character.accountId(), generation)) return;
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
                                                SkillBuffs.slots(player, "QUEST_LIMIT", character.questLimit(), Integer.MAX_VALUE),
                                                session.language);
                                sessions.onTick(
                                        player,
                                        session,
                                        () -> {
                                            if (display != null && currentQuestRequest(player, session, character.accountId(), generation))
                                                display.run();
                                        });
                            } catch (Exception error) {
                                reportUnavailable(player, session, character.accountId(), generation, error);
                            }
                        });
        if (!accepted)
            api.messages().sendSystem(player, session.language, "request_pending");
    }

    private boolean currentQuestRequest(Player player, Session session, UUID account, long generation) {
        return sameCharacter(player, session, account) && session.characterGeneration == generation
                && !session.joining && !session.reloading && !session.transferring;
    }

    private void reportUnavailable(Player player, Session session, UUID account, long generation, Exception error) {
        System.getLogger(QuestActions.class.getName()).log(System.Logger.Level.WARNING,
                "クエスト操作を完了できませんでした。", error);
        sessions.onTick(player, session, () -> {
            if (!currentQuestRequest(player, session, account, generation)) return;
            Component notice;
            try {
                notice = api.messages().system(session.language, "quest_unavailable");
            } catch (IllegalArgumentException missing) {
                // メッセージキー未定義時のフォールバック表示。
                notice = colored("&8[&6AstralRecord&8]&r クエストの状態を確認できませんでした。もう一度開いて進行を確認してください。");
            }
            player.sendMessage(notice);
        });
    }
}
