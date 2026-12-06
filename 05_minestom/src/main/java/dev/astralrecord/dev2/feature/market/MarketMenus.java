package dev.astralrecord.dev2.feature.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

public final class MarketMenus {
    private static final ItemStack FILLER =
            ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space());
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.JAPAN)
            .withZone(ZoneId.of("Asia/Tokyo"));
    private final MessageCatalog messages;

    public MarketMenus(MessageCatalog messages) {
        this.messages = messages;
    }

    public ActionMenu menu(String lang, String title, boolean wide) {
        var menu = new ActionMenu(wide ? InventoryType.CHEST_6_ROW : InventoryType.CHEST_3_ROW, text(lang, title));
        for (int i = 0; i < menu.getSize(); i++) menu.setItemStack(i, FILLER);
        return menu;
    }

    public ActionMenu loading(String lang) {
        var menu = menu(lang, "market_title", false);
        menu.setItemStack(13, icon(lang, Material.CLOCK, "market_loading"));
        return menu;
    }

    public ItemStack listing(Player player, String lang, MasterData.Snapshot master, boolean pack,
                             MarketService.Listing listing, boolean own) {
        var item = item(player, master, listing.itemId(), Math.max(1, listing.remaining()), listing.instance() != null,
                listing.equipment(), pack);
        var lines = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lines.add(text(lang, "market_unit_price", number(listing.unitPrice())));
        lines.add(text(lang, "market_remaining", number(listing.remaining())));
        if (!own && listing.sellerName() != null && !listing.sellerName().isBlank())
            lines.add(text(lang, "market_seller", Component.text(listing.sellerName())));
        if (listing.claimable()) lines.add(text(lang, "market_claim_amount", number(listing.proceeds())));
        if (listing.returnable()) {
            lines.add(listing.expired() ? text(lang, "market_expired")
                    : text(lang, "market_expiry", Component.text(DATE.format(listing.expiry()))));
        }
        return item.withLore(lines);
    }

    public ItemStack owned(Player player, MasterData.Snapshot master, Entry row, JsonObject instance, boolean pack) {
        return item(player, master, row.itemId(), row.quantity(), row.instanceId() != null, instance, pack);
    }

    private static ItemStack item(Player player, MasterData.Snapshot master, String id, long quantity,
                                  boolean individual, JsonObject instance, boolean pack) {
        var definition = master.item(id);
        var name = definition != null && definition.get("name") instanceof JsonPrimitive known
                ? known.getAsString() : id;
        return ItemAppearance.displayStack(definition, id, name, quantity, individual, pack,
                BedrockInventoryBridge.isBedrock(player), instance, master::item, master::characterClass);
    }

    public ItemStack icon(String lang, Material material, String label, Component... args) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(material).withCustomName(text(lang, label, args)));
    }

    public Component text(String lang, String key, Component... args) {
        return messages.component(lang, key, args).decoration(TextDecoration.ITALIC, false);
    }

    public static Component number(long value) {
        return Component.text(String.format(Locale.ROOT, "%,d", value));
    }
}
