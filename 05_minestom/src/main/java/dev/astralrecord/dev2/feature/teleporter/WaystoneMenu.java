package dev.astralrecord.dev2.feature.teleporter;

import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

public final class WaystoneMenu {
    private static final int PAGE_SIZE = 45;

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
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, messages.component(language, "waystone_menu_title"));
        for (int index = first; index < last; index++) {
            var stone = ordered.get(index);
            Component name = LegacyComponentSerializer.legacyAmpersand().deserialize(stone.name().replace('§', '&'));
            ItemStack item = stone.isUnlocked(unlocked)
                    ? ItemStack.of(stone.displayIcon()).withCustomName(name)
                    : ItemStack.of(Material.BARRIER).withCustomName(name.colorIfAbsent(NamedTextColor.RED))
                            .withLore(messages.component(language, "P_5956", name, Component.text(stone.unlockGold())));
            menu.button(index - first, item, () -> select.accept(stone));
        }
        if (page > 0) menu.button(45, ItemStack.of(Material.ARROW)
                .withCustomName(messages.component(language, "trash_previous")), () -> turnPage.accept(page - 1));
        if (last < ordered.size()) menu.button(53, ItemStack.of(Material.ARROW)
                .withCustomName(messages.component(language, "trash_next")), () -> turnPage.accept(page + 1));
        BedrockInventoryBridge.open(player, menu);
    }
}
