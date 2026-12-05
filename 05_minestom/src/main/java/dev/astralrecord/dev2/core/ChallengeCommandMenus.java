package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.ChallengeCommands.Actions;
import dev.astralrecord.dev2.core.ChallengeCommands.Entry;
import dev.astralrecord.dev2.core.ChallengeCommands.Kind;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 管理者用のボス・ダンジョン受付一覧。 */
final class ChallengeCommandMenus {
    private static final int PAGE_SIZE = 45;
    private final Actions actions;

    ChallengeCommandMenus(Actions actions) {
        this.actions = actions;
    }

    void open(Player player, Kind initialKind) {
        openList(player, initialKind, 0);
    }

    private void openList(Player player, Kind filter, int requestedPage) {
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
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, text(player, "challenge_entry_title"));
        for (int index = start; index < Math.min(start + PAGE_SIZE, entries.size()); index++) {
            Entry entry = entries.get(index);
            ItemStack display = entryItem(player, entry);
            if (entry.available()) {
                adminButton(menu, player, index - start, display,
                        () -> actions.teleportToEntry(player, entry.kind(), entry.id()));
            } else {
                menu.setItemStack(index - start, display);
            }
        }
        if (entries.isEmpty()) menu.setItemStack(22, item(Material.BARRIER, text(player, "challenge_entry_empty")));
        if (page > 0) adminButton(menu, player, 45, item(Material.ARROW, text(player, "challenge_previous_page")),
                () -> openList(player, filter, page - 1));
        adminButton(menu, player, 46, item(Material.HOPPER, text(player, "challenge_entry_filter", label(player, filter))),
                () -> openFilters(player, filter, page));
        adminButton(menu, player, 48, item(Material.BARRIER, text(player, "challenge_entry_reset")),
                () -> openList(player, null, 0));
        menu.button(49, item(Material.OAK_DOOR, text(player, "challenge_entry_close")), player::closeInventory);
        menu.setItemStack(51, item(Material.PAPER,
                text(player, "challenge_entry_guide", page + 1, pageCount, entries.size())));
        if (page + 1 < pageCount) adminButton(menu, player, 53, item(Material.ARROW, text(player, "challenge_next_page")),
                () -> openList(player, filter, page + 1));
        BedrockInventoryBridge.open(player, menu);
    }

    private void openFilters(Player player, Kind previousFilter, int page) {
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, text(player, "challenge_entry_filter_title"));
        filterButton(menu, player, 0, null);
        filterButton(menu, player, 1, Kind.BOSS);
        filterButton(menu, player, 2, Kind.DUNGEON);
        adminButton(menu, player, 22, item(Material.ARROW, text(player, "challenge_entry_back")),
                () -> openList(player, previousFilter, page));
        BedrockInventoryBridge.open(player, menu);
    }

    private void filterButton(ActionMenu menu, Player player, int slot, Kind filter) {
        adminButton(menu, player, slot, item(icon(filter), Component.text(label(player, filter))),
                () -> openList(player, filter, 0));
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
        for (String detail : entry.details()) lore.add(Component.text(detail, NamedTextColor.GRAY));
        lore.add(text(player, entry.available() ? "challenge_entry_select" : "challenge_entry_unavailable"));
        return item(entry.available() ? icon(entry.kind()) : Material.BARRIER, Component.text(entry.displayName()))
                .withLore(lore.stream().map(line -> line.decoration(TextDecoration.ITALIC, false)).toList());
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
        return Component.text(actions.message(player, key, args));
    }

    private static ItemStack item(Material material, Component title) {
        return ItemStack.of(material).withCustomName(title.decoration(TextDecoration.ITALIC, false));
    }
}
