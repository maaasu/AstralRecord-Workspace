package dev.astralrecord.server.feature.quest.guide;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.quest.guide.GuideService.Signal;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.PlayerSessions;

/** ガイドの記録を選択キャラクターの接続キューと通常の操作入口へ接続する。 */
public final class GuideActions {
    private static final String WELCOME_SUPPLY = "50a00001";
    private static final int ENTITY_FLAGS = 0;
    private static final int GLOWING_FLAG = 0x40;

    private record Highlight(Entity npc) {}

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final Worlds worlds;
    private final GuideMenus menus;
    private final GuideReminderDefinitions reminderDefinitions;
    private final Map<Player, Highlight> highlights = new ConcurrentHashMap<>();

    public GuideActions(AstralApi api, PlayerSessions sessions, MasterData masters, Worlds worlds,
                 BiConsumer<Player, String> menuAction) {
        this.api = api;
        this.sessions = sessions;
        this.worlds = worlds;
        reminderDefinitions = new GuideReminderDefinitions(masters, api::guideRequest);
        var service = new GuideService(api::guideRequest, reminderDefinitions);
        menus = new GuideMenus(service, this::submit, menuAction, this::navigate,
                api.messages(), id -> {
                    var item = masters.snapshot().item(id);
                    return item == null ? id : item.get("name").getAsString();
                });
    }

    public void open(Player player) {
        open(player, null);
    }

    public void open(Player player, Runnable back) {
        if (sessions.gameplay(player) == null) {
            api.messages().sendSystem(player, sessions.language(player), "guide_character_required");
            return;
        }
        menus.open(player, back);
    }

    public dev.astralrecord.server.feature.quest.hud.QuestTrackingHud.Guide hud(Player player) {
        var session = sessions.gameplay(player);
        return session == null || player.isDead() ? null
                : menus.hud(player, session.character.accountId(), reminderDefinitions);
    }

    public void sendReminders(java.util.function.Predicate<Player> guideHasPackHud) {
        for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            var session = sessions.gameplay(player);
            var character = session == null ? null : session.character;
            if (character != null)
                menus.sendReminder(player, character.accountId(), session.language, reminderDefinitions,
                        guideHasPackHud.test(player));
        }
    }

    public void refreshReminderDefinitions() {
        reminderDefinitions.refresh();
    }

    public void record(Player player, String type, String id) {
        if (sessions.gameplay(player) != null) menus.record(player, new Signal(type, id));
    }

    public void defeated(Player player, String mob, int level) {
        if (sessions.gameplay(player) != null) menus.record(player, new Signal("MOB_DEFEATED", mob, level));
    }

    public void recordQuests(Player player, JsonObject state) {
        if (sessions.gameplay(player) == null) return;
        var signals = new ArrayList<Signal>();
        for (var quest : state.getAsJsonArray("activeQuests"))
            signals.add(new Signal("QUEST_ACCEPTED", quest.getAsJsonObject().get("questId").getAsString()));
        for (var quest : state.getAsJsonArray("completions")) {
            String id = quest.getAsJsonObject().get("questId").getAsString();
            signals.add(new Signal("QUEST_ACCEPTED", id));
            signals.add(new Signal("QUEST_COMPLETED", id));
        }
        if (!signals.isEmpty()) menus.record(player, signals);
    }

    public void observeEquipment(Player player) {
        var session = sessions.gameplay(player);
        if (session == null) return;
        var item = session.character.hotbar().get(player.getHeldSlot() + 1);
        String id = item == null ? null : item.id();
        if (Objects.equals(id, session.guideMainHand)) return;
        session.guideMainHand = id;
        if (id != null) record(player, "ITEM_EQUIPPED", id);
    }

    public void ready(Player player) {
        var session = sessions.gameplay(player);
        if (session == null) return;
        session.guideMainHand = null;
        var character = session.character;
        var known = new ArrayList<Signal>();
        known.add(new Signal("PLAYER_LOGGED_IN", null));
        character.skills().forEach(skill -> known.add(new Signal("SKILL_LEARNED", skill.id())));
        menus.record(player, known);
        observeEquipment(player);
        submit(player, context -> {
            String status = api.welcomeTutorialStatus(context.accountId());
            if (!List.of("RECEIVED", "UNAVAILABLE").contains(status)) return null;
            return () -> {
                var signals = new ArrayList<Signal>();
                signals.add(new Signal("MAIL_RECEIVED", "welcome_mail"));
                var view = session.inventory.view();
                if (view != null && view.container("BAG") != null
                        && !keepsWelcomeSupply(view))
                    signals.add(new Signal("BUNDLE_OPENED", WELCOME_SUPPLY));
                menus.record(player, signals);
            };
        });
    }

    private static boolean keepsWelcomeSupply(InventoryStore.View view) {
        if (view.entries().stream().anyMatch(row -> WELCOME_SUPPLY.equals(row.itemId()))) return true;
        var storage = view.container("STORAGE");
        return storage != null && storage.rows().stream().anyMatch(row -> WELCOME_SUPPLY.equals(row.itemId()));
    }

    public void finish(Player player) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        var work = menus.detach(player);
        clearHighlight(player);
        if (work == null || character == null || !character.gameplay()) return;
        var context = new GuideService.Context(player.getUuid(), character.accountId(), session.language);
        sessions.finish(session, () -> {
            try { work.run(context); }
            catch (IOException | RuntimeException unavailable) {
                System.getLogger(GuideActions.class.getName()).log(System.Logger.Level.WARNING,
                        "キャラクター切替・退出前にガイド進行または報酬を確定できませんでした。", unavailable);
            }
        });
    }

    private boolean submit(Player player, GuideMenus.Work work) {
        var session = sessions.gameplay(player);
        if (session == null) return false;
        var account = session.character.accountId();
        long generation = session.characterGeneration;
        var context = new GuideService.Context(player.getUuid(), account, session.language);
        return sessions.submit(session, () -> {
            if (sessions.gameplay(player) != session || session.characterGeneration != generation) return;
            try {
                Runnable display = work.run(context);
                if (display != null) sessions.onTick(player, session, () -> {
                    if (sessions.gameplay(player) == session && session.characterGeneration == generation) display.run();
                });
            } catch (IOException | RuntimeException unavailable) {
                ServerExceptions.report("GuideActions#submit", unavailable);
                sessions.onTick(player, session, () -> {
                    if (sessions.gameplay(player) == session && session.characterGeneration == generation)
                        api.messages().sendSystem(player, session.language, "guide_unavailable");
                });
            }
        });
    }

    private void navigate(Player player, String id) {
        if (sessions.gameplay(player) == null) return;
        String language = sessions.language(player);
        clearHighlight(player);
        Entity npc = worlds.locateNpc(player, id);
        if (npc == null) {
            var other = worlds.locateNpcWorld(player.getInstance(), id);
            if (other == null) api.messages().sendSystem(player, language, "guide_npc_unavailable");
            else api.messages().sendSystem(player, language, "P_5189", guideNpcName(language, other.npcName()),
                    Component.text(other.worldName()));
            return;
        }
        var placement = worlds.npc(npc);
        var label = placement == null ? null : placement.get("name");
        var name = guideNpcName(language, label == null || !label.isJsonPrimitive() ? "" : label.getAsString());
        var pos = npc.getPosition();
        api.messages().sendSystem(player, language, "P_5182", name, Component.text(pos.blockX()),
                Component.text(pos.blockY()), Component.text(pos.blockZ()));
        if (!setGlowing(player, npc, true)) return;
        var marker = new Highlight(npc);
        highlights.put(player, marker);
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            if (highlights.remove(player, marker)) setGlowing(player, npc, false);
        }).delay(TaskSchedule.seconds(15)).schedule();
    }

    private Component guideNpcName(String language, String name) {
        return name.isBlank() ? api.messages().component(language, "guide_npc_fallback_name")
                : LegacyComponentSerializer.legacyAmpersand().deserialize(name.replace('§', '&'));
    }

    public void clearHighlight(Player player) {
        var previous = highlights.remove(player);
        if (previous != null) setGlowing(player, previous.npc(), false);
    }

    private static boolean setGlowing(Player player, Entity npc, boolean glowing) {
        if (!player.isOnline() || npc.getInstance() != player.getInstance() || !npc.getViewers().contains(player))
            return false;
        var actual = npc.getMetadataPacket().entries().get(ENTITY_FLAGS);
        byte flags = actual == null ? 0 : (byte) actual.value();
        if (glowing) flags |= GLOWING_FLAG;
        player.sendPacket(new EntityMetaDataPacket(npc.getEntityId(), Map.of(ENTITY_FLAGS, Metadata.Byte(flags))));
        return true;
    }
}
