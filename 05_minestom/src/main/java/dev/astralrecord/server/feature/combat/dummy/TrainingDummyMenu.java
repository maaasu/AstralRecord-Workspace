package dev.astralrecord.server.feature.combat.dummy;

import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummyStore.Definition;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;

/** Paper 版と同じ枠で、カカシの検証用設定を操作する。 */
final class TrainingDummyMenu {
    enum Change {
        DEFENSE_DOWN, DEFENSE_UP, MAGIC_DOWN, MAGIC_UP, TOGGLE_SHIELD, SHIELD_DOWN, SHIELD_UP
    }

    private static final Tag<String> DUMMY = Tag.Transient("astralrecord.training_dummy_gui");
    private static final Tag<Runnable> SHIFT = Tag.Transient("astralrecord.training_dummy_gui_shift");
    private static final int SHIELD_AMOUNT_SLOT = 24;
    private final MessageCatalog messages;

    TrainingDummyMenu(MessageCatalog messages) {
        this.messages = messages;
    }

    ActionMenu create(Player player, Definition definition, Consumer<Change> change) {
        if (!(BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu open
                && hasDummy(open, definition.id()))) {
            GuiSound.OPEN.play(player);
        }
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW,
                text("dummy_title", Component.text(definition.id())));
        menu.setTag(DUMMY, definition.id());
        var panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
        menu.setItemStack(11, item(Material.APPLE, text("dummy_health", number(TrainingDummyStore.MAX_HEALTH)), "dummy_health_fixed"));
        menu.button(14, InventoryMenusPaperArt.icon("decrease", item(Material.RED_CONCRETE, text("dummy_defense_down"))), () -> {
            GuiSound.SELECT.play(player);
            change.accept(Change.DEFENSE_DOWN);
        });
        menu.setItemStack(15, item(Material.IRON_CHESTPLATE, text("dummy_defense", number(definition.defense())), "dummy_defense_info"));
        menu.button(16, InventoryMenusPaperArt.icon("increase", item(Material.LIME_CONCRETE, text("dummy_defense_up"))), () -> {
            GuiSound.SELECT.play(player);
            change.accept(Change.DEFENSE_UP);
        });
        menu.button(19, InventoryMenusPaperArt.icon("decrease", item(Material.RED_CONCRETE, text("dummy_magic_defense_down"))), () -> {
            GuiSound.SELECT.play(player);
            change.accept(Change.MAGIC_DOWN);
        });
        menu.setItemStack(20, item(Material.ENCHANTED_BOOK, text("dummy_magic_defense", number(definition.magicDefense())), "dummy_magic_defense_info"));
        menu.button(21, InventoryMenusPaperArt.icon("increase", item(Material.LIME_CONCRETE, text("dummy_magic_defense_up"))), () -> {
            GuiSound.SELECT.play(player);
            change.accept(Change.MAGIC_UP);
        });
        Component shield = text(definition.shield() ? "dummy_shield_on" : "dummy_shield_off");
        menu.button(23, item(definition.shield() ? Material.SHIELD : Material.BARRIER, text("dummy_shield", shield),
                "dummy_shield_toggle"), () -> {
            GuiSound.TOGGLE.play(player);
            change.accept(Change.TOGGLE_SHIELD);
        });
        menu.button(SHIELD_AMOUNT_SLOT, item(Material.PRISMARINE_SHARD, text("dummy_shield_max", number(definition.shieldMax())),
                "dummy_shield_up", "dummy_shield_down"), () -> {
            GuiSound.SELECT.play(player);
            change.accept(Change.SHIELD_UP);
        });
        menu.button(25, InventoryMenusPaperArt.icon("decrease",
                item(Material.RED_CONCRETE, text("dummy_shield_down_button"), "dummy_shield_down_click")), () -> {
            GuiSound.SELECT.play(player);
            change.accept(Change.SHIELD_DOWN);
        });
        menu.setTag(SHIFT, () -> {
            GuiSound.SELECT.play(player);
            change.accept(Change.SHIELD_DOWN);
        });
        menu.button(26, InventoryMenusPaperArt.icon("close", item(Material.BARRIER,
                text("dummy_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD), "gui_close_help")), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        return menu;
    }

    static void click(InventoryPreClickEvent event) {
        if (event.getSlot() != SHIELD_AMOUNT_SLOT || !(event.getClick() instanceof Click.LeftShift
                || event.getClick() instanceof Click.RightShift)) return;
        if (!(event.getPlayer().getOpenInventory() instanceof ActionMenu display) || event.getInventory() != display) return;
        var logical = BedrockInventoryBridge.logical(display);
        Runnable shift = logical.getTag(SHIFT);
        if (shift != null) {
            event.setCancelled(true);
            shift.run();
        }
    }

    static boolean hasDummy(ActionMenu menu, String id) {
        return id.equals(menu.getTag(DUMMY));
    }

    private Component text(String key, Component... values) {
        return messages.component("ja", key, values);
    }

    private static Component number(double value) {
        return Component.text(String.format(Locale.ROOT, "%.1f", value));
    }

    private ItemStack item(Material material, Component name, String... lore) {
        return ItemStack.of(material).withCustomName(name.colorIfAbsent(NamedTextColor.AQUA)
                .decoration(TextDecoration.ITALIC, false)).withLore(Arrays.stream(lore)
                .map(key -> text(key).color(NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)).toList());
    }
}
