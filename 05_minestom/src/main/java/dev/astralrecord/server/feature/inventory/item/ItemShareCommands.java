package dev.astralrecord.server.feature.inventory.item;

import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus.VisibleBagItem;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import dev.astralrecord.server.core.PlayerSessions;

/** 表示中のバッグから検証済みのアイテムを選び、サーバー内のチャットに共有する。 */
public final class ItemShareCommands {
    @FunctionalInterface
    public interface ShareObserver {
        void onItemShare(Player sender, String itemId, String itemName);
    }

    private static final Pattern BAG_SELECTION = Pattern.compile("^\\[(\\d+)]\\s+(.+)$");
    private final PlayerSessions sessions;
    private final AstralApi api;
    private final InventoryMenus inventories;
    private final ShareObserver observer;

    private ItemShareCommands(PlayerSessions sessions, AstralApi api, InventoryMenus inventories, ShareObserver observer) {
        this.sessions = sessions;
        this.api = api;
        this.inventories = inventories;
        this.observer = observer;
    }

    /** 共通の処理を使う /showitem と /si を登録する。 */
    public static void register(PlayerSessions sessions, AstralApi api, InventoryMenus inventories) {
        register(sessions, api, inventories, null);
    }

    public static void register(PlayerSessions sessions, AstralApi api, InventoryMenus inventories, ShareObserver observer) {
        var sharing = new ItemShareCommands(sessions, api, inventories, observer);
        MinecraftServer.getCommandManager().register(sharing.command());
    }

    private Command command() {
        Command command = new Command("showitem", "si");
        var selection = StringArray("itemName");
        command.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(Component.text(api.message("ja", "player_only")));
                return;
            }
            Session session = sessions.get(player);
            if (session == null || session.transferring) return;
            player.sendMessage(Component.text(api.messages().format(
                    session.language, "command_usage", "usage", "/" + ctx.getCommandName() + " <itemName>")));
        });
        command.addSyntax((sender, ctx) -> {
            if (sender instanceof Player player) share(player, String.join(" ", ctx.get(selection)).strip());
            else sender.sendMessage(Component.text(api.message("ja", "player_only")));
        }, selection);
        selection.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (!(sender instanceof Player player)) return;
            String input = suggestion.getInput();
            int start = input.indexOf(' ') + 1;
            String partial = input.substring(start);
            // 末尾空白の補完では Minestom が文字数に NUL を含める。
            if (partial.endsWith("\0")) partial = partial.substring(0, partial.length() - 1);
            suggestion.setStart(start + 1);
            suggestion.setLength(partial.length());
            String prefix = partial.stripLeading().toLowerCase(Locale.ROOT);
            choices(player).stream().map(Choice::selection)
                    .filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .map(SuggestionEntry::new)
                    .forEach(suggestion::addEntry);
        });
        return command;
    }

    private void share(Player player, String selection) {
        Session session = sessions.get(player);
        if (session == null || session.transferring || !player.isOnline()) return;
        if (session.joining || session.character == null) {
            player.sendMessage(Component.text(api.message(session.language, "inventory_loading")));
            return;
        }
        if (session.uncertainInventory) {
            player.sendMessage(Component.text(api.message(session.language, "inventory_retry")));
            return;
        }
        Choice item = find(choices(player), selection);
        if (item == null) {
            player.sendMessage(Component.text(api.message(session.language, "command_item_not_found")));
            return;
        }
        var senderName = Component.text(player.getUsername());
        var tooltip = Component.text(item.name()).hoverEvent(item.display().asHoverEvent())
                .clickEvent(ClickEvent.copyToClipboard(item.name()));
        for (Player viewer : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            if (!viewer.isOnline()) continue;
            Session recipient = sessions.get(viewer);
            String language = recipient == null ? "ja" : recipient.language;
            viewer.sendMessage(MessageCatalog.insert(
                    Component.text(api.message(language, "command_item_shared")), senderName, tooltip));
        }
        if (observer != null) observer.onItemShare(player, item.itemId(), item.name());
    }

    /** 補完と共有で同じ表示・所持データの照合を使う。 */
    private List<Choice> choices(Player player) {
        Session session = sessions.get(player);
        if (session == null || session.joining || session.transferring
                || session.uncertainInventory || !player.isOnline()) return List.of();
        CharacterState character = session.character;
        if (character == null || !character.gameplay() || !character.playerId().equals(player.getUuid()))
            return List.of();
        var owned = new HashMap<Integer, CharacterState.Entry>();
        for (var entry : character.entries()) {
            if ("BAG".equals(entry.inventory()) && entry.slot() != null) owned.put(entry.slot(), entry);
        }
        var choices = inventories.visibleBagItems(player).stream()
                .filter(item -> matchesOwnedItem(item, owned.get(item.entry().slot())))
                .map(ItemShareCommands::choice)
                .filter(item -> !item.name().isBlank())
                .toList();
        return sessions.isCurrent(player, session) && session.character == character
                && !session.transferring && !session.uncertainInventory ? choices : List.of();
    }

    private static boolean matchesOwnedItem(VisibleBagItem item, CharacterState.Entry owned) {
        var entry = item.entry();
        return owned != null && entry.itemId().equals(owned.itemId())
                && entry.quantity() == owned.quantity()
                && Objects.equals(entry.instanceId(), owned.instanceId());
    }

    private static Choice choice(VisibleBagItem item) {
        var name = item.display().get(DataComponents.CUSTOM_NAME, Component.empty());
        String plainName = PlainTextComponentSerializer.plainText().serialize(name)
                .replaceFirst("◆\\s*", "").strip();
        return new Choice(item.entry().slot(), item.entry().itemId(), plainName, item.display());
    }

    private static Choice find(List<Choice> items, String selection) {
        var numbered = BAG_SELECTION.matcher(selection);
        if (!numbered.matches()) {
            return items.stream().filter(item -> item.name().equalsIgnoreCase(selection))
                    .findFirst().orElse(null);
        }
        final int slot;
        try {
            slot = Integer.parseInt(numbered.group(1));
        } catch (NumberFormatException invalidSlot) {
            return null;
        }
        return items.stream().filter(item -> item.slot() == slot
                        && item.name().equalsIgnoreCase(numbered.group(2).strip()))
                .findFirst().orElse(null);
    }

    private record Choice(int slot, String itemId, String name, ItemStack display) {
        public String selection() {
            return "[" + slot + "] " + name;
        }
    }
}
