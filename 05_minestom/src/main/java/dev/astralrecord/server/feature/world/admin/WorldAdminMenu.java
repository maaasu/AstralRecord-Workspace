package dev.astralrecord.server.feature.world.admin;

import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.world.admin.WorldDefinition.Category;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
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
        openOverview(GuiSound.OPEN);
    }

    private void openOverview(GuiSound openSound) {
        ActionMenu menu = menu(text("world_admin_menu"));
        for (Preview preview : OVERVIEW) {
            List<WorldDefinition> entries = entries(preview.category());
            if (entries.isEmpty()) continue;
            menu.button(preview.slot(), categoryIcon(preview.category(), entries.size()),
                    () -> openCategory(preview.category(), 0, GuiSound.SELECT));
            for (int i = 0; i < Math.min(entries.size(), preview.size()); i++) {
                destination(menu, preview.slot() + i + 1, entries.get(i));
            }
        }
        menu.setItemStack(4, spacer());
        var close = item(Material.BARRIER, text("world_menu_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD))
                .withLore(text("gui_close_help"));
        menu.button(CLOSE_SLOT, InventoryMenusPaperArt.icon("close", close), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        if (BedrockInventoryBridge.open(player, menu) != null && openSound != null) openSound.play(player);
    }

    private void openCategory(Category category, int page, GuiSound openSound) {
        var entries = entries(category);
        ActionMenu menu = menu(text("world_menu_category", text(category.labelKey())));
        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, entries.size());
        for (int i = start; i < end; i++) destination(menu, i - start, entries.get(i));
        menu.setItemStack(47, categoryIcon(category, entries.size()));
        pageButton(menu, 45, "previous", page > 0, () -> openCategory(category, page - 1, GuiSound.PAGE));
        var back = item(Material.COMPASS, text("world_menu_back").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD))
                .withLore(text("gui_back_help"));
        menu.button(CLOSE_SLOT, InventoryMenusPaperArt.icon("back", back), () -> openOverview(GuiSound.SELECT));
        pageButton(menu, 53, "next", end < entries.size(), () -> openCategory(category, page + 1, GuiSound.PAGE));
        if (BedrockInventoryBridge.open(player, menu) != null && openSound != null) openSound.play(player);
    }

    private List<WorldDefinition> entries(Category category) {
        return worlds.stream().filter(world -> world.category() == category).toList();
    }

    private void pageButton(ActionMenu menu, int slot, String role, boolean enabled, Runnable action) {
        var name = text(enabled ? "world_menu_" + role : "gui_page_disabled");
        var button = item(Material.PLAYER_HEAD, name);
        if (enabled) {
            menu.button(slot, InventoryMenusPaperArt.navigation(role, button), action);
        } else {
            menu.setItemStack(slot, ActionMenu.control(InventoryMenusPaperArt.navigation("disabled",
                    button.withLore(text("gui_page_disabled_help")))));
        }
    }

    private ItemStack categoryIcon(Category category, int size) {
        Material material = category == Category.TEMP ? Material.RECOVERY_COMPASS : category.material;
        return ActionMenu.control(item(material, text(category.labelKey()).color(NamedTextColor.AQUA)
                .decorate(TextDecoration.BOLD)).withLore(text("world_menu_count", Component.text(size))));
    }

    private void destination(ActionMenu menu, int slot, WorldDefinition world) {
        boolean available = loaded.test(world.id());
        var lore = new ArrayList<Component>();
        if (!world.description().isBlank()) {
            world.description().lines().map(WorldDefinition::colored).forEach(lore::add);
        }
        lore.add(Component.text(world.id(), NamedTextColor.GRAY));
        lore.add(text(available ? "world_menu_travel" : "world_menu_unloaded"));
        var material = world.category() == Category.TEMP ? Material.CLOCK : world.icon();
        var icon = item(material, world.display().decorate(TextDecoration.BOLD)).withLore(lore);
        if (available) menu.button(slot, icon, () -> {
            GuiSound.SELECT.play(player);
            choose.accept(menu, world.id());
        });
        else menu.setItemStack(slot, ActionMenu.control(icon));
    }

    private static ActionMenu menu(Component title) {
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        var spacer = spacer();
        for (int slot = PAGE_SIZE; slot < menu.getSize(); slot++) menu.setItemStack(slot, spacer);
        return menu;
    }

    private static ItemStack spacer() {
        return ActionMenu.control(item(Material.GRAY_STAINED_GLASS_PANE, Component.empty()));
    }

    private static ItemStack item(Material material, Component label) {
        return ItemStack.of(material).withCustomName(label.decoration(TextDecoration.ITALIC, false));
    }

    private Component text(String key, Component... values) {
        return messages.component(language, key, values);
    }
}
