package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.world.SpawnWorldNavigation;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.gui.GuiSound;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerInputEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

final class SpawnWorldMenus {
    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final Map<Player, Object> pending = new ConcurrentHashMap<>();

    SpawnWorldMenus(Worlds worlds, PlayerSessions sessions, MessageCatalog messages) {
        this.worlds = worlds;
        this.sessions = sessions;
        this.messages = messages;
    }

    void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, e -> pending.remove(e.getPlayer()));
        events.addListener(PlayerInputEvent.class, event -> {
            if (!event.hasPressedShiftKey()) return;
            var player = event.getPlayer();
            if (!ready(player) || player.getOpenInventory() != null || pending.containsKey(player)) return;
            var id = worlds.worldId(player.getInstance());
            if (id == null || !SpawnWorldNavigation.near(worlds.spawn(id), player.getPosition())) return;
            if (worlds.isBase(id)) open(player, id);
            else if (worlds.isOverworld(id) && worlds.contains(Worlds.FIRST_WORLD))
                move(player, Worlds.FIRST_WORLD, () -> atOrigin(player, id) && worlds.isOverworld(id));
        });
    }

    private boolean ready(Player player) {
        var session = sessions.get(player);
        return player.isOnline() && !player.isDead() && session != null && !session.departed
                && !session.joining && !session.transferring && !session.reloading
                && session.character != null && session.character.gameplay();
    }

    private boolean owns(Player player, String id) {
        var session = sessions.get(player);
        if (session == null || session.character == null || session.inventory.blocked()) return false;
        var view = session.inventory.view();
        if (view == null || !view.accountId().equals(session.character.accountId())) return false;
        var wallet = view.container("CURRENCY");
        return wallet != null && wallet.enabled() && wallet.rows().stream().anyMatch(row -> row.quantity() > 0
                && id.equalsIgnoreCase(row.itemId()) && "currency".equalsIgnoreCase(row.category()));
    }

    private boolean atOrigin(Player player, String origin) {
        return ready(player) && origin.equals(worlds.worldId(player.getInstance()))
                && SpawnWorldNavigation.near(worlds.spawn(origin), player.getPosition());
    }

    private boolean canEnter(Player player, String destination) {
        return worlds.overworldDestinations().stream().filter(row -> row.id().equals(destination))
                .anyMatch(row -> row.selectable(worlds.contains(destination), id -> owns(player, id)));
    }

    private void open(Player player, String origin) {
        var destinations = worlds.overworldDestinations();
        if (destinations.isEmpty()) {
            messages.sendSystem(player, sessions.language(player), "P_5769");
            return;
        }
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW,
                Component.text("オーバーワールド転送", NamedTextColor.AQUA, TextDecoration.BOLD));
        for (var destination : destinations) {
            String icon = destination.icon().strip().toLowerCase(Locale.ROOT);
            Material material = icon.isBlank() ? null : Material.fromKey(icon.contains(":") ? icon : "minecraft:" + icon);
            var lore = new ArrayList<Component>();
            if (!destination.description().isBlank())
                destination.description().lines().forEach(line -> lore.add(Component.text(line, NamedTextColor.GRAY)));
            boolean enabled = destination.selectable(worlds.contains(destination.id()), id -> owns(player, id));
            lore.add(Component.text(enabled ? "クリックで移動" : "このワールドへ移動できません",
                    enabled ? NamedTextColor.GREEN : NamedTextColor.RED));
            var item = ItemStack.of(material == null ? Material.FILLED_MAP : material)
                    .withCustomName(LegacyComponentSerializer.legacyAmpersand().deserialize(destination.name().replace('§', '&')))
                    .withLore(lore);
            menu.button(destination.slot(), item, () -> {
                if (!atOrigin(player, origin)) { GuiSound.DENY.play(player); return; }
                if (!canEnter(player, destination.id())) {
                    GuiSound.DENY.play(player);
                    player.sendMessage(Component.text("このワールドへ移動できません。", NamedTextColor.RED));
                    return;
                }
                GuiSound.SELECT.play(player);
                player.closeInventory();
                move(player, destination.id(), () -> atOrigin(player, origin) && canEnter(player, destination.id()));
            });
        }
        BedrockInventoryBridge.open(player, menu);
    }

    private void move(Player player, String destination, BooleanSupplier permitted) {
        var guard = new Object();
        if (pending.putIfAbsent(player, guard) != null) return;
        worlds.travelFromSpawn(player, destination, permitted).whenComplete((ignored, failure) ->
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (pending.remove(player, guard) && player.isOnline() && failure != null)
                    player.sendMessage(Component.text("ワールドへ移動できませんでした。", NamedTextColor.RED));
            }));
    }
}
