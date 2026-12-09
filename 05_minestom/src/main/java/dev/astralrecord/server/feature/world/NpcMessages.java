package dev.astralrecord.server.feature.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import dev.astralrecord.server.core.GameEvents;
import dev.astralrecord.server.core.PlayerSessions;

/** 会話の文言だけを復元する。マスターの任意コマンドは実行しない。 */
public final class NpcMessages {
    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final MessageCatalog messages;

    public NpcMessages(Worlds worlds, PlayerSessions sessions, MessageCatalog messages) {
        this.worlds = worlds;
        this.sessions = sessions;
        this.messages = messages;
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() == PlayerHand.MAIN) talk(event.getPlayer(), event.getTarget(), "rightClick");
        });
        events.addListener(EntityAttackEvent.class, event -> {
            if (event.getEntity() instanceof Player player) leftClick(player, event.getTarget());
        });
    }

    public void leftClick(Player player, Entity target) {
        talk(player, target, "leftClick");
    }

    private void talk(Player player, Entity target, String click) {
        var session = sessions.gameplay(player);
        if (session == null || player.isDead() || player.getOpenInventory() != null
                || !GameEvents.economyNpcInRange(player, target)) return;
        for (var line : render(worlds.npc(target), click, messages, session.language))
            player.sendMessage(line);
    }

    public static List<Component> render(JsonObject npc, String click, MessageCatalog catalog, String language) {
        if (!"leftClick".equals(click) && !"rightClick".equals(click) || npc == null
                || !(npc.get("interactions") instanceof JsonObject interactions)
                || !(interactions.get(click) instanceof JsonArray actions)) return List.of();
        var lines = new ArrayList<Component>();
        for (var raw : actions) {
            if (!(raw instanceof JsonObject action) || !"message".equalsIgnoreCase(text(action, "id"))
                    || !(action.get("params") instanceof JsonObject params)) continue;
            String content = text(params, "message");
            if (content.isBlank()) continue;
            lines.add(catalog.component(language, "P_5940").append(Component.space()).append(
                    LegacyComponentSerializer.legacyAmpersand().deserialize(content.replace('§', '&'))));
        }
        return List.copyOf(lines);
    }

    private static String text(JsonObject object, String key) {
        if (!(object.get(key) instanceof com.google.gson.JsonPrimitive value) || !value.isString()) return "";
        return value.getAsString();
    }
}
