package dev.astralrecord.server.feature.inventory.storage.gui;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.world.stellaseed.StellaItemData;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

final class StorageMenuAppearance {
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();

    private StorageMenuAppearance() {}

    static Component text(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    static ItemStack control(Material material, String name, NamedTextColor color, Component... lore) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(material).withCustomName(text(name, color)).withLore(lore));
    }

    static ItemStack themed(String role, ItemStack item) {
        return InventoryMenusPaperArt.navigation(role, item);
    }

    static ItemStack storedItem(StorageMenuLayout.Row row, JsonObject instance, boolean javaPack, boolean bedrock,
                                Function<String, JsonObject> items, Function<String, JsonObject> classes) {
        var entry = row.entry();
        String name = StorageMenuLayout.text(row.master(), "name", entry.itemId());
        var item = StellaItemData.decorateItemStack(
                ItemAppearance.displayStack(row.master(), entry.itemId(), name, entry.quantity(),
                        entry.instanceId() != null, javaPack, bedrock, instance, items, classes),
                entry.instanceId(), entry.instanceType(), entry.itemId(), entry.metadataJson());
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lore.add(text("スタック: " + entry.quantity(), NamedTextColor.GRAY));
        lore.add(text("獲得: " + row.acquiredLabel(), NamedTextColor.DARK_GRAY));
        return item.withLore(lore);
    }

    static Component itemName(StorageMenuLayout.Row row) {
        return colored(StorageMenuLayout.text(row.master(), "name", row.entry().itemId()));
    }

    private static Component colored(String value) {
        return COLORS.deserialize(value.replace('§', '&')).decoration(TextDecoration.ITALIC, false);
    }
}
