package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.DialogMenus;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.InputSeat;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerInputEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

public final class SpawnWorldMenus {
    private record PortalContact(Instance instance, PlayerSessions.Session session, long generation) {}

    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final Map<Player, Object> pending = new ConcurrentHashMap<>();
    private final Map<Player, PortalContact> portalContacts = new ConcurrentHashMap<>();

    public SpawnWorldMenus(Worlds worlds, PlayerSessions sessions, MessageCatalog messages) {
        this.worlds = worlds;
        this.sessions = sessions;
        this.messages = messages;
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, e -> {
            pending.remove(e.getPlayer());
            portalContacts.remove(e.getPlayer());
        });
        events.addListener(PlayerDeathEvent.class, e -> portalContacts.remove(e.getPlayer()));
        events.addListener(PlayerSpawnEvent.class, e -> portalContacts.remove(e.getPlayer()));
        events.addListener(PlayerMoveEvent.class, event -> {
            if (event.isCancelled()) return;
            var player = event.getPlayer();
            var before = player.getPosition();
            var after = event.getNewPosition();
            if (before.x() == after.x() && before.y() == after.y() && before.z() == after.z()) return;
            observePortal(player, after);
        });
        events.addListener(PlayerInputEvent.class, event -> {
            if (!event.hasPressedShiftKey()) return;
            var player = event.getPlayer();
            if (!ready(player) || player.getOpenInventory() != null || InputSeat.active(player)
                    || DialogMenus.isOpen(player) || pending.containsKey(player))
                return;
            var id = worlds.worldId(player.getInstance());
            if (id == null || !SpawnWorldNavigation.near(worlds.spawn(id), player.getPosition())) return;
            if (worlds.isBase(id)) open(player, () -> atOrigin(player, id));
            else if (worlds.isOverworld(id) && worlds.contains(Worlds.FIRST_WORLD))
                move(player, Worlds.FIRST_WORLD, () -> atOrigin(player, id) && worlds.isOverworld(id));
        });
    }

    private void observePortal(Player player, Pos position) {
        var instance = player.getInstance();
        var id = instance == null ? null : worlds.worldId(instance);
        var session = sessions.get(player);
        if (id == null || !worlds.isBase(id) || session == null || !ready(player)
                || !touchingNetherPortal(player, instance, position)) {
            portalContacts.remove(player);
            return;
        }
        long generation = session.characterGeneration;
        var contact = new PortalContact(instance, session, generation);
        // ゲート滞在中の再オープン（別UI表示中や閉じた直後の連続起動を含む）を防ぎ、再進入時だけ開く。
        if (contact.equals(portalContacts.put(player, contact))) return;
        sessions.onTick(player, session, () -> {
            if (session.characterGeneration != generation || !ready(player) || player.getInstance() != instance
                    || !id.equals(worlds.worldId(instance)) || !worlds.isBase(id)
                    || player.getOpenInventory() != null || InputSeat.active(player)
                    || DialogMenus.isOpen(player) || pending.containsKey(player)
                    || !touchingNetherPortal(player, instance, player.getPosition()))
                return;
            Pos gatePos = player.getPosition();
            open(player, () -> atGate(player, id, gatePos));
        });
    }

    private static boolean touchingNetherPortal(Player player, Instance instance, Pos at) {
        if (instance == null) return false;
        var bounds = player.getBoundingBox();
        double halfWidth = bounds.width() / 2 + 0.03;
        int minX = (int) Math.floor(at.x() - halfWidth);
        int maxX = (int) Math.floor(at.x() + halfWidth);
        int minY = (int) Math.floor(at.y() - 0.04);
        int maxY = (int) Math.floor(at.y() + bounds.height() - 0.01);
        int minZ = (int) Math.floor(at.z() - halfWidth);
        int maxZ = (int) Math.floor(at.z() + halfWidth);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                var chunk = instance.getChunk(x >> 4, z >> 4);
                if (chunk == null) continue;
                chunk.lockReadLock();
                try {
                    if (!chunk.isLoaded()) continue;
                    for (int y = minY; y <= maxY; y++) {
                        if (chunk.getBlock(x, y, z).compare(Block.NETHER_PORTAL)) return true;
                    }
                } finally {
                    chunk.unlockReadLock();
                }
            }
        }
        return false;
    }

    private boolean ready(Player player) {
        var session = sessions.get(player);
        return player.isOnline() && !player.isDead() && session != null && !session.departed
                && !session.joining && !session.transferring && !session.reloading
                && session.character != null && session.character.gameplay();
    }

    private long owned(Player player, String id) {
        var session = sessions.get(player);
        if (session == null || session.character == null || session.inventory.blocked()) return 0;
        var view = session.inventory.view();
        if (view == null || !view.accountId().equals(session.character.accountId())) return 0;
        var wallet = view.container("CURRENCY");
        if (wallet == null || !wallet.enabled()) return 0;
        long count = 0;
        for (var row : wallet.rows()) {
            if (row.quantity() > 0 && id.equalsIgnoreCase(row.itemId()) && "currency".equalsIgnoreCase(row.category()))
                count += Math.min(row.quantity(), Long.MAX_VALUE - count);
        }
        return count;
    }

    private Component requirementName(Player player, String id) {
        var session = sessions.get(player);
        var definitions = session == null ? null : session.inventoryDefinitions;
        var item = definitions == null || id == null || id.isBlank() ? null : definitions.item(id);
        var name = item == null ? null : item.get("name");
        if (name != null && name.isJsonPrimitive() && name.getAsJsonPrimitive().isString()
                && !name.getAsString().isBlank())
            return LegacyComponentSerializer.legacyAmpersand().deserialize(name.getAsString().replace('§', '&'));
        return messages.component(sessions.language(player), "spawn_world_unknown_key");
    }

    public static String entryHint(SpawnWorldNavigation.Destination destination, boolean mounted, long owned) {
        if (!mounted) return "spawn_world_not_loaded";
        if (destination.consumes()) return "spawn_world_consuming_unavailable";
        if (destination.requirement() != null && destination.requirement().isBlank()) return "spawn_world_unknown_key";
        if (destination.requirement() != null && owned == 0) return "spawn_world_missing_key";
        return "spawn_world_click";
    }

    public static List<Component> destinationLore(MessageCatalog messages, String language,
            SpawnWorldNavigation.Destination destination, boolean mounted, long owned, Component requirementName) {
        var lore = new ArrayList<Component>();
        if (!destination.description().isBlank())
            destination.description().lines().forEach(line -> lore.add(Component.text(line, NamedTextColor.GRAY)));
        var guide = destination.guide();
        if (guide != null) {
            String level = range(guide.minLevel(), guide.maxLevel());
            String party = range(guide.minParty(), guide.maxParty());
            if (level != null) lore.add(messages.component(language, "spawn_world_recommended_level",
                    Component.text("Lv." + level, NamedTextColor.GREEN)));
            if (party != null) lore.add(messages.component(language, "spawn_world_recommended_party",
                    Component.text(party + "人", NamedTextColor.GREEN)));
            for (String note : guide.notes()) lore.add(Component.text("・", NamedTextColor.DARK_GRAY)
                    .append(LegacyComponentSerializer.legacyAmpersand().deserialize(note.replace('§', '&'))));
        }
        if (destination.requirement() != null && !destination.requirement().isBlank() && !destination.consumes()) {
            lore.add(Component.empty());
            lore.add(messages.component(language, "spawn_world_requirement", requirementName, Component.text(owned)));
            lore.add(messages.component(language, "spawn_world_keep_key"));
        }
        lore.add(messages.component(language, entryHint(destination, mounted, owned)));
        return lore;
    }

    private static String range(Integer min, Integer max) {
        if (min == null) return max == null ? null : "1-" + max;
        if (max == null || max < min) return min + "+";
        return min + "-" + max;
    }

    private boolean atOrigin(Player player, String origin) {
        return ready(player) && origin.equals(worlds.worldId(player.getInstance()))
                && SpawnWorldNavigation.near(worlds.spawn(origin), player.getPosition());
    }

    private boolean atGate(Player player, String origin, Pos gatePos) {
        return ready(player) && origin.equals(worlds.worldId(player.getInstance())) && worlds.isBase(origin)
                && (player.getPosition().distanceSquared(gatePos) <= 4.0
                        || touchingNetherPortal(player, player.getInstance(), player.getPosition()));
    }

    private boolean canEnter(Player player, String destination) {
        return worlds.overworldDestinations().stream().filter(row -> row.id().equals(destination))
                .anyMatch(row -> row.selectable(worlds.contains(destination), id -> owned(player, id) > 0));
    }

    private void open(Player player, BooleanSupplier originValid) {
        var destinations = worlds.overworldDestinations();
        if (destinations.isEmpty()) {
            messages.sendSystem(player, sessions.language(player), "P_5769");
            return;
        }
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW,
                Component.text("オーバーワールド転送", NamedTextColor.AQUA, TextDecoration.BOLD));
        var panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = 45; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
        for (var destination : destinations) {
            String icon = destination.icon().strip().toLowerCase(Locale.ROOT);
            Material material = icon.isBlank() ? null : Material.fromKey(icon.contains(":") ? icon : "minecraft:" + icon);
            var lore = destinationLore(messages, sessions.language(player), destination,
                    worlds.contains(destination.id()), destination.requirement() == null ? 0 : owned(player, destination.requirement()),
                    requirementName(player, destination.requirement()));
            var item = ItemStack.of(material == null || material == Material.AIR ? Material.GRASS_BLOCK : material)
                    .withCustomName(LegacyComponentSerializer.legacyAmpersand().deserialize(destination.name().replace('§', '&'))
                            .decorate(TextDecoration.BOLD))
                    .withLore(lore);
            menu.button(destination.slot(), item, () -> {
                if (!originValid.getAsBoolean()) { GuiSound.DENY.play(player); return; }
                if (!canEnter(player, destination.id())) {
                    GuiSound.DENY.play(player);
                    String hint = entryHint(destination, worlds.contains(destination.id()),
                            destination.requirement() == null ? 0 : owned(player, destination.requirement()));
                    messages.sendSystem(player, sessions.language(player),
                            "spawn_world_click".equals(hint) ? "world_unavailable" : hint);
                    return;
                }
                GuiSound.SELECT.play(player);
                player.closeInventory();
                move(player, destination.id(), () -> originValid.getAsBoolean() && canEnter(player, destination.id()));
            });
        }
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }

    private void move(Player player, String destination, BooleanSupplier permitted) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null || !ready(player)) return;
        long generation = session.characterGeneration;
        BooleanSupplier sameCharacter = () -> {
            var current = session.character;
            return sessions.isCurrent(player, session) && session.characterGeneration == generation
                    && current != null && character.accountId().equals(current.accountId()) && ready(player);
        };
        var guard = new Object();
        if (pending.putIfAbsent(player, guard) != null) return;
        worlds.travelFromSpawn(player, destination, () -> sameCharacter.getAsBoolean() && permitted.getAsBoolean())
                .whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
                        if (!(cause instanceof CancellationException)) {
                            ServerExceptions.report("SpawnWorldMenus#move", cause);
                        }
                    }
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        if (pending.remove(player, guard) && failure != null && sameCharacter.getAsBoolean())
                            player.sendMessage(travelFailure(session.language));
                    });
                });
    }

    private Component travelFailure(String language) {
        try {
            return messages.system(language, "P_7812");
        } catch (IllegalArgumentException missing) {
            // メッセージキー未定義時のフォールバック表示。
            return LegacyComponentSerializer.legacyAmpersand().deserialize(
                    "&8[&6AstralRecord&8]&r &c移動できませんでした。時間をおいてもう一度お試しください。");
        }
    }
}
