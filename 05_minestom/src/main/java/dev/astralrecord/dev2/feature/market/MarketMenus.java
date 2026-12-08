package dev.astralrecord.dev2.feature.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.ChestGuiTitle;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

public final class MarketMenus {
    private static final ItemStack FILLER =
            ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space());
    private static final ItemStack HEADER =
            ItemStack.of(Material.BLACK_STAINED_GLASS_PANE).withCustomName(Component.space());
    private static final int LISTING_START_SLOT = 9;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.JAPAN)
            .withZone(ZoneId.of("Asia/Tokyo"));
    private final MessageCatalog messages;

    public MarketMenus(MessageCatalog messages) {
        this.messages = messages;
    }

    public ActionMenu menu(String lang, String title, boolean wide) {
        return menu(lang, title, wide, false);
    }

    public ActionMenu menu(String lang, String title, boolean wide, boolean themed) {
        var menu = ChestGuiTitle.menu(wide ? InventoryType.CHEST_6_ROW : InventoryType.CHEST_3_ROW,
                wide ? 6 : 3, text(lang, title), themed);
        for (int i = 0; i < menu.getSize(); i++) menu.setItemStack(i, FILLER);
        return menu;
    }

    public ActionMenu listingPage(String lang, boolean own, boolean themed, int page, MarketService.Page data) {
        var menu = menu(lang, own ? "market_own_title" : "market_title", true, themed);
        for (int slot = 0; slot < LISTING_START_SLOT; slot++) menu.setItemStack(slot, HEADER);
        if (own) {
            long start = Math.max(0L, (long) page - 1) * MarketService.PAGE_SIZE;
            for (int index = data.listings().size(); index < MarketService.PAGE_SIZE; index++) {
                long slot = start + index;
                String state = slot < data.usedSlots() ? "used" : slot < data.maxSlots() ? "available" : "locked";
                Material material = "available".equals(state) ? Material.LIGHT_GRAY_STAINED_GLASS_PANE : Material.IRON_BARS;
                menu.setItemStack(LISTING_START_SLOT + index,
                        icon(lang, material, "market_slot_" + state).withLore(text(lang, "market_slot_" + state + "_help")));
            }
        } else if (data.listings().isEmpty()) {
            menu.setItemStack(22, icon(lang, Material.PAPER, "market_empty"));
        }
        return menu;
    }

    public ActionMenu loading(String lang, boolean themed) {
        var menu = menu(lang, "market_title", false, themed);
        menu.setItemStack(13, icon(lang, Material.CLOCK, "market_loading"));
        return menu;
    }

    public ItemStack listing(Player player, String lang, MasterData.Snapshot master, boolean pack,
                             MarketService.Listing listing, boolean own) {
        var item = item(player, lang, master, listing.itemId(), Math.max(1, listing.remaining()), listing.instance(),
                listing.equipment(), pack);
        var lines = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lines.add(Component.empty());
        Component seller = text(lang, "market_seller_unknown");
        if (listing.sellerName() != null && !listing.sellerName().isBlank()) {
            seller = Component.text(listing.sellerName(), NamedTextColor.WHITE);
            if (listing.sellerSlot() >= 0)
                seller = seller.append(Component.text("#" + listing.sellerSlot(), NamedTextColor.GRAY));
        }
        lines.add(text(lang, "market_seller", seller));
        lines.add(text(lang, "market_listed_quantity", number(listing.quantity())));
        lines.add(text(lang, "market_remaining", number(listing.remaining())));
        lines.add(text(lang, "market_unit_price", number(listing.unitPrice())));
        lines.add(text(lang, "market_remaining_total", number(total(listing.unitPrice(), listing.remaining()))));
        if (listing.listedAt() != null)
            lines.add(text(lang, "market_listed_at", Component.text(DATE.format(listing.listedAt()))));
        if (own) {
            boolean expired = listing.returnable() && listing.expired();
            String status = expired ? "EXPIRED" : listing.status();
            var statusLabel = switch (status) {
                case "ACTIVE", "SUSPENDED", "CANCELED", "SOLD", "EXPIRED" ->
                    text(lang, "market_status_" + status.toLowerCase(Locale.ROOT));
                default -> text(lang, "market_status_unknown");
            };
            lines.add(text(lang, "market_status", statusLabel));
            if (expired) {
                lines.add(text(lang, "market_cancel_reason_expired"));
                lines.add(text(lang, "market_escrow_notice"));
            } else if ("EXPIRED_AFTER_PARTIAL_SALE".equalsIgnoreCase(listing.statusReason())) {
                lines.add(text(lang, "market_partial_sale_expired"));
            } else if (listing.returnable()) {
                lines.add(text(lang, "market_expiry", Component.text(DATE.format(listing.expiry()))));
            }
            if (listing.proceeds() > 0) lines.add(text(lang, "market_claim_amount", number(listing.proceeds())));
            lines.add(text(lang, listing.claimable() ? "market_hint_claim"
                    : expired ? "market_hint_return" : listing.returnable() ? "market_hint_cancel" : "market_hint_inactive"));
        } else {
            lines.add(text(lang, "market_hint_buy"));
        }
        return item.withLore(lines);
    }

    public ItemStack summary(String lang, long balance, MarketService.Page page) {
        var lines = new ArrayList<Component>();
        lines.add(text(lang, "market_slots", number(page.usedSlots()), number(page.maxSlots())));
        if (page.active() >= 0) lines.add(text(lang, "market_active_listings", number(page.active())));
        if (page.completedTrades() >= 0) lines.add(text(lang, "market_completed_trades", number(page.completedTrades())));
        if (page.tier() != null && !page.tier().isBlank())
            lines.add(text(lang, "market_current_tier", Component.text(page.tier())));
        lines.add(text(lang, "market_balance", number(balance)));
        return icon(lang, Material.BOOK, "market_summary").withLore(lines);
    }

    public ItemStack owned(Player player, String lang, MasterData.Snapshot master, Entry row,
                           JsonObject instance, boolean pack) {
        return item(player, lang, master, row.itemId(), row.quantity(), row.instanceId(), instance, pack);
    }

    public ItemStack draft(Player player, String lang, MasterData.Snapshot master, Entry row, JsonObject instance,
                           boolean pack, long quantity) {
        var item = item(player, lang, master, row.itemId(), quantity, row.instanceId(), instance, pack);
        var lines = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lines.add(Component.empty());
        lines.add(text(lang, "market_draft_quantity", number(quantity)));
        return item.withLore(lines);
    }

    public ItemStack draftPrice(String lang, long price, long quantity, long minimum, long maximum,
                                MarketService.Quote quote, boolean editable) {
        var lines = new ArrayList<Component>();
        lines.add(text(lang, "market_price_total", number(total(price, quantity))));
        lines.add(text(lang, "market_allowed_price", number(minimum), number(maximum)));
        if (quote == null) {
            lines.add(text(lang, "market_quote_unavailable"));
        } else {
            lines.add(text(lang, "market_recommended_price", number(quote.suggested())));
            lines.add(text(lang, "market_quote", number(quote.minimum()), number(quote.maximum())));
            lines.add(text(lang, "market_quote_nonbinding"));
        }
        if (editable) lines.add(text(lang, "market_edit_price_hint"));
        return icon(lang, Material.GOLD_INGOT, "market_unit_price", number(price)).withLore(lines);
    }

    private ItemStack item(Player player, String lang, MasterData.Snapshot master, String id, long quantity,
                           UUID instanceId, JsonObject instance, boolean pack) {
        var definition = master.item(id);
        if (definition == null) return icon(lang, Material.CHEST, "market_unresolved_item");
        var name = definition.get("name") instanceof JsonPrimitive known ? known.getAsString() : id;
        return ItemAppearance.displayStack(definition, id, name, quantity, instanceId != null, pack,
                player != null && BedrockInventoryBridge.isBedrock(player), matchingInstance(id, instanceId, instance),
                master::item, master::characterClass);
    }

    private static JsonObject matchingInstance(String itemId, UUID instanceId, JsonObject instance) {
        if (instanceId == null || instance == null
                || !(instance.get("equipmentInstanceId") instanceof JsonPrimitive gearId) || !gearId.isString()
                || !(instance.get("itemId") instanceof JsonPrimitive gearItem) || !gearItem.isString()
                || !instanceId.toString().equalsIgnoreCase(gearId.getAsString())
                || !itemId.equalsIgnoreCase(gearItem.getAsString())) return null;
        return instance;
    }

    private static long total(long unitPrice, long quantity) {
        if (unitPrice <= 0 || quantity <= 0) return 0;
        return unitPrice > Long.MAX_VALUE / quantity ? Long.MAX_VALUE : unitPrice * quantity;
    }

    public enum BackDestination {
        BROWSE(Material.EMERALD, "market_title"),
        OWN_LISTINGS(Material.CHEST, "market_destination_own"),
        ITEM_SELECTION(Material.CHEST, "market_destination_items");

        final Material icon;
        final String label;

        BackDestination(Material icon, String label) {
            this.icon = icon;
            this.label = label;
        }
    }

    public ItemStack quantityButton(String lang, boolean increase) {
        var button = icon(lang, increase ? Material.LIME_CONCRETE : Material.RED_CONCRETE,
                increase ? "market_add" : "market_subtract", number(1))
                .withLore(text(lang, "market_quantity_multiplier"));
        return InventoryMenusPaperArt.icon(increase ? "increase" : "decrease", button);
    }

    public ItemStack pageButton(String lang, boolean previous, int destinationPage) {
        var button = icon(lang, Material.PLAYER_HEAD, previous ? "market_previous" : "market_next")
                .withLore(text(lang, "market_page_destination", number(Math.max(1, destinationPage))));
        return InventoryMenusPaperArt.navigation(previous ? "previous" : "next", button);
    }

    public ItemStack back(String lang, BackDestination destination) {
        var button = icon(lang, destination.icon, "gui_back_to", text(lang, destination.label))
                .withLore(text(lang, "gui_back_help"));
        return InventoryMenusPaperArt.navigation("back", button);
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
