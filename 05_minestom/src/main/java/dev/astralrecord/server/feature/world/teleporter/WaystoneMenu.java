package dev.astralrecord.server.feature.world.teleporter;

import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiChrome;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.tag.Tag;

public final class WaystoneMenu {
    private static final int PAGE_SIZE = 45;
    private static final Tag<Boolean> WAYSTONE_MENU = Tag.Boolean("astralrecord.waystone_menu");

    private WaystoneMenu() {}

    /** 旧 GUI と同じ 45 件単位で、解放済みを先に表示する。 */
    public static void open(Player player, MessageCatalog messages, String language, List<WaystoneDefinition> destinations,
                            Set<String> unlocked, int requestedPage, IntConsumer turnPage,
                            Consumer<WaystoneDefinition> select) {
        var ordered = destinations.stream()
                .sorted(Comparator.<WaystoneDefinition, Boolean>comparing(stone -> stone.isUnlocked(unlocked)).reversed()
                        .thenComparing(WaystoneDefinition::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(WaystoneDefinition::id))
                .toList();
        int page = Math.clamp(requestedPage, 0, Math.max(0, (ordered.size() - 1) / PAGE_SIZE));
        int first = page * PAGE_SIZE;
        int last = Math.min(first + PAGE_SIZE, ordered.size());
        boolean initialOpen = !(BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu open
                && Boolean.TRUE.equals(open.getTag(WAYSTONE_MENU)));
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, messages.component(language, "waystone_menu_title"));
        menu.useListPagedPanel();
        menu.setTag(WAYSTONE_MENU, true);
        for (int index = first; index < last; index++) {
            var stone = ordered.get(index);
            Component name = LegacyComponentSerializer.legacyAmpersand().deserialize(stone.name().replace('§', '&'));
            boolean available = stone.isUnlocked(unlocked);
            var item = ItemStack.of(stone.displayIcon())
                    .withCustomName(name.colorIfAbsent(available ? NamedTextColor.AQUA : NamedTextColor.DARK_GRAY)
                            .decoration(TextDecoration.ITALIC, false));
            item = available
                    ? item.withLore(messages.component(language, "waystone_menu_click"))
                    : item.withLore(messages.component(language, "waystone_menu_locked"),
                            messages.component(language, "waystone_menu_unlock_cost", Component.text(stone.unlockGold())));
            menu.button(index - first, item, () -> {
                (available ? GuiSound.SELECT : GuiSound.DENY).play(player);
                select.accept(stone);
            });
        }
        GuiChrome.fillPanel(menu, PAGE_SIZE);
        pageButton(player, menu, messages, language, 45, false, page > 0, () -> turnPage.accept(page - 1));
        GuiChrome.closeButton(menu, 49, player,
                messages.component(language, "gui_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                messages.component(language, "gui_close_help").color(NamedTextColor.GRAY));
        pageButton(player, menu, messages, language, 53, true, last < ordered.size(), () -> turnPage.accept(page + 1));
        if (BedrockInventoryBridge.open(player, menu) != null && initialOpen) GuiSound.OPEN.play(player);
    }

    private static void pageButton(Player player, ActionMenu menu, MessageCatalog messages, String language,
                                   int slot, boolean next, boolean enabled, Runnable click) {
        String role = next ? "next" : "previous";
        var name = messages.component(language, enabled ? "trash_" + role : "gui_page_disabled");
        var label = enabled ? name.color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD) : name;
        List<Component> lore = enabled ? List.of() : List.of(messages.component(language, "gui_page_disabled_help"));
        GuiChrome.pageButton(menu, slot, player, next, enabled, label, lore, click);
    }
}
