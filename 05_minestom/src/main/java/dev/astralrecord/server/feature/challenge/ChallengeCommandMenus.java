package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.challenge.ChallengeCommands.Actions;
import dev.astralrecord.server.feature.challenge.ChallengeCommands.Entry;
import dev.astralrecord.server.feature.challenge.ChallengeCommands.Kind;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 管理者用のボス・ダンジョン受付一覧。 */
public final class ChallengeCommandMenus {
    private static final int PAGE_SIZE = 45;
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private final Actions actions;

    public ChallengeCommandMenus(Actions actions) {
        this.actions = actions;
    }

    public void open(Player player, Kind initialKind) {
        openList(player, initialKind, 0, GuiSound.OPEN);
    }

    private void openList(Player player, Kind filter, int requestedPage, GuiSound openSound) {
        List<Entry> entries = actions.entries().stream()
                .filter(entry -> filter == null || entry.kind() == filter)
                .sorted(Comparator.comparing(Entry::recommendedLevel, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Entry::displayName)
                        .thenComparing(Entry::kind)
                        .thenComparing(Entry::id))
                .toList();
        int pageCount = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.clamp(requestedPage, 0, pageCount - 1);
        int start = page * PAGE_SIZE;
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, heading(player, "challenge_entry_title"));
        fillPanels(menu, PAGE_SIZE);
        for (int index = start; index < Math.min(start + PAGE_SIZE, entries.size()); index++) {
            Entry entry = entries.get(index);
            ItemStack display = entryItem(player, entry);
            if (entry.available()) {
                adminButton(menu, player, index - start, display, () -> {
                    GuiSound.SELECT.play(player);
                    actions.teleportToEntry(player, entry.kind(), entry.id());
                });
            } else {
                menu.setItemStack(index - start, display);
            }
        }
        if (entries.isEmpty()) menu.setItemStack(22, ActionMenu.control(
                item(Material.PAPER, text(player, "challenge_entry_empty").color(NamedTextColor.GRAY))));
        pageButton(menu, player, 45, "previous", page > 0, () -> openList(player, filter, page - 1, GuiSound.PAGE));
        adminButton(menu, player, 46, item(Material.HOPPER,
                text(player, "challenge_entry_filter", label(player, filter)).color(NamedTextColor.AQUA)),
                () -> openFilters(player, filter, page));
        adminButton(menu, player, 48, item(Material.BARRIER,
                text(player, "challenge_entry_reset").color(NamedTextColor.YELLOW)),
                () -> openList(player, null, 0, GuiSound.TOGGLE));
        var close = item(Material.BARRIER, text(player, "challenge_entry_close").color(NamedTextColor.RED)
                .decorate(TextDecoration.BOLD)).withLore(text(player, "gui_close_help"));
        menu.button(49, InventoryMenusPaperArt.icon("close", close), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        menu.setItemStack(51, ActionMenu.control(item(Material.PAPER,
                text(player, "challenge_entry_guide", page + 1, pageCount, entries.size()).color(NamedTextColor.YELLOW))));
        pageButton(menu, player, 53, "next", page + 1 < pageCount, () -> openList(player, filter, page + 1, GuiSound.PAGE));
        if (BedrockInventoryBridge.open(player, menu) != null && openSound != null) openSound.play(player);
    }

    private void openFilters(Player player, Kind previousFilter, int page) {
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, heading(player, "challenge_entry_filter_title"));
        fillPanels(menu, 0);
        filterButton(menu, player, 0, null, previousFilter);
        filterButton(menu, player, 1, Kind.BOSS, previousFilter);
        filterButton(menu, player, 2, Kind.DUNGEON, previousFilter);
        var back = item(Material.COMPASS, text(player, "challenge_entry_back").color(NamedTextColor.WHITE)
                .decorate(TextDecoration.BOLD)).withLore(text(player, "gui_back_help"));
        adminButton(menu, player, 22, InventoryMenusPaperArt.icon("back", back),
                () -> openList(player, previousFilter, page, GuiSound.SELECT));
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.SELECT.play(player);
    }

    private void filterButton(ActionMenu menu, Player player, int slot, Kind filter, Kind selected) {
        var status = text(player, filter == selected ? "option_current" : "option_select")
                .color(filter == selected ? NamedTextColor.GREEN : NamedTextColor.GRAY);
        adminButton(menu, player, slot, item(icon(filter), Component.text(label(player, filter), NamedTextColor.AQUA))
                        .withLore(status), () -> openList(player, filter, 0, GuiSound.TOGGLE));
    }

    private void pageButton(ActionMenu menu, Player player, int slot, String role, boolean enabled, Runnable action) {
        var name = text(player, enabled ? "challenge_" + role + "_page" : "gui_page_disabled");
        var button = item(Material.PLAYER_HEAD, name);
        if (enabled) {
            adminButton(menu, player, slot, InventoryMenusPaperArt.navigation(role, button), action);
        } else {
            menu.setItemStack(slot, ActionMenu.control(InventoryMenusPaperArt.navigation("disabled",
                    button.withLore(text(player, "gui_page_disabled_help")))));
        }
    }

    private static void fillPanels(ActionMenu menu, int start) {
        var pane = ActionMenu.control(item(Material.GRAY_STAINED_GLASS_PANE, Component.empty()));
        for (int slot = start; slot < menu.getSize(); slot++) menu.setItemStack(slot, pane);
    }

    private void adminButton(ActionMenu menu, Player player, int slot, ItemStack icon, Runnable action) {
        menu.button(slot, icon, () -> actions.authorizeAdmin(player, () -> {
            if (BedrockInventoryBridge.page(player.getOpenInventory()) == menu) action.run();
        }));
    }

    private ItemStack entryItem(Player player, Entry entry) {
        List<Component> lore = new ArrayList<>();
        lore.add(Component.text(label(player, entry.kind()), NamedTextColor.GRAY));
        if (entry.recommendedLevel() != null) {
            lore.add(text(player, "challenge_recommended_level", entry.recommendedLevel()));
        }
        for (String detail : entry.details()) lore.add(COLORS.deserialize(detail.replace('§', '&')).colorIfAbsent(NamedTextColor.GRAY));
        lore.add(text(player, entry.available() ? "challenge_entry_select" : "challenge_entry_unavailable")
                .color(entry.available() ? NamedTextColor.AQUA : NamedTextColor.RED));
        var title = COLORS.deserialize(entry.displayName().replace('§', '&'))
                .decorate(TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false);
        ItemStack custom = actions.entryIcon(entry, title, lore);
        if (custom != null) return ActionMenu.control(custom);
        return ActionMenu.control(item(icon(entry.kind()), title).withLore(lore));
    }

    private String label(Player player, Kind kind) {
        return actions.message(player, kind == null ? "challenge_kind_all"
                : kind == Kind.BOSS ? "challenge_kind_boss" : "challenge_kind_dungeon");
    }

    private static Material icon(Kind kind) {
        if (kind == null) return Material.BARRIER;
        return kind == Kind.BOSS ? Material.NETHER_STAR : Material.MOSSY_STONE_BRICKS;
    }

    private Component text(Player player, String key, Object... args) {
        return COLORS.deserialize(actions.message(player, key, args).replace('§', '&'));
    }

    private Component heading(Player player, String key) {
        return text(player, key).color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD);
    }

    private static ItemStack item(Material material, Component title) {
        return ItemStack.of(material).withCustomName(title.decoration(TextDecoration.ITALIC, false));
    }
}
