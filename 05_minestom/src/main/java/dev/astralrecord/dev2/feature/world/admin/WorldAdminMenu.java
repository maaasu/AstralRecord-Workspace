package dev.astralrecord.dev2.feature.world.admin;

import dev.astralrecord.dev2.feature.world.admin.WorldDefinition.Category;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 管理対象ワールドを旧 GUI と同じカテゴリで選ぶ。表示枠の移動防止は ActionMenu に委ねる。 */
public final class WorldAdminMenu {
    private static final int PAGE_SIZE = 45;
    private static final int CLOSE_SLOT = 49;
    private static final List<Preview> OVERVIEW = List.of(
            new Preview(Category.BASE, 0, 3),
            new Preview(Category.HUB, 5, 3),
            new Preview(Category.OVERWORLD, 9, 8),
            new Preview(Category.BOSS_FIELD, 18, 8),
            new Preview(Category.DUNGEON, 27, 8),
            new Preview(Category.TEMP, 36, 8));

    private record Preview(Category category, int slot, int size) {}

    private final Player player;
    private final MessageCatalog messages;
    private final String language;
    private final List<WorldDefinition> worlds;
    private final Predicate<String> loaded;
    private final BiConsumer<ActionMenu, String> choose;

    public WorldAdminMenu(Player player, MessageCatalog messages, String language, List<WorldDefinition> worlds,
                          Predicate<String> loaded, BiConsumer<ActionMenu, String> choose) {
        this.player = player;
        this.messages = messages;
        this.language = language;
        this.worlds = worlds;
        this.loaded = loaded;
        this.choose = choose;
    }

    public void open() {
        ActionMenu menu = menu(text("world_admin_menu"));
        for (Preview preview : OVERVIEW) {
            List<WorldDefinition> entries = entries(preview.category());
            if (entries.isEmpty()) continue;
            menu.button(preview.slot(), categoryIcon(preview.category(), entries.size()),
                    () -> openCategory(preview.category(), 0));
            for (int i = 0; i < Math.min(entries.size(), preview.size()); i++) {
                destination(menu, preview.slot() + i + 1, entries.get(i));
            }
        }
        menu.button(CLOSE_SLOT, item(Material.BARRIER, text("world_menu_close")), player::closeInventory);
        BedrockInventoryBridge.open(player, menu);
    }

    private void openCategory(Category category, int page) {
        var entries = entries(category);
        ActionMenu menu = menu(text("world_menu_category", text(category.labelKey())));
        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, entries.size());
        for (int i = start; i < end; i++) destination(menu, i - start, entries.get(i));
        if (page > 0) {
            menu.button(45, item(Material.ARROW, text("world_menu_previous")), () -> openCategory(category, page - 1));
        }
        menu.button(CLOSE_SLOT, item(Material.COMPASS, text("world_menu_back")), this::open);
        if (end < entries.size()) {
            menu.button(53, item(Material.ARROW, text("world_menu_next")), () -> openCategory(category, page + 1));
        }
        BedrockInventoryBridge.open(player, menu);
    }

    private List<WorldDefinition> entries(Category category) {
        return worlds.stream().filter(world -> world.category() == category).toList();
    }

    private ItemStack categoryIcon(Category category, int size) {
        return item(category.material, text(category.labelKey()))
                .withLore(text("world_menu_count", Component.text(size)));
    }

    private void destination(ActionMenu menu, int slot, WorldDefinition world) {
        boolean available = loaded.test(world.id());
        var icon = item(world.icon(), world.display()).withLore(
                Component.text(world.id()), text(available ? "world_menu_travel" : "world_menu_unloaded"));
        if (available) menu.button(slot, icon, () -> choose.accept(menu, world.id()));
        else menu.setItemStack(slot, icon);
    }

    private static ActionMenu menu(Component title) {
        return new ActionMenu(InventoryType.CHEST_6_ROW, title);
    }

    private static ItemStack item(Material material, Component label) {
        return ItemStack.of(material).withCustomName(label.decoration(TextDecoration.ITALIC, false));
    }

    private Component text(String key, Component... values) {
        return messages.component(language, key, values);
    }
}
