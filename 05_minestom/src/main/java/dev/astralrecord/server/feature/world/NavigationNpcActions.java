package dev.astralrecord.server.feature.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import dev.astralrecord.server.core.GameEvents;
import dev.astralrecord.server.core.PlayerSessions;

/** 案内NPCには定義済みの一般向け操作だけを割り当て、コマンド文字列は実行しない。 */
public final class NavigationNpcActions {
    private NavigationNpcActions() {}

    public enum Action { SKILL_TREE, SKILL_TREE_BACK, GUIDE, SERVER_RECORD, CLASS, RESTORE_STATUS }

    public static void register(Worlds worlds, PlayerSessions sessions, BiConsumer<Player, Boolean> skillTree,
                         Consumer<Player> guide, Consumer<Player> records, BiConsumer<Player, BooleanSupplier> classes,
                         BiConsumer<Player, String> recovery) {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() != PlayerHand.MAIN) return;
            var player = event.getPlayer();
            var target = event.getTarget();
            if (player.isDead() || player.getOpenInventory() != null || sessions.gameplay(player) == null
                    || !GameEvents.economyNpcInRange(player, target)) return;
            var npc = worlds.npc(target);
            var action = resolve(npc, "rightClick");
            if (action == null) return;
            switch (action) {
                case SKILL_TREE -> skillTree.accept(player, false);
                case SKILL_TREE_BACK -> skillTree.accept(player, true);
                case GUIDE -> guide.accept(player);
                case SERVER_RECORD -> records.accept(player);
                case CLASS -> classes.accept(player, () -> GameEvents.economyNpcInRange(player, target));
                case RESTORE_STATUS -> recovery.accept(player, text(npc, "name"));
            }
        });
    }

    public static Action resolve(JsonObject npc, String click) {
        if (npc == null || !(npc.get("interactions") instanceof JsonObject set)
                || !(set.get(click) instanceof JsonArray actions)) return null;
        for (var raw : actions) {
            if (!(raw instanceof JsonObject action)) continue;
            if ("rightClick".equals(click) && "restore_status".equalsIgnoreCase(text(action, "id")))
                return Action.RESTORE_STATUS;
            if (!(action.get("params") instanceof JsonObject parameters)) continue;
            if ("gui".equals(text(action, "id")) && "CLASS".equalsIgnoreCase(text(parameters, "type"))) return Action.CLASS;
            if (!"command".equals(text(action, "id"))) continue;
            Action known = switch (text(parameters, "command")) {
                case "skilltree" -> Action.SKILL_TREE;
                case "skilltree back" -> Action.SKILL_TREE_BACK;
                case "menu guide" -> Action.GUIDE;
                case "serverrecord" -> Action.SERVER_RECORD;
                default -> null;
            };
            if (known != null) return known;
        }
        return null;
    }

    private static String text(JsonObject data, String key) {
        var element = data.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return "";
        return element.getAsString().strip();
    }
}
